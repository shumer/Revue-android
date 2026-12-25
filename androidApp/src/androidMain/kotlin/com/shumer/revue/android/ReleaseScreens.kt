package com.shumer.revue.android

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shumer.revue.Account
import com.shumer.revue.ByteSize
import com.shumer.revue.Check
import com.shumer.revue.ErrorText
import com.shumer.revue.GitHubClient
import com.shumer.revue.Loadable
import com.shumer.revue.PagedStore
import com.shumer.revue.Polling
import com.shumer.revue.RelativeTime
import com.shumer.revue.Release
import com.shumer.revue.ReleaseAsset
import com.shumer.revue.ReleaseFormState
import com.shumer.revue.ReleaseFormStore
import com.shumer.revue.ReleaseRules
import com.shumer.revue.ReleaseState
import com.shumer.revue.ReleaseStore
import com.shumer.revue.releasePage
import com.shumer.revue.shownName
import com.shumer.revue.valueOrNull
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The marks of a release: the latest one, a draft, a pre-release. */
@Composable
private fun ReleaseMarks(release: Release) {
    val colors = LocalStateColors.current
    if (release.isLatest) Tag("Latest", colors.open)
    if (release.draft) Tag("Draft", colors.draft)
    if (release.prerelease) Tag("Pre-release", colors.pending)
}

/** "octo · 3d ago", or what there is of it. A draft has no date of its own, so the day it was made stands in. */
private fun byline(release: Release, now: Instant, withFiles: Boolean = false): String = listOfNotNull(
    release.author?.shownName,
    (release.publishedAt ?: release.createdAt)?.let { "${RelativeTime.describe(it, now)} ago" },
    release.assets.size.takeIf { withFiles && it > 0 }?.let { if (it == 1) "1 file" else "$it files" },
).joinToString(" · ")

/** The releases of a repository, newest first, with the latest one and the result of the workflows each started. */
@Composable
fun ReleasesTab(app: AppState, client: GitHubClient, repository: String, onOpen: (Release) -> Unit, onNew: () -> Unit) {
    val store = remember(repository) { PagedStore(key = { it.id }) { page -> client.releasePage(repository, page) } }
    val state by store.state.collectAsState()
    val now = remember(state.items) { Clock.System.now() }
    // Read again on the way back from a release or the form, and every minute while on screen.
    KeepCurrent(store) { app.scope.launch { if (store.state.value.first is Loadable.Idle) store.reload() else store.refresh() }.join() }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onNew) { Text("New") }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            pagedItems(
                state = state,
                key = { it.id },
                failure = "Could not load the releases",
                onReload = { app.scope.launch { store.reload() } },
                onLoadMore = { app.scope.launch { store.loadMore() } },
                empty = { MessageState("No releases", "This repository has no releases yet.", Modifier.fillMaxWidth()) },
            ) { release ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { onOpen(release) }.padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(release.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(release.tagName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            ReleaseMarks(release)
                        }
                        Text(byline(release, now, withFiles = true), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    release.build?.let { CheckMark(it) }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

/** The name and the size of a file the person picked, as far as its provider tells. */
private fun pickedFile(context: Context, uri: Uri): Pair<String, Long?> {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let(cursor::getString)
            val size = cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !cursor.isNull(it) }?.let(cursor::getLong)
            return (name ?: "file") to size
        }
    }
    return (uri.lastPathSegment ?: "file") to null
}

