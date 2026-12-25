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
