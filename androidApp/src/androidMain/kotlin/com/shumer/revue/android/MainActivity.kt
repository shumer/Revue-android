package com.shumer.revue.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.key
import com.shumer.revue.CheckRef
import com.shumer.revue.CommitRef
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
    data class Repository(val fullName: String) : Screen
    data class Commit(val ref: CommitRef) : Screen
    data class NewPullRequest(val repository: String) : Screen
    data class Check(val ref: CheckRef) : Screen
    data class Release(val repository: String, val id: Long) : Screen
    /** `editing` is null for a new release. */
    data class ReleaseForm(val repository: String, val editing: com.shumer.revue.Release?) : Screen
}

@Composable
private fun AppRoot(app: AppState) {
    val snapshot by app.accounts.state.collectAsState()
    var stack by remember { mutableStateOf(emptyList<Screen>()) }
    var tab by remember { mutableStateOf(HomeTab.REVIEW) }
    val account = snapshot.selected
    // Kept here, above the screens, so a list is where it was after a look at a pull request.
    val listStates = remember(account?.id) { PullRequestQueue.entries.associateWith { LazyListState() } }

    BackHandler(enabled = stack.isNotEmpty()) { stack = stack.dropLast(1) }

    if (account == null) {
        AddAccountScreen(app, onBack = null, onSaved = { stack = emptyList() })
        return
    }
    // Every screen of the stack stays composed and only the one on top is shown, so going back finds a
    // screen as it was left: its scroll position, its loaded data, a review being written.
    key(account.id) {
        Box(Modifier.fillMaxSize()) {
            Layer(visible = stack.isEmpty()) {
                QueuesScreen(
                    app = app,
                    snapshot = snapshot,
                    account = account,
                    tab = tab,
                    onTab = { tab = it },
                    listStates = listStates,
                    onOpen = { stack = stack + Screen.PullRequest(it) },
                    onOpenRepository = { stack = stack + Screen.Repository(it) },
                    onAddAccount = { stack = stack + Screen.AddAccount },
                )
            }
            stack.forEachIndexed { index, screen ->
                key(index, screen) {
                    Layer(visible = index == stack.lastIndex) {
                        val back = { stack = stack.take(index) }
                        when (screen) {
                            Screen.AddAccount -> AddAccountScreen(app, onBack = back, onSaved = { stack = emptyList() })
                            is Screen.PullRequest -> PullRequestScreen(
                                app, account, screen.ref, onBack = back,
                                onOpenCommit = { stack = stack + Screen.Commit(it) },
                                onOpenCheck = { stack = stack + Screen.Check(CheckRef(screen.ref.repository, it.id, it.isActionsJob)) },
                            )
                            is Screen.Check -> CheckScreen(app, account, screen.ref, onBack = back)
                            is Screen.Release -> ReleaseScreen(
                                app, account, screen.repository, screen.id, onBack = back,
                                onEdit = { stack = stack + Screen.ReleaseForm(screen.repository, it) },
                                onOpenCheck = { stack = stack + Screen.Check(CheckRef(screen.repository, it.id, it.isActionsJob)) },
                            )
                            is Screen.ReleaseForm -> ReleaseFormScreen(
                                app, account, screen.repository, screen.editing, onBack = back,
                                // A new release opens in place of the form; a changed one is the screen under it, which reads it again.
                                onSaved = { stack = stack.take(index) + listOfNotNull(Screen.Release(screen.repository, it.id).takeIf { screen.editing == null }) },
                            )
                            is Screen.Repository -> RepositoryScreen(
                                app, account, screen.fullName,
                                onBack = back,
                                onOpenCommit = { stack = stack + Screen.Commit(it) },
                                onOpenPullRequest = { stack = stack + Screen.PullRequest(it) },
                                onNewPullRequest = { stack = stack + Screen.NewPullRequest(screen.fullName) },
                                onOpenRelease = { stack = stack + Screen.Release(screen.fullName, it.id) },
                                onNewRelease = { stack = stack + Screen.ReleaseForm(screen.fullName, null) },
                            )
                            is Screen.Commit -> CommitScreen(app, account, screen.ref, onBack = back)
                            is Screen.NewPullRequest -> NewPullRequestScreen(
                                app, account, screen.repository,
                                onBack = back,
                                // The form gives way to the pull request it made.
                                onCreated = { stack = stack.take(index) + Screen.PullRequest(it) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** A screen of the stack. A hidden one is measured but not placed: it draws nothing and takes no touches. */
@Composable
private fun Layer(visible: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalScreenActive provides visible) {
        Box(
            Modifier.fillMaxSize().layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) { if (visible) placeable.place(0, 0) }
            },
        ) { content() }
    }
}
