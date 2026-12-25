package com.shumer.revue

import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** Identifies a check run without the commit it belongs to. */
data class CheckRef(val repository: String, val id: Long, val isActionsJob: Boolean)

/** One check run in full: what it is, how it ended and what it reported about itself. */
@Serializable
data class CheckRunDetail(
    val id: Long,
    val name: String,
    val status: String,
    val conclusion: String? = null,
    @SerialName("started_at") @Serializable(InstantSerializer::class) val startedAt: Instant? = null,
    @SerialName("completed_at") @Serializable(InstantSerializer::class) val completedAt: Instant? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
    val output: Output? = null,
    val app: App? = null,
) {
    @Serializable
    data class Output(val title: String? = null, /** Markdown. */ val summary: String? = null, val text: String? = null)

    @Serializable
    data class App(val name: String, val slug: String? = null)

    val state: CheckState get() = CheckState.of(status, conclusion)

    companion object {
        const val ACTIONS_SLUG = "github-actions"
    }
}

/** A problem a check points at: a compiler error, a failed test, a warning. */
@Serializable
data class CheckAnnotation(
    val path: String,
    @SerialName("start_line") val startLine: Int? = null,
    /** "failure", "warning" or "notice". */
    @SerialName("annotation_level") val annotationLevel: String? = null,
    val title: String? = null,
    val message: String? = null,
)

/** A GitHub Actions job: its steps in order. */
@Serializable
data class ActionsJob(
    val id: Long,
    val name: String? = null,
    /** The workflow run the job belongs to. A run is what gets cancelled. */
    @SerialName("run_id") val runId: Long? = null,
    @SerialName("workflow_name") val workflowName: String? = null,
    /** A job that has not started yet reports no steps. */
    val steps: List<Step>? = null,
    val status: String? = null,
    val conclusion: String? = null,
    @SerialName("started_at") @Serializable(InstantSerializer::class) val startedAt: Instant? = null,
    @SerialName("completed_at") @Serializable(InstantSerializer::class) val completedAt: Instant? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
) {
    @Serializable
    data class Step(
        val number: Int,
        val name: String,
        val status: String,
        val conclusion: String? = null,
        @SerialName("started_at") @Serializable(InstantSerializer::class) val startedAt: Instant? = null,
        @SerialName("completed_at") @Serializable(InstantSerializer::class) val completedAt: Instant? = null,
    ) {
        val state: CheckState get() = CheckState.of(status, conclusion)
    }

    /** The job as a row of a list of checks. It opens like the check run of the same id. */
    val check: Check
        get() = Check("run-$id", name ?: "Job", CheckState.of(status ?: "queued", conclusion), workflowName, htmlUrl, startedAt, completedAt, Check.Run(id, isActionsJob = true))
}

@Serializable
private class ActionsJobList(val jobs: List<ActionsJob>)

/** One run of a workflow, as far as a release needs it. */
@Serializable
internal class WorkflowRunList(@SerialName("workflow_runs") val workflowRuns: List<Run>) {
    @Serializable
    class Run(
        val id: Long,
        val name: String? = null,
        /** The tag, for a run that a release started. */
        @SerialName("head_branch") val headBranch: String? = null,
        val status: String,
        val conclusion: String? = null,
        @SerialName("html_url") val htmlUrl: String? = null,
        @SerialName("run_started_at") @Serializable(InstantSerializer::class) val runStartedAt: Instant? = null,
    ) {
        /** The run as one row: what is shown while it has no jobs yet, and what a list row sums up. */
        val check: Check get() = Check("workflow-$id", name ?: "Workflow", CheckState.of(status, conclusion), "GitHub Actions", htmlUrl, runStartedAt)
    }
}

suspend fun GitHubClient.checkRun(ref: CheckRef): CheckRunDetail =
    get("repos/${ref.repository}/check-runs/${ref.id}", serializer = CheckRunDetail.serializer()).value

/** The first 100 annotations of a check run. */
suspend fun GitHubClient.annotations(ref: CheckRef): List<CheckAnnotation> =
    get("repos/${ref.repository}/check-runs/${ref.id}/annotations", listOf("per_page" to "100"), ListSerializer(CheckAnnotation.serializer())).value

