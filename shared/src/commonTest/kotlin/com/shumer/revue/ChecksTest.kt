package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

class ChecksTest {
    private fun run(id: Int, status: String, conclusion: String?): String {
        val value = conclusion?.let { "\"$it\"" } ?: "null"
        val ended = if (conclusion == null) "null" else "\"2026-12-10T10:01:12Z\""
        return """{"id": $id, "name": "job $id", "status": "$status", "conclusion": $value, "html_url": "https://github.com/octo/revue/runs/$id",
            "app": {"name": "GitHub Actions", "slug": "github-actions"}, "started_at": "2026-12-10T10:00:00Z", "completed_at": $ended}"""
    }

    @Test
    fun checkRunsAndStatusesBecomeOneList() = runTest {
        val runs = listOf(
            run(1, "completed", "success"), run(2, "completed", "failure"), run(3, "completed", "timed_out"), run(4, "queued", null),
            run(5, "completed", "cancelled"), run(6, "completed", "skipped"), run(7, "completed", "neutral"), run(8, "completed", "something_new"),
        )
        val statuses = """
            {"state": "pending", "statuses": [
              {"id": 20, "context": "ci/old", "state": "success", "description": null, "target_url": null},
              {"id": 21, "context": "ci/slow", "state": "pending", "description": "Waiting", "target_url": "https://ci.example.com/21"}]}
        """
        val transport = StubTransport.replies(
            "/repos/octo/revue/commits/abc/check-runs" to Reply(body = """{"total_count": 8, "check_runs": [${runs.joinToString(",")}]}"""),
            "/repos/octo/revue/commits/abc/status" to Reply(body = statuses),
        )
        val checks = GitHubClient(token = "t", transport = transport).checks("octo/revue", "abc")

        assertEquals(
            listOf(
                CheckState.SUCCESS, CheckState.FAILURE, CheckState.FAILURE, CheckState.PENDING, CheckState.CANCELLED, CheckState.SKIPPED,
                CheckState.NEUTRAL, CheckState.NEUTRAL, CheckState.SUCCESS, CheckState.PENDING,
            ),
            checks.map { it.state },
        )
        assertEquals(
            Check(
                "run-1", "job 1", CheckState.SUCCESS, "GitHub Actions", "https://github.com/octo/revue/runs/1",
                Instant.fromEpochSeconds(1_796_896_800), Instant.fromEpochSeconds(1_796_896_872), Check.Run(1, isActionsJob = true),
            ),
            checks.first(),
        )
        // A check that is still queued has no end, and a commit status has no times.
        assertTrue(checks[3].startedAt != null && checks[3].completedAt == null)
        assertEquals(Check("status-21", "ci/slow", CheckState.PENDING, "Waiting", "https://ci.example.com/21"), checks.last())
        assertEquals(checks.size, checks.map { it.id }.toSet().size)
        assertTrue(transport.requests.all { it.queryValue("per_page") == "100" })
    }

    @Test
    fun aRunThatWasRunAgainIsLeftOutAndParallelNamesakesStay() {
        fun check(id: Int, name: String, state: CheckState, from: Long?, to: Long?, app: String = "GitHub Actions") =
            Check("run-$id", name, state, app, startedAt = from?.let(Instant::fromEpochSeconds), completedAt = to?.let(Instant::fromEpochSeconds))
        val checks = listOf(
            check(1, "build", CheckState.SUCCESS, 500, 600), check(2, "git-config", CheckState.SUCCESS, 500, 504),
            // The first attempt, a day earlier.
            check(3, "build", CheckState.FAILURE, 100, 105), check(4, "git-config", CheckState.SUCCESS, 100, 103),
            // Same name in another workflow, running at the same time: both count.
            check(5, "lint", CheckState.FAILURE, 500, 520), check(6, "lint", CheckState.SUCCESS, 505, 530),
            // Same name from another app, and a run still going with an older one behind it.
            check(7, "build", CheckState.FAILURE, 100, 105, app = "Other CI"),
            check(8, "deploy", CheckState.SUCCESS, 100, 110), check(9, "deploy", CheckState.PENDING, 700, null),
            check(10, "queued", CheckState.PENDING, null, null),
        )
        assertEquals(listOf("run-1", "run-2", "run-5", "run-6", "run-7", "run-9", "run-10"), Check.current(checks).map { it.id })
        assertTrue(Check.current(emptyList()).isEmpty())
    }

    @Test
    fun checksAreSummedUpInOneLine() {
        var next = 0
        fun summary(vararg states: CheckState) = CheckSummary.of(states.map { Check("c${next++}", "c", it) })
        assertNull(summary())
        assertEquals("The check passed", summary(CheckState.SUCCESS)?.text)
        assertEquals(CheckState.SUCCESS, summary(CheckState.SUCCESS, CheckState.SKIPPED, CheckState.NEUTRAL)?.state)
        assertEquals("1 of 3 checks failed", summary(CheckState.SUCCESS, CheckState.PENDING, CheckState.FAILURE)?.text)
        assertEquals("1 of 3 checks still running", summary(CheckState.SUCCESS, CheckState.PENDING, CheckState.CANCELLED)?.text)
        assertEquals(CheckState.CANCELLED, summary(CheckState.SUCCESS, CheckState.CANCELLED)?.state)
        // The head of the block: a verdict, and how many ended how, without the kinds that have none.
        val mixed = summary(
            CheckState.FAILURE, CheckState.PENDING, CheckState.PENDING, CheckState.CANCELLED, CheckState.SUCCESS, CheckState.SKIPPED, CheckState.NEUTRAL,
        )
        assertEquals("Some checks failed", mixed?.title)
        assertEquals("1 failed, 2 running, 1 cancelled, 1 passed, 2 skipped", mixed?.counts)
        assertEquals("All checks failed", summary(CheckState.FAILURE)?.title)
        assertEquals("1 failed", summary(CheckState.FAILURE)?.counts)
        assertEquals("Checks are still running", summary(CheckState.SUCCESS, CheckState.PENDING)?.title)
        assertEquals("Some checks were cancelled", summary(CheckState.SUCCESS, CheckState.CANCELLED)?.title)
        assertEquals("All checks passed", summary(CheckState.SUCCESS, CheckState.SKIPPED)?.title)
        assertEquals("1 skipped", summary(CheckState.SKIPPED)?.counts)
    }
}
