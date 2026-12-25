package com.shumer.revue.desktop

import com.shumer.revue.AvailableUpdate
import com.shumer.revue.ReleaseAsset
import com.shumer.revue.SemanticVersion
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class WindowsUpdaterTest {
    private val folder = File(Files.createTempDirectory("revue-updates").toFile(), "updates")
    private val launched = mutableListOf<File>()
    private val updater = WindowsUpdater(folder) { launched += it }

    /** The first bytes of an installer package, and something after them. */
    private val installer = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte(), 1, 2, 3)

    private fun update(size: Long) = AvailableUpdate(SemanticVersion.parse("1.2.4")!!, "https://example.com/release", ReleaseAsset(1, "Revue-1.2.4-windows.msi", size))

    @AfterTest
    fun cleanUp() {
        folder.parentFile.deleteRecursively()
    }

    @Test
    fun aWholeInstallerIsWrittenAndStarted() = runTest {
        updater.install(update(installer.size.toLong()), installer)

        val file = File(folder, "Revue-1.2.4-windows.msi")
        assertEquals(listOf(file), launched)
        assertContentEquals(installer, file.readBytes())
    }

    @Test
    fun aReleaseThatDoesNotStateTheSizeIsStillInstalled() = runTest {
        updater.install(update(0), installer)

        assertEquals(1, launched.size)
    }

    @Test
    fun theInstallerOfAnEarlierUpdateIsRemoved() = runTest {
        folder.mkdirs()
        val old = File(folder, "Revue-1.2.3-windows.msi").also { it.writeBytes(installer) }

        updater.install(update(0), installer)

        assertFalse(old.exists())
        assertTrue(File(folder, "Revue-1.2.4-windows.msi").exists())
    }

    @Test
    fun aDownloadOfAnotherSizeIsNotStarted() = runTest {
        val error = assertFailsWith<IllegalStateException> { updater.install(update(installer.size + 1L), installer) }

        assertTrue(error.message!!.contains("1.2.4"))
        assertTrue(launched.isEmpty())
        assertFalse(folder.exists())
    }

    @Test
    fun whatIsNotAnInstallerPackageIsNotStarted() = runTest {
        for (bytes in listOf(ByteArray(0), byteArrayOf(0xD0.toByte(), 0xCF.toByte()), "<html>Not found</html>".toByteArray())) {
            assertFailsWith<IllegalStateException> { updater.install(update(bytes.size.toLong()), bytes) }
        }

        assertTrue(launched.isEmpty())
        assertFalse(folder.exists())
    }
}
