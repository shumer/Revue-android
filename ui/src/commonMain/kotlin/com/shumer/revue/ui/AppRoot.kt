package com.shumer.revue.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.shumer.revue.Account
import com.shumer.revue.Appearance
import com.shumer.revue.CheckRef
import com.shumer.revue.CommitRef
import com.shumer.revue.PullRequestQueue
import com.shumer.revue.PullRequestRef
import com.shumer.revue.ReviewRequests
import com.shumer.revue.UpdateCheck
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where a tap on a notification leads: an account, and a pull request or, without one, the review queue. */
data class OpenTarget(val account: String, val ref: PullRequestRef?)

/**
 * The whole app: the theme, the settings that reach every screen, and the screens. `chrome` is called
 * with the theme in force, so the host can colour what is around the screens (the system bars) to match.
 * `root` is what is drawn inside: the one column of a phone unless the host lays the screens out itself.
 */
@Composable
fun RevueApp(
    app: AppState,
    ui: PlatformUi,
    target: OpenTarget?,
    onTargetOpened: () -> Unit,
    root: @Composable () -> Unit = { AppRoot(app, target, onTargetOpened) },
    // Last, so a host writes it as the trailing block.
    chrome: @Composable (dark: Boolean) -> Unit = {},
) {
    val settings by app.settings.settings.collectAsState()
    val dark = when (settings.appearance) {
        Appearance.SYSTEM -> isSystemInDarkTheme()
        Appearance.LIGHT -> false
        Appearance.DARK -> true
    }
    chrome(dark)
    RevueTheme(dark) {
        CompositionLocalProvider(
            LocalPlatformUi provides ui,
            LocalShortcuts provides app.shortcuts,
            LocalCodeFontSize provides settings.codeFontSize,
            LocalLogFontSize provides settings.effectiveLogFontSize,
            LocalCodeFont provides codeFontFamily(settings.codeFont),
            LocalBothLineNumbers provides settings.showsBothLineNumbers,
        ) {
            root()
        }
    }
}

/** What is opened on top of the queues. */
sealed interface Screen {
    data object AddAccount : Screen
    data class PullRequest(val ref: PullRequestRef) : Screen
    data class Repository(val fullName: String) : Screen
    data class Commit(val ref: CommitRef) : Screen
    data class NewPullRequest(val repository: String) : Screen
    data object Settings : Screen
    data class Check(val ref: CheckRef) : Screen
    data class Release(val repository: String, val id: Long) : Screen
    /** `editing` is null for a new release. */
    data class ReleaseForm(val repository: String, val editing: com.shumer.revue.Release?) : Screen
}

/** The root of a phone: the queues, with the screens opened from them on top, one at a time. */
@Composable
fun AppRoot(app: AppState, target: OpenTarget?, onTargetOpened: () -> Unit) {
    val snapshot by app.accounts.state.collectAsState()
    var stack by remember { mutableStateOf(emptyList<Screen>()) }
    var tab by remember { mutableStateOf(HomeTab.REVIEW) }
    val account = snapshot.selected
    val ui = LocalPlatformUi.current

    // A tapped notification: its account, then its pull request, or the review queue when it stood for several.
    LaunchedEffect(target) {
        if (target == null) return@LaunchedEffect
        if (snapshot.accounts.any { it.id == target.account }) {
            app.accounts.select(target.account)
            tab = HomeTab.REVIEW
            stack = listOfNotNull(target.ref?.let { Screen.PullRequest(it) })
        }
        onTargetOpened()
    }
    BackgroundWork(app)
    // Kept here, above the screens, so a list is where it was after a look at a pull request.
    val listStates = remember(account?.id) { PullRequestQueue.entries.associateWith { LazyListState() } }

    ui.BackHandler(enabled = stack.isNotEmpty()) { stack = stack.dropLast(1) }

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
                    onSettings = { stack = stack + Screen.Settings },
                )
            }
            ScreenStack(app, account, stack, onStack = { stack = it })
        }
    }
}

/**
 * The screens opened on top of a list, the last one shown. Every screen of the stack stays composed, so
 * going back finds one as it was left. A phone draws it over the queues, a wide window in its own column.
 */
