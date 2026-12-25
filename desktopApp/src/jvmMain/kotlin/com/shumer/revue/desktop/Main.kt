package com.shumer.revue.desktop

import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.shumer.revue.ui.AppState
import com.shumer.revue.ui.RevueApp

fun main() = application {
    // The build passes the version in, as `VERSION` states it.
    val app = remember { AppState(WindowsPlatform(appDirectory(), System.getProperty("revue.version") ?: "unknown")) }
    val backHandlers = remember { BackHandlers() }
    Window(
        onCloseRequest = ::exitApplication,
        title = "Revue",
        state = rememberWindowState(width = 1400.dp, height = 860.dp),
        // Escape is the way back of a desktop. A field or a dialog that wants the key gets it first.
        onKeyEvent = { it.type == KeyEventType.KeyDown && it.key == Key.Escape && backHandlers.back() },
    ) {
        val ui = remember { WindowsPlatformUi(window, app.platform.notifier, backHandlers) }
        // Nothing opens the app at a pull request yet: that comes with the notifications of Windows.
        RevueApp(app, ui, target = null, onTargetOpened = {}, root = { DesktopRoot(app) })
    }
}
