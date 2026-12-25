package com.shumer.revue.desktop

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.shumer.revue.Platform
import com.shumer.revue.ReviewRequestNotifier
import com.shumer.revue.TextFile
import com.shumer.revue.ui.FileSink
import com.shumer.revue.ui.PickedFile
import com.shumer.revue.ui.PlatformUi
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.withContext

/** Windows as the app sees it: the data protection for tokens and a folder of the app's own for its files. */
class WindowsPlatform(private val directory: File, override val version: String) : Platform {
    override val vault = DpapiTokenVault(File(directory, "tokens"))

    /** A release brings an installer for Windows, downloaded next to the other files of the app. */
    override val installer = WindowsUpdater(File(directory, "updates"))

    /** Review requests are announced through the icon next to the clock, once the window has put it there. */
    override val notifier = WindowsNotifier(MainScope())

    override fun file(name: String): TextFile = PrivateFile(File(directory, name))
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

    /** A mouse selects by dragging, so a comment in a diff starts from the number of the line. */
    override val selectsText = true

    /** A dialog in the middle of the window: a sheet as wide as the window would cover the lists next to the screen. */
    @Composable
    override fun Sheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
        Dialog(onDismissRequest = onDismiss) {
            Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 6.dp) { content() }
        }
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