/** One release: its notes, the workflows it started, its files, and what can be done with it. */
@Composable
fun ReleaseScreen(
    app: AppState,
    account: Account,
    repository: String,
    id: Long,
    onBack: () -> Unit,
    onEdit: (Release) -> Unit,
    onOpenCheck: (Check.Run) -> Unit,
) {
    val created = remember(repository, id, account.id) { runCatching { ReleaseStore(repository, id, app.accounts.client(account)) } }
    val store = created.getOrNull()
    val state by (store?.state ?: remember { MutableStateFlow(ReleaseState()) }).collectAsState()
    val act: (suspend ReleaseStore.() -> Unit) -> Unit = { change -> store?.let { app.scope.launch { it.change() } } }
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    // A problem with a file on the phone: too large, or it could not be read or written.
    var fileProblem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf<ReleaseAsset?>(null) }
    val release = state.release.valueOrNull

    // Shown again after the form changed the release.
    OnShown(store) { act { load() } }
    LaunchedEffect(store) {
        while (true) {
            delay(Polling.CHECKS_INTERVAL)
            store?.let { app.scope.launch { it.refreshRunningChecks() }.join() }
        }
    }
    LaunchedEffect(state.isDeleted) { if (state.isDeleted) onBack() }
    ScreenBackHandler(onBack)

    val attach = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        app.scope.launch {
            try {
                val (name, size) = pickedFile(context, uri)
                if (size != null && size > ReleaseRules.ASSET_LIMIT) {
                    fileProblem = "$name is ${ByteSize.describe(size)}. Files over ${ByteSize.describe(ReleaseRules.ASSET_LIMIT)} are attached on GitHub."
                    return@launch
                }
                val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
                if (bytes == null) fileProblem = "$name could not be read." else store?.attach(bytes, name, context.contentResolver.getType(uri) ?: "application/octet-stream")
            } catch (e: java.io.IOException) {
                fileProblem = "The file could not be read: ${e.message}"
            }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val asset = saving
        saving = null
        if (uri == null || asset == null) return@rememberLauncherForActivityResult
        app.scope.launch {
            // A refusal of GitHub is kept by the store and shown as any other.
            val bytes = store?.bytes(asset) ?: return@launch
            try {
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw java.io.IOException("the place cannot be written to") }
            } catch (e: java.io.IOException) {
                fileProblem = "${asset.name} could not be saved: ${e.message}"
            }
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(release?.tagName ?: "Release", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                    actions = {
                        IconButton(onClick = { act { load() } }) { Icon(Icons.Default.Refresh, contentDescription = "Reload") }
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            val actions = listOfNotNull(
                                "Edit" to { release?.let(onEdit) ?: Unit },
                                ("Publish" to { confirm = "publish" }).takeIf { release?.draft == true },
                                "Attach a file" to { attach.launch("*/*") },
                                "Delete" to { confirm = "delete" },
                                "Open on GitHub" to { uriHandler.openWeb(release?.htmlUrl) },
                            )
                            for ((text, action) in actions) {
                                DropdownMenuItem(text = { Text(text) }, enabled = release != null && !state.isSending, onClick = {
                                    menu = false
                                    action()
                                })
                            }
                        }
                    },
                )
                if (state.isSending) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
    ) { padding ->
        val body = Modifier.fillMaxSize().padding(padding)
        val failure = created.exceptionOrNull() ?: (state.release as? Loadable.Failed)?.error
        when {
            failure != null -> MessageState("Could not load the release", ErrorText.describe(failure), body, action = "Try again".takeIf { store != null }) { act { load() } }
            release == null -> Box(body, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> LazyColumn(body, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item(key = "header") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SelectionContainer { Text(release.title, style = MaterialTheme.typography.titleLarge) }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ReleaseMarks(release)
                            Text(
                                listOfNotNull(byline(release, remember(release) { Clock.System.now() }).ifEmpty { null }, release.targetCommitish?.let { "from $it" }).joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                item(key = "checks") { ChecksSection(state.checks, onOpenCheck) }
                item(key = "body") {
                    if (release.body.isNullOrBlank()) {
                        Text("No description.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        MarkdownText(release.body.orEmpty())
                    }
                }
                item(key = "files") { Text(if (release.assets.isEmpty()) "No files attached" else "Files", style = MaterialTheme.typography.titleSmall) }
                items(release.assets, key = { "asset-${it.id}" }) { asset ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable(enabled = !state.isSending) {
                            if (asset.size > ReleaseRules.ASSET_LIMIT) {
                                fileProblem = "${asset.name} is ${ByteSize.describe(asset.size)}. Files over ${ByteSize.describe(ReleaseRules.ASSET_LIMIT)} are downloaded on GitHub."
                            } else {
                                saving = asset
                                save.launch(asset.name)
                            }
                        }.heightIn(min = 48.dp),
                    ) {
                        Icon(Glyphs.File, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(12.dp))
                        Text(asset.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(ByteSize.describe(asset.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (release.assets.isNotEmpty()) {
                    item { Text("A tap saves a file to this phone.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }

    when (confirm) {
        "publish" -> ConfirmDialog(
            title = "Publish this release?",
            text = "The tag ${release?.tagName} is created if it does not exist, and everyone watching the repository is notified.",
            confirm = "Publish",
            onConfirm = { act { publish() } },
            onDismiss = { confirm = null },
        )
        "delete" -> ConfirmDialog(
            title = "Delete this release?",
            text = "The release and its files are gone for good. The tag ${release?.tagName} stays.",
            confirm = "Delete",
            onConfirm = { act { delete() } },
            onDismiss = { confirm = null },
        )
    }
    val problem = fileProblem ?: state.actionError?.let(ErrorText::describe)
    if (problem != null) {
        val dismiss: () -> Unit = {
            fileProblem = null
            store?.clearActionError()
        }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(if (fileProblem != null) "This file cannot be used here" else "GitHub refused") },
            text = { Text(problem) },
            confirmButton = { TextButton(onClick = dismiss) { Text("OK") } },
        )
    }
}

/** The form of a new release, or of a change to one. */
@Composable
fun ReleaseFormScreen(app: AppState, account: Account, repository: String, editing: Release?, onBack: () -> Unit, onSaved: (Release) -> Unit) {
    val created = remember(repository, editing?.id, account.id) { runCatching { ReleaseFormStore(repository, editing, app.accounts.client(account)) } }
    val store = created.getOrNull()
    val state by (store?.state ?: remember { MutableStateFlow(ReleaseFormState()) }).collectAsState()
    // Typed text lives in memory only; leaving the form drops it.
    var tag by remember { mutableStateOf(editing?.tagName.orEmpty()) }
    var target by remember { mutableStateOf<String?>(null) }
    var previousTag by remember { mutableStateOf<String?>(null) }
    var title by remember { mutableStateOf(editing?.name.orEmpty()) }
    var body by remember { mutableStateOf(editing?.body.orEmpty()) }
    var draft by remember { mutableStateOf(editing?.draft ?: false) }
    var prerelease by remember { mutableStateOf(editing?.prerelease ?: false) }
    var confirmPublish by remember { mutableStateOf(false) }
    val tags = state.tags.valueOrNull.orEmpty()
    val problem = ReleaseRules.problem(tag)
    // Publishing reaches the watchers of the repository: a new public release, or a draft made public.
    val publishes = !draft && (editing == null || editing.draft)
    val send: () -> Unit = {
        if (store != null) app.scope.launch { store.save(tag, target, title, body, draft, prerelease)?.let(onSaved) }
    }

    LaunchedEffect(store) {
        store?.let {
            app.scope.launch { it.loadTags() }
            app.scope.launch { it.loadBranches() }
        }
    }
    ScreenBackHandler(onBack)

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(if (editing == null) "New release" else "Edit release") },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                )
                if (state.isSending) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
    ) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding)
        val failure = created.exceptionOrNull()
        if (failure != null || store == null) {
            MessageState("Could not open the form", failure?.let(ErrorText::describe).orEmpty(), modifier)
            return@Scaffold
        }
        Column(modifier.imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (editing == null) {
                OutlinedTextField(value = tag, onValueChange = { tag = it }, label = { Text("Tag") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (tags.isNotEmpty()) Picker("Use an existing tag", null, tags, { it }, { tag = it })
                (state.tags as? Loadable.Failed)?.let { ErrorNotice("The tags could not be loaded. ${ErrorText.describe(it.error)}") }
                if (store.isNewTag(tag)) {
                    Text("The tag is new and is made when the release is published.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (state.branches.isNotEmpty()) Picker("From the default branch", target?.let { "From $it" }, state.branches, { it }, { target = it })
                }
            } else {
                Text("Tag ${editing.tagName}", style = MaterialTheme.typography.titleMedium)
            }
            OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Description") }, minLines = 6, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        app.scope.launch {
                            store.generateNotes(tag, target, previousTag)?.let { notes ->
                                body = notes.body
                                if (title.isBlank()) title = notes.name
                            }
                        }
                    },
                    enabled = problem == null && !state.isSending,
                ) { Text("Generate notes") }
                if (tags.isNotEmpty()) {
                    // Null lets GitHub take the release before.
                    Picker("Since the last release", previousTag?.let { "Since $it" }, listOf<String?>(null) + tags, { it ?: "The last release" }, { previousTag = it }, Modifier.weight(1f))
                }
            }
            Text("Generating replaces the description with the pull requests merged since that tag.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Draft", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(checked = draft, onCheckedChange = { draft = it })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Pre-release", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(checked = prerelease, onCheckedChange = { prerelease = it })
            }
            problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Button(
                onClick = { if (publishes) confirmPublish = true else send() },
                enabled = problem == null && !state.isSending,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) {
                Text(
                    when {
                        publishes -> "Publish release"
                        editing == null -> "Save draft"
                        else -> "Save changes"
                    },
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }

    if (confirmPublish) {
        ConfirmDialog(
            title = "Publish this release?",
            text = "The tag ${tag.trim()} is created if it does not exist, and everyone watching the repository is notified.",
            confirm = "Publish",
            onConfirm = { send() },
            onDismiss = { confirmPublish = false },
        )
    }
    state.error?.let { error ->
        AlertDialog(
            onDismissRequest = { store?.clearError() },
            title = { Text("GitHub did not save the release") },
            text = { Text(ErrorText.describe(error)) },
            confirmButton = { TextButton(onClick = { store?.clearError() }) { Text("OK") } },
        )
    }
}
