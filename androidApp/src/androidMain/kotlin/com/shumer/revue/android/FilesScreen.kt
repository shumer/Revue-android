package com.shumer.revue.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.shumer.revue.DiffAnchor
import com.shumer.revue.DiffLine
import com.shumer.revue.ErrorText
import com.shumer.revue.Loadable
import com.shumer.revue.PagedState
import com.shumer.revue.PendingComment
import com.shumer.revue.PullRequestState
import com.shumer.revue.ReviewFile
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** The changed files of a pull request, a page at a time. A tap opens the diff of a file. */
@Composable
fun FilesList(
    files: PagedState<ReviewFile>,
    state: PullRequestState,
    /** How many files the pull request changes, when GitHub said. */
    total: Int?,
    listState: LazyListState,
    onReload: () -> Unit,
    onLoadMore: () -> Unit,
    onOpen: (ReviewFile) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The list is asked for when it is first looked at, not with the pull request.
    LaunchedEffect(Unit) { if (files.first is Loadable.Idle) onReload() }

    LazyColumn(state = listState, modifier = modifier) {
        when (val first = files.first) {
            Loadable.Idle, Loadable.Loading -> item {
                Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            is Loadable.Failed -> item {
                MessageState("Could not load the files", ErrorText.describe(first.error), Modifier.fillParentMaxSize(), action = "Try again", onAction = onReload)
            }
            is Loadable.Loaded -> {
                files.reloadError?.let { error ->
                    item { ErrorNotice("Not refreshed. ${ErrorText.describe(error)}", Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                }
                if (files.items.isEmpty()) {
                    item { MessageState("No files", "This pull request changes no files.", Modifier.fillParentMaxSize()) }
                }
                if (total != null && files.items.isNotEmpty() && files.hasNext) {
                    item {
                        Text(
                            "${files.items.size} of $total files",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                items(files.items, key = { it.path }) { file ->
                    FileRow(file, state.openThreadCount(file.path), state.pending.count { it.path == file.path }, onClick = { onOpen(file) })
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                if (files.hasNext) item { NextPage(files.moreError, files.items.size, onLoadMore) }
            }
        }
    }
}

/** "Added", "Removed", "Renamed from ..." for a file that was not simply edited. */
private fun statusText(file: ReviewFile): String? = when (file.file.status) {
    "added" -> "Added"
    "removed" -> "Removed"
    "renamed" -> file.file.previousFilename?.let { "Renamed from $it" } ?: "Renamed"
    "copied" -> "Copied"
    else -> null
}

@Composable
private fun FileRow(file: ReviewFile, openThreads: Int, pending: Int, onClick: () -> Unit) {
    val colors = LocalStateColors.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // The name is shown whole; the folder is what gives way.
            Text(file.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            if (file.folder.isNotEmpty()) {
                Text(file.folder, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val notes = listOfNotNull(
                statusText(file),
                openThreads.takeIf { it > 0 }?.let { if (it == 1) "1 unresolved thread" else "$it unresolved threads" },
                pending.takeIf { it > 0 }?.let { "$it pending" },
            )
            if (notes.isNotEmpty()) {
                Text(notes.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = if (openThreads > 0 || pending > 0) colors.pending else muted)
            }
        }
        Spacer(Modifier.width(12.dp))
        Text("+${file.file.additions}", style = MaterialTheme.typography.labelLarge, color = colors.open)
        Spacer(Modifier.width(6.dp))
        Text("-${file.file.deletions}", style = MaterialTheme.typography.labelLarge, color = colors.closed)
    }
}

/**
 * The diff of one file. A long line wraps under its own code instead of scrolling sideways: on a phone
 * nothing is hidden that way, and the threads under a line stay where the line is.
 */
@Composable
fun FileDiff(
    file: ReviewFile,
    state: PullRequestState,
    now: Instant,
    actions: ThreadActions,
    onAddPending: (text: String, anchor: DiffAnchor) -> Unit,
    onRemovePending: (Uuid) -> Unit,
    modifier: Modifier = Modifier,
) {
    var composing by remember(file.path) { mutableStateOf<DiffAnchor?>(null) }
    var draft by remember(file.path) { mutableStateOf("") }
    val detached = state.detachedThreads(file)

    LazyColumn(modifier = modifier) {
        item(key = "path") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SelectionContainer {
                    Text(file.path, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                statusText(file)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text(
                    if (file.lines.isEmpty()) {
                        "GitHub sends no diff for this file: it is binary, only renamed, or too large."
                    } else {
                        "Tap a line to comment on it. The comment waits for the review."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(file.lines.size) { index ->
            val line = file.lines[index]
            val anchor = line.anchor
            Column {
                CodeLine(line, selected = anchor != null && anchor == composing, onClick = anchor?.let { { composing = it } })
                if (anchor != null) {
                    val threads = state.threads(anchor, file.path)
                    val pending = state.pending(anchor, file.path)
                    if (threads.isNotEmpty() || pending.isNotEmpty() || composing == anchor) {
                        Column(
                            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            // The code is right above, so the thread does not repeat it.
                            for (thread in threads) ThreadCard(thread, now, actions, showCode = false)
                            for (comment in pending) PendingCard(comment, onRemove = { onRemovePending(comment.id) })
                            if (composing == anchor) {
                                LineComposer(
                                    anchor = anchor,
                                    text = draft,
                                    onText = { draft = it },
                                    onAdd = {
                                        onAddPending(draft, anchor)
                                        draft = ""
                                        composing = null
                                    },
                                    onCancel = { composing = null },
                                )
                            }
                        }
                    }
                }
            }
        }
        if (detached.isNotEmpty()) {
            item(key = "detached") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp).background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Threads on lines that are no longer in this diff", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    for (thread in detached) ThreadCard(thread, now, actions)
                }
            }
        }
    }
}

/** How wide one character of the code font is, in ems. It places the rest of a wrapped line under its code. */
private const val CHARACTER_WIDTH = 0.6f

@Composable
private fun CodeLine(line: DiffLine, selected: Boolean, onClick: (() -> Unit)?) {
    val colors = LocalStateColors.current
    val code = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
    if (line.kind == DiffLine.Kind.HUNK) {
        Text(
            line.text,
            style = code,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 12.dp, vertical = 6.dp),
        )
        return
    }
    val (mark, tint) = when (line.kind) {
        DiffLine.Kind.ADDITION -> "+" to colors.open.copy(alpha = 0.16f)
        DiffLine.Kind.DELETION -> "-" to colors.closed.copy(alpha = 0.16f)
        else -> " " to Color.Transparent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else tint)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 2.dp),
    ) {
        // One number: the line in the new file, or in the old one for a removed line. It is the one a comment names.
        Text(
            (line.newNumber ?: line.oldNumber)?.toString().orEmpty(),
            style = code,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(44.dp),
        )
        Text(mark, style = code, textAlign = TextAlign.Center, modifier = Modifier.width(20.dp))
        Text(
            line.text,
            style = code.copy(textIndent = TextIndent(restLine = (line.indentation * CHARACTER_WIDTH).em)),
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
    }
}

/** A comment kept for the review: nothing was sent yet, and it can still be deleted. */
@Composable
private fun PendingCard(comment: PendingComment, onRemove: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp)).padding(start = 10.dp, end = 4.dp, bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tag("Pending", LocalStateColors.current.pending)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onRemove) { Text("Delete") }
        }
        MarkdownText(comment.body)
    }
}

@Composable
private fun LineComposer(anchor: DiffAnchor, text: String, onText: (String) -> Unit, onAdd: () -> Unit, onCancel: () -> Unit) {
    val focus = remember { FocusRequester() }
    // The keyboard comes up with the box: the tap on the line was the wish to write.
    LaunchedEffect(anchor) { focus.requestFocus() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = onText,
            label = { Text("Comment on line ${anchor.line}") },
            minLines = 2,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onAdd, enabled = text.isNotBlank()) { Text("Add to review") }
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}
