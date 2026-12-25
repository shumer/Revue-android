package com.shumer.revue.ui

import androidx.compose.runtime.key
import com.shumer.revue.Shortcut
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.shumer.revue.RowKeys
import com.shumer.revue.Account
import com.shumer.revue.BlameLayout
import com.shumer.revue.BlameLine
import com.shumer.revue.BrowserState
import com.shumer.revue.CodeHighlight
import com.shumer.revue.CodeSpan
import com.shumer.revue.CodeToken
import com.shumer.revue.CommitRef
import com.shumer.revue.CommitSummary
import com.shumer.revue.ErrorText
import com.shumer.revue.FileContent
import com.shumer.revue.FileNode
import com.shumer.revue.FileTree
import com.shumer.revue.GitHubClient
import com.shumer.revue.Loadable
import com.shumer.revue.PagedStore
import com.shumer.revue.PullRequestFilter
import com.shumer.revue.PullRequestRef
import com.shumer.revue.RelativeTime
import com.shumer.revue.Release
import com.shumer.revue.RepositoryBrowser
import com.shumer.revue.pullRequests
import com.shumer.revue.shownName
import com.shumer.revue.valueOrNull
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private enum class RepositoryTab(val title: String) { CODE("Code"), COMMITS("Commits"), PULLS("Pull requests"), RELEASES("Releases") }

private enum class FileViewKind(val title: String) { SOURCE("Source"), BLAME("Blame"), HISTORY("History") }

