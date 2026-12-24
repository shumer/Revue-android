package com.shumer.revue.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shumer.revue.Account
import com.shumer.revue.CheckSummary
import com.shumer.revue.ErrorText
import com.shumer.revue.Loadable
import com.shumer.revue.Polling
import com.shumer.revue.PullRequest
import com.shumer.revue.PullRequestBody
import com.shumer.revue.PullRequestRef
import com.shumer.revue.PullRequestState
import com.shumer.revue.PullRequestStatus
import com.shumer.revue.PullRequestStore
import com.shumer.revue.RelativeTime
import com.shumer.revue.TimelineItem
import com.shumer.revue.valueOrNull
import kotlin.time.Clock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How many list items stand before the conversation. "Show the first" counts from here. */
private const val ITEMS_BEFORE_TIMELINE = 4

/** A pull request in full: what it is, who reviews it, the conversation with its threads, the checks, and merging. */
@Composable
fun PullRequestScreen(app: AppState, account: Account, ref: PullRequestRef, onBack: () -> Unit) {
    // The client needs the token of the account, and reading it can fail.
    val created = remember(ref, account.id) { runCatching { PullRequestStore(ref, app.accounts.client(account)) } }
    val store = created.getOrNull()
    val state by (store?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(PullRequestState()) }).collectAsState()
    val act: Act = { change -> store?.let { app.scope.launch { it.change() } } }
    val uriHandler = LocalUriHandler.current
    var menu by remember { mutableStateOf(false) }

    LaunchedEffect(store) {
        act { load() }
        // Running checks and an awaited Copilot review are looked at again for as long as the screen is open.
        while (true) {
            delay(Polling.CHECKS_INTERVAL)
            store?.let {
                app.scope.launch {
                    it.refreshRunningChecks()
                    it.refreshAwaitedCopilot()
                }.join()
            }
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("${ref.repository} #${ref.number}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                    actions = {
                        IconButton(onClick = { act { load() } }) { Icon(Icons.Default.Refresh, contentDescription = "Reload") }
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Open on GitHub") },
                                enabled = state.pullRequest is Loadable.Loaded,
                                onClick = {
                                    menu = false
                                    uriHandler.openWeb(state.pullRequest.valueOrNull?.htmlUrl)
                                },
                            )
                        }
                    },
                )
                if (state.isSending) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
    ) { padding ->
        val body = Modifier.fillMaxSize().padding(padding)
        val failure = created.exceptionOrNull() ?: (state.pullRequest as? Loadable.Failed)?.error
        val pullRequest = state.pullRequest.valueOrNull
        when {
            failure != null -> MessageState(
                title = "Could not load the pull request",
                text = ErrorText.describe(failure),
                action = "Try again".takeIf { store != null },
                onAction = { act { load() } },
                modifier = body,
            )
            pullRequest == null || store == null -> Box(body, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> PullRequestContent(state, pullRequest, store, act, body.imePadding())
        }
    }

    state.actionError?.let { error ->
        AlertDialog(
            onDismissRequest = { store?.clearActionError() },
            title = { Text("GitHub did not take the change") },
            text = { Text(ErrorText.describe(error)) },
            confirmButton = { TextButton(onClick = { store?.clearActionError() }) { Text("OK") } },
        )
    }
}

