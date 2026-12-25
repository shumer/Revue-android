package com.shumer.revue.ui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.text.selection.DisableSelection
import com.shumer.revue.Shortcut
import com.shumer.revue.JobLog
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shumer.revue.Account
import com.shumer.revue.CheckAnnotation
import com.shumer.revue.CheckRef
import com.shumer.revue.CheckRunDetail
import com.shumer.revue.CheckScreenState
import com.shumer.revue.CheckState
import com.shumer.revue.CheckStore
import com.shumer.revue.ErrorText
import com.shumer.revue.Loadable
import com.shumer.revue.Polling
import com.shumer.revue.RelativeTime
import kotlin.time.Clock
import androidx.compose.foundation.lazy.rememberLazyListState
import com.shumer.revue.valueOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** One check: how it ended, what it reported, and for a GitHub Actions job its steps and its log. */
@Composable
fun CheckScreen(app: AppState, account: Account, ref: CheckRef, onBack: () -> Unit) {
    val created = remember(ref, account.id) { runCatching { CheckStore(ref, app.accounts.client(account)) } }
    val store = created.getOrNull()
    val state by (store?.state ?: remember { MutableStateFlow(CheckScreenState(ref)) }).collectAsState()
    val act: (suspend CheckStore.() -> Unit) -> Unit = { change -> store?.let { app.scope.launch { it.change() } } }
    val uriHandler = LocalUriHandler.current
    var menu by remember { mutableStateOf(false) }
    var confirmCancel by remember { mutableStateOf(false) }
    val run = state.run.valueOrNull

    LaunchedEffect(store) {
        act { load() }
        // A running job is looked at again for as long as the screen is open.
        while (true) {
            delay(Polling.CHECKS_INTERVAL)
            store?.let { app.scope.launch { it.refreshIfRunning() }.join() }
        }
    }
    ScreenBackHandler(onBack)
    OnShortcut(Shortcut.RELOAD) { act { load() } }
    OnShortcut(Shortcut.OPEN_ON_GITHUB, enabled = run?.htmlUrl != null) { uriHandler.openWeb(run?.htmlUrl) }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(run?.name ?: "Check", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { BackButton(onBack) },
                    actions = {
                        IconButton(onClick = { act { load() } }) { Icon(Icons.Default.Refresh, contentDescription = "Reload") }
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Open on GitHub") }, enabled = run?.htmlUrl != null, onClick = {
                                menu = false
                                uriHandler.openWeb(run?.htmlUrl)
                            })
                        }
                    },
                )
                if (state.isSending) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
    ) { padding ->
        val body = Modifier.fillMaxSize().padding(padding)
        val failure = created.exceptionOrNull() ?: (state.run as? Loadable.Failed)?.error
        when {
            failure != null -> MessageState("Could not load the check", ErrorText.describe(failure), body, action = "Try again".takeIf { store != null }) { act { load() } }
            run == null -> Box(body, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> CheckBody(run, state, body, onRerun = { act { rerun() } }, onCancel = { confirmCancel = true }, onLoadLog = { act { loadLog() } })
        }
    }

    if (confirmCancel) {
        ConfirmDialog(
            title = "Cancel the workflow run?",
            text = "Every job of the run this job belongs to is stopped, not only this one.",
            confirm = "Cancel run",
            onConfirm = { act { cancel() } },
            onDismiss = { confirmCancel = false },
            // "Cancel" next to "Cancel run" would read as the same thing.
            dismiss = "Keep running",
        )
    }
    state.actionError?.let { error ->
        AlertDialog(
            onDismissRequest = { store?.clearActionError() },
            title = { Text("GitHub refused") },
            text = { Text(ErrorText.describe(error)) },
            confirmButton = { TextButton(onClick = { store?.clearActionError() }) { Text("OK") } },
        )
    }
}

private fun stateText(state: CheckState) = when (state) {
    CheckState.SUCCESS -> "Passed"
    CheckState.FAILURE -> "Failed"
    CheckState.PENDING -> "Running"
    CheckState.CANCELLED -> "Cancelled"
    CheckState.SKIPPED -> "Skipped"
    CheckState.NEUTRAL -> "Neutral"
}

