package com.shumer.revue.android

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import com.shumer.revue.ui.OpenTarget
import com.shumer.revue.ui.RevueApp

class MainActivity : ComponentActivity() {
    /** What a tapped notification asks to open. The screens take it and clear it. */
    private val target = mutableStateOf<OpenTarget?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Notifications.target(intent)?.let { target.value = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = RevueProcess.app(applicationContext)
        val ui = AndroidPlatformUi(this)
        // Not after a rotation or a return from the background: the notification was answered already.
        if (savedInstanceState == null) target.value = Notifications.target(intent)
        setContent {
            RevueApp(app, ui, target.value, onTargetOpened = { target.value = null }) { dark ->
                // The icons of the system bars have to follow the theme, which can change while the app is open.
                DisposableEffect(dark) {
                    val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                    onDispose {}
                }
            }
        }
    }
}
