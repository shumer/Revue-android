package com.shumer.revue

import com.shumer.revue.StubTransport.Reply
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.test.runTest

class BranchSearchTest {
    private fun client(transport: StubTransport) = GitHubClient(token = "t", transport = transport)

    private fun reply(vararg names: String) = Reply(body = """{"data": {"repository": {"refs": {"nodes": [${names.joinToString { """{"name": "$it"}""" }}]}}}}""")

    @Test
    fun theRequestAsksGitHubForTheTextAndReadsTheNames() = runTest {
        val transport = StubTransport.replies("/graphql" to reply("IR-11056-fix", "main"))
        assertEquals(listOf("IR-11056-fix", "main"), client(transport).searchBranches("octo/revue", "11056"))
        val sent = transport.requests.last().body!!
        assertTrue("refPrefix: \\\"refs/heads/\\\"" in sent && "query: \$text" in sent)
        assertTrue(""""owner":"octo"""" in sent && """"name":"revue"""" in sent && """"text":"11056"""" in sent && """"limit":50""" in sent)
    }

    @Test
    fun aRepositoryThatIsNotSeenAndABrokenReplyAreErrors() = runTest {
        val hidden = StubTransport.replies("/graphql" to Reply(body = """{"data": {"repository": null}}"""))
        assertEquals(404, assertFailsWith<GitHubError.Http> { client(hidden).searchBranches("octo/revue", "") }.status)
        val broken = StubTransport.replies("/graphql" to Reply(body = """{"data": {"repository": {"refs": {"nodes": [{}]}}}}"""))
        // A reply that does not decode is an error for the picker to show, not an empty list.
        assertFailsWith<kotlinx.serialization.SerializationException> { client(broken).searchBranches("octo/revue", "") }
    }

    @Test
    fun theStoreListsTheFirstBranchesThenTheOnesFoundAndSaysWhenNoneMatch() = runTest {
        val transport = StubTransport.sequences("/graphql" to listOf(reply("develop", "main"), reply()))
        val search = BranchSearch(client(transport), Duration.ZERO)
        assertIs<Loadable.Idle>(search.names.value)

        search.update("octo/revue", "")
        assertEquals(listOf("develop", "main"), search.names.value.valueOrNull)
        assertTrue(""""text":""""" in transport.requests.last().body!!)

        // The text is sent without the spaces around it, and nothing found is an empty list, not an error.
        search.update("octo/revue", " 11056 ")
        assertEquals(emptyList(), search.names.value.valueOrNull)
        assertTrue(""""text":"11056"""" in transport.requests.last().body!!)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun aFailureIsShownAndTheNextSearchRecovers() = runTest {
        val transport = StubTransport.sequences("/graphql" to listOf(Reply(status = 500, body = "{}"), reply("main")))
        val search = BranchSearch(client(transport), Duration.ZERO)
        search.update("octo/revue", "")
        assertIs<Loadable.Failed>(search.names.value)
        search.update("octo/revue", "ma")
        assertEquals(listOf("main"), search.names.value.valueOrNull)
    }

    @Test
    fun aTextThatChangedBeforeThePauseEndedAsksNothing() = runTest {
        val transport = StubTransport.sequences("/graphql" to listOf(reply("develop", "main"), reply("main")))
        val search = BranchSearch(client(transport), 60.seconds)
        val first = launch { search.update("octo/revue", "ma") }
        yield()
        first.cancelAndJoin()
        assertTrue(transport.requests.isEmpty())
        assertIs<Loadable.Loading>(search.names.value)

        // The list found before stays on screen while the next text waits.
        search.update("octo/revue", "")
        val second = launch { search.update("octo/revue", "mai") }
        yield()
        assertEquals(listOf("develop", "main"), search.names.value.valueOrNull)
        second.cancelAndJoin()
        assertEquals(1, transport.requests.size)
    }
}