@Composable
private fun CheckBody(run: CheckRunDetail, state: CheckScreenState, modifier: Modifier, onRerun: () -> Unit, onCancel: () -> Unit, onLoadLog: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val log = state.log.valueOrNull
    // The log is drawn line by line: one text of two million characters would stall the screen.
    val lines = remember(log) { log?.let { JobLog.parse(it.text) }.orEmpty() }
    // The groups of the runner are folded, except those a failure is in.
    var open by remember(lines) { mutableStateOf(JobLog.openAtStart(lines)) }
    val visible = remember(lines, open) { JobLog.visible(lines, open) }
    val list = rememberLazyListState()
    // Every line is searched, the folded ones too: going to a match unfolds its group.
    val search = remember(lines) { LineSearch(lines.map { it.text }) }
    // The line to bring on screen once the list holds it: a match of the search, or the first error of a job that failed.
    var wanted by remember(lines) { mutableStateOf(JobLog.firstError(lines).takeIf { run.state == CheckState.FAILURE }) }
    LaunchedEffect(wanted, visible) {
        val at = wanted?.let(visible::indexOf) ?: return@LaunchedEffect
        if (at < 0) return@LaunchedEffect
        // The log is the last thing in the list, so its first line stands where the items before it end.
        // The list knows how many items it holds only once it was laid out, which can be after this starts.
        val index = snapshotFlow { JobLog.listIndex(list.layoutInfo.totalItemsCount, visible.size, at) }.filterNotNull().first()
        list.scrollToItem(index)
        wanted = null
    }
    SelectionArea {
        LazyColumn(modifier, state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
            item(key = "header") {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CheckMark(run.state)
                        Text(
                            listOfNotNull(
                                stateText(run.state), run.app?.name, duration(run.startedAt, run.completedAt),
                                run.startedAt?.let { "started ${RelativeTime.describe(it, remember(run) { Clock.System.now() })} ago" },
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    if (state.restartedElsewhere) {
                        Text("The job was started again. Its new attempt is not listed yet; reload the pull request in a moment.", style = MaterialTheme.typography.bodyMedium, color = muted)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.canRerun) OutlinedButton(onClick = onRerun, enabled = !state.isSending) { Text("Re-run job") }
                        if (state.canCancel) OutlinedButton(onClick = onCancel, enabled = !state.isSending) { Text("Cancel run") }
                    }
                }
            }
            if (state.errors.isNotEmpty()) {
                item(key = "errors") { Heading("Errors") }
                items(state.errors) { error ->
                    // A tap goes to the line in the log, where what led to the error stands above it.
                    val line = JobLog.lineOf(error, lines)
                    ErrorNotice(
                        error,
                        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).then(
                            if (line == null) Modifier else Modifier.clickable {
                                lines[line].group?.let { open = open + it }
                                wanted = line
                            },
                        ),
                    )
                }
            }
            when (val annotations = state.annotations) {
                is Loadable.Failed -> item { Note("The annotations could not be loaded. ${ErrorText.describe(annotations.error)}") }
                is Loadable.Loaded -> if (annotations.value.isNotEmpty()) {
                    item(key = "annotations") { Heading("Annotations") }
                    items(annotations.value) { AnnotationRow(it) }
                }
                else -> Unit
            }
            val output = run.output
            val report = listOfNotNull(output?.summary, output?.text).filter { it.isNotBlank() }.joinToString("\n\n")
            if (!output?.title.isNullOrBlank() || report.isNotEmpty()) {
                item(key = "output") {
                    Heading(output?.title?.takeIf { it.isNotBlank() } ?: "Report")
                    if (report.isNotEmpty()) MarkdownText(report, Modifier.padding(horizontal = 16.dp))
                }
            }
            when (val steps = state.steps) {
                is Loadable.Failed -> item { Note("The steps could not be loaded. ${ErrorText.describe(steps.error)}") }
                is Loadable.Loaded -> {
                    item(key = "steps") { Heading("Steps") }
                    if (steps.value.isEmpty()) item { Note("The job has not started yet.") }
                    items(steps.value, key = { "step-${it.number}" }) { step ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 40.dp)) {
                            CheckMark(step.state)
                            Spacer(Modifier.width(10.dp))
                            Text(step.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            duration(step.startedAt, step.completedAt)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted) }
                        }
                    }
                }
                else -> Unit
            }
            if (state.ref.isActionsJob) {
                item(key = "log") { Heading("Log") }
                when (val loaded = state.log) {
                    Loadable.Idle -> item { Note(if (state.isRunning) "GitHub gives the log once the job has finished." else "The log is not loaded.") }
                    Loadable.Loading -> item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                    is Loadable.Failed -> item {
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            // GitHub keeps logs for a limited time.
                            Text("The log could not be loaded; GitHub deletes old logs. ${ErrorText.describe(loaded.error)}", style = MaterialTheme.typography.bodyMedium, color = muted)
                            TextButton(onClick = onLoadLog) { Text("Try again") }
                        }
                    }
                    is Loadable.Loaded -> {
                        if (loaded.value.isTruncated) item { Note("The log is long: this is its end. The whole log is on GitHub.") }
                        item(key = "log-search") {
                            // A field is not text to select, and inside an area of selection it stops a drag that starts above it.
                            DisableSelection {
                                LineSearchField(search, label = "Find in the log") { line ->
                                    lines[line].group?.let { open = open + it }
                                    wanted = line
                                }
                            }
                        }
                        items(visible.size, key = { "log-${visible[it]}" }) { position ->
                            val index = visible[position]
                            LogLine(lines[index], isOpen = index in open, isFound = index == search.current) {
                                open = if (index in open) open - index else open + index
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One line of a log: the heading of a group, which folds it, or a line in the colour of what the runner marked it as. */
@Composable
private fun LogLine(line: JobLog.Line, isOpen: Boolean, isFound: Boolean, onToggle: () -> Unit) {
    val colors = LocalStateColors.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val style = logStyle()
    val found = if (isFound) MaterialTheme.colorScheme.primaryContainer else null
    // With a pointer a drag selects, and it starts only where the press lands on a text, not on the space
    // around one. So there the texts of the log are laid out to cover their rows. A phone keeps its layout.
    val selects = LocalPlatformUi.current.selectsText
    if (line.mark == JobLog.Mark.GROUP) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().background(found ?: MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onToggle)
                // A finger needs the height; a pointer does not, and the space above and below the title starts no selection.
                .then(if (selects) Modifier else Modifier.heightIn(min = 40.dp)).padding(horizontal = 8.dp),
        ) {
            Icon(
                if (isOpen) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = if (isOpen) "Fold" else "Unfold",
                tint = muted,
                // No taller than the title, so the row is the title and little else.
                modifier = if (selects) Modifier.size(16.dp) else Modifier,
            )
            // As wide as what is left of the row, so a drag can start anywhere along it.
            Text(
                line.text, style = style, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp).then(if (selects) Modifier.weight(1f) else Modifier),
            )
        }
        return
    }
    val (tint, color) = when (line.mark) {
        JobLog.Mark.ERROR -> colors.closed.copy(alpha = 0.15f) to MaterialTheme.colorScheme.onSurface
        JobLog.Mark.WARNING -> colors.pending.copy(alpha = 0.15f) to MaterialTheme.colorScheme.onSurface
        JobLog.Mark.NOTICE -> null to MaterialTheme.colorScheme.primary
        JobLog.Mark.DEBUG -> null to muted
        else -> null to MaterialTheme.colorScheme.onSurface
    }
    // A command is shown as it would be typed. The sign is not part of the line, so a search does not count it.
    val text = buildAnnotatedString {
        if (line.mark == JobLog.Mark.COMMAND) withStyle(SpanStyle(color = muted)) { append("$ ") }
        append(line.text)
    }
    // The lines of a group stand under its heading.
    val start = if (line.group != null) 24.dp else 12.dp
    Selectable {
        CodeText(
            text,
            // The rest of a long line stands two characters in, so it reads as the same line going on.
            indentation = line.text.length - line.text.trimStart().length + 2,
            style = style.copy(color = color),
            // The space on the left is part of the text where a press has to land on it.
            inset = if (selects) start else 0.dp,
            modifier = Modifier.fillMaxWidth().background(found ?: tint ?: MaterialTheme.colorScheme.surface)
                .padding(start = if (selects) 0.dp else start, end = 12.dp),
        )
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp))
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
}

@Composable
private fun AnnotationRow(annotation: CheckAnnotation) {
    val colors = LocalStateColors.current
    val color = when (annotation.annotationLevel) {
        "failure" -> colors.closed
        "warning" -> colors.pending
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Selectable {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text(
                listOfNotNull(annotation.annotationLevel?.replaceFirstChar { it.uppercase() }, annotation.title).joinToString(": ").ifEmpty { "Notice" },
                style = MaterialTheme.typography.labelLarge,
                color = color,
            )
            Text(annotation.path + annotation.startLine?.let { ":$it" }.orEmpty(), style = MaterialTheme.typography.bodySmall, fontFamily = LocalCodeFont.current, color = MaterialTheme.colorScheme.onSurfaceVariant)
            annotation.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
