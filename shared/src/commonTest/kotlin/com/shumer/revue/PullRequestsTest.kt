package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException

class PullRequestsTest {
    private val ref = PullRequestRef("octo/revue", 7)

    private fun client(transport: StubTransport) = GitHubClient(token = "t", transport = transport)

    private fun pullJson(state: String = "open", draft: Boolean = false, mergedAt: String = "null", extra: String = "") = """
        {"number": 7, "title": "Add pager", "state": "$state", "draft": $draft, "user": {"login": "octo"}, "body": null,
         "created_at": "2026-12-01T10:00:00Z", "updated_at": "2026-12-02T10:00:00Z", "merged_at": $mergedAt,
         "html_url": "https://github.com/octo/revue/pull/7", "labels": [{"name": "bug", "color": "d73a4a"}],
         "head": {"ref": "pager", "sha": "abc", "label": "octo:pager"}, "base": {"ref": "main", "sha": "def", "label": "octo:main"}$extra}
    """

    private fun searchItem(number: Int, nodeId: String? = null) = """
        {"number": $number, "node_id": ${nodeId?.let { "\"$it\"" }}, "title": "Fix", "state": "open", "draft": false, "user": {"login": "a"},
         "labels": [], "updated_at": "2026-12-02T10:00:00Z", "repository_url": "https://api.github.com/repos/acme/site", "pull_request": {}}
    """

    @Test
    fun searchAddsQualifierAndReadsRepositoryFromUrl() = runTest {
        val body = """
            {"total_count": 61, "items": [{"number": 12, "title": "Fix", "state": "closed", "user": null, "labels": [],
              "updated_at": "2026-12-02T10:00:00Z", "repository_url": "https://api.github.com/repos/acme/site",
              "pull_request": {"merged_at": "2026-12-02T09:00:00Z"}}]}
        """
        val transport = StubTransport.replies("/search/issues" to Reply(body = body))
        val page = client(transport).searchPullRequests("is:open author:@me", page = 2)

        val item = page.items.single()
        assertEquals(PullRequestRef("acme/site", 12), item.ref)
        assertEquals(PullRequestStatus.MERGED, item.status)
        assertNull(item.author)
        assertEquals(3, page.pageCount)
        val request = transport.requests.single()
        assertEquals("is:pr is:open author:@me", request.queryValue("q"))
        assertEquals("updated", request.queryValue("sort"))
        assertEquals("2", request.queryValue("page"))
    }

    @Test
    fun statusComesFromStateDraftAndMerge() {
        assertEquals(PullRequestStatus.OPEN, PullRequestStatus.of("open", draft = null, isMerged = false))
        assertEquals(PullRequestStatus.DRAFT, PullRequestStatus.of("open", draft = true, isMerged = false))
        assertEquals(PullRequestStatus.CLOSED, PullRequestStatus.of("closed", draft = true, isMerged = false))
        assertEquals(PullRequestStatus.MERGED, PullRequestStatus.of("closed", draft = false, isMerged = true))
    }

    @Test
    fun anUndecodableSearchIsAnErrorNotAnEmptyList() = runTest {
        val transport = StubTransport.replies("/search/issues" to Reply(body = """{"total_count": 1, "items": [{"number": "seven"}]}"""))
        assertFailsWith<SerializationException> { client(transport).searchPullRequests("is:open", page = 1) }
        val badTime = searchItem(1).replace("2026-12-02T10:00:00Z", "yesterday")
        val second = StubTransport.replies("/search/issues" to Reply(body = """{"total_count": 1, "items": [$badTime]}"""))
        assertFailsWith<SerializationException> { client(second).searchPullRequests("is:open", page = 1) }
    }

    private fun signalNode(id: String, decision: String, rollup: String, verdicts: List<String> = emptyList(), talk: String = ""): String {
        val reviews = verdicts.joinToString(", ") { """{"state": "$it"}""" }
        return """
            {"id": "$id", "reviewDecision": $decision, "commits": {"nodes": [{"commit": {"statusCheckRollup": $rollup}}]},
             "latestOpinionatedReviews": {"nodes": [$reviews]}$talk}
        """
    }

