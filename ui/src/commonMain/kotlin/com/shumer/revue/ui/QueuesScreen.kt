package com.shumer.revue.ui

import androidx.compose.foundation.background
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.IconButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.shumer.revue.Owner
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.shumer.revue.Account
import com.shumer.revue.AccountSnapshot
import com.shumer.revue.CheckState
import com.shumer.revue.ErrorText
import com.shumer.revue.Loadable
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import com.shumer.revue.PagedStore
import com.shumer.revue.PullRequestQueue
import com.shumer.revue.PullRequestRef
import com.shumer.revue.PullRequestSignals
import com.shumer.revue.PullRequestStatus
import com.shumer.revue.PullRequestSummary
import com.shumer.revue.RelativeTime
import com.shumer.revue.ReviewStanding
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.launch

/** The first screen: the two queues of the account in use, one at a time, switched at the bottom. */
/** What the bar at the bottom of the first screen switches between. */
enum class HomeTab(val title: String, val label: String, val icon: ImageVector, val queue: PullRequestQueue?) {
    REVIEW(PullRequestQueue.REVIEW_REQUESTED.title, "Review", Icons.Default.Notifications, PullRequestQueue.REVIEW_REQUESTED),
    MINE(PullRequestQueue.AUTHORED.title, "Mine", Icons.Default.Person, PullRequestQueue.AUTHORED),
    REPOSITORIES("Repositories", "Repositories", Icons.AutoMirrored.Filled.List, null),
}

@Composable
fun QueuesScreen(
    app: AppState,
    snapshot: AccountSnapshot,
    account: Account,
    tab: HomeTab,
    onTab: (HomeTab) -> Unit,
    listStates: Map<PullRequestQueue, LazyListState>,
    onOpen: (PullRequestRef) -> Unit,
    onOpenRepository: (String) -> Unit,
    onAddAccount: () -> Unit,
    onSettings: () -> Unit,
) {
    var showAccounts by remember { mutableStateOf(false) }
    val waiting by app.reviewRequests.waiting.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tab.title) },
                actions = {
                    // The avatar, not the login: a long login does not fit next to the title. The name is in the list it opens.
                    IconButton(
                        onClick = { showAccounts = true },
                        modifier = Modifier.semantics { contentDescription = "Accounts, signed in as ${account.login}" },
                    ) { Avatar(Owner(account.login, account.avatarUrl), 32.dp) }
                },
            )
        },
        bottomBar = {
            Column {
            UpdateNotice(app)
            NavigationBar {
                for (item in HomeTab.entries) {
                    NavigationBarItem(
                        selected = item == tab,
                        onClick = { onTab(item) },
                        icon = {
                            // How many wait for a review, as of the last look at the queue.
                            val count = waiting[account.id]?.takeIf { item == HomeTab.REVIEW && it.count > 0 }
                            BadgedBox(badge = { if (count != null) Badge { Text(count.text) } }) { Icon(item.icon, contentDescription = null) }
                        },
                        label = { Text(item.label) },
                    )
                }
            }
            }
        },
    ) { padding ->
        val queue = tab.queue
        if (queue == null) {
            RepositoriesList(app, account, onOpenRepository, onOpen, Modifier.fillMaxSize().padding(padding))
        } else {
            QueueList(
                app = app,
                store = app.queue(account, queue),
                queue = queue,
                listState = listStates.getValue(queue),
                onOpen = onOpen,
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        }
    }

    if (showAccounts) {
        AccountSheet(app, snapshot, onDismiss = { showAccounts = false }, onAddAccount = onAddAccount, onSettings = onSettings)
    }
}

