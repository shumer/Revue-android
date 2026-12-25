package com.shumer.revue.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.shumer.revue.Account
import com.shumer.revue.AccountSnapshot
import com.shumer.revue.Appearance
import com.shumer.revue.CheckRef
import com.shumer.revue.Loadable
import com.shumer.revue.Owner
import com.shumer.revue.PagedStore
import com.shumer.revue.PullRequestQueue
import com.shumer.revue.PullRequestRef
import com.shumer.revue.PullRequestSummary
import com.shumer.revue.ReviewRequests
import com.shumer.revue.UpdateCheck
import com.shumer.revue.ui.AccountSheet
import com.shumer.revue.ui.AddAccountScreen
import com.shumer.revue.ui.AppState
import com.shumer.revue.ui.Avatar
import com.shumer.revue.ui.CheckScreen
import com.shumer.revue.ui.CommitScreen
import com.shumer.revue.ui.HomeTab
import com.shumer.revue.ui.KeepCurrent
import com.shumer.revue.ui.LocalBothLineNumbers
import com.shumer.revue.ui.LocalCodeFont
import com.shumer.revue.ui.LocalCodeFontSize
import com.shumer.revue.ui.LocalLogFontSize
import com.shumer.revue.ui.LocalPlatformUi
import com.shumer.revue.ui.LocalScreenActive
import com.shumer.revue.ui.MessageState
import com.shumer.revue.ui.NewPullRequestScreen
import com.shumer.revue.ui.PlatformUi
import com.shumer.revue.ui.PullRequestRow
import com.shumer.revue.ui.PullRequestScreen
import com.shumer.revue.ui.ReleaseFormScreen
import com.shumer.revue.ui.ReleaseScreen
import com.shumer.revue.ui.RepositoriesList
import com.shumer.revue.ui.RepositoryScreen
import com.shumer.revue.ui.RevueTheme
import com.shumer.revue.ui.SettingsScreen
import com.shumer.revue.ui.UpdateNotice
import com.shumer.revue.ui.codeFontFamily
import com.shumer.revue.ui.pagedItems
import kotlin.time.Clock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// The root of a wide window: a side panel, a list, and what was opened from the list next to it. The screens
// are the ones of `ui`. Four things here are copies of what `ui/AppRoot.kt` and `ui/QueuesScreen.kt` keep
// private, and each goes away when `ui` offers it: the theme and the settings of `RevueApp`, the looks that
// run in the background, the list of a queue, and the screens of the stack with their `Layer`.

/** Copy of `RevueApp` of `ui`, with the root of a wide window in place of the one of a phone. */
@Composable
fun DesktopApp(app: AppState, ui: PlatformUi) {
    val settings by app.settings.settings.collectAsState()
    val dark = when (settings.appearance) {
        Appearance.SYSTEM -> isSystemInDarkTheme()
        Appearance.LIGHT -> false
        Appearance.DARK -> true
    }
    RevueTheme(dark) {
        CompositionLocalProvider(
            LocalPlatformUi provides ui,
            LocalCodeFontSize provides settings.codeFontSize,
            LocalLogFontSize provides settings.effectiveLogFontSize,
            LocalCodeFont provides codeFontFamily(settings.codeFont),
            LocalBothLineNumbers provides settings.showsBothLineNumbers,
        ) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { DesktopRoot(app) }
        }
    }
}

@Composable
private fun DesktopRoot(app: AppState) {
    val snapshot by app.accounts.state.collectAsState()
    val account = snapshot.selected
    BackgroundLooks(app, snapshot, account != null)
    if (account == null) {
        AddAccountScreen(app, onBack = null, onSaved = {})
        return
    }
    // Another account has other lists and nothing of the first one open.
    key(account.id) {
        val navigation = remember { Navigation() }
        val listStates = remember { PullRequestQueue.entries.associateWith { LazyListState() } }
        LocalPlatformUi.current.BackHandler(enabled = navigation.stack.isNotEmpty()) { navigation.close(navigation.stack.lastIndex) }
        Row(Modifier.fillMaxSize()) {
            SidePanel(app, snapshot, account, navigation, Modifier.width(230.dp).fillMaxHeight())
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ListColumn(app, account, navigation, listStates, Modifier.width(430.dp).fillMaxHeight())
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (navigation.stack.isEmpty()) {
                    MessageState("Nothing is open", "Choose a pull request or a repository in the list.", Modifier.fillMaxSize())
                }
                Opened(app, account, navigation)
            }
        }
    }
}

