package com.shumer.revue.desktop

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowsPlatformTest {
    private val directory: File = Files.createTempDirectory("revue-platform").toFile()
    private val platform = WindowsPlatform(directory, "1.2.3")

    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
    }

    @Test
    fun aFileIsKeptByNameInTheFolderOfTheApp() {
        assertNull(platform.file("settings.json").read())

        platform.file("settings.json").write("{}")

        assertEquals("{}", platform.file("settings.json").read())
        assertNull(platform.file("accounts.json").read())
        assertTrue(File(directory, "settings.json").exists())
    }

    @Test
    fun theVersionIsTheOneItWasGiven() {
        assertEquals("1.2.3", platform.version)
    }

    @Test
    fun onlyTheInstallerForWindowsIsItsBuild() {
        assertTrue(platform.installer.isBuild("Revue-1.2.4-windows.msi"))
        for (name in listOf("Revue-1.2.4.apk", "Revue-1.2.4.msi", "Other-1.2.4-windows.msi", "Revue-1.2.4-windows.msi.sha256", "")) assertFalse(platform.installer.isBuild(name))
    }

    @Test
    fun notificationsAreNotAllowedUntilTheWindowCanShowThem() {
        assertFalse(platform.notifier.isAllowed)
        // May not throw: the screens post whatever the platform can do.
        platform.notifier.post(emptyList())
    }
}

class BackHandlersTest {
    private val handlers = BackHandlers()
    private val calls = mutableListOf<String>()

    private fun handler(name: String, enabled: Boolean = true) = BackHandlers.Handler(enabled) { calls += name }.also(handlers::add)

    @Test
    fun withNoHandlerTheKeyIsLeftAlone() {
        assertFalse(handlers.back())
    }

    @Test
    fun theLastOneRegisteredAnswersAndOnlyIt() {
        handler("root")
        handler("screen")

        assertTrue(handlers.back())

        assertEquals(listOf("screen"), calls)
    }

    @Test
    fun aDisabledOneIsPassedOver() {
        handler("root")
        handler("hidden", enabled = false)

        assertTrue(handlers.back())

        assertEquals(listOf("root"), calls)
    }

    @Test
    fun whenAllAreDisabledNothingAnswers() {
        handler("root", enabled = false)

        assertFalse(handlers.back())
        assertTrue(calls.isEmpty())
    }

    @Test
    fun aRemovedOneNoLongerAnswersAndOneEnabledLaterDoes() {
        val root = handler("root", enabled = false)
        val screen = handler("screen")

        handlers.remove(screen)
        root.enabled = true

        assertTrue(handlers.back())
        assertEquals(listOf("root"), calls)
    }
}
