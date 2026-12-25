package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class PlatformTest {
    /** A platform that provides nothing of its own, so what `Platform` does by itself is what is tested. */
    private open class Bare : Platform {
        override val version = "1.0.0"
        override val vault get() = error("not used")
        override val installer get() = error("not used")
        override val notifier get() = error("not used")
        override fun file(name: String) = MemoryFile()
    }

    @Test
    fun aDayIsWrittenTheSameWayOnEveryPlatformUnlessOneSaysOtherwise() {
        // Noon, so the day is the same in every time zone a test may run in.
        val day = Instant.parse("2027-03-14T12:00:00Z")
        val written = Bare().formatDate(day)
        assertTrue("2027" in written && "14" in written, written)
        assertTrue("12:00" !in written, written)
        val own = object : Bare() {
            override fun formatDate(instant: Instant) = "day ${instant.epochSeconds}"
        }
        assertEquals("day 1805025600", own.formatDate(day))
    }
}