/** The Actions job behind a check run. The two share their id. */
suspend fun GitHubClient.actionsJob(ref: CheckRef): ActionsJob =
    get("repos/${ref.repository}/actions/jobs/${ref.id}", serializer = ActionsJob.serializer()).value

/** The jobs of the newest attempt of a workflow run, at most 100. A job that was started again is a new job with a new id. */
suspend fun GitHubClient.latestJobs(runId: Long, repository: String): List<ActionsJob> =
    get("repos/$repository/actions/runs/$runId/jobs", listOf("filter" to "latest", "per_page" to "100"), ActionsJobList.serializer()).value.jobs

/** Starts a finished job again, with the jobs that depend on it. Needs write access to Actions. */
suspend fun GitHubClient.rerunJob(ref: CheckRef) = send("POST", "repos/${ref.repository}/actions/jobs/${ref.id}/rerun")

/** Stops a workflow run with every job in it. GitHub only accepts the request; the jobs stop a little later. */
suspend fun GitHubClient.cancelRun(runId: Long, repository: String) = send("POST", "repos/$repository/actions/runs/$runId/cancel")

/** The whole log of a job as text. GitHub keeps logs for a limited time and answers 404 or 410 after that. */
suspend fun GitHubClient.actionsJobLog(ref: CheckRef): String = getText("repos/${ref.repository}/actions/jobs/${ref.id}/logs")

/** The workflow runs a release started, newest first. For one tag, or the newest hundred of the repository. */
private suspend fun GitHubClient.releaseRuns(repository: String, tag: String?): List<WorkflowRunList.Run> {
    // A run started by a release names the tag as its branch.
    val query = listOfNotNull("event" to "release", "per_page" to "100", tag?.let { "branch" to it })
    return get("repos/$repository/actions/runs", query, WorkflowRunList.serializer()).value.workflowRuns
}

/**
 * What publishing a release set off: the jobs of the workflows it started, at most ten workflows.
 * A workflow that has no jobs yet stands in for them. Empty when the release starts nothing.
 */
suspend fun GitHubClient.releaseChecks(repository: String, tag: String): List<Check> =
    releaseRuns(repository, tag).take(10).flatMap { run -> latestJobs(run.id, repository).map { it.check }.ifEmpty { listOf(run.check) } }

/** The workflows the newest releases started, by tag, from one request: for the rows of a list. */
suspend fun GitHubClient.releaseRunsByTag(repository: String): Map<String, List<Check>> =
    releaseRuns(repository, null).groupBy({ it.headBranch.orEmpty() }, { it.check })

/** Turns the log of a job into something to read. */
object JobLog {
    /** The most text the log view is given. A longer log keeps its end, where a failure is. */
    const val LIMIT = 2_000_000

    data class Text(val text: String, /** The beginning was cut off because the log is longer than the limit. */ val isTruncated: Boolean)

    /** Without the timestamp GitHub puts in front of every line, the byte order mark and the codes that colour a terminal. */
    fun clean(raw: String, limit: Int = LIMIT): Text {
        val lines = raw.replace("\r\n", "\n").split('\n', '\r').map { withoutTimestamp(it.removePrefix("\uFEFF")).replace(TERMINAL_CODE, "") }
        val text = (if (lines.lastOrNull()?.isEmpty() == true) lines.dropLast(1) else lines).joinToString("\n")
        if (text.length <= limit) return Text(text, false)
        // Cut at a line start, so the first line shown is a whole one.
        val tail = text.takeLast(limit)
        return Text(tail.substringAfter('\n', tail), true)
    }

    /** What the job itself marked as an error, in order, without repeats. */
    fun errors(cleaned: String): List<String> =
        cleaned.lineSequence().filter { "##[error]" in it }.map { it.substringAfter("##[error]").trim() }.filter { it.isNotEmpty() }.distinct().toList()

    /** What a line is, as the runner marked it with "##[...]" in front. */
    enum class Mark { PLAIN, ERROR, WARNING, NOTICE, COMMAND, DEBUG, GROUP }

    /** One line as it is shown: its text without the marker, and the group it is folded with. */
    data class Line(
        val text: String,
        val mark: Mark,
        /** The index of the line that heads the group this one is in. Null for a line outside every group, and for a heading. */
        val group: Int? = null,
    )

