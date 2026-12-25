package com.shumer.revue.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import com.shumer.revue.ui.AppState
import com.shumer.revue.ui.RevueApp
import kotlinx.coroutines.launch
import org.jetbrains.skia.Image

fun main() = application {
    // The build passes the version in, as `VERSION` states it.
    val platform = remember { WindowsPlatform(appDirectory(), System.getProperty("revue.version") ?: "unknown") }
    val app = remember { AppState(platform) }
    val notifier = platform.notifier
    val backHandlers = remember { BackHandlers() }
    // The icon of the Mac app, so the two are told apart from other apps and not from each other.
    val icon = remember { BitmapPainter(Image.makeFromEncoded(object {}.javaClass.getResource("/icon.png")!!.readBytes()).toComposeImageBitmap()) }
    // The cross of the window hides it and leaves the app next to the clock, where it goes on looking at the
    // review queues. `raised` counts the times the window was asked to the front.
    var isShown by remember { mutableStateOf(true) }
    var raised by remember { mutableStateOf(0) }
    val show: () -> Unit = {
        isShown = true
        raised++
    }
    // Windows shows a notification through an icon next to the clock, so the icon is there while the app runs.
    if (isTraySupported) {
        val tray = rememberTrayState()
        Tray(
            icon,
            state = tray,
            tooltip = "Revue",
            // A click on a notification, or a double click on the icon.
            onAction = {
                notifier.clicked()
                show()
            },
            menu = {
                Item("Open Revue", onClick = show)
                Item("Quit", onClick = ::exitApplication)
            },
        )
        LaunchedEffect(tray) { notifier.toast = Toast { title, text -> tray.sendNotification(Notification(title, text)) } }
    }
    val windowState = rememberWindowState(width = 1400.dp, height = 860.dp)
    Window(
        // Without a place next to the clock a hidden window could not be brought back.
        onCloseRequest = { if (isTraySupported) isShown = false else exitApplication() },
        visible = isShown,
        title = "Revue",
        icon = icon,
        state = windowState,
        // Escape is the way back of a desktop. A field or a dialog that wants the key gets it first.
        onKeyEvent = { it.type == KeyEventType.KeyDown && it.key == Key.Escape && backHandlers.back() },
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
        RevueApp(app, ui, target = null, onTargetOpened = {}, root = { DesktopRoot(app, notifier.target) { notifier.target = null } })
    }
}