@Composable
fun ScreenStack(app: AppState, account: Account, stack: List<Screen>, onStack: (List<Screen>) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        stack.forEachIndexed { index, screen ->
            key(index, screen) {
                Layer(visible = index == stack.lastIndex) {
                    val back = { onStack(stack.take(index)) }
                    when (screen) {
                        Screen.AddAccount -> AddAccountScreen(app, onBack = back, onSaved = { onStack(emptyList()) })
                        is Screen.PullRequest -> PullRequestScreen(
                            app, account, screen.ref, onBack = back,
                            onOpenCommit = { onStack(stack + Screen.Commit(it)) },
                            onOpenCheck = { onStack(stack + Screen.Check(CheckRef(screen.ref.repository, it.id, it.isActionsJob))) },
                        )
                        is Screen.Check -> CheckScreen(app, account, screen.ref, onBack = back)
                        is Screen.Release -> ReleaseScreen(
                            app, account, screen.repository, screen.id, onBack = back,
                            onEdit = { onStack(stack + Screen.ReleaseForm(screen.repository, it)) },
                            onOpenCheck = { onStack(stack + Screen.Check(CheckRef(screen.repository, it.id, it.isActionsJob))) },
                        )
                        is Screen.ReleaseForm -> ReleaseFormScreen(
                            app, account, screen.repository, screen.editing, onBack = back,
                            // A new release opens in place of the form; a changed one is the screen under it, which reads it again.
                            onSaved = { onStack(stack.take(index) + listOfNotNull(Screen.Release(screen.repository, it.id).takeIf { screen.editing == null })) },
                        )
                        is Screen.Repository -> RepositoryScreen(
                            app, account, screen.fullName,
                            onBack = back,
                            onOpenRepository = { onStack(stack + Screen.Repository(it)) },
                            onOpenCommit = { onStack(stack + Screen.Commit(it)) },
                            onOpenPullRequest = { onStack(stack + Screen.PullRequest(it)) },
                            onNewPullRequest = { onStack(stack + Screen.NewPullRequest(screen.fullName)) },
                            onOpenRelease = { onStack(stack + Screen.Release(screen.fullName, it.id)) },
                            onNewRelease = { onStack(stack + Screen.ReleaseForm(screen.fullName, null)) },
                        )
                        is Screen.Commit -> CommitScreen(app, account, screen.ref, onBack = back)
                        Screen.Settings -> SettingsScreen(app, onBack = back)
                        is Screen.NewPullRequest -> NewPullRequestScreen(
                            app, account, screen.repository,
                            onBack = back,
                            // The form gives way to the pull request it made.
                            onCreated = { onStack(stack.take(index) + Screen.PullRequest(it)) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * What the app does by itself while it is open, whatever the layout: looks at the review queues, looks
 * for a newer release, and keeps the background look and the permission for notifications in step with
 * the settings.
 */
@Composable
fun BackgroundWork(app: AppState) {
    val snapshot by app.accounts.state.collectAsState()
    val settings by app.settings.settings.collectAsState()
    val hasAccount = snapshot.selected != null
    val ui = LocalPlatformUi.current
    val owner = LocalLifecycleOwner.current

    // The review queues are looked at while the app is on screen, for the count on the tab and for what is
    // new; in the background the system runs the same look when notifications are on.
    LaunchedEffect(snapshot.accounts.map { it.id }, owner) {
        if (snapshot.accounts.isEmpty()) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                app.scope.launch { app.checkReviewRequests() }.join()
                delay(ReviewRequests.INTERVAL)
            }
        }
    }
    // A newer release is looked for a while after launch and then a few times a day, while the app lives.
    LaunchedEffect(settings.checksForUpdates) {
        if (!settings.checksForUpdates) return@LaunchedEffect
        delay(UpdateCheck.FIRST_CHECK_DELAY)
        while (true) {
            app.scope.launch { app.updates.check() }.join()
            delay(UpdateCheck.INTERVAL)
        }
    }
    LaunchedEffect(settings.notifiesReviewRequests, hasAccount) {
        val wanted = settings.notifiesReviewRequests && hasAccount
        app.platform.notifier.schedule(wanted)
        // Asked once an account is there: before that the question would come out of nowhere.
        if (wanted && !app.platform.notifier.isAllowed) ui.askForNotifications()
    }
}

/** A screen of the stack. A hidden one is measured but not placed: it draws nothing and takes no touches. */
@Composable
fun Layer(visible: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalScreenActive provides visible) {
        Box(
            Modifier.fillMaxSize().layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) { if (visible) placeable.place(0, 0) }
            },
        ) { content() }
    }
}
