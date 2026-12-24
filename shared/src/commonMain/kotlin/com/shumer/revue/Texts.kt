package com.shumer.revue

import kotlin.time.Instant
import kotlinx.serialization.SerializationException

/** The only place that words an error for the person: what happened and what to do. */
object ErrorText {
    fun describe(error: Throwable): String = when (error) {
        is GitHubError.Unauthorized ->
            "GitHub rejected this token. Check that it is copied in full and has not expired."
        is GitHubError.SsoRequired ->
            "This token is not authorized for the organization's single sign-on."
        is GitHubError.RateLimited ->
            "GitHub rate limit reached. Try again later."
        is GitHubError.Network ->
            "Could not reach GitHub. Check the connection and try again."
        is GitHubError.GraphQL ->
            "GitHub refused this: ${error.message}"
        is GitHubError.Http -> when {
            error.status == 404 ->
                "GitHub says this does not exist. For a private repository that usually means the token has no access to it."
            error.message != null -> "GitHub answered ${error.status}: ${error.message}"
            else -> "GitHub answered ${error.status}."
        }
        is GitHubError.InvalidResponse, is SerializationException ->
            "The server sent a response Revue could not read. Check the API address."
        is AccountStoreError.MissingToken ->
            "The token for this account is not on this device. Add the account again."
        else -> error.message ?: "Something went wrong."
    }
}

/** How long ago something changed, short enough for the edge of a list row: "now", "5m", "3h", "2d", "6w", "1y". */
object RelativeTime {
    fun describe(then: Instant, now: Instant): String {
        val elapsed = now - then
        return when {
            // A phone clock that runs behind makes a fresh change look like the future.
            elapsed.inWholeMinutes < 1 -> "now"
            elapsed.inWholeHours < 1 -> "${elapsed.inWholeMinutes}m"
            elapsed.inWholeDays < 1 -> "${elapsed.inWholeHours}h"
            elapsed.inWholeDays < 7 -> "${elapsed.inWholeDays}d"
            elapsed.inWholeDays < 365 -> "${elapsed.inWholeDays / 7}w"
            else -> "${elapsed.inWholeDays / 365}y"
        }
    }
}
