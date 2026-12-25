package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class NewPullRequestTest {
    private fun client(transport: StubTransport) = GitHubClient(token = "t", transport = transport)
    private fun repository(json: String) = GitHubClient.json.decodeFromString(Repository.serializer(), json)
    private val pull = """{"number": 7, "title": "T", "state": "open", "created_at": "2026-12-01T10:00:00Z", "updated_at": "2026-12-01T10:00:00Z",
        "html_url": "https://github.com/up/revue/pull/7", "head": {"ref": "x", "sha": "a"}, "base": {"ref": "trunk", "sha": "b"}, "node_id": "N7", "user": {"login": "ann"}, "labels": []}"""

    @Test
    fun rulesNameWhatIsMissing() {
        assertNotNull(NewPullRequestRules.problem("T", null, "main", true))
        assertNotNull(NewPullRequestRules.problem("T", "main", "main", true))
        assertNull(NewPullRequestRules.problem("T", "main", "main", false))
        assertNotNull(NewPullRequestRules.problem("  ", "x", "main", true))
        assertNull(NewPullRequestRules.problem("T", "x", "main", true))
    }

    @Test
    fun candidatesAreTheOriginalTheForkOnScreenAndYourOwnFork() {
        val root = repository(repositoryJson(1, "revue", "up"))
        val fork = repository(repositoryJson(2, "revue", "ann", """, "parent": ${repositoryJson(1, "revue", "up")}"""))
        val mine = repository(repositoryJson(3, "revue", "octo", """, "parent": ${repositoryJson(1, "revue", "up")}"""))
        val namesake = repository(repositoryJson(4, "revue", "octo"))
        assertEquals(listOf(1L), NewPullRequestRules.candidates(root, null).map { it.id })
        assertEquals(listOf(1L, 2L, 3L), NewPullRequestRules.candidates(fork, mine).map { it.id })
        assertEquals(listOf(1L), NewPullRequestRules.candidates(root, namesake).map { it.id })
        assertEquals(listOf(1L, 2L), NewPullRequestRules.candidates(fork, fork).map { it.id })
        assertEquals("x", NewPullRequestRules.head("x", root, root))
        assertEquals("ann:x", NewPullRequestRules.head("x", fork, root))
    }

    @Test
    fun aFormOpenedFromAForkGoesIntoTheOriginalAndCreatesThere() = runTest {
        val transport = StubTransport.sequences(
            "/repos/ann/revue" to listOf(Reply(body = repositoryJson(2, "revue", "ann", """, "parent": ${repositoryJson(1, "revue", "up")}"""))),
            "/repos/octo/revue" to listOf(Reply(status = 404, body = "{}")),
            "/repos/ann/revue/branches" to listOf(Reply(body = """[{"name": "trunk"}, {"name": "x"}]""")),
            "/repos/up/revue/branches" to listOf(Reply(body = """[{"name": "trunk"}]""")),
            "/repos/up/revue/pulls" to listOf(Reply(status = 422, body = """{"message": "No commits between trunk and x"}"""), Reply(body = pull)),
        )
        val store = NewPullRequestStore("ann/revue", "octo", client(transport))
        store.load()
        val state = store.state.value
        assertEquals(listOf("up/revue", "ann/revue"), state.repositories.valueOrNull?.map { it.fullName })
        assertEquals(listOf("ann/revue", "up/revue", "trunk", null), listOf(state.source?.fullName, state.target?.fullName, state.base, state.head))
        assertEquals(listOf("trunk", "x"), state.sourceBranches.valueOrNull)

        // Nothing is sent while a branch or the title is missing.
        assertNull(store.create("T", "", false))
        store.selectHead("x")
        assertNull(store.create(" ", "", false))
        assertTrue(transport.requests.none { it.method == "POST" })

        assertNull(store.create("T", "", false))
        assertEquals(GitHubError.Http(422, "No commits between trunk and x"), store.state.value.error)
        assertEquals(false, store.state.value.isSending)

        assertEquals(PullRequestRef("up/revue", 7), store.create(" T ", " Why \n", true))
        val sent = transport.requests.last().json
        assertEquals(listOf("T", "ann:x", "trunk", "Why"), listOf("title", "head", "base", "body").map { sent.text(it) })
        assertEquals("true", sent["draft"].toString())
        assertNull(store.state.value.error)

        // Both sides can be changed: inside the original the branch is sent bare.
        store.selectSource(state.target!!)
        assertNull(store.state.value.head)
        assertEquals(listOf("trunk"), store.state.value.sourceBranches.valueOrNull)
    }

    @Test
    fun aRepositoryThatCannotBeReadFailsTheForm() = runTest {
        val store = NewPullRequestStore("up/revue", "up", client(StubTransport.replies("/repos/up/revue" to Reply(status = 404, body = "{}"))))
        store.load()
        assertIs<Loadable.Failed>(store.state.value.repositories)
        assertNull(store.create("T", "", false))
    }

    @Test
    fun pullRequestsOfARepositoryCarryTheirMarksAndShowWithoutThem() = runTest {
        val signals = """{"data": {"nodes": [{"id": "N7", "reviewDecision": "APPROVED", "commits": {"nodes": []}, "latestOpinionatedReviews": {"nodes": []}, "totalCommentsCount": 2, "reviewThreads": {"nodes": []}}]}}"""
        val transport = StubTransport.sequences(
            "/repos/up/revue/pulls" to listOf(Reply(body = "[$pull]")),
            "/graphql" to listOf(Reply(body = signals), Reply(status = 500, body = "{}")),
        )
        val page = client(transport).pullRequests("up/revue", PullRequestFilter.CLOSED, page = 2)
        assertEquals(listOf("closed", "updated", "desc", "2"), listOf("state", "sort", "direction", "page").map { transport.requests[0].queryValue(it) })
        assertEquals(PullRequestRef("up/revue", 7), page.items.single().ref)
        assertNotNull(page.items.single().signals)
        assertNull(client(transport).pullRequests("up/revue", PullRequestFilter.ALL, page = 1).items.single().signals)
    }
}
