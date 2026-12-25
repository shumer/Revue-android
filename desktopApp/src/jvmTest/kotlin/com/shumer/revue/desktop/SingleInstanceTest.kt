package com.shumer.revue.desktop

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SingleInstanceTest {
    private val file = File(Files.createTempDirectory("revue-instance").toFile(), "nested/instance.port")
    private val first = SingleInstance(file)
    private val second = SingleInstance(file)

    @AfterTest
    fun cleanUp() {
        first.close()
        second.close()
        file.parentFile.parentFile.deleteRecursively()
    }

    @Test
    fun theFirstCopyStaysAndALaterOneLeavesAfterAskingItToShow() {
        val asked = CountDownLatch(1)

        assertTrue(first.claim { asked.countDown() })
        assertFalse(second.claim { error("The later copy must not listen.") })

        assertTrue(asked.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun everyLaterCopyAsksAgain() {
        val asked = CountDownLatch(2)
        first.claim { asked.countDown() }

        assertFalse(second.claim {})
        assertFalse(SingleInstance(file).claim {})

        assertTrue(asked.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun aCopyThatEndedLeavesThePlaceToTheNext() {
        first.claim {}
        first.close()

        assertTrue(second.claim {})
        assertEquals(1, file.readLines().size)
    }

    @Test
    fun aNumberThatIsNotAPortIsIgnored() {
        file.parentFile.mkdirs()
        for (text in listOf("", "not a number", "999999")) {
            file.writeText(text)
            SingleInstance(file).use { assertTrue(it.claim {}) }
        }
    }

    @Test
    fun aStrangerOnThePortIsNotTakenForACopy() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { stranger ->
            thread(isDaemon = true) { runCatching { stranger.accept().use { it.getOutputStream().write("hello".toByteArray()) } } }
            file.parentFile.mkdirs()
            file.writeText(stranger.localPort.toString())

            assertTrue(first.claim {})
        }
    }
}
