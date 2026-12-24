package com.shumer.revue.android

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.shumer.revue.PullRequestQueue
import com.shumer.revue.PullRequestRef

class MainActivity : ComponentActivity() {
    private lateinit var app: AppState

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = AppState(applicationContext)
        setContent {
            val dark = isSystemInDarkTheme()
            // The icons of the system bars have to follow the theme, which can change while the app is open.
            DisposableEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            RevueTheme(dark) { AppRoot(app) }
        }
    }

    override fun onDestroy() {
        app.close()
        super.onDestroy()
    }
}

/** What is opened on top of the queues. */
private sealed interface Screen {
    data object AddAccount : Screen
    data class PullRequest(val ref: PullRequestRef) : Screen
}

@Composable
private fun AppRoot(app: AppState) {
    val snapshot by app.accounts.state.collectAsState()
    var stack by remember { mutableStateOf(emptyList<Screen>()) }
    var queue by remember { mutableStateOf(PullRequestQueue.REVIEW_REQUESTED) }
    val account = snapshot.selected
    // Kept here, above the screens, so a list is where it was after a look at a pull request.
    val listStates = remember(account?.id) { PullRequestQueue.entries.associateWith { LazyListState() } }

    BackHandler(enabled = stack.isNotEmpty()) { stack = stack.dropLast(1) }

    val top = stack.lastOrNull()
    when {
        account == null || top is Screen.AddAccount -> AddAccountScreen(
            app = app,
            onBack = if (account != null) ({ stack = stack.dropLast(1) }) else null,
            onSaved = { stack = emptyList() },
        )
        top is Screen.PullRequest -> PullRequestScreen(app, account, top.ref, onBack = { stack = stack.dropLast(1) })
        else -> QueuesScreen(
            app = app,
            snapshot = snapshot,
            account = account,
            queue = queue,
            onQueue = { queue = it },
            listStates = listStates,
            onOpen = { stack = stack + Screen.PullRequest(it) },
            onAddAccount = { stack = stack + Screen.AddAccount },
        )
    }
}
