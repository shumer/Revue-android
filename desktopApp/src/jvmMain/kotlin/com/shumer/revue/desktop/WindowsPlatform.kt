package com.shumer.revue.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.shumer.revue.AvailableUpdate
import com.shumer.revue.Platform
import com.shumer.revue.ReviewRequestMessage
import com.shumer.revue.ReviewRequestNotifier
import com.shumer.revue.TextFile
import com.shumer.revue.UpdateInstaller
import com.shumer.revue.ui.FileSink
import com.shumer.revue.ui.PickedFile
import com.shumer.revue.ui.PlatformUi
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Windows as the app sees it: the data protection for tokens and a folder of the app's own for its files. */
class WindowsPlatform(private val directory: File, override val version: String) : Platform {
    override val vault = DpapiTokenVault(File(directory, "tokens"))

    /** There is no installer for Windows yet, so no release counts as an update here. */
    override val installer = object : UpdateInstaller {
        override fun isBuild(assetName: String) = false

        override suspend fun install(update: AvailableUpdate, bytes: ByteArray): Unit =
            throw UnsupportedOperationException("Revue for Windows cannot install an update yet.")
    }

    /** Notifications of Windows are not built yet: nothing is allowed, so nothing is shown or scheduled. */
    override val notifier = object : ReviewRequestNotifier {
        override val isAllowed = false
        override fun post(messages: List<ReviewRequestMessage>) {}
        override fun schedule(enabled: Boolean) {}
    }

    override fun file(name: String): TextFile = PrivateFile(File(directory, name))

    override fun formatDate(instant: Instant): String =
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(java.time.Instant.ofEpochSecond(instant.epochSeconds).atZone(ZoneId.systemDefault()))
}

/**
 * The ways back that the screens on show have registered. The window asks it when Escape is pressed, and
 * the one registered last among the enabled answers, the way the back gesture of a phone finds its handler.
 */
class BackHandlers {
    class Handler(var enabled: Boolean, var onBack: () -> Unit)

    private val handlers = mutableListOf<Handler>()

    fun add(handler: Handler) {
        handlers += handler
    }

    fun remove(handler: Handler) {
        handlers -= handler
    }

    /** Goes back once. False when no screen takes it, so the key is left to whoever else wants it. */
    fun back(): Boolean {
        val handler = handlers.lastOrNull { it.enabled } ?: return false
        handler.onBack()
        return true
    }
}

/** The dialogs of Windows behind `PlatformUi`, and Escape as the way back. */
class WindowsPlatformUi(private val window: Frame, private val notifier: ReviewRequestNotifier, private val backHandlers: BackHandlers) : PlatformUi {
    @Composable
    override fun BackHandler(enabled: Boolean, onBack: () -> Unit) {
        val current = rememberUpdatedState(onBack)
        val handler = remember { BackHandlers.Handler(enabled) { current.value() } }
        handler.enabled = enabled
        DisposableEffect(handler) {
            backHandlers.add(handler)
            onDispose { backHandlers.remove(handler) }
        }
    }

    override suspend fun pickFile(): PickedFile? {
        val file = choose("Choose a file", FileDialog.LOAD, name = null) ?: return null
        val type = withContext(Dispatchers.IO) { Files.probeContentType(file.toPath()) } ?: "application/octet-stream"
        return PickedFile(file.name, file.length(), type) { withContext(Dispatchers.IO) { file.readBytes() } }
    }

    override suspend fun saveFile(name: String): FileSink? {
        val file = choose("Save the file", FileDialog.SAVE, name) ?: return null
        return FileSink { bytes -> withContext(Dispatchers.IO) { file.writeBytes(bytes) } }
    }

    /** Windows asks nothing before a notification, so the answer is what the notifier says. */
    override suspend fun askForNotifications(): Boolean = notifier.isAllowed

    /** The file dialog of Windows itself. It holds the window until the person answered. */
    private fun choose(title: String, mode: Int, name: String?): File? {
        val dialog = FileDialog(window, title, mode)
        dialog.file = name
        dialog.isVisible = true
        val chosen = dialog.file ?: return null
        return File(dialog.directory, chosen)
    }
}
