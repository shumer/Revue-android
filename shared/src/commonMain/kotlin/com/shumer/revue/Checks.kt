package com.shumer.revue

import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** How one check of a commit ended, or that it has not ended yet. */
enum class CheckState {
    SUCCESS, FAILURE, PENDING, CANCELLED, SKIPPED, NEUTRAL;

    companion object {
        /** How GitHub reports a check run: a status, and a conclusion once it is completed. */
        fun of(status: String, conclusion: String?): CheckState {
            // Queued, in progress, waiting: anything that is not finished has no conclusion yet.
            if (status != "completed") return PENDING
            return when (conclusion) {
                "success" -> SUCCESS
                "failure", "timed_out", "action_required", "startup_failure" -> FAILURE
                "cancelled" -> CANCELLED
                "skipped" -> SKIPPED
                else -> NEUTRAL
            }
        }
    }
}

/**
 * One check of a commit: a GitHub Actions job, a check of another app, or a commit status
 * reported the older way. The screen does not care which.
 */
data class Check(
    val id: String,
    val name: String,
    val state: CheckState,
    /** The app that ran it, or what a commit status says about itself. */
    val detail: String? = null,
    /** The page with the log or the report. */
    val url: String? = null,
    /** When it ran. A commit status and a check that has not started carry neither. */
    val startedAt: Instant? = null,
    val completedAt: Instant? = null,
    /** The check run behind this row, which opens inside the app. Null for a commit status, which is only a link. */
    val run: Run? = null,
) {
    data class Run(val id: Long, val isActionsJob: Boolean)

    companion object {
        /**
         * Leaves out the runs that were run again. A commit keeps every run it ever had, so a job that failed
         * and then passed after "Re-run" would count as failed for ever. A run is superseded when a run of
         * the same name by the same app started after it had finished; two jobs that merely share a name in
         * different workflows run side by side and both stay.
         */
        fun current(checks: List<Check>): List<Check> = checks.filter { check ->
            val finished = check.completedAt ?: return@filter true
            checks.none { other ->
                val started = other.startedAt
                other.id != check.id && other.name == check.name && other.detail == check.detail && started != null && started >= finished
            }
        }
    }
}

@Serializable
private class CheckRunList(@SerialName("check_runs") val checkRuns: List<Run>) {
    @Serializable
    class App(val name: String, val slug: String? = null)

    @Serializable
    class Run(
        val id: Long,
        val name: String,
        val status: String,
        val conclusion: String? = null,
        @SerialName("html_url") val htmlUrl: String? = null,
        val app: App? = null,
        @SerialName("started_at") @Serializable(InstantSerializer::class) val startedAt: Instant? = null,
        @SerialName("completed_at") @Serializable(InstantSerializer::class) val completedAt: Instant? = null,
    ) {
        val check
            get() = Check(
                "run-$id", name, CheckState.of(status, conclusion), app?.name, htmlUrl, startedAt, completedAt,
                Check.Run(id, isActionsJob = app?.slug == CheckRunDetail.ACTIONS_SLUG),
            )
    }
}

@Serializable
private class CombinedStatus(val statuses: List<Status>) {
    @Serializable
    class Status(
        val id: Long,
        val context: String,
        val state: String,
        val description: String? = null,
        @SerialName("target_url") val targetUrl: String? = null,
    ) {
        val check
            get() = Check(
                "status-$id", context,
                when (state) {
                    "success" -> CheckState.SUCCESS
                    "failure", "error" -> CheckState.FAILURE
                    else -> CheckState.PENDING
                },
                description, targetUrl,
            )
    }
}

/** Every check of a commit: check runs first, then commit statuses. The first 100 of each. */
suspend fun GitHubClient.checks(repository: String, sha: String): List<Check> = coroutineScope {
    val size = listOf("per_page" to "100")
    val runs = async { get("repos/$repository/commits/$sha/check-runs", size, CheckRunList.serializer()).value }
    val statuses = async { get("repos/$repository/commits/$sha/status", size, CombinedStatus.serializer()).value }
    Check.current(runs.await().checkRuns.map { it.check }) + statuses.await().statuses.map { it.check }
}

/** The checks of the head commit in one line. */
data class CheckSummary(
    val state: CheckState,
    val text: String,
    /** The verdict in a few words, for the head of the block: "Some checks failed". */
    val title: String,
    /** How many ended how, the kinds that have none left out: "1 failed, 2 running, 5 passed". */
    val counts: String,
) {
    companion object {
        /** Null when the commit has no checks. A failure outweighs a running check, which outweighs success. */
        fun of(checks: List<Check>): CheckSummary? {
            if (checks.isEmpty()) return null
            fun count(vararg states: CheckState) = checks.count { it.state in states }
            val failed = count(CheckState.FAILURE)
            val running = count(CheckState.PENDING)
            val cancelled = count(CheckState.CANCELLED)
            val counts = listOf(
                failed to "failed", running to "running", cancelled to "cancelled",
                count(CheckState.SUCCESS) to "passed", count(CheckState.SKIPPED, CheckState.NEUTRAL) to "skipped",
            ).filter { it.first > 0 }.joinToString(", ") { "${it.first} ${it.second}" }
            return when {
                failed > 0 -> CheckSummary(
                    CheckState.FAILURE, "$failed of ${checks.size} checks failed",
                    if (failed == checks.size) "All checks failed" else "Some checks failed", counts,
                )
                running > 0 -> CheckSummary(CheckState.PENDING, "$running of ${checks.size} checks still running", "Checks are still running", counts)
                cancelled > 0 -> CheckSummary(CheckState.CANCELLED, "$cancelled of ${checks.size} checks cancelled", "Some checks were cancelled", counts)
                else -> CheckSummary(
                    CheckState.SUCCESS, if (checks.size == 1) "The check passed" else "All ${checks.size} checks passed", "All checks passed", counts,
                )
            }
        }
    }
}
