package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

class TokenInspectorTest {
    private val userBody = """{"id": 1, "login": "octo", "name": "Octo", "avatar_url": null}"""

    private fun client(transport: StubTransport) = GitHubClient(token = "t", transport = transport)

    @Test
    fun detectsTokenKindByPrefix() {
        assertEquals(TokenKind.CLASSIC, TokenKind.of("ghp_abc"))
        assertEquals(TokenKind.FINE_GRAINED, TokenKind.of("github_pat_abc"))
        assertEquals(TokenKind.OAUTH, TokenKind.of("gho_abc"))
        assertEquals(TokenKind.UNKNOWN, TokenKind.of("abc"))
    }

    @Test
    fun reportsMissingScopes() {
        assertEquals(emptyList(), TokenInspector.missingScopes(listOf("repo", "admin:org")))
        assertEquals(listOf("repo", "read:org"), TokenInspector.missingScopes(listOf("gist")))
    }

    @Test
    fun parsesExpirationInBothShapes() {
        assertEquals(Instant.fromEpochSeconds(1_798_859_045), TokenInspector.parseExpiration("2027-01-02 03:04:05 UTC"))
        assertEquals(Instant.fromEpochSeconds(1_798_859_045), TokenInspector.parseExpiration("2027-01-02 05:04:05 +0200"))
        assertNull(TokenInspector.parseExpiration("tomorrow"))
        assertNull(TokenInspector.parseExpiration("2027-13-45 03:04:05 UTC"))
    }

    @Test
    fun classicTokenWithPartialSso() = runTest {
        val transport = StubTransport.replies(
            "/user" to Reply(
                headers = mapOf("X-OAuth-Scopes" to "gist, repo", "GitHub-Authentication-Token-Expiration" to "2027-01-02 03:04:05 UTC"),
                body = userBody,
            ),
            "/user/orgs" to Reply(headers = mapOf("X-GitHub-SSO" to "partial-results; organizations=1,2,3"), body = "[]"),
        )
        val report = TokenInspector.inspect("ghp_x", client(transport))

        assertEquals("octo", report.user.login)
        assertEquals(TokenKind.CLASSIC, report.kind)
        assertEquals(listOf("gist", "repo"), report.scopes)
        assertEquals(listOf("read:org"), report.missingScopes)
        assertEquals(SsoStatus.Partial(3), report.sso)
        assertEquals(Instant.fromEpochSeconds(1_798_859_045), report.expiresAt)
    }

    @Test
    fun fineGrainedTokenWithoutScopesHeader() = runTest {
        val transport = StubTransport.replies("/user" to Reply(body = userBody), "/user/orgs" to Reply(status = 403))
        val report = TokenInspector.inspect("github_pat_x", client(transport))

        assertEquals(TokenKind.FINE_GRAINED, report.kind)
        assertNull(report.scopes)
        assertEquals(emptyList(), report.missingScopes)
        assertEquals(SsoStatus.Authorized, report.sso)
        assertNull(report.expiresAt)
    }

    @Test
    fun organizationsBehindSsoAreReportedWithTheLink() = runTest {
        val transport = StubTransport.replies(
            "/user" to Reply(body = userBody),
            "/user/orgs" to Reply(status = 403, headers = mapOf("X-GitHub-SSO" to "required; url=https://github.com/orgs/acme/sso")),
        )
        assertEquals(SsoStatus.Required("https://github.com/orgs/acme/sso"), TokenInspector.inspect("ghp_x", client(transport)).sso)
    }

    @Test
    fun aRejectedTokenIsAnError() = runTest {
        val transport = StubTransport.replies("/user" to Reply(status = 401))
        assertEquals(GitHubError.Unauthorized, kotlin.test.assertFailsWith<GitHubError> { TokenInspector.inspect("ghp_x", client(transport)) })
    }
}