/** One repository: its code on a branch, the history of that branch, and its pull requests. */
@Composable
fun RepositoryScreen(
    app: AppState,
    account: Account,
    fullName: String,
    onBack: () -> Unit,
    onOpenRepository: (String) -> Unit,
    onOpenCommit: (CommitRef) -> Unit,
    onOpenPullRequest: (PullRequestRef) -> Unit,
    onNewPullRequest: () -> Unit,
    onOpenRelease: (Release) -> Unit,
    onNewRelease: () -> Unit,
) {
    // The client needs the token of the account, and reading it can fail.
    val created = remember(fullName, account.id) { runCatching { app.accounts.client(account).let { it to RepositoryBrowser(fullName, it) } } }
    val client = created.getOrNull()?.first
    val browser = created.getOrNull()?.second
    val state by (browser?.state ?: remember { MutableStateFlow(BrowserState()) }).collectAsState()
    val act: (suspend RepositoryBrowser.() -> Unit) -> Unit = { change -> browser?.let { app.scope.launch { it.change() } } }
    val uriHandler = LocalUriHandler.current
    var tab by remember { mutableStateOf(RepositoryTab.CODE) }
    var folder by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val stars = remember(account.id) { runCatching { app.repositories(account) }.getOrNull() }
    val starState = stars?.state?.collectAsState()
    val repository = state.repository.valueOrNull

    LaunchedEffect(browser) {
        act { load() }
        act { loadBranches() }
    }
    fun back() {
        when {
            tab == RepositoryTab.CODE && state.filePath != null -> act { open(null) }
            tab == RepositoryTab.CODE && folder.isNotEmpty() -> folder = folder.substringBeforeLast('/', "")
            else -> onBack()
        }
    }
    ScreenBackHandler { back() }
    OnShortcut(Shortcut.RELOAD) { act { load() } }
    OnShortcut(Shortcut.OPEN_ON_GITHUB, enabled = browser != null) { uriHandler.openWeb(browser?.webUrl(state.filePath ?: folder.ifEmpty { null })) }
    // The tabs in the order they stand in.
    for ((index, shortcut) in listOf(Shortcut.TAB_1, Shortcut.TAB_2, Shortcut.TAB_3, Shortcut.TAB_4).withIndex()) {
        key(shortcut) { OnShortcut(shortcut) { tab = RepositoryTab.entries[index] } }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(fullName.substringAfter('/'), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(::back, isInside = tab == RepositoryTab.CODE && (state.filePath != null || folder.isNotEmpty())) },
                actions = {
                    if (repository != null && stars != null) {
                        val starred = starState?.value?.starred.orEmpty().any { it.id == repository.id }
                        IconButton(onClick = { stars.toggleStar(repository) }) {
                            Icon(
                                Icons.Default.Star,
                                contentDescription = if (starred) "Remove the star" else "Star",
                                tint = if (starred) LocalStateColors.current.pending else MaterialTheme.colorScheme.outlineVariant,
                            )
                        }
                    }
                    IconButton(onClick = { act { load() } }) { Icon(Icons.Default.Refresh, contentDescription = "Reload") }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Open on GitHub") },
                            enabled = repository != null,
                            onClick = {
                                menu = false
                                uriHandler.openWeb(browser?.webUrl(state.filePath ?: folder.ifEmpty { null }))
                            },
                        )
                    }
                },
            )
        },
    ) { padding ->
        val body = Modifier.fillMaxSize().padding(padding)
        val failure = created.exceptionOrNull() ?: (state.repository as? Loadable.Failed)?.error
        when {
            failure != null -> MessageState("Could not load the repository", ErrorText.describe(failure), body, action = "Try again".takeIf { browser != null }) { act { load() } }
            repository == null || browser == null || client == null -> Box(body, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> Column(body) {
                Text(fullName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
                // A fork looks like its original in every list, so it says what it is and leads there.
                repository.parent?.let { parent ->
                    Text(
                        "Fork of ${parent.fullName}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { onOpenRepository(parent.fullName) }.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                // The branch on screen; Code and Commits follow it. The first 100 branches are offered.
                Picker(
                    label = "Branch",
                    value = state.ref,
                    options = state.branches.map { it.name }.ifEmpty { listOf(state.ref) },
                    name = { it },
                    onPick = { act { select(it) } },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                // Four titles do not fit the width of a phone, so the row scrolls.
                ScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 8.dp) {
                    for (item in RepositoryTab.entries) {
                        Tab(selected = item == tab, onClick = { tab = item }, text = { Text(item.title, maxLines = 1) })
                    }
                }
                when (tab) {
                    RepositoryTab.CODE -> CodeTab(app, browser, state, folder, { folder = it }, onOpenCommit)
                    RepositoryTab.COMMITS -> key(state.ref) {
                        CommitList(app, remember { browser.history() }) { onOpenCommit(CommitRef(fullName, it)) }
                    }
                    RepositoryTab.PULLS -> PullRequestsTab(app, client, fullName, onOpenPullRequest, onNewPullRequest)
                    RepositoryTab.RELEASES -> ReleasesTab(app, client, fullName, onOpenRelease, onNewRelease)
                }
            }
        }
    }
}

@Composable
private fun CodeTab(app: AppState, browser: RepositoryBrowser, state: BrowserState, folder: String, onFolder: (String) -> Unit, onOpenCommit: (CommitRef) -> Unit) {
    val act: (suspend RepositoryBrowser.() -> Unit) -> Unit = { change -> app.scope.launch { browser.change() } }
    val path = state.filePath
    if (path != null) {
        FileView(app, browser, state, path, onOpenCommit)
        return
    }
    var filter by remember { mutableStateOf("") }
    when (val tree = state.tree) {
        Loadable.Idle, Loadable.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is Loadable.Failed -> MessageState("Could not load the files", ErrorText.describe(tree.error), Modifier.fillMaxSize(), action = "Try again") { act { loadTree() } }
        is Loadable.Loaded -> {
            val nodes = tree.value.nodes
            // A folder that is not on this branch falls back to the top.
            val children = FileTree.children(folder, nodes) ?: nodes
            val found = remember(filter, nodes) { FileTree.files(filter, nodes) }
            LazyColumn(Modifier.fillMaxSize()) {
                item(key = RowKeys.FILTER) {
                    OutlinedTextField(
                        value = filter,
                        onValueChange = { filter = it },
                        label = { Text("Filter files") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                if (tree.value.isTruncated) {
                    item { ErrorNotice("This repository is too large for GitHub to list whole. Some files are missing here.", Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
                }
                if (filter.isNotBlank()) {
                    if (found.isEmpty()) item { MessageState("No files", "No path has every word of \"${filter.trim()}\".", Modifier.fillMaxWidth()) }
                    items(found, key = { RowKeys.path(it.path) }) { node -> NodeRow(node, showFolder = true) { act { open(node.path) } } }
                } else {
                    if (folder.isNotEmpty()) {
                        item(key = RowKeys.UP) {
                            ListItem(
                                headlineContent = { Text("..") },
                                supportingContent = { Text(folder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingContent = { Icon(Glyphs.Folder, contentDescription = "Up one folder", tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                                modifier = Modifier.clickable { onFolder(folder.substringBeforeLast('/', "")) },
                            )
                        }
                    }
                    if (children.isEmpty()) item { MessageState("Nothing here", "This folder is empty on this branch.", Modifier.fillMaxWidth()) }
                    items(children, key = { RowKeys.path(it.path) }) { node ->
                        NodeRow(node, showFolder = false) { if (node.kind == FileNode.Kind.DIRECTORY) onFolder(node.path) else if (node.kind == FileNode.Kind.FILE) act { open(node.path) } }
                    }
                    // The README of the branch under its files, as GitHub shows it. On a phone opening it in place of the list would hide the list.
                    if (folder.isEmpty()) {
                        when (val readme = state.readme) {
                            is Loadable.Loaded -> item(key = RowKeys.README) {
                                Column(Modifier.padding(16.dp)) {
                                    HorizontalDivider(Modifier.padding(bottom = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                                    val name = FileTree.readme(nodes)?.name.orEmpty()
                                    if (FileContent.isMarkdown(name)) MarkdownText(readme.value) else Text(readme.value, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                            is Loadable.Failed -> item(key = RowKeys.README) {
                                Text("The README could not be loaded. ${ErrorText.describe(readme.error)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NodeRow(node: FileNode, showFolder: Boolean, onClick: () -> Unit) {
    val folder = node.path.substringBeforeLast('/', "")
    ListItem(
        headlineContent = { Text(node.name) },
        supportingContent = when {
            showFolder && folder.isNotEmpty() -> ({ Text(folder, maxLines = 1, overflow = TextOverflow.Ellipsis) })
            node.kind == FileNode.Kind.SUBMODULE -> ({ Text("Submodule") })
            else -> null
        },
        leadingContent = {
            Icon(
                if (node.kind == FileNode.Kind.FILE) Glyphs.File else Glyphs.Folder,
                contentDescription = if (node.kind == FileNode.Kind.FILE) "File" else "Folder",
                tint = if (node.kind == FileNode.Kind.FILE) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
            )
        },
        // A submodule lives in another repository, so there is nothing to open here.
        modifier = if (node.kind == FileNode.Kind.SUBMODULE) Modifier else Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun FileView(app: AppState, browser: RepositoryBrowser, state: BrowserState, path: String, onOpenCommit: (CommitRef) -> Unit) {
    var view by remember(path) { mutableStateOf(FileViewKind.SOURCE) }
    val isText = state.file.valueOrNull is FileContent.Text
    Column(Modifier.fillMaxSize()) {
        Text(path, style = MaterialTheme.typography.bodySmall, fontFamily = LocalCodeFont.current, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
            for (kind in FileViewKind.entries) {
                // Blame is for text; the history works for any file.
                FilterChip(selected = kind == view, onClick = { view = kind }, enabled = kind != FileViewKind.BLAME || isText, label = { Text(kind.title) })
            }
        }
        when (view) {
            FileViewKind.SOURCE -> when (val file = state.file) {
                Loadable.Idle, Loadable.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                is Loadable.Failed -> MessageState("Could not load the file", ErrorText.describe(file.error), Modifier.fillMaxSize(), action = "Try again") { app.scope.launch { browser.open(path) } }
                is Loadable.Loaded -> FileBody(file.value, path, browser.webUrl(path))
            }
            FileViewKind.BLAME -> {
                LaunchedEffect(path, state.ref) { if (state.blame is Loadable.Idle) app.scope.launch { browser.loadBlame() } }
                when (val blame = state.blame) {
                    Loadable.Idle, Loadable.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    is Loadable.Failed -> MessageState("Could not load the blame", ErrorText.describe(blame.error), Modifier.fillMaxSize(), action = "Try again") { app.scope.launch { browser.loadBlame() } }
                    is Loadable.Loaded -> BlameView(blame.value) { onOpenCommit(CommitRef(browser.fullName, it)) }
                }
            }
            FileViewKind.HISTORY -> key(path, state.ref) {
                CommitList(app, remember { browser.history(path) }) { onOpenCommit(CommitRef(browser.fullName, it)) }
            }
        }
    }
}

@Composable
private fun FileBody(content: FileContent, path: String, webUrl: String?) {
    val uriHandler = LocalUriHandler.current
    when (content) {
        is FileContent.Text -> {
            val lines = remember(content) { BlameLayout.lines(content.text) }
            val spans = remember(content) { CodeHighlight.lines(content.text, path) }
            val palette = codePalette()
            val list = rememberLazyListState()
            Column(Modifier.fillMaxSize()) {
                val search = remember(lines) { LineSearch(lines) }
                LineSearchField(search, label = "Find in this file") { list.scrollToItem(it) }
                LazyColumn(Modifier.fillMaxSize(), state = list) {
                    items(lines.size) { index ->
                        Box(if (index == search.current) Modifier.background(MaterialTheme.colorScheme.primaryContainer) else Modifier) {
                            SourceLine(index + 1, lines[index], spans.getOrNull(index).orEmpty(), palette)
                        }
                    }
                }
            }
        }
        // The bytes came through the API with the token, so a picture of a private repository shows too.
        is FileContent.Image -> AsyncImage(model = content.bytes, contentDescription = path.substringAfterLast('/'), modifier = Modifier.fillMaxSize().padding(16.dp))
        FileContent.Binary -> MessageState("Binary file", "This file is not text, so it is not shown here.", Modifier.fillMaxSize(), action = "Open on GitHub") { uriHandler.openWeb(webUrl) }
        is FileContent.TooLarge -> MessageState(
            "Large file",
            "Files over 1 MB are not downloaded. This one is ${content.size / 1000} KB.",
            Modifier.fillMaxSize(),
            action = "Open on GitHub",
        ) { uriHandler.openWeb(webUrl) }
    }
}

@Composable
private fun SourceLine(number: Int, text: String, spans: List<CodeSpan>, palette: Map<CodeToken, Color>) {
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(
            number.toString(),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = LocalCodeFont.current,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(48.dp).padding(end = 10.dp),
        )
        CodeText(coloured(text, spans, palette), text.takeWhile { it == ' ' || it == '\t' }.length, Modifier.weight(1f).padding(end = 8.dp))
    }
}

/** Every line with the commit that last changed it, written once per run of lines. A tap on it opens the commit. */
@Composable
private fun BlameView(rows: List<BlameLine>, onOpenCommit: (String) -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        items(rows, key = { it.number }) { row ->
            val commit = row.commit
            if (row.startsRange && commit != null) {
                Text(
                    "${RelativeTime.monthYear(commit.committedDate)} · ${commit.authorName} · ${commit.messageHeadline}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable { onOpenCommit(commit.oid) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            SourceLine(row.number, row.text, emptyList(), emptyMap())
        }
    }
}

/** A history, newest first, a page at a time. */
@Composable
private fun CommitList(app: AppState, store: PagedStore<CommitSummary>, onOpen: (sha: String) -> Unit) {
    val state by store.state.collectAsState()
    val now = remember(state.items) { Clock.System.now() }
    LaunchedEffect(store) { app.scope.launch { store.reload() } }
    LazyColumn(Modifier.fillMaxSize()) {
        pagedItems(
            state = state,
            key = { it.sha },
            failure = "Could not load the commits",
            onReload = { app.scope.launch { store.reload() } },
            onLoadMore = { app.scope.launch { store.loadMore() } },
            empty = { MessageState("No commits", "Nothing changed this on the branch.", Modifier.fillMaxWidth()) },
        ) { commit ->
            CommitRow(commit, now) { onOpen(commit.sha) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun CommitRow(commit: CommitSummary, now: Instant, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Avatar(commit.author, 32.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(commit.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    commit.author?.shownName ?: commit.commit.author?.name,
                    commit.commit.author?.date?.let { RelativeTime.describe(it, now) },
                    commit.sha.take(7),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PullRequestsTab(app: AppState, client: GitHubClient, repository: String, onOpen: (PullRequestRef) -> Unit, onNew: () -> Unit) {
    var filter by remember { mutableStateOf(PullRequestFilter.OPEN) }
    // One list per filter, so switching back shows the rows at once.
    val stores = remember(repository) { PullRequestFilter.entries.associateWith { each -> PagedStore(key = { it.ref }) { page -> client.pullRequests(repository, each, page) } } }
    val store = stores.getValue(filter)
    val state by store.state.collectAsState()
    val now = remember(state.items) { Clock.System.now() }
    // Read again on the way back from a pull request or the form, and every minute while on screen.
    KeepCurrent(store) { app.scope.launch { if (store.state.value.first is Loadable.Idle) store.reload() else store.refresh() }.join() }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            for (each in PullRequestFilter.entries) FilterChip(selected = each == filter, onClick = { filter = each }, label = { Text(each.title) })
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onNew) { Text("New") }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            pagedItems(
                state = state,
                key = { it.ref.number },
                failure = "Could not load the pull requests",
                onReload = { app.scope.launch { store.reload() } },
                onLoadMore = { app.scope.launch { store.loadMore() } },
                empty = { MessageState("No pull requests", "Nothing here under \"${filter.title}\".", Modifier.fillMaxWidth()) },
            ) { item ->
                PullRequestRow(item, now, showRepository = false, onClick = { onOpen(item.ref) })
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}
