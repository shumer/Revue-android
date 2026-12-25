package com.shumer.revue.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.shumer.revue.ui.AppState
import com.shumer.revue.ui.RevueApp
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlinx.coroutines.launch
import org.jetbrains.skia.Image

fun main() {
    // A second start, by the shortcut while the window is hidden, shows the copy that already runs.
    val asked = AtomicReference<() -> Unit> {}
    if (!SingleInstance(File(appDirectory(), "instance.port")).claim { asked.get()() }) return
    application { App(asked) }
}

@Composable
private fun ApplicationScope.App(asked: AtomicReference<() -> Unit>) {
    // The build passes the version in, as `VERSION` states it.
    val platform = remember { WindowsPlatform(appDirectory(), System.getProperty("revue.version") ?: "unknown") }
    val app = remember { AppState(platform) }
    val notifier = platform.notifier
    val backHandlers = remember { BackHandlers() }
    // What the keys of the window do besides going back. The root fills it in for the account on show.
    val commands = remember { mutableMapOf<Command, () -> Unit>() }
    // The icon of the Mac app, so the two are told apart from other apps and not from each other.
    val iconFile = remember { object {}.javaClass.getResource("/icon.png")!! }
    val icon = remember { BitmapPainter(Image.makeFromEncoded(iconFile.readBytes()).toComposeImageBitmap()) }
    // The cross of the window hides it and leaves the app next to the clock, where it goes on looking at the
    // review queues. `raised` counts the times the window was asked to the front.
    var isShown by remember { mutableStateOf(true) }
    var raised by remember { mutableStateOf(0) }
    val show: () -> Unit = {
        isShown = true
        raised++
    }
    // The knock of a second copy comes on a thread of its own.
    DisposableEffect(Unit) {
        asked.set { SwingUtilities.invokeLater(show) }
        onDispose { asked.set {} }
    }
    // Windows shows a notification through an icon next to the clock, so the icon is there while the app runs.
    // It is the icon of AWT itself: the `Tray` of Compose opens the window on a double click only.
    val hasTray = remember { SystemTray.isSupported() }
    if (hasTray) {
        DisposableEffect(Unit) {
            val menu = PopupMenu().apply {
                add(MenuItem("Open Revue").apply { addActionListener { show() } })
                add(MenuItem("Quit").apply { addActionListener { exitApplication() } })
            }
            val place = TrayIcon(ImageIO.read(iconFile), "Revue", menu).apply {
                isImageAutoSize = true
                addMouseListener(object : MouseAdapter() {
                    override fun mouseClicked(event: MouseEvent) {
                        if (event.button == MouseEvent.BUTTON1) show()
                    }
                })
                // A click on a notification.
                addActionListener {
                    notifier.clicked()
                    show()
                }
            }
            SystemTray.getSystemTray().add(place)
            notifier.toast = Toast { title, text -> place.displayMessage(title, text, TrayIcon.MessageType.NONE) }
            onDispose { SystemTray.getSystemTray().remove(place) }
        }
    }
    val windowState = rememberWindowState(width = 1400.dp, height = 860.dp)
    Window(
        // Without a place next to the clock a hidden window could not be brought back.
        onCloseRequest = { if (hasTray) isShown = false else exitApplication() },
        visible = isShown,
        title = "Revue",
        icon = icon,
        state = windowState,
        // A field or a dialog that wants the key gets it first. Going back asks the screens, the rest asks
        // whatever the root has registered for it.
        onKeyEvent = { event ->
            val asked = if (event.type == KeyEventType.KeyDown) command(event.key, event.isCtrlPressed, event.isAltPressed, event.isShiftPressed) else null
            when (asked) {
                null -> false
                Command.BACK -> backHandlers.back()
                // The screen in front first. A key it does not take is the one of the window: the list.
                else -> asked.shortcut?.let(app.shortcuts::run) == true || commands[asked]?.let { it() } != null
            }
        },
    ) {
        val ui = remember { WindowsPlatformUi(window, notifier, backHandlers) }
        LaunchedEffect(window) {
            notifier.isInFront = { window.isFocused }
            // In the scope of the app, as the screens do it: a look outlives whoever asked for it.
            notifier.look = { app.scope.launch { app.checkReviewRequests() }.join() }
        }
        // Asked to the front: the window comes back, wherever it was.
        LaunchedEffect(raised) {
            if (raised == 0) return@LaunchedEffect
            windowState.isMinimized = false
            window.toFront()
        }
        RevueApp(app, ui, target = null, onTargetOpened = {}, root = { DesktopRoot(app, commands, notifier.target) { notifier.target = null } })
    }
}