/** One queue of pull requests: its rows, pulling to refresh, loading more, and what is shown when it is empty or failed. */
@Composable
fun QueueList(
    app: AppState,
    store: PagedStore<PullRequestSummary>,
    queue: PullRequestQueue,
    listState: LazyListState,
    onOpen: (PullRequestRef) -> Unit,
    modifier: Modifier = Modifier,
    selected: PullRequestRef? = null,
) {
    val state by store.state.collectAsState()
    val now = remember(state.items) { Clock.System.now() }

    // A list seen for the first time loads; one that is already there is read again quietly.
    KeepCurrent(store) { app.scope.launch { if (store.state.value.first is Loadable.Idle) store.reload() else store.refresh() }.join() }

    PullToRefreshBox(
        isRefreshing = state.isReloading,
        onRefresh = { app.scope.launch { store.reload() } },
        modifier = modifier,
    ) {
        // Always a scrolling list, also when there is only a message in it: the pull gesture needs one.
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            pagedItems(
                state = state,
                key = { "${it.ref.repository}#${it.ref.number}" },
                failure = "Could not load the list",
                onReload = { app.scope.launch { store.reload() } },
                onLoadMore = { app.scope.launch { store.loadMore() } },
                empty = { EmptyQueue(queue, Modifier.fillParentMaxSize()) },
            ) { item ->
                PullRequestRow(item, now, selected = item.ref == selected, onClick = { onOpen(item.ref) })
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun EmptyQueue(queue: PullRequestQueue, modifier: Modifier = Modifier) {
    when (queue) {
        PullRequestQueue.REVIEW_REQUESTED -> MessageState(
            title = "Nothing is waiting for your review",
            // SSO hides pull requests without an error, so an empty queue has to say that it can be the reason.
            text = "Pull requests of an organization stay hidden until the token is authorized for its single sign-on.",
            modifier = modifier,
        )
        PullRequestQueue.AUTHORED -> MessageState(
            title = "You have no open pull requests",
            text = "The ones you open show up here, across all repositories.",
            modifier = modifier,
        )
    }
}

/** One pull request of a list: what it is, where, by whom, how it stands, and when it last changed. */
@Composable
fun PullRequestRow(item: PullRequestSummary, now: Instant, showRepository: Boolean = true, selected: Boolean = false, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // The row whose pull request is open next to the list. A phone shows one or the other, so it marks none.
            .then(if (selected) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Avatar(item.author, 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(if (showRepository) "${item.ref.repository} #${item.ref.number}" else "#${item.ref.number}", item.author?.login).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                // Two lines, so a long repository name does not cut the number and the author off.
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            // An open pull request is the usual case and gets no word; the other states do.
            val status = item.status.takeIf { it != PullRequestStatus.OPEN }
            val signals = item.signals
            if (item.labels.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 2.dp)) {
                    // The first three, as on the Mac: a row is not the place for all of them.
                    for (label in item.labels.take(3)) LabelChip(label)
                }
            }
            if (status != null || signals?.hasMarks == true) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    status?.let { StatusLabel(it) }
                    signals?.let { SignalMarks(it) }
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(RelativeTime.describe(item.updatedAt, now), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val PullRequestSignals.hasMarks: Boolean
    get() = checks != null || review != null || comments > 0 || openThreads > 0

/** The checks, the review, the comment count and the open threads of a row, each only when there is one. */
@Composable
private fun SignalMarks(signals: PullRequestSignals) {
    val colors = LocalStateColors.current
    when (signals.checks) {
        CheckState.SUCCESS -> Mark(Icons.Default.Check, "Checks passed", colors.open)
        CheckState.FAILURE -> Mark(Icons.Default.Close, "Checks failed", colors.closed)
        CheckState.PENDING -> Mark(Glyphs.Clock, "Checks running", colors.pending)
        // The rollup of a commit is one of the three above, or there are no checks.
        else -> Unit
    }
    when (signals.review) {
        ReviewStanding.APPROVED -> Mark(null, "Approved", colors.open)
        ReviewStanding.CHANGES_REQUESTED -> Mark(null, "Changes requested", colors.closed)
        ReviewStanding.REVIEW_REQUIRED -> Mark(null, "Review required", MaterialTheme.colorScheme.onSurfaceVariant)
        null -> Unit
    }
    if (signals.comments > 0) Mark(Glyphs.Comment, signals.comments.toString(), MaterialTheme.colorScheme.onSurfaceVariant)
    if (signals.openThreads > 0) Mark(null, "${signals.openThreads} unresolved", colors.pending)
}

@Composable
private fun Mark(icon: ImageVector?, text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = color)
    }
}