@Composable
private fun SidePanel(app: AppState, snapshot: AccountSnapshot, account: Account, navigation: Navigation, modifier: Modifier) {
    var showAccounts by remember { mutableStateOf(false) }
    val waiting by app.reviewRequests.waiting.collectAsState()
    Column(modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SideRow(account.login, selected = false, onClick = { showAccounts = true }) { Avatar(Owner(account.login, account.avatarUrl), 28.dp) }
        HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
        for (tab in HomeTab.entries) {
            // How many wait for a review, as of the last look at the queue.
            val count = waiting[account.id]?.takeIf { tab == HomeTab.REVIEW && it.count > 0 }?.text
            SideRow(tab.title, selected = tab == navigation.tab, badge = count, onClick = { navigation.tab = tab }) { SideIcon(tab.icon) }
        }
        Spacer(Modifier.weight(1f))
        UpdateNotice(app)
        SideRow("Settings", selected = navigation.stack.lastOrNull() == Screen.Settings, onClick = { navigation.show(Screen.Settings) }) {
            SideIcon(Icons.Default.Settings)
        }
    }
    if (showAccounts) {
        AccountSheet(
            app, snapshot,
            onDismiss = { showAccounts = false },
            onAddAccount = { navigation.show(Screen.AddAccount) },
            onSettings = { navigation.show(Screen.Settings) },
        )
    }
}

@Composable
private fun SideIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SideRow(title: String, selected: Boolean, onClick: () -> Unit, badge: String? = null, icon: @Composable () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.background)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        icon()
        Text(
            title, Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        badge?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
    }
}