    /**
     * The lines of a cleaned log. "##[group]Title" heads a group that runs to its "##[endgroup]", or to the
     * end of the log when the runner never closed it. A group inside a group stays inside the outer one,
     * with its title as an ordinary line: the screen folds one level.
     */
    fun parse(cleaned: String): List<Line> {
        if (cleaned.isEmpty()) return emptyList()
        val lines = mutableListOf<Line>()
        var group: Int? = null
        var depth = 0
        for (raw in cleaned.split('\n')) {
            val start = raw.trimStart()
            when {
                start.startsWith(GROUP) -> {
                    val title = start.removePrefix(GROUP).trim().ifEmpty { "Group" }
                    if (depth == 0) {
                        group = lines.size
                        lines += Line(title, Mark.GROUP)
                    } else {
                        lines += Line(title, Mark.PLAIN, group)
                    }
                    depth += 1
                }
                start.startsWith(END_GROUP) -> {
                    // An end without a beginning closes nothing.
                    if (depth > 0) depth -= 1
                    if (depth == 0) group = null
                }
                else -> {
                    val marker = MARKERS.firstOrNull { start.startsWith(it.first) }
                    lines += when {
                        marker != null -> Line(start.removePrefix(marker.first), marker.second, group)
                        // The runner sometimes writes the marker after its own prefix. `errors` counts such a line too.
                        ERROR in raw -> Line(raw.replace(ERROR, ""), Mark.ERROR, group)
                        else -> Line(raw, Mark.PLAIN, group)
                    }
                }
            }
        }
        return lines
    }

    /** The groups that start unfolded: those the failure is in. Everything else is read on demand. */
    fun openAtStart(lines: List<Line>): Set<Int> = lines.filter { it.mark == Mark.ERROR }.mapNotNull { it.group }.toSet()

    /** The indexes of the lines on screen: every heading and loose line, and the lines of the unfolded groups. */
    fun visible(lines: List<Line>, open: Set<Int>): List<Int> = lines.indices.filter { lines[it].group.let { group -> group == null || group in open } }

    /** Where a failed job is opened: its first error. Null when the log marks none. */
    fun firstError(lines: List<Line>): Int? = lines.indexOfFirst { it.mark == Mark.ERROR }.takeIf { it >= 0 }

    /**
     * Where a line of the log stands in a list that ends with the log: `position` among the lines on screen,
     * `shown` of them, in a list of `total` items. Null while the list does not hold the log yet, as before
     * it was laid out for the first time: there is nothing to scroll to, and an index worked out then is negative.
     */
    fun listIndex(total: Int, shown: Int, position: Int): Int? =
        if (position in 0 until shown && total >= shown) total - shown + position else null

    /** The line of the log one of `errors` stands on, to go to it. Null when the log no longer holds it. */
    fun lineOf(error: String, lines: List<Line>): Int? = lines.indexOfFirst { it.mark == Mark.ERROR && it.text.trim() == error }.takeIf { it >= 0 }

    private const val GROUP = "##[group]"
    private const val END_GROUP = "##[endgroup]"
    private const val ERROR = "##[error]"
    private val MARKERS = listOf(
        ERROR to Mark.ERROR, "##[warning]" to Mark.WARNING, "##[notice]" to Mark.NOTICE, "##[command]" to Mark.COMMAND,
        "[command]" to Mark.COMMAND, "##[debug]" to Mark.DEBUG,
    )

    /** "ESC[31m" and its kind: colours and cursor moves meant for a terminal. */
    private val TERMINAL_CODE = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")

    /** "2026-12-10T11:22:33.1234567Z text" becomes "text". A line that does not start like that is left alone. */
    private fun withoutTimestamp(line: String): String {
        val stamp = line.substringBefore(' ', "")
        val looksLikeOne = stamp.length >= 20 && stamp.endsWith("Z") && stamp.getOrNull(4) == '-' && 'T' in stamp
        return if (looksLikeOne) line.substring(stamp.length + 1) else line
    }
}

