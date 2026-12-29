package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

class PullRequestActionsTest {
    private val ref = PullRequestRef("octo/revue", 7)
    private val pullJson = """
        {"number": 8, "title": "Add pager", "state": "open", "draft": true, "user": {"login": "octo"}, "body": null,
         "created_at": "2026-12-01T10:00:00Z", "updated_at": "2026-12-02T10:00:00Z", "merged_at": null,
         "html_url": "https://github.com/octo/revue/pull/8", "labels": [], "requested_reviewers": [{"login": "ann"}],
         "head": {"ref": "pager", "sha": "abc", "repo": {"full_name": "octo/revue"}}, "base": {"ref": "main", "sha": "def", "repo": null}}
    """

    private fun client(transport: StubTransport) = GitHubClient(token = "t", transport = transport)

    @Test
    fun commentsOnTheConversationAndCarriesARefusal() = runTest {
        val comment = """{"id": 5, "user": {"login": "octo"}, "body": "Looks good", "created_at": "2026-12-01T13:00:00Z", "html_url": "https://github.com/c/5"}"""
        val transport = StubTransport.sequences(
            "/repos/octo/revue/issues/7/comments" to listOf(
                Reply(status = 201, body = comment), Reply(status = 403, body = """{"message": "Resource not accessible by personal access token"}"""),
            ),
        )
        val client = client(transport)
        val created = client.comment(ref, "Looks good")
        assertEquals(5, created.id)
        assertEquals("POST", transport.requests.last().method)
        assertEquals("application/json", transport.requests.last().headers["Content-Type"])
        assertEquals("Looks good", transport.requests.last().json.text("body"))
        assertFailsWith<GitHubError> { client.comment(ref, "Again") }
    }

    @Test
    fun closesAndReopensWithPatch() = runTest {
        val transport = StubTransport.replies("/repos/octo/revue/pulls/7" to Reply(body = pullJson))
        val client = client(transport)
        val closed = client.setOpen(false, ref)
        assertEquals("PATCH", transport.requests.last().method)
        assertEquals("closed", transport.requests.last().json.text("state"))
        assertEquals(listOf("ann"), closed.requestedReviewers?.map { it.login })
        assertEquals("octo/revue", closed.head.repo?.fullName)
        assertNull(closed.base.repo)
        client.setOpen(true, ref)
        assertEquals("open", transport.requests.last().json.text("state"))
    }

