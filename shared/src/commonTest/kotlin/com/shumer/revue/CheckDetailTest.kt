package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class CheckDetailTest {
    private val ref = CheckRef("octo/revue", 7, isActionsJob = true)
    private fun client(transport: StubTransport) = GitHubClient(token = "t", transport = transport)

    private fun run(status: String, conclusion: String?, id: Int = 7, slug: String = "github-actions") =
        Reply(body = """{"id": $id, "name": "build", "status": "$status", "conclusion": ${conclusion?.let { "\"$it\"" }},
            "output": {"title": "Build", "summary": "Two **errors**", "text": null}, "app": {"name": "GitHub Actions", "slug": "$slug"}}""")

    private fun job(id: Int = 7, steps: String = """[{"number": 1, "name": "Set up", "status": "completed", "conclusion": "success"},
        {"number": 2, "name": "Test", "status": "completed", "conclusion": "failure"}]""") =
        Reply(body = """{"id": $id, "name": "build", "run_id": 90, "workflow_name": "CI", "steps": $steps}""")

    private val annotations = Reply(body = """[{"path": "src/App.kt", "start_line": 12, "annotation_level": "failure", "title": "Unresolved", "message": "No such name"}]""")
    private val log = Reply(body = "\uFEFF2026-12-10T11:22:33.1234567Z Run tests\r\n2026-12-10T11:22:34.0000000Z ##[error]Process failed\n")

    @Test
    fun theLogLosesItsTimestampsAndKeepsEverythingElse() {
        val raw = "\uFEFF2026-12-10T11:22:33.1234567Z first line\r\n2026-12-10T11:22:34.0000000Z   indented\nno stamp here\n\n2026 is a year\n"
        assertEquals(JobLog.Text("first line\n  indented\nno stamp here\n\n2026 is a year", false), JobLog.clean(raw))
        assertEquals(JobLog.Text("", false), JobLog.clean(""))
    }

    @Test
    fun aLongLogKeepsItsEndFromAWholeLine() {
        val cleaned = JobLog.clean("first line\nsecond line\nthird line\n", limit = 15)
        assertEquals(JobLog.Text("third line", true), cleaned)
        // Exactly at the limit nothing is cut.
        assertEquals(JobLog.Text("abc\ndef", false), JobLog.clean("abc\ndef", limit = 7))
    }

    private fun line(text: String, mark: JobLog.Mark = JobLog.Mark.PLAIN, group: Int? = null) = JobLog.Line(text, mark, group)

    @Test
    fun groupsFoldAndMarkersBecomeMarks() {
        val lines = JobLog.parse(
            """
            Current runner version: '2.321.0'
            ##[group]Operating System
            Ubuntu
            24.04
            ##[endgroup]
            ##[command]/usr/bin/git fetch
            [command]/usr/bin/git log
            ##[warning]Node 20 is deprecated
            ##[notice]Cache restored
            ##[debug]Evaluating
            ##[group]Run ./gradlew test
              ##[error]Process completed with exit code 1.
            ##[endgroup]
            Cleaning up
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                line("Current runner version: '2.321.0'"),
                line("Operating System", JobLog.Mark.GROUP),
                line("Ubuntu", group = 1),
                line("24.04", group = 1),
                line("/usr/bin/git fetch", JobLog.Mark.COMMAND),
                line("/usr/bin/git log", JobLog.Mark.COMMAND),
                line("Node 20 is deprecated", JobLog.Mark.WARNING),
                line("Cache restored", JobLog.Mark.NOTICE),
                line("Evaluating", JobLog.Mark.DEBUG),
                line("Run ./gradlew test", JobLog.Mark.GROUP),
                line("Process completed with exit code 1.", JobLog.Mark.ERROR, group = 9),
                line("Cleaning up"),
            ),
            lines,
        )
        // Every error of the list on top is found in the log by its text; one the log does not hold is not.
        assertEquals(listOf("Process completed with exit code 1."), JobLog.errors("##[group]Run\n  ##[error]Process completed with exit code 1.\n##[endgroup]"))
        assertEquals(10, JobLog.lineOf("Process completed with exit code 1.", lines))
        assertNull(JobLog.lineOf("Another failure", lines))
        assertNull(JobLog.lineOf("Node 20 is deprecated", lines))
        // Only the group with the failure starts unfolded, and a failed job opens on its first error.
        assertEquals(setOf(9), JobLog.openAtStart(lines))
        assertEquals(10, JobLog.firstError(lines))
        assertEquals(listOf(0, 1, 4, 5, 6, 7, 8, 9, 10, 11), JobLog.visible(lines, JobLog.openAtStart(lines)))
        assertEquals(listOf(0, 1, 4, 5, 6, 7, 8, 9, 11), JobLog.visible(lines, emptySet()))
        assertEquals(lines.indices.toList(), JobLog.visible(lines, setOf(1, 9)))
    }

    @Test
    fun aLineIsFoundInTheListOnlyOnceTheListHoldsTheLog() {
        // Six items before the log, ten lines of it on screen: the fourth line is the tenth item.
        assertEquals(9, JobLog.listIndex(total = 16, shown = 10, position = 3))
        assertEquals(6, JobLog.listIndex(total = 16, shown = 10, position = 0))
        assertEquals(15, JobLog.listIndex(total = 16, shown = 10, position = 9))
        // A list that was not laid out yet says it holds nothing. That gave the index -7 and a crash.
        assertNull(JobLog.listIndex(total = 0, shown = 10, position = 3))
        assertNull(JobLog.listIndex(total = 9, shown = 10, position = 3))
        // The log alone, and a line that is not on screen.
        assertEquals(3, JobLog.listIndex(total = 10, shown = 10, position = 3))
        assertNull(JobLog.listIndex(total = 16, shown = 10, position = -1))
        assertNull(JobLog.listIndex(total = 16, shown = 10, position = 10))
        assertNull(JobLog.listIndex(total = 0, shown = 0, position = 0))
    }

    @Test
    fun aGroupInsideAGroupStaysInTheOuterOneAndAnUnclosedGroupRunsToTheEnd() {
        val nested = JobLog.parse("##[group]Outer\na\n##[group]Inner\nb\n##[endgroup]\nc\n##[endgroup]\nd")
        assertEquals(
            listOf(line("Outer", JobLog.Mark.GROUP), line("a", group = 0), line("Inner", group = 0), line("b", group = 0), line("c", group = 0), line("d")),
            nested,
        )
        val unclosed = JobLog.parse("before\n##[group]\nx\ny")
        assertEquals(listOf(line("before"), line("Group", JobLog.Mark.GROUP), line("x", group = 1), line("y", group = 1)), unclosed)
        // An end without a beginning closes nothing and is not shown.
        assertEquals(listOf(line("a"), line("b")), JobLog.parse("a\n##[endgroup]\nb"))
    }

    @Test
    fun anEmptyLogALongLineAndALogWithoutMarksParse() {
        assertEquals(emptyList(), JobLog.parse(""))
        assertNull(JobLog.firstError(JobLog.parse("all good")))
        assertEquals(emptySet(), JobLog.openAtStart(JobLog.parse("all good")))
        val long = "x".repeat(50_000)
        assertEquals(listOf(line(long), line("", group = null)), JobLog.parse("$long\n"))
        // A marker after the runner's own prefix still makes the line an error, as it does for the list of errors.
        assertEquals(listOf(line("npm ERR! boom", JobLog.Mark.ERROR)), JobLog.parse("npm ERR! ##[error]boom"))
    }

    @Test
    fun terminalColoursAreRemovedAndTheLogIsSetSmallerThanCode() {
        assertEquals("FAILED tests/test_api.py", JobLog.clean("2026-12-10T11:22:33.1234567Z \u001B[31mFAILED\u001B[0m tests/test_api.py\u001B[K").text)
        assertEquals(10, AppSettings.defaultLogFontSize(12))
        assertEquals(9, AppSettings.defaultLogFontSize(9))
        assertEquals(19, AppSettings.defaultLogFontSize(24))
        // Until the log has a size of its own it follows the size of code; once chosen it stays.
        assertEquals(10, AppSettings().effectiveLogFontSize)
        assertEquals(16, AppSettings(codeFontSize = 20).effectiveLogFontSize)
        assertEquals(7, AppSettings(codeFontSize = 20, logFontSize = 7).effectiveLogFontSize)
        assertEquals(7, AppSettings(logFontSize = 2).normalized().logFontSize)
        assertEquals(24, AppSettings(logFontSize = 90).normalized().logFontSize)
        assertNull(AppSettings().normalized().logFontSize)
    }

    @Test
    fun errorsAreTheLinesTheJobMarkedWithoutRepeats() {
        val text = "ok\n##[error]First\nnoise ##[error] Second \n##[error]First\n##[error]\n"
        assertEquals(listOf("First", "Second"), JobLog.errors(text))
        assertEquals(emptyList(), JobLog.errors("nothing wrong"))
    }

    @Test
    fun anActionsJobLoadsItsStepsLogAndErrors() = runTest {
        val transport = StubTransport.replies(
            "/repos/octo/revue/check-runs/7" to run("completed", "failure"),
            "/repos/octo/revue/check-runs/7/annotations" to annotations,
            "/repos/octo/revue/actions/jobs/7" to job(),
            "/repos/octo/revue/actions/jobs/7/logs" to log,
        )
        val store = CheckStore(ref, client(transport))
        store.load()

        val state = store.state.value
        assertEquals(CheckState.FAILURE, state.run.valueOrNull?.state)
        assertEquals("Two **errors**", state.run.valueOrNull?.output?.summary)
        assertEquals(listOf("No such name"), state.annotations.valueOrNull?.map { it.message })
        assertEquals(listOf(CheckState.SUCCESS, CheckState.FAILURE), state.steps.valueOrNull?.map { it.state })
        assertEquals("Run tests\n##[error]Process failed", state.log.valueOrNull?.text)
        assertEquals(listOf("Process failed"), state.errors)
        assertTrue(state.canRerun)
        assertFalse(state.canCancel)
    }

    @Test
    fun anExpiredLogLeavesTheStepsAndAnotherAppAsksForNoJob() = runTest {
        val transport = StubTransport.replies(
            "/repos/octo/revue/check-runs/7" to run("completed", "success"),
            "/repos/octo/revue/check-runs/7/annotations" to Reply(body = "[]"),
            "/repos/octo/revue/actions/jobs/7" to job(steps = "null"),
            "/repos/octo/revue/actions/jobs/7/logs" to Reply(status = 410, body = """{"message": "Gone"}"""),
        )
        val store = CheckStore(ref, client(transport))
        store.load()
        assertEquals(emptyList(), store.state.value.steps.valueOrNull)
        assertIs<Loadable.Failed>(store.state.value.log)
        assertEquals(emptyList(), store.state.value.errors)

        val other = StubTransport.replies(
            "/repos/octo/revue/check-runs/7" to run("completed", "success", slug = "codecov"),
            "/repos/octo/revue/check-runs/7/annotations" to Reply(status = 500, body = "{}"),
        )
        val foreign = CheckStore(ref.copy(isActionsJob = false), client(other))
        foreign.load()
        assertEquals(2, other.requests.size)
        assertIs<Loadable.Failed>(foreign.state.value.annotations)
        assertEquals(Loadable.Idle, foreign.state.value.steps)
        assertFalse(foreign.state.value.canRerun)
    }

    @Test
    fun aCheckThatCannotBeReadAsksForNothingElse() = runTest {
        val transport = StubTransport.replies("/repos/octo/revue/check-runs/7" to Reply(body = """{"id": "seven"}"""))
        val store = CheckStore(ref, client(transport))
        store.load()
        assertIs<Loadable.Failed>(store.state.value.run)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun aRunningJobHasNoLogYetAndIsLookedAtAgainUntilItFinishes() = runTest {
        val transport = StubTransport.sequences(
            "/repos/octo/revue/check-runs/7" to listOf(run("in_progress", null), run("completed", "success")),
            "/repos/octo/revue/check-runs/7/annotations" to listOf(Reply(body = "[]")),
            "/repos/octo/revue/actions/jobs/7" to listOf(job()),
            "/repos/octo/revue/actions/jobs/7/logs" to listOf(log),
        )
        val store = CheckStore(ref, client(transport))
        store.load()
        assertTrue(store.state.value.isRunning)
        assertTrue(store.state.value.canCancel)
        assertEquals(Loadable.Idle, store.state.value.log)
        assertTrue(transport.requests.none { it.path.endsWith("/logs") })

        store.refreshIfRunning()
        assertFalse(store.state.value.isRunning)
        assertEquals(1, transport.requests.count { it.path.endsWith("/logs") })

        val before = transport.requests.size
        store.refreshIfRunning()
        assertEquals(before, transport.requests.size)
    }

    @Test
    fun aJobStartedAgainMovesTheScreenToItsNewAttempt() = runTest {
        val transport = StubTransport.replies(
            "/repos/octo/revue/check-runs/7" to run("completed", "failure"),
            "/repos/octo/revue/check-runs/7/annotations" to Reply(body = "[]"),
            "/repos/octo/revue/actions/jobs/7" to job(),
            "/repos/octo/revue/actions/jobs/7/logs" to log,
            "/repos/octo/revue/actions/jobs/7/rerun" to Reply(status = 201),
            "/repos/octo/revue/actions/runs/90/jobs" to Reply(body = """{"jobs": [{"id": 8, "name": "lint"}, {"id": 9, "name": "build"}]}"""),
            "/repos/octo/revue/check-runs/9" to run("queued", null, id = 9),
            "/repos/octo/revue/check-runs/9/annotations" to Reply(body = "[]"),
            "/repos/octo/revue/actions/jobs/9" to job(id = 9, steps = "[]"),
        )
        val store = CheckStore(ref, client(transport))
        store.load()
        store.rerun()

        assertEquals("POST", transport.requests.first { it.path.endsWith("/rerun") }.method)
        assertEquals("latest", transport.requests.first { it.path.endsWith("/runs/90/jobs") }.queryValue("filter"))
        assertEquals(9, store.state.value.ref.id)
        assertTrue(store.state.value.isRunning)
        assertEquals(emptyList(), store.state.value.errors)
        assertFalse(store.state.value.restartedElsewhere)
    }

    @Test
    fun aNewAttemptThatIsNotListedYetAndARefusalAreBothSaid() = runTest {
        fun transport(rerun: Reply) = StubTransport.replies(
            "/repos/octo/revue/check-runs/7" to run("completed", "failure"),
            "/repos/octo/revue/check-runs/7/annotations" to Reply(body = "[]"),
            "/repos/octo/revue/actions/jobs/7" to job(),
            "/repos/octo/revue/actions/jobs/7/logs" to log,
            "/repos/octo/revue/actions/jobs/7/rerun" to rerun,
            "/repos/octo/revue/actions/runs/90/jobs" to Reply(body = """{"jobs": [{"id": 7, "name": "build"}]}"""),
        )
        val unlisted = CheckStore(ref, client(transport(Reply(status = 201))))
        unlisted.load()
        unlisted.rerun()
        assertTrue(unlisted.state.value.restartedElsewhere)
        assertEquals(7, unlisted.state.value.ref.id)
        assertNull(unlisted.state.value.actionError)

        val refusing = transport(Reply(status = 403, body = """{"message": "Resource not accessible by personal access token"}"""))
        val refused = CheckStore(ref, client(refusing))
        refused.load()
        refused.rerun()
        assertIs<GitHubError>(refused.state.value.actionError)
        assertFalse(refused.state.value.restartedElsewhere)
        assertFalse(refused.state.value.isSending)
        assertTrue(refusing.requests.none { it.path.endsWith("/runs/90/jobs") })
        refused.clearActionError()
        assertNull(refused.state.value.actionError)
    }

    @Test
    fun cancellingStopsTheWholeRunAndLoadsTheJobAgain() = runTest {
        val transport = StubTransport.sequences(
            "/repos/octo/revue/check-runs/7" to listOf(run("in_progress", null), run("completed", "cancelled")),
            "/repos/octo/revue/check-runs/7/annotations" to listOf(Reply(body = "[]")),
            "/repos/octo/revue/actions/jobs/7" to listOf(job()),
            "/repos/octo/revue/actions/jobs/7/logs" to listOf(log),
            "/repos/octo/revue/actions/runs/90/cancel" to listOf(Reply(status = 202)),
        )
        val store = CheckStore(ref, client(transport))
        store.rerun()
        store.cancel()
        assertTrue(transport.requests.isEmpty())

        store.load()
        store.cancel()
        assertEquals("POST", transport.requests.first { it.path.endsWith("/cancel") }.method)
        assertEquals(CheckState.CANCELLED, store.state.value.run.valueOrNull?.state)
        // A finished job cannot be cancelled again.
        val before = transport.requests.size
        store.cancel()
        assertEquals(before, transport.requests.size)
    }

    @Test
    fun aReleaseShowsTheJobsOfTheWorkflowsItStarted() = runTest {
        val transport = StubTransport.replies(
            "/repos/octo/revue/actions/runs" to Reply(body = """{"workflow_runs": [
                {"id": 90, "name": "Release", "head_branch": "v1.2.0", "status": "completed", "conclusion": "success"},
                {"id": 91, "name": "Notify", "head_branch": "v1.2.0", "status": "queued", "conclusion": null, "html_url": "https://github.com/r/91"}]}"""),
            "/repos/octo/revue/actions/runs/90/jobs" to Reply(body = """{"jobs": [{"id": 5, "name": "build", "workflow_name": "Release", "status": "completed", "conclusion": "success"}]}"""),
            "/repos/octo/revue/actions/runs/91/jobs" to Reply(body = """{"jobs": []}"""),
        )
        val checks = client(transport).releaseChecks("octo/revue", "v1.2.0")

        assertEquals(listOf("run-5", "workflow-91"), checks.map { it.id })
        assertEquals(Check.Run(5, isActionsJob = true), checks[0].run)
        assertNull(checks[1].run)
        assertEquals(CheckState.PENDING, checks[1].state)
        val asked = transport.requests.first()
        assertEquals(listOf("release", "v1.2.0"), listOf(asked.queryValue("event"), asked.queryValue("branch")))
    }

    @Test
    fun releaseRunsAreGroupedByTagAndNoRunsAreNothing() = runTest {
        val transport = StubTransport.sequences(
            "/repos/octo/revue/actions/runs" to listOf(
                Reply(body = """{"workflow_runs": [
                    {"id": 1, "head_branch": "v2", "status": "completed", "conclusion": "failure"},
                    {"id": 2, "head_branch": "v2", "status": "completed", "conclusion": "success"},
                    {"id": 3, "head_branch": "v1", "status": "completed", "conclusion": "success"}]}"""),
                Reply(body = """{"workflow_runs": []}"""),
            ),
        )
        val byTag = client(transport).releaseRunsByTag("octo/revue")
        assertEquals(setOf("v2", "v1"), byTag.keys)
        assertEquals(listOf(CheckState.FAILURE, CheckState.SUCCESS), byTag["v2"]?.map { it.state })
        assertNull(transport.requests.first().queryValue("branch"))
        assertEquals(emptyMap(), client(transport).releaseRunsByTag("octo/revue"))
    }
}