    @Test
    fun readsChecksAndReviewOfManyPullRequestsAtOnce() = runTest {
        val nodes = listOf(
            signalNode(
                "A", "\"APPROVED\"", """{"state": "SUCCESS"}""",
                talk = """, "totalCommentsCount": 7, "reviewThreads": {"nodes": [{"isResolved": true}, {"isResolved": false}, {"isResolved": false}]}""",
            ),
            signalNode("B", "\"REVIEW_REQUIRED\"", """{"state": "ERROR"}""", listOf("CHANGES_REQUESTED", "APPROVED")),
            signalNode("C", "null", """{"state": "EXPECTED"}""", listOf("APPROVED")),
            signalNode("D", "\"REVIEW_REQUIRED\"", "null"),
            signalNode("E", "null", "null"),
            // A node the token cannot see, and one that is not a pull request.
            "null", "{}",
        ).joinToString(", ")
        val transport = StubTransport.replies("/graphql" to Reply(body = """{"data": {"nodes": [$nodes]}}"""))
        val signals = client(transport).signals(listOf("A", "B", "C", "D", "E", "F", "G"))

        assertEquals(PullRequestSignals(CheckState.SUCCESS, ReviewStanding.APPROVED, comments = 7, openThreads = 2), signals["A"])
        // Counts GitHub leaves out are zero, not an error.
        assertEquals(PullRequestSignals(CheckState.FAILURE, ReviewStanding.CHANGES_REQUESTED), signals["B"])
        assertEquals(PullRequestSignals(CheckState.PENDING, ReviewStanding.APPROVED), signals["C"])
        assertEquals(PullRequestSignals(null, ReviewStanding.REVIEW_REQUIRED), signals["D"])
        assertEquals(PullRequestSignals(null, null), signals["E"])
        assertEquals(5, signals.size)
        val sent = transport.requests.single().body!!
        assertTrue(sent.contains("totalCommentsCount") && sent.contains("reviewThreads(first: 100)"))
        assertTrue(sent.contains(""""ids":["A","B","C","D","E","F","G"]"""))
    }

    @Test
    fun signalsOfNothingAskNothingAndAFailureIsAnError() = runTest {
        val transport = StubTransport.replies("/graphql" to Reply(body = """{"errors": [{"message": "Forbidden"}]}"""))
        val client = client(transport)

        assertTrue(client.signals(emptyList()).isEmpty())
        assertTrue(transport.requests.isEmpty())
        assertEquals(GitHubError.GraphQL("Forbidden"), assertFailsWith<GitHubError> { client.signals(listOf("A")) })
    }

    @Test
    fun aQueuePageCarriesTheSignalsOfItsRows() = runTest {
        val transport = StubTransport.replies(
            "/search/issues" to Reply(body = """{"total_count": 2, "items": [${searchItem(1, "A")}, ${searchItem(2)}]}"""),
            "/graphql" to Reply(body = """{"data": {"nodes": [${signalNode("A", "null", """{"state": "FAILURE"}""")}]}}"""),
        )
        val page = client(transport).page(PullRequestQueue.REVIEW_REQUESTED, page = 1)

        assertEquals(PullRequestSignals(CheckState.FAILURE, null), page.items[0].signals)
        // A row GitHub gave no node id for is shown without marks.
        assertNull(page.items[1].signals)
        assertEquals("is:pr is:open review-requested:@me archived:false", transport.requests.first().queryValue("q"))
    }

    @Test
    fun aQueueIsShownWithoutMarksWhenTheSignalsFailAndFailsWhenTheSearchDoes() = runTest {
        val transport = StubTransport.replies(
            "/search/issues" to Reply(body = """{"total_count": 1, "items": [${searchItem(1, "A")}]}"""),
            "/graphql" to Reply(status = 502),
        )
        val page = client(transport).page(PullRequestQueue.AUTHORED, page = 1)
        assertEquals(1, page.items.size)
        assertNull(page.items.single().signals)
        assertEquals("is:pr is:open author:@me archived:false", transport.requests.first().queryValue("q"))

        val broken = StubTransport.replies("/search/issues" to Reply(status = 422, body = """{"message": "Validation Failed"}"""))
        assertEquals(
            GitHubError.Http(422, "Validation Failed"),
            assertFailsWith<GitHubError> { client(broken).page(PullRequestQueue.AUTHORED, page = 1) },
        )
    }

    @Test
    fun loadsOnePullRequest() = runTest {
        val extra = """, "commits": 3, "additions": 10, "deletions": 2, "changed_files": 4, "mergeable": null"""
        val transport = StubTransport.replies("/repos/octo/revue/pulls/7" to Reply(body = pullJson(extra = extra)))
        val pullRequest = client(transport).pullRequest(ref)

        assertEquals(4, pullRequest.changedFiles)
        assertEquals("octo:pager", pullRequest.head.label)
        assertNull(pullRequest.body)
        assertEquals(PullRequestStatus.OPEN, pullRequest.status)
        val merged = StubTransport.replies("/repos/octo/revue/pulls/7" to Reply(body = pullJson("closed", mergedAt = "\"2026-12-03T10:00:00Z\"")))
        assertEquals(PullRequestStatus.MERGED, client(merged).pullRequest(ref).status)
    }

    @Test
    fun missingPullRequestIsAnError() = runTest {
        val transport = StubTransport.replies("/repos/octo/revue/pulls/7" to Reply(status = 404, body = """{"message": "Not Found"}"""))
        assertEquals(GitHubError.Http(404, "Not Found"), assertFailsWith<GitHubError> { client(transport).pullRequest(ref) })
    }
}
