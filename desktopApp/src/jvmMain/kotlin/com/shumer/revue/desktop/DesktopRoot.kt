package com.shumer.revue.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.shumer.revue.Account
import com.shumer.revue.AccountSnapshot
import com.shumer.revue.Owner
import com.shumer.revue.PullRequestQueue
import com.shumer.revue.ui.AccountList
import com.shumer.revue.ui.AddAccountScreen
import com.shumer.revue.ui.AppState
import com.shumer.revue.ui.Avatar
import com.shumer.revue.ui.BackgroundWork
import com.shumer.revue.ui.HomeTab
import com.shumer.revue.ui.LocalLeavesByArrow
import com.shumer.revue.ui.LocalPlatformUi
import com.shumer.revue.ui.MessageState
import com.shumer.revue.ui.OpenTarget
import com.shumer.revue.ui.QueueList
import com.shumer.revue.ui.RepositoriesList
import com.shumer.revue.ui.Screen
import com.shumer.revue.ui.ScreenStack
import com.shumer.revue.ui.UpdateNotice
import kotlinx.coroutines.launch

/** How much smaller everything is drawn than on a phone: its sizes are for a finger, and a mouse is finer. */
private const val DESKTOP_SCALE = 0.88f

/**
 * The root of a wide window, given to `RevueApp` in place of the one of a phone: a side panel, the list
 * chosen there, and next to it what was opened from the list. The lists and the screens are the ones of `ui`.
 */
@Composable
fun DesktopRoot(app: AppState, commands: MutableMap<Command, () -> Unit>, target: OpenTarget?, onTargetOpened: () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density * DESKTOP_SCALE, density.fontScale)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Columns(app, commands, target, onTargetOpened) }
    }
}

@Composable
private fun Columns(app: AppState, commands: MutableMap<Command, () -> Unit>, target: OpenTarget?, onTargetOpened: () -> Unit) {
    val snapshot by app.accounts.state.collectAsState()
    val account = snapshot.selected
    BackgroundWork(app)
    // A clicked notification names an account. Its pull request opens below, once that account is the chosen one.
    LaunchedEffect(target) {
        if (target == null) return@LaunchedEffect
        if (snapshot.accounts.any { it.id == target.account }) app.accounts.select(target.account) else onTargetOpened()
    }
    if (account == null) {
        AddAccountScreen(app, onBack = null, onSaved = {})
        return
    }
    // Another account has other lists and nothing of the first one open.
    key(account.id) {
        val navigation = remember { Navigation() }
        LaunchedEffect(target) {
            if (target?.account != account.id) return@LaunchedEffect
            navigation.open(target.ref)
            onTargetOpened()
        }
        val listStates = remember { PullRequestQueue.entries.associateWith { LazyListState() } }
        LocalPlatformUi.current.BackHandler(enabled = navigation.stack.isNotEmpty()) { navigation.back() }
        // The keys act on the account on show: its list and its right part.
        DisposableEffect(navigation) {
            commands[Command.RELOAD] = { navigation.tab.queue?.let { app.scope.launch { app.queue(account, it).reload() } } }
            commands[Command.SETTINGS] = { navigation.show(Screen.Settings) }
            onDispose { commands.clear() }
        }
        Row(Modifier.fillMaxSize()) {
            SidePanel(app, snapshot, account, navigation, Modifier.width(240.dp).fillMaxHeight())
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ListColumn(app, account, navigation, listStates, Modifier.width(440.dp).fillMaxHeight())
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (navigation.stack.isEmpty()) {
                    MessageState("Nothing is open", "Choose a pull request or a repository in the list.", Modifier.fillMaxSize())
                }
                // The first screen came from the list, which is still on show, so it has no arrow to leave by.
                CompositionLocalProvider(LocalLeavesByArrow provides (navigation.stack.size > 1)) {
                    ScreenStack(app, account, navigation.stack, onStack = { navigation.stack = it })
                }
            }
        }
    }
}

@Composable
private fun SidePanel(app: AppState, snapshot: AccountSnapshot, account: Account, navigation: Navigation, modifier: Modifier) {
    var showAccounts by remember { mutableStateOf(false) }
    val waiting by app.reviewRequests.waiting.collectAsState()
    Column(modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Box {
            SideRow(account.login, selected = false, onClick = { showAccounts = true }) { Avatar(Owner(account.login, account.avatarUrl), 28.dp) }
            DropdownMenu(expanded = showAccounts, onDismissRequest = { showAccounts = false }) {
                AccountList(
                    app, snapshot,
                    onPicked = { showAccounts = false },
                    onAddAccount = {
                        showAccounts = false
                        navigation.show(Screen.AddAccount)
                    },
                    // The settings have their own row in this panel.
                    onSettings = null,
                    modifier = Modifier.width(360.dp),
                )
            }
        }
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
                QueueList(
                    app, app.queue(account, queue), queue, listStates.getValue(queue),
                    onOpen = { navigation.show(Screen.PullRequest(it)) },
                    selected = navigation.openedFromList,
                )
            }
        }
    }
}
