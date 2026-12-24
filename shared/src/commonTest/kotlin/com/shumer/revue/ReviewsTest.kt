package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class ReviewsTest {
    private val ref = PullRequestRef("octo/revue", 7)

    private fun client(transport: StubTransport) = GitHubClient(token = "t", transport = transport)

    @Test
    fun readsThreadsThroughGraphQLAndFollowsTheCursor() = runTest {
        val json = """
            {"data": {"repository": {"pullRequest": {"reviewThreads": {"pageInfo": {"hasNextPage": true, "endCursor": "c1"}, "nodes": [
              {"id": "T1", "isResolved": false, "isOutdated": true, "path": "a.swift", "line": null, "diffSide": "LEFT",
               "viewerCanResolve": true, "viewerCanUnresolve": false,
               "comments": {"nodes": [{"databaseId": 11, "body": "Why?", "createdAt": "2026-12-01T10:00:00Z",
                 "url": "https://github.com/octo/revue/pull/7#discussion_r11", "author": null,
                 "pullRequestReview": {"databaseId": 5}, "diffHunk": "@@ -1,2 +1,3 @@\n a\n+b"}]}}]}}}}}
        """
        val transport = StubTransport.replies("/graphql" to Reply(body = json))
        val (threads, next) = client(transport).reviewThreads(ref, after = null)

        assertEquals("c1", next)
        val thread = threads.single()
        assertNull(thread.line)
        assertEquals(DiffSide.LEFT, thread.diffSide)
        assertEquals(11, thread.replies.first().databaseId)
        assertEquals(5, thread.reviewId)
        assertEquals("@@ -1,2 +1,3 @@\n a\n+b", thread.replies.first().diffHunk)
        val request = transport.requests.single()
        assertEquals("POST", request.method)
        val variables = request.json["variables"] as JsonObject
        assertEquals("octo", variables.text("owner"))
        assertEquals("revue", variables.text("name"))
        assertEquals(JsonPrimitive(7), variables["number"])
        assertTrue(request.body!!.contains("pullRequestReview { databaseId }") && request.body!!.contains("diffHunk"))
    }

    @Test
    fun graphQLFailuresAreErrors() = runTest {
        val transport = StubTransport.sequences(
            "/graphql" to listOf(
                Reply(body = """{"data": null, "errors": [{"message": "Resource not accessible by personal access token"}]}"""),
                Reply(body = """{"data": {"repository": null}}"""),
            ),
        )
        val client = client(transport)
        assertEquals(
            GitHubError.GraphQL("Resource not accessible by personal access token"),
            assertFailsWith<GitHubError> { client.reviewThreads(ref, null) },
        )
        // A repository the token cannot see is null, which reads as "not found".
        assertEquals(GitHubError.Http(404, null), assertFailsWith<GitHubError> { client.reviewThreads(ref, null) })
        // A repository name that is not "owner/name" never reaches GitHub.
        assertFailsWith<GitHubError> { client.reviewThreads(PullRequestRef("broken", 1), null) }
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun submitsAReviewForTheCommitAndCarriesARefusal() = runTest {
        val reply = """{"id": 5, "user": {"login": "octo"}, "body": "", "state": "APPROVED", "submitted_at": "2026-12-01T10:00:00Z", "html_url": "https://github.com/r/5"}"""
        val transport = StubTransport.sequences(
            "/repos/octo/revue/pulls/7/reviews" to listOf(
                Reply(body = reply), Reply(status = 422, body = """{"message": "Can not approve your own pull request"}"""),
            ),
        )
        val client = client(transport)
        val review = client.submitReview(ref, "abc", ReviewEvent.APPROVE, "")

        assertEquals("APPROVED", review.state)
        val sent = transport.requests.single()
        assertEquals("abc", sent.json.text("commit_id"))
        assertEquals("APPROVE", sent.json.text("event"))
        // An empty summary is left out, not sent as an empty string.
        assertFalse("body" in sent.json)
        assertNull(sent.headers["If-None-Match"])
        assertEquals(
            GitHubError.Http(422, "Can not approve your own pull request"),
            assertFailsWith<GitHubError> { client.submitReview(ref, "abc", ReviewEvent.REQUEST_CHANGES, "Fix it") },
        )
        assertEquals("Fix it", transport.requests.last().json.text("body"))
        assertEquals("REQUEST_CHANGES", transport.requests.last().json.text("event"))
    }

    @Test
    fun repliesAndResolves() = runTest {
        val transport = StubTransport.sequences(
            "/repos/octo/revue/pulls/7/comments/11/replies" to listOf(Reply(status = 201, body = """{"id": 12}""")),
            "/graphql" to listOf(Reply(body = """{"data": {"change": {"thread": {"isResolved": true}}}}"""), Reply(body = """{"data": {"change": null}}""")),
        )
        val client = client(transport)
        client.reply(11, ref, "Done")
        assertEquals("Done", transport.requests.last().json.text("body"))

        assertTrue(client.setResolved(true, "T1"))
        assertTrue(transport.requests.last().json.text("query")!!.contains(" resolveReviewThread"))
        assertEquals(GitHubError.InvalidResponse, assertFailsWith<GitHubError> { client.setResolved(false, "T1") })
        assertTrue(transport.requests.last().json.text("query")!!.contains("unresolveReviewThread"))
    }

    @Test
    fun rulesMatchWhatGitHubAccepts() {
        assertNull(ReviewRules.problem(ReviewEvent.APPROVE, ""))
        assertNotNull(ReviewRules.problem(ReviewEvent.REQUEST_CHANGES, "  \n"))
        assertNull(ReviewRules.problem(ReviewEvent.REQUEST_CHANGES, "Fix it"))
        assertNotNull(ReviewRules.problem(ReviewEvent.COMMENT, ""))
        assertNull(ReviewRules.problem(ReviewEvent.COMMENT, "Note"))
        // Comments on lines are enough for a comment review, and never for requesting changes.
        assertNull(ReviewRules.problem(ReviewEvent.COMMENT, "", pendingCount = 1))
        assertNotNull(ReviewRules.problem(ReviewEvent.REQUEST_CHANGES, "  \n", pendingCount = 3))
    }

    @Test
    fun theTailOfAHunkIsItsLastLinesWithoutTheHeader() {
        val hunk = "@@ -10,4 +10,5 @@ func a()\n one\n two\n-three\n+four\n+five"
        assertEquals(listOf("two", "three", "four", "five"), DiffParser.tail(hunk).map { it.text })
        assertEquals(
            listOf(DiffLine.Kind.CONTEXT, DiffLine.Kind.DELETION, DiffLine.Kind.ADDITION, DiffLine.Kind.ADDITION),
            DiffParser.tail(hunk).map { it.kind },
        )
        assertEquals(13, DiffParser.tail(hunk).last().newNumber)
        assertEquals(5, DiffParser.tail(hunk, lines = 9).size)
        assertTrue(DiffParser.tail("@@ -1 +1 @@").isEmpty() && DiffParser.tail("").isEmpty())
    }

    @Test
    fun parsesNumbersOnBothSidesAndSkipsWhatIsNotALine() {
        val lines = DiffParser.parse("@@ -10,3 +10,4 @@ func a()\n keep\n-old\n+new\n+more\n last\n\\ No newline at end of file\n@@ -40 +41,2 @@\n-x\n+y\n+")
        assertEquals(listOf(null, 10, 11, null, null, 12, null, 40, null, null), lines.map { it.oldNumber })
        assertEquals(listOf(null, 10, null, 11, 12, 13, null, null, 41, 42), lines.map { it.newNumber })
        assertEquals(DiffAnchor(11, DiffSide.LEFT), lines[2].anchor)
        assertEquals(DiffAnchor(11, DiffSide.RIGHT), lines[3].anchor)
        assertEquals(DiffAnchor(10, DiffSide.RIGHT), lines[1].anchor)
        assertNull(lines[0].anchor)
        assertEquals(listOf(0, 4, 3, 0), DiffParser.parse("@@ -1 +1,3 @@\n+    a b\n+\t\t c\n+x").map { it.indentation })
        assertEquals("keep", lines[1].text)
        assertEquals("", lines[9].text)
        assertTrue(DiffParser.parse("").isEmpty())
        assertTrue(DiffParser.parse("Binary files differ\n+not in a hunk").isEmpty())
    }

    @Test
    fun readsWhereCopilotStandsAsAReviewer() = runTest {
        fun answer(settings: String, reviewers: String) = Reply(
            body = """{"data": {"repository": {"repositoryCopilotCodeReviewSettings": $settings, "pullRequest": {"reviewRequests": {"nodes": [$reviewers]}}}}}""",
        )
        val transport = StubTransport.sequences(
            "/graphql" to listOf(
                // A person asked comes without a login here, because only a bot's login is asked for.
                answer(
                    """{"availableReviewEfforts": ["ADAPTIVE", "LITE", "TURBO", "MAX"], "reviewEffort": {"effective": "LITE"}}""",
                    """{"requestedReviewer": {}}, {"requestedReviewer": {"login": "copilot-pull-request-reviewer"}}, {"requestedReviewer": null}""",
                ),
                answer("null", """{"requestedReviewer": {"login": "dependabot"}}"""),
                Reply(body = """{"data": {"repository": {"repositoryCopilotCodeReviewSettings": null, "pullRequest": null}}}"""),
                Reply(body = """{"data": null, "errors": [{"message": "Field 'repositoryCopilotCodeReviewSettings' doesn't exist on type 'Repository'"}]}"""),
            ),
        )
        val client = client(transport)

        // An effort this app does not know is left out.
        assertEquals(
            CopilotReview(true, listOf(CopilotEffort.ADAPTIVE, CopilotEffort.LITE, CopilotEffort.MAX), CopilotEffort.LITE),
            client.copilotReview(ref),
        )
        assertEquals("octo", (transport.requests.last().json["variables"] as JsonObject).text("owner"))
        assertEquals(CopilotReview(false, emptyList(), null), client.copilotReview(ref))
        assertEquals(GitHubError.Http(404, null), assertFailsWith<GitHubError> { client.copilotReview(ref) })
        assertFailsWith<GitHubError.GraphQL> { client.copilotReview(ref) }
    }

    @Test
    fun asksCopilotForAReviewAndReportsARefusal() = runTest {
        val transport = StubTransport.sequences(
            "/graphql" to listOf(
                Reply(body = """{"data": {"request": {"success": true, "failureReason": null}}}"""),
                Reply(body = """{"data": {"request": {"success": false, "failureReason": "NO_QUOTA_REMAINING"}}}"""),
                Reply(body = """{"data": {"request": {"success": false, "failureReason": "APP_NOT_INSTALLED"}}}"""),
                Reply(body = """{"data": {"request": null}}"""),
            ),
        )
        val client = client(transport)

        client.requestCopilotReview("PR_7", CopilotEffort.BALANCED)
        val sent = transport.requests.last().json
        assertTrue(sent.text("query")!!.contains("requestCopilotCodeReview"))
        assertEquals("PR_7", (sent["variables"] as JsonObject).text("id"))
        assertEquals("BALANCED", (sent["variables"] as JsonObject).text("effort"))

        assertEquals(CopilotReviewRefusal("NO_QUOTA_REMAINING"), assertFailsWith<CopilotReviewRefusal> { client.requestCopilotReview("PR_7", CopilotEffort.LITE) })
        assertFalse(CopilotReviewRefusal("NO_QUOTA_REMAINING").isForRepository || CopilotReviewRefusal(null).isForRepository)
        assertEquals(CopilotReviewRefusal("APP_NOT_INSTALLED"), assertFailsWith<CopilotReviewRefusal> { client.requestCopilotReview("PR_7", CopilotEffort.MAX) })
        assertTrue(CopilotReviewRefusal("APP_NOT_INSTALLED").isForRepository && CopilotReviewRefusal("REPOSITORY_INELIGIBLE").isForRepository)
        assertEquals(GitHubError.InvalidResponse, assertFailsWith<GitHubError> { client.requestCopilotReview("PR_7", CopilotEffort.ADAPTIVE) })
        assertTrue(ErrorText.describe(CopilotReviewRefusal("NO_QUOTA_REMAINING")).contains("quota"))
        assertTrue(ErrorText.describe(CopilotReviewRefusal("SOMETHING_NEW")).contains("SOMETHING_NEW"))
    }

    @Test
    fun readsAPageOfFilesAndAFileWithoutAPatchHasNoLines() = runTest {
        val json = """[
            {"filename": "src/a.kt", "status": "modified", "additions": 2, "deletions": 1, "patch": "@@ -10,3 +10,4 @@\n keep\n-old\n+new\n+more\n last"},
            {"filename": "logo.png", "status": "added"},
            {"filename": "b.kt", "status": "renamed", "additions": 0, "deletions": 0, "previous_filename": "old/b.kt"}
        ]"""
        val transport = StubTransport.replies(
            "/repos/octo/revue/pulls/7/files" to Reply(headers = mapOf("Link" to """<https://api.github.com/x?page=3>; rel="next""""), body = json),
        )
        val page = client(transport).files(PullRequestRef("octo/revue", 7), page = 2)
        assertTrue(page.hasNext)
        assertEquals("2", transport.requests.single().queryValue("page"))
        assertEquals(FILES_PER_PAGE.toString(), transport.requests.single().queryValue("per_page"))
        // GitHub may leave the counts out; they then read as nothing changed.
        assertEquals(0 to 0, page.items[1].additions to page.items[1].deletions)
        assertEquals("old/b.kt", page.items[2].previousFilename)

        val files = page.items.map(::ReviewFile)
        assertEquals(6, files[0].lines.size)
        assertEquals("a.kt" to "src", files[0].name to files[0].folder)
        assertEquals("logo.png" to "", files[1].name to files[1].folder)
        assertTrue(files[1].lines.isEmpty() && files[1].anchors.isEmpty())
        assertTrue(DiffAnchor(11, DiffSide.LEFT) in files[0].anchors && DiffAnchor(11, DiffSide.RIGHT) in files[0].anchors)
    }

    @Test
    fun filesThatDoNotDecodeAreAnError() = runTest {
        val transport = StubTransport.replies("/repos/octo/revue/pulls/7/files" to Reply(body = """[{"status": "added"}]"""))
        assertFailsWith<Exception> { client(transport).files(PullRequestRef("octo/revue", 7), page = 1) }
    }

    @Test
    fun aReviewCarriesItsCommentsOnLines() = runTest {
        val accepted = """{"id": 5, "user": null, "body": "", "state": "COMMENTED", "submitted_at": "2026-12-01T10:00:00Z", "html_url": "https://github.com/r/5"}"""
        val transport = StubTransport.replies("/repos/octo/revue/pulls/7/reviews" to Reply(body = accepted))
        val ref = PullRequestRef("octo/revue", 7)
        val draft = PendingComment(kotlin.uuid.Uuid.random(), "src/a.kt", DiffAnchor(11, DiffSide.LEFT), "Typo")
        client(transport).submitReview(ref, "abc", ReviewEvent.COMMENT, "", listOf(draft))
        val comment = (transport.requests.single().json["comments"] as kotlinx.serialization.json.JsonArray).single() as kotlinx.serialization.json.JsonObject
        assertEquals(listOf("src/a.kt", "LEFT", "Typo"), listOf(comment.text("path"), comment.text("side"), comment.text("body")))
        assertEquals("11", comment["line"].toString())
        assertNull(transport.requests.single().json["body"])

        // Without comments the field is left out, as before.
        client(transport).submitReview(ref, "abc", ReviewEvent.APPROVE, "")
        assertNull(transport.requests.last().json["comments"])
    }
}