data class CheckScreenState(
    /** Changes when the job is started again: the new attempt is a new job. */
    val ref: CheckRef,
    val run: Loadable<CheckRunDetail> = Loadable.Idle,
    val annotations: Loadable<List<CheckAnnotation>> = Loadable.Idle,
    val steps: Loadable<List<ActionsJob.Step>> = Loadable.Idle,
    /** Idle while the job is running: GitHub has no log to give until it finishes. */
    val log: Loadable<JobLog.Text> = Loadable.Idle,
    /** The lines the job marked as errors, taken from the log. */
    val errors: List<String> = emptyList(),
    /** True when the job was started again and its new attempt could not be found yet. */
    val restartedElsewhere: Boolean = false,
    /** The workflow run of the job, known once the steps are loaded. */
    val runId: Long? = null,
    override val isSending: Boolean = false,
    val actionError: Throwable? = null,
) : SendingState<CheckScreenState> {
    override fun sending(isSending: Boolean) = copy(isSending = isSending)
    override fun refused(error: Throwable?) = copy(actionError = error)

    val isRunning: Boolean get() = run.valueOrNull?.state == CheckState.PENDING

    /** Only a finished job can be started again. */
    val canRerun: Boolean get() = ref.isActionsJob && run.valueOrNull != null && !isRunning
    val canCancel: Boolean get() = ref.isActionsJob && isRunning && runId != null
}

/**
 * Everything the check screen shows. Each part loads and fails on its own: a job whose log
 * expired still has its steps, and a check of another app has only what it reported.
 */
class CheckStore(ref: CheckRef, private val client: GitHubClient) {
    private val current = MutableStateFlow(CheckScreenState(ref))
    val state: StateFlow<CheckScreenState> = current.asStateFlow()

    private suspend fun <Value> loadable(read: suspend () -> Value): Loadable<Value> = try {
        Loadable.Loaded(read())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Loadable.Failed(e)
    }

    suspend fun load() {
        val ref = current.value.ref
        if (current.value.run.valueOrNull == null) current.update { it.copy(run = Loadable.Loading) }
        val run = loadable { client.checkRun(ref) }
        current.update { it.copy(run = run) }
        if (run !is Loadable.Loaded) return
        coroutineScope {
            launch { loadable { client.annotations(ref) }.let { annotations -> current.update { it.copy(annotations = annotations) } } }
            launch { loadSteps() }
            launch { loadLog() }
        }
    }

    /** Called every few seconds while the screen is open. Does nothing once the job has finished. */
    suspend fun refreshIfRunning() {
        if (current.value.isRunning) load()
    }

    private suspend fun loadSteps() {
        val ref = current.value.ref
        if (!ref.isActionsJob) return
        val job = loadable { client.actionsJob(ref) }
        current.update { state ->
            when (job) {
                is Loadable.Loaded -> state.copy(steps = Loadable.Loaded(job.value.steps.orEmpty()), runId = job.value.runId)
                is Loadable.Failed -> state.copy(steps = job)
                else -> state
            }
        }
    }

    suspend fun loadLog() {
        val now = current.value
        if (!now.ref.isActionsJob || now.isRunning) return
        if (now.log.valueOrNull == null) current.update { it.copy(log = Loadable.Loading) }
        val log = loadable { JobLog.clean(client.actionsJobLog(now.ref)) }
        current.update { it.copy(log = log, errors = log.valueOrNull?.let { text -> JobLog.errors(text.text) }.orEmpty()) }
    }

    private suspend fun <Value> send(change: suspend () -> Value): Value? = current.send(change)

    fun clearActionError() = current.update { it.copy(actionError = null) }

    /** Starts the job again and moves the screen to its new attempt. */
    suspend fun rerun() {
        val now = current.value
        val name = now.run.valueOrNull?.name
        if (!now.canRerun || name == null) return
        send { client.rerunJob(now.ref) } ?: return
        val jobs = try {
            now.runId?.let { client.latestJobs(it, now.ref.repository) }.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Losing this error is right: the job was started, only finding its new attempt failed, and the screen says so.
            emptyList()
        }
        val next = jobs.firstOrNull { it.name == name && it.id != now.ref.id }
        if (next == null) {
            current.update { it.copy(restartedElsewhere = true) }
            return
        }
        current.value = CheckScreenState(now.ref.copy(id = next.id))
        load()
    }

    /** Stops the whole workflow run this job belongs to. */
    suspend fun cancel() {
        val now = current.value
        val runId = now.runId
        if (!now.canCancel || runId == null) return
        if (send { client.cancelRun(runId, now.ref.repository) } != null) load()
    }
}
