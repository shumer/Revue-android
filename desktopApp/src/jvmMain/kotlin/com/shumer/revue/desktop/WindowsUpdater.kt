package com.shumer.revue.desktop

import com.shumer.revue.AvailableUpdate
import com.shumer.revue.UpdateInstaller
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Starts the installer of Windows on a file: `msiexec` in the app, a recorder in a test. */
fun interface InstallerLauncher {
    fun launch(file: File)
}

/** How every installer package of Windows begins: it is a compound file. */
private val MSI_SIGNATURE = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())

/**
 * Puts a downloaded installer in front of the person. The installer is not signed, so nothing here can
 * tell who built it: it came over HTTPS from the repository of the app, and what is checked is that it
 * is whole and is an installer package. The installer of Windows shows its own window, where the person
 * may still say no, and asks for the running app to be closed.
 */
class WindowsUpdater(
    private val folder: File,
    private val launcher: InstallerLauncher = InstallerLauncher { ProcessBuilder("msiexec", "/i", it.path).start() },
) : UpdateInstaller {
    override fun isBuild(assetName: String) = assetName.startsWith("Revue-") && assetName.endsWith("-windows.msi")

    override suspend fun install(update: AvailableUpdate, bytes: ByteArray) {
        // A release read from an old cache may not state the size, and zero stands for that.
        val isWhole = update.asset.size == 0L || update.asset.size == bytes.size.toLong()
        val isPackage = bytes.size >= MSI_SIGNATURE.size && MSI_SIGNATURE.indices.all { bytes[it] == MSI_SIGNATURE[it] }
        if (!isWhole || !isPackage) throw IllegalStateException("The download is not the installer of Revue ${update.version}, so it was not started.")
        withContext(Dispatchers.IO) {
            // Installers of earlier updates are of no use any more.
            folder.deleteRecursively()
            folder.mkdirs()
            val file = File(folder, "Revue-${update.version}-windows.msi").also { it.writeBytes(bytes) }
            launcher.launch(file)
        }
    }
}
