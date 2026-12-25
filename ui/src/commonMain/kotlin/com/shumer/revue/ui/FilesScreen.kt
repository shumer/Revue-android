package com.shumer.revue.ui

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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shumer.revue.CodeHighlight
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
        pagedItems(
            state = files,
            key = { it.path },
            failure = "Could not load the files",
            onReload = onReload,
            onLoadMore = onLoadMore,
            empty = { MessageState("No files", "This pull request changes no files.", Modifier.fillParentMaxSize()) },
        ) { file ->
            FileRow(file, state.openThreadCount(file.path), state.pending.count { it.path == file.path }, onClick = { onOpen(file) })
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
fun FileRow(file: ReviewFile, openThreads: Int = 0, pending: Int = 0, onClick: () -> Unit) {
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
    /** Null for a diff that takes no comments, such as the diff of a commit. */
    onAddPending: ((text: String, anchor: DiffAnchor) -> Unit)?,
    onRemovePending: (Uuid) -> Unit,
    modifier: Modifier = Modifier,
) {
    var composing by remember(file.path) { mutableStateOf<DiffAnchor?>(null) }
    var draft by remember(file.path) { mutableStateOf("") }
    val detached = state.detachedThreads(file)
    // Coloured as one text, so a comment that spans lines is seen as one. A hunk header stands in as an empty line.
    val spans = remember(file) { CodeHighlight.lines(file.lines.joinToString("\n") { if (it.kind == DiffLine.Kind.HUNK) "" else it.text }, file.path) }
    val palette = codePalette()

    LazyColumn(modifier = modifier) {
        item(key = "path") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SelectionContainer {
                    Text(file.path, style = MaterialTheme.typography.bodySmall, fontFamily = LocalCodeFont.current, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                statusText(file)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text(
                    when {
                        file.lines.isEmpty() -> "GitHub sends no diff for this file: it is binary, only renamed, or too large."
                        onAddPending != null && LocalPlatformUi.current.selectsText -> "Select a line number to comment on it. The comment waits for the review."
                        onAddPending != null -> "Select a line to comment on it. The comment waits for the review."
                        else -> "+${file.file.additions} -${file.file.deletions}"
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
                CodeLine(line, coloured(line.text, spans.getOrNull(index).orEmpty(), palette), selected = anchor != null && anchor == composing, onClick = anchor?.takeIf { onAddPending != null }?.let { { composing = it } })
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
                                        onAddPending?.invoke(draft, anchor)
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

@Composable
private fun CodeLine(line: DiffLine, text: AnnotatedString, selected: Boolean, onClick: (() -> Unit)?) {
    val colors = LocalStateColors.current
    val code = codeStyle()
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
    // With a pointer the text of the line is selected by dragging, so the comment starts from its number.
    val selects = LocalPlatformUi.current.selectsText
    val comment = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else tint)
            .then(if (selects) Modifier else comment)
            .padding(vertical = 2.dp),
    ) {
        // One number by default: the line in the new file, or in the old one for a removed line. It is the
        // one a comment names. With both, the old file's number stands first, as on GitHub.
        val numbers = if (LocalBothLineNumbers.current) listOf(line.oldNumber, line.newNumber) else listOf(line.newNumber ?: line.oldNumber)
        for (number in numbers) {
            Text(
                number?.toString().orEmpty(),
                style = code,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.width(44.dp).then(if (selects) comment else Modifier),
            )
        }
        Text(mark, style = code, textAlign = TextAlign.Center, modifier = Modifier.width(20.dp))
        val place = Modifier.weight(1f).padding(end = 8.dp)
        if (selects) SelectionContainer(place) { CodeText(text, line.indentation) } else CodeText(text, line.indentation, place)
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
        CommentField(text, onText, "Comment on line ${anchor.line}", minLines = 2, fieldModifier = Modifier.focusRequester(focus).sendsOnCtrlEnter(text.isNotBlank(), onAdd))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onAdd, enabled = text.isNotBlank()) { Text("Add to review") }
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}
