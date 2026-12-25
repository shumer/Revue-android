package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.serialization.SerializationException

class TextsTest {
    @Test
    fun searchFindsLinesWhateverTheCaseAndGoesRound() {
        val lines = listOf("val a = 1", "fun Load()", "", "load(a)")
        assertEquals(listOf(1, 3), TextSearch.matches(lines, " LOAD "))
        assertEquals(emptyList(), TextSearch.matches(lines, "  "))
        assertEquals(emptyList(), TextSearch.matches(lines, "zzz"))
        assertEquals(emptyList(), TextSearch.matches(emptyList(), "a"))

        assertEquals(listOf(1, 3, 1, 3), listOf(TextSearch.step(listOf(1, 3), null, true), TextSearch.step(listOf(1, 3), 1, true), TextSearch.step(listOf(1, 3), 3, true), TextSearch.step(listOf(1, 3), null, false)))
        assertEquals(listOf(1, 3), listOf(TextSearch.step(listOf(1, 3), 3, false), TextSearch.step(listOf(1, 3), 1, false)))
        assertEquals(null, TextSearch.step(emptyList(), 2, true))
    }

    @Test
    fun aSizeIsSaidInTheUnitThatFits() {
        assertEquals(
            listOf("0 B", "999 B", "1.0 KB", "1.5 KB", "10 KB", "1.0 MB", "20 MB", "1.0 GB", "5000 GB"),
            listOf(0L, 999, 1000, 1500, 9_960, 999_600, 20_400_000, 1_000_000_000, 5_000_000_000_000).map(ByteSize::describe),
        )
    }

    private val now = Instant.parse("2026-12-24T12:00:00Z")

    @Test
    fun aDateIsPlacedByMonthAndYear() {
        assertEquals("Dec 2026", RelativeTime.monthYear(Instant.parse("2026-12-31T23:59:59Z")))
        assertEquals("Jan 2025", RelativeTime.monthYear(Instant.parse("2025-01-01T00:00:00Z")))
    }

    private fun ago(duration: Duration) = RelativeTime.describe(now - duration, now)

    @Test
    fun relativeTimeUsesTheLargestUnitThatFits() {
        assertEquals("now", ago(59.seconds))
        assertEquals("1m", ago(60.seconds))
        assertEquals("59m", ago(59.minutes))
        assertEquals("1h", ago(60.minutes))
        assertEquals("23h", ago(23.hours))
        assertEquals("1d", ago(24.hours))
        assertEquals("6d", ago(6.days))
        assertEquals("1w", ago(7.days))
        assertEquals("52w", ago(364.days))
        assertEquals("1y", ago(365.days))
        assertEquals("3y", ago(1100.days))
        // A change that looks like the future because the phone clock is behind.
        assertEquals("now", ago(-(5.minutes)))
    }

    @Test
    fun everyErrorHasWordsAndA404SaysItMayBeAccess() {
        assertTrue(ErrorText.describe(GitHubError.Http(404, "Not Found")).contains("no access"))
        assertEquals("GitHub answered 500: Boom", ErrorText.describe(GitHubError.Http(500, "Boom")))
        assertEquals("GitHub answered 502.", ErrorText.describe(GitHubError.Http(502, null)))
        assertEquals("GitHub refused this: Forbidden", ErrorText.describe(GitHubError.GraphQL("Forbidden")))
        assertTrue(ErrorText.describe(SerializationException("Unexpected JSON token at offset 3")).contains("could not read"))
        // The detail of a network failure is left out: it is engine wording, not something to act on.
        assertFalse(ErrorText.describe(GitHubError.Network("failed to connect to /10.0.0.1")).contains("10.0.0.1"))
        assertEquals("Something went wrong.", ErrorText.describe(RuntimeException()))
        val all = listOf(
            GitHubError.Unauthorized, GitHubError.SsoRequired(null), GitHubError.RateLimited(null), GitHubError.InvalidResponse,
            AccountStoreError.MissingToken,
        )
        assertTrue(all.all { ErrorText.describe(it).length > 20 })
    }

    @Test
    fun aRowNamedByAPathNeverHasTheKeyOfAFixedRow() {
        // A repository may hold a file or a folder called exactly as a fixed row is keyed.
        val paths = RowKeys.FIXED + listOf("", "README", "src/readme", "path:readme", "a:b", "docs/header")
        val keys = paths.map(RowKeys::path)
        for (key in keys) assertTrue(key !in RowKeys.FIXED, key)
        // Different paths keep different keys, and the fixed keys differ from one another.
        assertEquals(paths.distinct().size, keys.distinct().size)
        assertEquals(RowKeys.FIXED.size, RowKeys.FIXED.distinct().size)
        assertTrue(RowKeys.FIXED.none { ':' in it })
    }
}
