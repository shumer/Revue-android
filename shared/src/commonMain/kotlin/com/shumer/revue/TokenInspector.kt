package com.shumer.revue

import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class User(
    val id: Long,
    val login: String,
    val name: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
)

@Serializable
enum class TokenKind {
    CLASSIC, FINE_GRAINED, OAUTH, UNKNOWN;

    companion object {
        fun of(token: String): TokenKind = when {
            token.startsWith("github_pat_") -> FINE_GRAINED
            token.startsWith("ghp_") -> CLASSIC
            token.startsWith("gho_") -> OAUTH
            else -> UNKNOWN
        }
    }
}

sealed interface SsoStatus {
    data object Authorized : SsoStatus

    /** Some organizations are hidden until the token is authorized for them. */
    data class Partial(val organizationCount: Int) : SsoStatus
    data class Required(val authorizationUrl: String?) : SsoStatus
}

/** What the app learned about a token before saving it. */
data class TokenReport(
    val user: User,
    val kind: TokenKind,
    /** Granted scopes. Null for fine-grained tokens, which do not report scopes. */
    val scopes: List<String>?,
    val missingScopes: List<String>,
    val sso: SsoStatus,
    val expiresAt: Instant?,
)

object TokenInspector {
    suspend fun inspect(token: String, client: GitHubClient): TokenReport {
        val user = client.get<User>("user")
        val scopes = user.headers["X-OAuth-Scopes"]?.let(::parseScopes)
        return TokenReport(
            user = user.value,
            kind = TokenKind.of(token),
            scopes = scopes,
            missingScopes = scopes?.let(::missingScopes) ?: emptyList(),
            sso = ssoStatus(client),
            expiresAt = user.headers["GitHub-Authentication-Token-Expiration"]?.let(::parseExpiration),
        )
    }

    internal fun parseScopes(header: String): List<String> =
        header.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    /** Scopes a classic token needs for repositories, pull requests and organization lists. */
    internal fun missingScopes(granted: List<String>): List<String> = buildList {
        if ("repo" !in granted) add("repo")
        if (granted.none { it in listOf("read:org", "write:org", "admin:org") }) add("read:org")
    }

    /** GitHub writes "2027-01-02 03:04:05 UTC" or the same with an offset like "+0200". */
    internal fun parseExpiration(header: String): Instant? {
        val match = Regex("""(\d{4}-\d{2}-\d{2}) (\d{2}:\d{2}:\d{2}) (UTC|[+-]\d{4})""").matchEntire(header.trim()) ?: return null
        val (date, time, zone) = match.destructured
        val offset = if (zone == "UTC") "Z" else zone.take(3) + ":" + zone.drop(3)
        return try {
            Instant.parse("${date}T$time$offset")
        } catch (e: IllegalArgumentException) {
            // The shape matched and the numbers are not a date. The expiry is then shown as unknown.
            null
        }
    }

    @Serializable
    private class Organization(val login: String)

    private suspend fun ssoStatus(client: GitHubClient): SsoStatus = try {
        val organizations = client.get<List<Organization>>("user/orgs", listOf("per_page" to "1"))
        when (val sso = SsoHeader.parse(organizations.headers["X-GitHub-SSO"])) {
            is SsoHeader.PartialResults -> SsoStatus.Partial(sso.organizationCount)
            else -> SsoStatus.Authorized
        }
    } catch (e: GitHubError.SsoRequired) {
        SsoStatus.Required(e.authorizationUrl)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // A fine-grained token may not be allowed to list organizations at all.
        SsoStatus.Authorized
    }
}
