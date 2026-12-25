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
        is CopilotReviewRefusal -> when (error.reason) {
            "NO_QUOTA_REMAINING" -> "Your Copilot code review quota is used up."
            "REQUEST_CONFLICT" -> "Copilot is already asked to review this pull request."
            "REPOSITORY_INELIGIBLE" -> "This repository does not get Copilot code reviews."
            "APP_NOT_INSTALLED" -> "The Copilot code review app is not installed for this repository."
            "ACTOR_INELIGIBLE" -> "Your account cannot ask Copilot for a code review."
            "LICENSED_ORGANIZATION_UNAVAILABLE" -> "The organization that provides your Copilot licence is unavailable."
            else -> "GitHub did not start a Copilot review${error.reason?.let { " ($it)" }.orEmpty()}."
        }
        is GitHubError.Http -> when {
            // 405 is "not mergeable right now", 409 is "the branch changed since you looked".
            error.status == 405 || error.status == 409 ->
                error.message?.let { "GitHub refused to merge: $it" } ?: "GitHub refused to merge. Reload and check the pull request."
            // 422 is how GitHub refuses a change it understood: approving your own pull request, for one.
            error.status == 422 -> error.message?.let { "GitHub refused this: $it" } ?: "GitHub refused this request."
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
    private val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** "Dec 2026", in UTC: enough to place a change in time without a calendar library. */
    fun monthYear(instant: Instant): String {
        val (year, month) = instant.toString().split("-")
        return "${months[month.toInt() - 1]} $year"
    }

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

/** The size of a file in words. */
object ByteSize {
    /** "512 B", "1.5 KB", "20 MB": one decimal below ten, none above. */
    fun describe(bytes: Long): String {
        if (bytes < 1000) return "$bytes B"
        var value = bytes / 1000.0
        var unit = 0
        while (value >= 999.5 && unit < UNITS.lastIndex) {
            value /= 1000
            unit += 1
        }
        val tenths = (value * 10 + 0.5).toLong()
        return if (tenths < 100) "${tenths / 10}.${tenths % 10} ${UNITS[unit]}" else "${(value + 0.5).toLong()} ${UNITS[unit]}"
    }

    private val UNITS = listOf("KB", "MB", "GB")
}

/** Searching the lines of a file or a log. */
object TextSearch {
    /** The indexes of the lines that contain what is typed, whatever its case. Nothing typed finds nothing. */
    fun matches(lines: List<String>, typed: String): List<Int> {
        val needle = typed.trim()
        if (needle.isEmpty()) return emptyList()
        return lines.indices.filter { lines[it].contains(needle, ignoreCase = true) }
    }

    /** The match to go to after `current` in the direction asked, going round at the ends. Null when there are none. */
    fun step(matches: List<Int>, current: Int?, forward: Boolean): Int? {
        if (matches.isEmpty()) return null
        if (current == null) return if (forward) matches.first() else matches.last()
        return if (forward) matches.firstOrNull { it > current } ?: matches.first() else matches.lastOrNull { it < current } ?: matches.last()
    }
}

/**
 * The keys of the rows of a list that holds both fixed rows (a filter, a heading) and rows named by data
 * (a file by its path). A list refuses two rows with one key, and a path can be any word, "readme"
 * included, so a path never stands as a key by itself.
 */
object RowKeys {
    const val FILTER = "filter"
    const val UP = "up"
    const val README = "readme"
    const val HEADER = "header"

    /** Every fixed key, none of which has a colon in it. */
    val FIXED = listOf(FILTER, UP, README, HEADER)

    /** The key of the row of a file or a folder. */
    fun path(path: String): String = "path:$path"
}
