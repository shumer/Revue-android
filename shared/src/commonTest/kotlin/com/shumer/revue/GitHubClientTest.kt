package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.serializer

class GitHubClientTest {
    private val userBody = """{"id": 7, "login": "octo", "name": null, "avatar_url": "https://example.com/a.png"}"""

    private fun client(transport: StubTransport, baseUrl: String = GitHubClient.DEFAULT_BASE_URL) =
        GitHubClient(baseUrl, token = "ghp_test", transport = transport)

    @Test
    fun decodesBodyExposesHeadersAndSendsTheTokenOnlyInTheHeader() = runTest {
        val transport = StubTransport.replies("/user" to Reply(headers = mapOf("X-OAuth-Scopes" to "repo"), body = userBody))
        val response = client(transport).get<User>("user")

        assertEquals(User(7, "octo", null, "https://example.com/a.png"), response.value)
        assertEquals("repo", response.headers["x-oauth-scopes"])
        val request = transport.requests.single()
        assertEquals("Bearer ghp_test", request.headers["Authorization"])
        assertEquals("2022-11-28", request.headers["X-GitHub-Api-Version"])
        assertEquals("https://api.github.com/user", request.url)
        assertFalse(request.url.contains("ghp_test") || request.query.any { it.second.contains("ghp_test") })
    }

    @Test
    fun mapsStatusCodesToErrors() = runTest {
        val sso = "required; url=https://github.com/orgs/acme/sso?authorization_request=abc"
        val cases = listOf(
            Reply(status = 401) to GitHubError.Unauthorized,
            Reply(status = 403, headers = mapOf("X-GitHub-SSO" to sso)) to
                GitHubError.SsoRequired("https://github.com/orgs/acme/sso?authorization_request=abc"),
            Reply(status = 403, headers = mapOf("X-RateLimit-Remaining" to "0", "X-RateLimit-Reset" to "1700000000")) to
                GitHubError.RateLimited(Instant.fromEpochSeconds(1_700_000_000)),
            Reply(status = 429, headers = mapOf("X-RateLimit-Remaining" to "0")) to GitHubError.RateLimited(null),
            Reply(status = 404, body = """{"message": "Not Found"}""") to GitHubError.Http(404, "Not Found"),
            // An error page that is not JSON still names the status.
            Reply(status = 502, body = "<html>Bad Gateway</html>") to GitHubError.Http(502, null),
        )
        for ((reply, expected) in cases) {
            val thrown = assertFailsWith<GitHubError> { client(StubTransport.replies("/user" to reply)).get<User>("user") }
            assertEquals(expected, thrown)
        }
    }

    @Test
    fun aBodyThatDoesNotDecodeIsAnError() = runTest {
        val transport = StubTransport.replies("/user" to Reply(body = """{"id": "seven"}"""))
        assertFailsWith<SerializationException> { client(transport).get<User>("user") }
    }

    @Test
    fun parsesSsoHeader() {
        assertEquals(SsoHeader.PartialResults(2), SsoHeader.parse("partial-results; organizations=21955855,20582480"))
        assertEquals(SsoHeader.Required("https://github.com/x"), SsoHeader.parse("required; url=https://github.com/x"))
        assertNull(SsoHeader.parse(null))
        assertNull(SsoHeader.parse("something-new"))
    }

    @Test
    fun aListReadsPagingFromTheLinkHeader() = runTest {
        val link = """<https://api.github.com/x?per_page=2&page=2>; rel="next", <https://api.github.com/x?per_page=2&page=5>; rel="last""""
        val transport = StubTransport.sequences("/x" to listOf(Reply(headers = mapOf("Link" to link), body = "[1, 2]"), Reply(body = "[9]")))
        val client = client(transport)

        val first = client.list("x", page = 1, perPage = 2, itemSerializer = Int.serializer())
        assertEquals(Page(listOf(1, 2), hasNext = true, pageCount = 5), first)
        // The last page carries no links, so the page itself is the count.
        val last = client.list("x", page = 5, perPage = 2, itemSerializer = Int.serializer())
        assertEquals(Page(listOf(9), hasNext = false, pageCount = 5), last)
        assertEquals("5", transport.requests.last().queryValue("page"))
        assertEquals("2", transport.requests.last().queryValue("per_page"))
    }

    @Test
    fun aLongListIsReadPageByPageUpToTheLimit() = runTest {
        val next = """<https://api.github.com/x?per_page=100&page=2>; rel="next""""
        val transport = StubTransport.sequences(
            "/x" to listOf(Reply(headers = mapOf("Link" to next), body = "[1]"), Reply(headers = mapOf("Link" to next), body = "[2]"), Reply(body = "[3]")),
        )
        val all = client(transport).listAll("x", itemSerializer = Int.serializer())
        assertEquals(listOf(1, 2, 3), all.items)
        assertFalse(all.hasNext)
        assertEquals(listOf("1", "2", "3"), transport.requests.map { it.queryValue("page") })

        // A list that never ends stops at the limit and says that there is more.
        val endless = StubTransport.replies("/x" to Reply(headers = mapOf("Link" to next), body = "[1]"))
        val cut = client(endless).listAll("x", itemSerializer = Int.serializer())
        assertTrue(cut.items.size == 5 && cut.hasNext && endless.requests.size == 5)

        // A page that fails fails the whole list: half a conversation is not shown as all of it.
        val broken = StubTransport.sequences("/x" to listOf(Reply(headers = mapOf("Link" to next), body = "[1]"), Reply(status = 502)))
        assertFailsWith<GitHubError> { client(broken).listAll("x", itemSerializer = Int.serializer()) }
    }

    @Test
    fun anUnchangedAnswerIsReusedFromTheCache() = runTest {
        val transport = StubTransport.sequences(
            "/user" to listOf(Reply(headers = mapOf("ETag" to "\"v1\""), body = userBody), Reply(status = 304, body = "")),
        )
        val client = client(transport)

        val first = client.get<User>("user")
        val second = client.get<User>("user")
        assertEquals(first.value, second.value)
        assertNull(transport.requests.first().headers["If-None-Match"])
        assertEquals("\"v1\"", transport.requests.last().headers["If-None-Match"])
    }

    @Test
    fun graphQLGoesBesideTheRestRootOfAnEnterpriseServer() = runTest {
        val transport = StubTransport.replies("/api/graphql" to Reply(body = """{"data": 5}"""))
        val value = client(transport, "https://ghe.example.com/api/v3/").graphQL("query { x }", kotlinx.serialization.json.JsonObject(emptyMap()), Int.serializer())

        assertEquals(5, value)
        val request = transport.requests.single()
        assertEquals("POST", request.method)
        assertTrue(request.body!!.contains("\"query\":\"query { x }\""))
        // A change is never conditional.
        assertNull(request.headers["If-None-Match"])
    }

    @Test
    fun graphQLFailuresAndEmptyAnswersAreErrors() = runTest {
        val failing = StubTransport.replies("/graphql" to Reply(body = """{"errors": [{"message": "Forbidden"}]}"""))
        assertEquals(
            GitHubError.GraphQL("Forbidden"),
            assertFailsWith<GitHubError> { client(failing).graphQL("q", kotlinx.serialization.json.JsonObject(emptyMap()), Int.serializer()) },
        )
        val empty = StubTransport.replies("/graphql" to Reply(body = "{}"))
        assertEquals(
            GitHubError.InvalidResponse,
            assertFailsWith<GitHubError> { client(empty).graphQL("q", kotlinx.serialization.json.JsonObject(emptyMap()), Int.serializer()) },
        )
    }
}
