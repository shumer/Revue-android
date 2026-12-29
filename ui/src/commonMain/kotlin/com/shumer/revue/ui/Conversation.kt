package com.shumer.revue.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shumer.revue.CommentId
import com.shumer.revue.CommitSummary
import com.shumer.revue.DiffLine
import com.shumer.revue.DiffParser
import com.shumer.revue.Owner
import com.shumer.revue.RelativeTime
import com.shumer.revue.ReviewThread
import com.shumer.revue.shownName
import com.shumer.revue.TimelineEntry
import com.shumer.revue.TimelineEvent
import kotlin.time.Instant

/** What a thread or a comment can ask the screen to do. `done` is called when GitHub took the text. */
class ThreadActions(
    val isSending: Boolean,
    val reply: (text: String, thread: ReviewThread, done: () -> Unit) -> Unit,
    val setResolved: (resolved: Boolean, thread: ReviewThread) -> Unit,
    /** Whether the account that is looking wrote it. Nothing is, where nothing can be changed. */
    val isOwn: (author: Owner?) -> Boolean = { false },
    val edit: (id: CommentId, text: String, previous: String, done: () -> Unit) -> Unit = { _, _, _, _ -> },
    val delete: (id: CommentId) -> Unit = {},
) {
    /** How the author changes a comment. Null for the text of somebody else and for one GitHub gives no number for. */
    fun textEdit(id: CommentId?, author: Owner?, text: String): TextEdit? {
        if (id == null || !isOwn(author)) return null
        return TextEdit(text, save = { new, done -> edit(id, new, text, done) }, delete = if (id.canBeDeleted) ({ delete(id) }) else null)
    }
}

/** How the author changes a text. */
class TextEdit(
    /** The text as GitHub has it, which the screen may show in another form. */
    val source: String,
    /** `done` is called when GitHub took the text; after a refusal it stays in the field. */
    val save: (text: String, done: () -> Unit) -> Unit,
    /** Null for a text that cannot be deleted: a description, the summary of a review. */
    val delete: (() -> Unit)? = null,
)

/**
 * A text of the conversation, with Edit and Delete under it when `edit` says how. Edit turns the text into a
 * field that holds it as it was written.
 */
@Composable
fun EditableText(text: String, edit: TextEdit?, isSending: Boolean, key: Any?, empty: @Composable () -> Unit = {}) {
    var draft by remember(key) { mutableStateOf<String?>(null) }
    var deleting by remember(key) { mutableStateOf(false) }
    val editing = draft
    if (edit != null && editing != null) {
        val canSave = editing.isNotBlank() && !isSending
        val save = { edit.save(editing) { draft = null } }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CommentField(editing, { draft = it }, "Markdown works.", minLines = 3, fieldModifier = Modifier.sendsOnCtrlEnter(canSave, save))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = save, enabled = canSave) { Text("Save") }
                TextButton(onClick = { draft = null }) { Text("Cancel") }
            }
        }
        return
    }
    if (text.isNotBlank()) MarkdownText(text) else empty()
    if (edit == null) return
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = { draft = edit.source }) { Text("Edit") }
        edit.delete?.let { TextButton(onClick = { deleting = true }, enabled = !isSending) { Text("Delete...", color = MaterialTheme.colorScheme.error) } }
    }
    if (deleting) {
        ConfirmDialog(
            title = "Delete this comment?",
            text = "It is removed from the pull request for everyone and cannot be restored.",
            confirm = "Delete comment",
            onConfirm = { edit.delete?.invoke() },
            onDismiss = { deleting = false },
        )
    }
}

