package com.shumer.revue.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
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
    // Windows shows a notification through an icon next to the clock, so the icon is there while the app runs.
    if (isTraySupported) {
        val tray = rememberTrayState()
        Tray(icon, state = tray, tooltip = "Revue", onAction = notifier::clicked)
        LaunchedEffect(tray) { notifier.toast = Toast { title, text -> tray.sendNotification(Notification(title, text)) } }
    }
    val windowState = rememberWindowState(width = 1400.dp, height = 860.dp)
    Window(
        onCloseRequest = ::exitApplication,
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
        // A click on a notification brings the window back, wherever it was.
        LaunchedEffect(notifier.target) {
            if (notifier.target == null) return@LaunchedEffect
            windowState.isMinimized = false
            window.toFront()
        }
        RevueApp(app, ui, target = null, onTargetOpened = {}, root = { DesktopRoot(app, notifier.target) { notifier.target = null } })
    }
}