    @Test
    fun draftAndReadyAreGraphQLMutationsOnTheNodeId() = runTest {
        val transport = StubTransport.sequences(
            "/graphql" to listOf(
                Reply(body = """{"data": {"change": {"pullRequest": {"isDraft": true}}}}"""),
                Reply(body = """{"data": {"change": {"pullRequest": {"isDraft": false}}}}"""),
                Reply(body = """{"data": {"change": null}}"""),
                Reply(body = """{"errors": [{"message": "Draft pull requests are not supported in this repository."}]}"""),
            ),
        )
        val client = client(transport)
        fun body() = transport.requests.last().body!!

        assertTrue(client.setDraft(true, "PR_7"))
        assertTrue(body().contains("convertPullRequestToDraft") && body().contains(""""id":"PR_7""""))
        assertFalse(client.setDraft(false, "PR_7"))
        assertTrue(body().contains("markPullRequestReadyForReview"))
        assertEquals(GitHubError.InvalidResponse, assertFailsWith<GitHubError> { client.setDraft(true, "PR_7") })
        assertEquals(
            GitHubError.GraphQL("Draft pull requests are not supported in this repository."),
            assertFailsWith<GitHubError> { client.setDraft(true, "PR_7") },
        )
    }

    @Test
    fun mergesWithMethodAndHeadCommit() = runTest {
        val transport = StubTransport.sequences(
            "/repos/octo/revue/pulls/7/merge" to listOf(
                Reply(body = """{"merged": true, "message": "Pull Request successfully merged", "sha": "fff"}"""),
                Reply(status = 405, body = """{"message": "Pull Request is not mergeable"}"""),
                Reply(status = 409, body = """{"message": "Head branch was modified. Review and try the merge again."}"""),
            ),
        )
        val client = client(transport)
        client.merge(ref, MergeMethod.SQUASH, "abc")
        val sent = transport.requests.first()
        assertEquals("PUT", sent.method)
        assertEquals("squash", sent.json.text("merge_method"))
        assertEquals("abc", sent.json.text("sha"))

        val refused = assertFailsWith<GitHubError> { client.merge(ref, MergeMethod.MERGE, "abc") }
        assertEquals(GitHubError.Http(405, "Pull Request is not mergeable"), refused)
        assertEquals("GitHub refused to merge: Pull Request is not mergeable", ErrorText.describe(refused))
        assertEquals(
            GitHubError.Http(409, "Head branch was modified. Review and try the merge again."),
            assertFailsWith<GitHubError> { client.merge(ref, MergeMethod.REBASE, "abc") },
        )
    }

    @Test
    fun mergeSettingsOfferOnlyAllowedMethods() = runTest {
        val transport = StubTransport.sequences(
            "/repos/octo/revue" to listOf(
                Reply(body = """{"allow_merge_commit": false, "allow_squash_merge": true, "allow_rebase_merge": false, "delete_branch_on_merge": true}"""),
                Reply(body = """{"id": 1}"""),
            ),
        )
        val client = client(transport)
        val settings = client.mergeSettings("octo/revue")
        assertEquals(listOf(MergeMethod.SQUASH), settings.methods)
        assertEquals(true, settings.deleteBranchOnMerge)
        // Without push access GitHub leaves the fields out; every method is offered then.
        assertEquals(MergeMethod.entries, client.mergeSettings("octo/revue").methods)
    }

    @Test
    fun deletesBranchWithoutBodyAndAcceptsNoContent() = runTest {
        val transport = StubTransport.sequences(
            "/repos/octo/revue/git/refs/heads/feature/pager" to listOf(
                Reply(status = 204, body = ""), Reply(status = 422, body = """{"message": "Reference does not exist"}"""),
            ),
        )
        val client = client(transport)
        client.deleteBranch("feature/pager", "octo/revue")
        assertEquals("DELETE", transport.requests.first().method)
        assertNull(transport.requests.first().body)
        assertNull(transport.requests.first().headers["Content-Type"])
        assertEquals(
            GitHubError.Http(422, "Reference does not exist"),
            assertFailsWith<GitHubError> { client.deleteBranch("feature/pager", "octo/revue") },
        )
    }

    @Test
    fun requestsAndTakesBackReviewers() = runTest {
        val transport = StubTransport.replies(
            "/repos/octo/revue/pulls/7/requested_reviewers" to Reply(status = 201, body = pullJson),
            "/repos/octo/revue/assignees" to Reply(body = """[{"login": "ann", "avatar_url": null}]"""),
        )
        val client = client(transport)
        assertEquals(listOf("ann"), client.reviewerCandidates("octo/revue").map { it.login })

        client.setReviewRequested(true, listOf("ann"), ref)
        assertEquals("POST", transport.requests.last().method)
        assertEquals(JsonArray(listOf(JsonPrimitive("ann"))), transport.requests.last().json["reviewers"])
        client.setReviewRequested(false, listOf("ann"), ref)
        assertEquals("DELETE", transport.requests.last().method)
        assertEquals(JsonArray(listOf(JsonPrimitive("ann"))), transport.requests.last().json["reviewers"])
    }

    @Test
    fun everyKindOfTextIsChangedAndDeletedAtItsOwnAddress() = runTest {
        val refused = Reply(status = 403, body = """{"message": "Not allowed"}""")
        val transport = StubTransport.sequences(
            "/repos/octo/revue/issues/comments/5" to listOf(Reply(), Reply(status = 204, body = ""), refused),
            "/repos/octo/revue/pulls/comments/6" to listOf(Reply(), Reply(status = 204, body = "")),
            "/repos/octo/revue/pulls/7/reviews/8" to listOf(Reply()),
            "/repos/octo/revue/pulls/7" to listOf(Reply(body = pullJson), refused),
        )
        val client = client(transport)
        fun last() = transport.requests.last().let { Triple(it.method, it.path, it.body?.let { _ -> it.json.text("body") }) }

        client.editComment(CommentId.Conversation(5), ref, "New")
        assertEquals(Triple("PATCH", "/repos/octo/revue/issues/comments/5", "New"), last())
        client.deleteComment(CommentId.Conversation(5), ref)
        assertEquals(Triple("DELETE", "/repos/octo/revue/issues/comments/5", null), last())
        assertEquals(GitHubError.Http(403, "Not allowed"), assertFailsWith<GitHubError> { client.editComment(CommentId.Conversation(5), ref, "Again") })

        client.editComment(CommentId.Line(6), ref, "On a line")
        assertEquals(Triple("PATCH", "/repos/octo/revue/pulls/comments/6", "On a line"), last())
        client.deleteComment(CommentId.Line(6), ref)
        assertEquals(Triple("DELETE", "/repos/octo/revue/pulls/comments/6", null), last())

        // The summary of a review is changed with PUT and is never deleted.
        client.editComment(CommentId.Review(8), ref, "Summary")
        assertEquals(Triple("PUT", "/repos/octo/revue/pulls/7/reviews/8", "Summary"), last())
        assertFalse(CommentId.Review(8).canBeDeleted)
        assertTrue(CommentId.Conversation(5).canBeDeleted && CommentId.Line(6).canBeDeleted)

        assertEquals(8, client.setDescription("About", ref).number)
        assertEquals(Triple("PATCH", "/repos/octo/revue/pulls/7", "About"), last())
        assertFailsWith<GitHubError> { client.setDescription("About", ref) }
    }
}