@Composable
private fun PullRequestContent(state: PullRequestState, pullRequest: PullRequest, store: PullRequestStore, act: Act, modifier: Modifier) {
    val listState = rememberLazyListState()
    val scroll = rememberCoroutineScope()
    val now = remember(state) { Clock.System.now() }
    val timeline = state.timeline
    val isOpen = pullRequest.status == PullRequestStatus.OPEN || pullRequest.status == PullRequestStatus.DRAFT
    val threadActions = ThreadActions(
        isSending = state.isSending,
        reply = { text, thread, done -> act { if (reply(text, thread)) done() } },
        setResolved = { resolved, thread -> act { setResolved(resolved, thread) } },
    )

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") { Header(state, pullRequest, now) }
        item(key = "open-threads") {
            val open = state.openThreads
            if (open.isNotEmpty() && timeline != null) {
                // Where the first of them is: under its review, or among the threads listed after the conversation.
                val under = timeline.indexOfFirst { it is TimelineItem.Entry && it.entry.reviewId == open.first().reviewId && it.entry.reviewId != null }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(12.dp)).padding(start = 12.dp),
                ) {
                    Text(
                        if (open.size == 1) "1 unresolved thread" else "${open.size} unresolved threads",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        scroll.launch { listState.animateScrollToItem(ITEMS_BEFORE_TIMELINE + if (under >= 0) under else timeline.size) }
                    }) { Text("Show the first") }
                }
            }
        }
        item(key = "reviewers") { if (isOpen) ReviewersSection(state, pullRequest, store, act) }
        item(key = "description") {
            val body = PullRequestBody.withoutRepeatedTitle(pullRequest.body.orEmpty(), pullRequest.title).trim()
            if (body.isEmpty()) {
                Text("No description.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                MarkdownText(body)
            }
        }

        when (val conversation = state.conversation) {
            Loadable.Idle, Loadable.Loading -> item(key = "conversation-loading") {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            is Loadable.Failed -> item(key = "conversation-failed") {
                PartFailed("The conversation could not be loaded. ${ErrorText.describe(conversation.error)}") { act { loadConversation() } }
            }
            is Loadable.Loaded -> {
                items(timeline.orEmpty(), key = { it.id }) { item ->
                    when (item) {
                        is TimelineItem.Entry -> EntryCard(item.entry, item.entry.reviewId?.let { state.threads(it) }.orEmpty(), now, threadActions)
                        is TimelineItem.Commits -> CommitsBlock(item.commits)
                        is TimelineItem.Event -> EventLine(item.event, now)
                    }
                }
                item(key = "loose-threads") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        (state.threads as? Loadable.Failed)?.let {
                            PartFailed("The threads on lines could not be loaded. ${ErrorText.describe(it.error)}") { act { loadThreads() } }
                        }
                        if (state.looseThreads.isNotEmpty()) {
                            Section("Other threads") {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 4.dp)) {
                                    for (thread in state.looseThreads) ThreadCard(thread, now, threadActions)
                                }
                            }
                        }
                        if (conversation.value.isCut) {
                            Text(
                                "This conversation is longer than what is shown here. The rest is on GitHub.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        item(key = "checks") { ChecksSection(state.checks) }
        item(key = "merge") { MergeSection(state, pullRequest, store, act) }
        item(key = "comment") { CommentBox(state, act) }
    }
}

/** A part of the screen that failed on its own, with the way to ask for it again. */
@Composable
private fun PartFailed(text: String, onRetry: () -> Unit) {
    Column {
        ErrorNotice(text)
        TextButton(onClick = onRetry) { Text("Try again") }
    }
}

@Composable
private fun Header(state: PullRequestState, pullRequest: PullRequest, now: kotlin.time.Instant) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SelectionContainer { Text(pullRequest.title, style = MaterialTheme.typography.headlineSmall) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusLabel(pullRequest.status)
            Avatar(pullRequest.user, 22.dp)
            Text(
                listOfNotNull(pullRequest.user?.login, "updated ${RelativeTime.describe(pullRequest.updatedAt, now)}").joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // The label names the fork when the branch lives in one.
            BranchName(pullRequest.head.label ?: pullRequest.head.ref)
            Text("into", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterVertically))
            BranchName(pullRequest.base.ref)
        }
        val checks = state.checks.valueOrNull?.let(CheckSummary::of)?.counts
        listOfNotNull(changeSummary(pullRequest), checks?.let { "checks: $it" }).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (pullRequest.labels.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (label in pullRequest.labels) LabelChip(label)
            }
        }
    }
}

@Composable
private fun BranchName(name: String) {
    Text(
        name,
        style = MaterialTheme.typography.bodyMedium,
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** "3 commits, 4 files, +10 -2", with the parts GitHub did not send left out. */
private fun changeSummary(pullRequest: PullRequest): String? {
    fun counted(count: Int?, one: String, many: String) = count?.let { "$it ${if (it == 1) one else many}" }
    val lines = if (pullRequest.additions != null && pullRequest.deletions != null) "+${pullRequest.additions} -${pullRequest.deletions}" else null
    return listOfNotNull(counted(pullRequest.commits, "commit", "commits"), counted(pullRequest.changedFiles, "file", "files"), lines)
        .joinToString(", ")
        .ifEmpty { null }
}

/** A comment on the pull request as a whole, and the way to a review. */
@Composable
private fun CommentBox(state: PullRequestState, act: Act) {
    var text by remember { mutableStateOf("") }
    var reviewing by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 16.dp)) {
        OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Add a comment") }, minLines = 3, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                // The text stays in the field when GitHub refuses.
                onClick = { act { if (comment(text)) text = "" } },
                enabled = text.isNotBlank() && !state.isSending,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text("Comment") }
            OutlinedButton(onClick = { reviewing = true }, enabled = !state.isSending, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Review...") }
        }
    }
    if (reviewing) ReviewSheet(state, act, onDismiss = { reviewing = false })
}