@Composable
private fun ListColumn(
    app: AppState,
    account: Account,
    navigation: Navigation,
    listStates: Map<PullRequestQueue, LazyListState>,
    modifier: Modifier,
) {
    val tab = navigation.tab
    val queue = tab.queue
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tab.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            // A mouse has no pull gesture, so reading the list again is a button.
            if (queue != null) {
                val store = app.queue(account, queue)
                IconButton(onClick = { app.scope.launch { store.reload() } }) { Icon(Icons.Default.Refresh, contentDescription = "Reload the list") }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (queue == null) {
            RepositoriesList(
                app, account,
                onOpen = { navigation.show(Screen.Repository(it)) },
                onOpenPullRequest = { navigation.show(Screen.PullRequest(it)) },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            // Keyed, so each queue keeps its own state and its own look that keeps it current.
            key(queue) {
                QueueList(app, app.queue(account, queue), queue, listStates.getValue(queue), onOpen = { navigation.show(Screen.PullRequest(it)) })
            }
        }
    }
}

/** Copy of the private `QueueList` of `ui`, without the pull gesture a mouse does not have. */
@Composable
private fun QueueList(
    app: AppState,
    store: PagedStore<PullRequestSummary>,
    queue: PullRequestQueue,
    listState: LazyListState,
    onOpen: (PullRequestRef) -> Unit,
) {
    val state by store.state.collectAsState()
    val now = remember(state.items) { Clock.System.now() }

    // A list seen for the first time loads; one that is already there is read again quietly.
    KeepCurrent(store) { app.scope.launch { if (store.state.value.first is Loadable.Idle) store.reload() else store.refresh() }.join() }

    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        pagedItems(
            state = state,
            key = { "${it.ref.repository}#${it.ref.number}" },
            failure = "Could not load the list",
            onReload = { app.scope.launch { store.reload() } },
            onLoadMore = { app.scope.launch { store.loadMore() } },
            empty = {
                MessageState(
                    title = if (queue == PullRequestQueue.REVIEW_REQUESTED) "Nothing is waiting for your review" else "You have no open pull requests",
                    // SSO hides pull requests without an error, so an empty queue has to say that it can be the reason.
                    text = "Pull requests of an organization stay hidden until the token is authorized for its single sign-on.",
                    modifier = Modifier.fillParentMaxSize(),
                )
            },
        ) { item ->
            PullRequestRow(item, now, onClick = { onOpen(item.ref) })
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/**
 * Copy of the stack of screens of `AppRoot` of `ui`, drawn in the right part of the window. Every screen
 * stays composed and only the one on top is shown, so going back finds a screen as it was left.
 */
@Composable
private fun Opened(app: AppState, account: Account, navigation: Navigation) {
    navigation.stack.forEachIndexed { index, screen ->
        key(index, screen) {
            Layer(visible = index == navigation.stack.lastIndex) {
                val back = { navigation.close(index) }
                when (screen) {
                    Screen.AddAccount -> AddAccountScreen(app, onBack = back, onSaved = { navigation.close(0) })
                    is Screen.PullRequest -> PullRequestScreen(
                        app, account, screen.ref, onBack = back,
                        onOpenCommit = { navigation.push(Screen.Commit(it)) },
                        onOpenCheck = { navigation.push(Screen.Check(CheckRef(screen.ref.repository, it.id, it.isActionsJob))) },
                    )
                    is Screen.Check -> CheckScreen(app, account, screen.ref, onBack = back)
                    is Screen.Release -> ReleaseScreen(
                        app, account, screen.repository, screen.id, onBack = back,
                        onEdit = { navigation.push(Screen.ReleaseForm(screen.repository, it)) },
                        onOpenCheck = { navigation.push(Screen.Check(CheckRef(screen.repository, it.id, it.isActionsJob))) },
                    )
                    is Screen.ReleaseForm -> ReleaseFormScreen(
                        app, account, screen.repository, screen.editing, onBack = back,
                        // A new release opens in place of the form; a changed one is the screen under it, which reads it again.
                        onSaved = { navigation.replace(index, Screen.Release(screen.repository, it.id).takeIf { screen.editing == null }) },
                    )
                    is Screen.Repository -> RepositoryScreen(
                        app, account, screen.fullName,
                        onBack = back,
                        onOpenRepository = { navigation.push(Screen.Repository(it)) },
                        onOpenCommit = { navigation.push(Screen.Commit(it)) },
                        onOpenPullRequest = { navigation.push(Screen.PullRequest(it)) },
                        onNewPullRequest = { navigation.push(Screen.NewPullRequest(screen.fullName)) },
                        onOpenRelease = { navigation.push(Screen.Release(screen.fullName, it.id)) },
                        onNewRelease = { navigation.push(Screen.ReleaseForm(screen.fullName, null)) },
                    )
                    is Screen.Commit -> CommitScreen(app, account, screen.ref, onBack = back)
                    Screen.Settings -> SettingsScreen(app, onBack = back)
                    is Screen.NewPullRequest -> NewPullRequestScreen(
                        app, account, screen.repository,
                        onBack = back,
                        // The form gives way to the pull request it made.
                        onCreated = { navigation.replace(index, Screen.PullRequest(it)) },
                    )
                }
            }
        }
    }
}

/** Copy of `Layer` of `ui`. A hidden screen is measured but not placed: it draws nothing and takes no clicks. */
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

/** Copy of the looks `AppRoot` of `ui` runs while the app lives: the review queues and a newer release. */
@Composable
private fun BackgroundLooks(app: AppState, snapshot: AccountSnapshot, hasAccount: Boolean) {
    val settings by app.settings.settings.collectAsState()
    val ui = LocalPlatformUi.current
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(snapshot.accounts.map { it.id }, owner) {
        if (snapshot.accounts.isEmpty()) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                app.scope.launch { app.checkReviewRequests() }.join()
                delay(ReviewRequests.INTERVAL)
            }
        }
    }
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
        if (wanted && !app.platform.notifier.isAllowed) ui.askForNotifications()
    }
}
