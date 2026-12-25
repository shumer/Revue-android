package com.shumer.revue.ui

import com.shumer.revue.Shortcut
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shumer.revue.RowKeys
import com.shumer.revue.Account
import com.shumer.revue.CommitDetail
import com.shumer.revue.CommitRef
import com.shumer.revue.CommitState
import com.shumer.revue.CommitStore
import com.shumer.revue.ErrorText
import com.shumer.revue.Loadable
import com.shumer.revue.PullRequestState
import com.shumer.revue.RelativeTime
import com.shumer.revue.shownName
import com.shumer.revue.valueOrNull
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** One commit: what it says, who made it, the files it changed and the diff of each. Read-only: a commit takes no comments here. */
@Composable
fun CommitScreen(app: AppState, account: Account, ref: CommitRef, onBack: () -> Unit) {
    val created = remember(ref, account.id) { runCatching { CommitStore(ref, app.accounts.client(account)) } }
    val store = created.getOrNull()
    val state by (store?.state ?: remember { MutableStateFlow(CommitState()) }).collectAsState()
    val reload: () -> Unit = { store?.let { app.scope.launch { it.load() } } }
    val uriHandler = LocalUriHandler.current
    var menu by remember { mutableStateOf(false) }
    var openPath by remember(ref) { mutableStateOf<String?>(null) }
    val openFile = state.files.firstOrNull { it.path == openPath }
    val listState = rememberLazyListState()

    LaunchedEffect(store) { reload() }
    ScreenBackHandler { if (openFile != null) openPath = null else onBack() }
    OnShortcut(Shortcut.RELOAD, action = reload)
    OnShortcut(Shortcut.OPEN_ON_GITHUB, enabled = state.commit.valueOrNull != null) { uriHandler.openWeb(state.commit.valueOrNull?.htmlUrl) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(openFile?.name ?: "Commit ${ref.sha.take(7)}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    BackButton({ if (openFile != null) openPath = null else onBack() }, isInside = openFile != null)
                },
                actions = {
                    IconButton(onClick = reload) { Icon(Icons.Default.Refresh, contentDescription = "Reload") }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Open on GitHub") },
                            enabled = state.commit is Loadable.Loaded,
                            onClick = {
                                menu = false
                                uriHandler.openWeb(state.commit.valueOrNull?.htmlUrl)
                            },
                        )
                    }
                },
            )
        },
    ) { padding ->
        val body = Modifier.fillMaxSize().padding(padding)
        val failure = created.exceptionOrNull() ?: (state.commit as? Loadable.Failed)?.error
        val commit = state.commit.valueOrNull
        when {
            failure != null -> MessageState("Could not load the commit", ErrorText.describe(failure), body, action = "Try again".takeIf { store != null }, onAction = reload)
            commit == null -> Box(body, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            openFile != null -> FileDiff(
                file = openFile,
                state = remember { PullRequestState() },
                now = remember { Clock.System.now() },
                actions = remember { ThreadActions(false, { _, _, _ -> }, { _, _ -> }) },
                onAddPending = null,
                onRemovePending = {},
                modifier = body,
            )
            else -> LazyColumn(state = listState, modifier = body) {
                item(key = RowKeys.HEADER) { CommitHeader(commit) }
                if (state.files.isEmpty()) {
                    item { Text("This commit changes no files.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
                }
                items(state.files, key = { RowKeys.path(it.path) }) { file ->
                    FileRow(file, onClick = { openPath = file.path })
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                if (state.filesTruncated) {
                    item {
                        Text(
                            "GitHub sends the first ${CommitStore.FILE_LIMIT} files of a commit. The rest is on GitHub.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CommitHeader(commit: CommitDetail) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val colors = LocalStateColors.current
    val now = remember(commit) { Clock.System.now() }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SelectionContainer { Text(commit.title, style = MaterialTheme.typography.titleLarge) }
        if (commit.body.isNotEmpty()) SelectionContainer { Text(commit.body, style = MaterialTheme.typography.bodyMedium) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Avatar(commit.author, 22.dp)
            val date = commit.commit.author?.date
            Text(
                listOfNotNull(
                    commit.author?.shownName ?: commit.commit.author?.name ?: "Unknown",
                    // The exact time as well: a phone has no hover to ask for it.
                    date?.let { "${RelativeTime.describe(it, now)} ago" },
                    date?.toString()?.replace("T", " ")?.removeSuffix("Z")?.let { "$it UTC" },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = muted,
            )
        }
        SelectionContainer { Text(commit.sha, style = MaterialTheme.typography.bodySmall, fontFamily = LocalCodeFont.current, color = muted) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            commit.stats?.let {
                Text("+${it.additions}", style = MaterialTheme.typography.labelLarge, color = colors.open)
                Text("-${it.deletions}", style = MaterialTheme.typography.labelLarge, color = colors.closed)
            }
            if (commit.isMerge) Text("Merge commit", style = MaterialTheme.typography.labelLarge, color = muted)
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}