/** Who wrote something and when, in one line. */
@Composable
private fun Byline(author: Owner?, action: String, actionColor: Color, date: Instant, now: Instant, avatar: Int = 28) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Avatar(author, avatar.dp)
        Spacer(Modifier.width(8.dp))
        Text(author.shownName, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(6.dp))
        Text(action, style = MaterialTheme.typography.labelLarge, color = actionColor, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Text(RelativeTime.describe(date, now), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A comment or a review of the conversation, with the threads the review started under it. */
@Composable
fun EntryCard(entry: TimelineEntry, threads: List<ReviewThread>, now: Instant, actions: ThreadActions) {
    val colors = LocalStateColors.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val (action, color) = when (entry.kind) {
        TimelineEntry.Kind.COMMENT -> "commented" to muted
        TimelineEntry.Kind.APPROVED -> "approved" to colors.open
        TimelineEntry.Kind.CHANGES_REQUESTED -> "requested changes" to colors.closed
        TimelineEntry.Kind.REVIEWED -> "reviewed" to muted
        TimelineEntry.Kind.DISMISSED -> "review dismissed" to muted
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Byline(entry.author, action, color, entry.date, now)
        EditableText(entry.body, actions.textEdit(entry.editable, entry.author, entry.body), actions.isSending, entry.id)
        for (thread in threads) ThreadCard(thread, now, actions)
    }
}

/** Commits pushed one after another. Each opens its commit. */
@Composable
fun CommitsBlock(commits: List<CommitSummary>, onOpen: (sha: String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            if (commits.size == 1) "1 commit" else "${commits.size} commits",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        for (commit in commits) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { onOpen(commit.sha) }.padding(vertical = 8.dp),
            ) {
                Text(commit.sha.take(7), style = MaterialTheme.typography.bodySmall, fontFamily = LocalCodeFont.current, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(commit.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** One line about something that happened: "mona requested a review from octo". */
@Composable
fun EventLine(event: TimelineEvent, now: Instant) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Avatar(event.actor, 20.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            "${event.actor.shownName} ${event.text} · ${RelativeTime.describe(event.date, now)}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A thread on a line: where it is, the code it was written on, the comments, and reply and resolve. */
@Composable
fun ThreadCard(thread: ReviewThread, now: Instant, actions: ThreadActions, showCode: Boolean = true) {
    // A resolved thread starts folded; resolving one here folds it.
    var shown by remember(thread.id, thread.isResolved) { mutableStateOf(!thread.isResolved) }
    var replying by remember(thread.id) { mutableStateOf(false) }
    var reply by remember(thread.id) { mutableStateOf("") }
    val first = thread.replies.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Under its own line of a diff the place is already on screen.
            if (showCode) {
                Text(
                    thread.path + thread.line?.let { ":$it" }.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = LocalCodeFont.current,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (thread.isOutdated) Tag("Outdated", LocalStateColors.current.pending)
            if (thread.isResolved) Tag("Resolved", LocalStateColors.current.merged)
        }
        if (!shown) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${first?.author?.owner.shownName} · ${thread.replies.size} ${if (thread.replies.size == 1) "comment" else "comments"}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { shown = true }) { Text("Show") }
            }
            return@Column
        }
        if (showCode) first?.diffHunk?.let { HunkTail(it) }
        for (comment in thread.replies) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Byline(comment.author?.owner, "", Color.Unspecified, comment.createdAt, now, avatar = 22)
                EditableText(comment.body, actions.textEdit(comment.commentId, comment.author?.owner, comment.body), actions.isSending, comment.url)
            }
        }
        if (replying) {
            val canSend = reply.isNotBlank() && !actions.isSending
            val send = {
                actions.reply(reply, thread) {
                    reply = ""
                    replying = false
                }
            }
            CommentField(reply, { reply = it }, "Reply", minLines = 2, fieldModifier = Modifier.sendsOnCtrlEnter(canSend, send))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = send,
                    enabled = canSend,
                ) { Text("Send reply") }
                TextButton(onClick = { replying = false }) { Text("Cancel") }
            }
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                // A thread whose first comment has no number cannot be replied to through the API.
                if (first?.databaseId != null) TextButton(onClick = { replying = true }) { Text("Reply") }
                if (!thread.isResolved && thread.viewerCanResolve) {
                    TextButton(onClick = { actions.setResolved(true, thread) }, enabled = !actions.isSending) { Text("Resolve thread") }
                }
                if (thread.isResolved && thread.viewerCanUnresolve) {
                    TextButton(onClick = { actions.setResolved(false, thread) }, enabled = !actions.isSending) { Text("Unresolve thread") }
                }
                if (thread.isResolved) TextButton(onClick = { shown = false }) { Text("Hide") }
            }
        }
    }
}

@Composable
fun Tag(text: String, color: Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = color,
        modifier = Modifier.background(color.copy(alpha = 0.14f), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** The last lines of the code a thread was written on. A long line scrolls sideways instead of wrapping. */
@Composable
private fun HunkTail(hunk: String) {
    val lines = remember(hunk) { DiffParser.tail(hunk) }
    if (lines.isEmpty()) return
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .horizontalScroll(rememberScrollState()),
    ) {
        // As wide as the longest line, so the tint of an added or removed line runs the whole width.
        Column(Modifier.width(IntrinsicSize.Max)) {
            HunkLines(lines)
        }
    }
}

@Composable
private fun HunkLines(lines: List<DiffLine>) {
    val colors = LocalStateColors.current
    Column {
        for (line in lines) {
            val (mark, tint) = when (line.kind) {
                DiffLine.Kind.ADDITION -> "+" to colors.open
                DiffLine.Kind.DELETION -> "-" to colors.closed
                else -> " " to Color.Transparent
            }
            Text(
                "$mark ${line.text}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = LocalCodeFont.current,
                softWrap = false,
                modifier = Modifier.fillMaxWidth().background(tint.copy(alpha = if (tint == Color.Transparent) 0f else 0.16f)).padding(horizontal = 8.dp, vertical = 1.dp),
            )
        }
    }
}
