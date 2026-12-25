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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shumer.revue.Check
import kotlin.time.Instant
import com.shumer.revue.CheckState
import com.shumer.revue.CheckSummary
import com.shumer.revue.CopilotEffort
import com.shumer.revue.ErrorText
import com.shumer.revue.Loadable
import com.shumer.revue.MergeMethod
import com.shumer.revue.MergeStanding
import com.shumer.revue.Owner
import com.shumer.revue.PullRequest
import com.shumer.revue.PullRequestState
import com.shumer.revue.PullRequestStatus
import com.shumer.revue.PullRequestStore
import com.shumer.revue.ReviewEvent
import com.shumer.revue.ReviewRules
import com.shumer.revue.valueOrNull

/** Runs something on the store in the scope that outlives the screen. */
typealias Act = (suspend PullRequestStore.() -> Unit) -> Unit

/** A block of the pull request screen under a heading. */
@Composable
fun Section(title: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 40.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            trailing()
        }
        content()
    }
}

/** A confirmation for something that cannot be taken back with one tap. */
@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, dismiss: String = "Cancel") {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text(confirm, color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismiss) } },
    )
}

@Composable
fun PersonRow(owner: Owner?, name: String, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 48.dp),
    ) {
        Avatar(owner, 28.dp)
        Spacer(Modifier.width(10.dp))
        Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        trailing()
    }
}

@Composable
private fun StateMark(icon: ImageVector, text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, color = color)
    }
}

/** Copilot first, then everyone who gave a verdict, then the people whose review is still awaited. */
@Composable
fun ReviewersSection(state: PullRequestState, pullRequest: PullRequest, store: PullRequestStore, act: Act, onShowCopilotReview: () -> Unit) {
    val colors = LocalStateColors.current
    var asking by remember { mutableStateOf(false) }
    var takingBack by remember { mutableStateOf<Owner?>(null) }
    var copilotMenu by remember { mutableStateOf(false) }
    val requested = pullRequest.requestedReviewers.orEmpty()

    Section("Reviewers", trailing = { TextButton(onClick = { asking = true }, enabled = !state.isSending) { Text("Request review") } }) {
        val copilot = state.copilot.valueOrNull
        if (copilot != null && store.offersCopilot) {
            PersonRow(Owner("Copilot"), "Copilot") {
                if (copilot.isRequested) StateMark(Glyphs.Clock, "Awaited", colors.pending)
                Box {
                    // While a review is awaited Copilot cannot be asked again, but its last review can still be shown.
                    if (!copilot.isRequested || state.lastCopilotReview != null) {
                        TextButton(onClick = { copilotMenu = true }, enabled = !state.isSending) { Text(if (copilot.isRequested) "More" else "Ask") }
                    }
                    DropdownMenu(expanded = copilotMenu, onDismissRequest = { copilotMenu = false }) {
                        if (state.lastCopilotReview != null) {
                            DropdownMenuItem(text = { Text("Show its last review") }, onClick = {
                                copilotMenu = false
                                onShowCopilotReview()
                            })
                        }
                        if (!copilot.isRequested) {
                            for (effort in copilot.efforts) {
                                DropdownMenuItem(
                                    text = { Text(effort.title + if (effort == copilot.defaultEffort) " (default)" else "") },
                                    onClick = {
                                        copilotMenu = false
                                        act { requestCopilotReview(effort) }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        if (state.copilot is Loadable.Failed) {
            Text("Where Copilot stands could not be read.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        for (verdict in state.verdicts) {
            PersonRow(verdict.reviewer, verdict.reviewer.login) {
                if (verdict.approved) StateMark(Icons.Default.Check, "Approved", colors.open) else StateMark(Icons.Default.Close, "Changes requested", colors.closed)
            }
        }
        for (person in requested) {
            PersonRow(person, person.login, onClick = { takingBack = person }) { StateMark(Glyphs.Clock, "Awaited", colors.pending) }
        }
        if (state.verdicts.isEmpty() && requested.isEmpty()) {
            Text("Nobody reviewed this yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
        }
    }

    takingBack?.let { person ->
        ConfirmDialog(
            title = "Take back the request?",
            text = "${person.login} is no longer asked to review this pull request.",
            confirm = "Take back",
            onConfirm = { act { setReviewRequested(false, person.login) } },
            onDismiss = { takingBack = null },
        )
    }
    if (asking) RequestReviewSheet(state, act, onDismiss = { asking = false })
}

/** The people who can be asked, narrowed by what is typed. A login that is not listed can still be asked. */
@Composable
private fun RequestReviewSheet(state: PullRequestState, act: Act, onDismiss: () -> Unit) {
    PeopleSheet(
        title = "Request review",
        note = "The person is notified at once.",
        typedAction = { "Ask $it" },
        candidates = state.reviewerCandidates,
        listed = state.askableReviewers.orEmpty(),
        act = act,
        onPick = { act { setReviewRequested(true, it) } },
        onDismiss = onDismiss,
    )
}

/**
 * A list of the people of the repository with a filter, to pick one. A login that is not in the list can be
 * typed and used as it is: GitHub lists only the first 100.
 */
@Composable
fun PeopleSheet(
    title: String,
    note: String,
    typedAction: (String) -> String,
    candidates: Loadable<List<Owner>>,
    listed: List<Owner>,
    act: Act,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var filter by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { act { loadReviewerCandidates() } }

    fun pick(login: String) {
        onDismiss()
        onPick(login)
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.size(12.dp))
            OutlinedTextField(
                value = filter,
                onValueChange = { filter = it },
                label = { Text("Login") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
            val typed = filter.trim()
            when (candidates) {
                Loadable.Idle, Loadable.Loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                is Loadable.Failed -> ErrorNotice("The list of people could not be loaded. ${ErrorText.describe(candidates.error)}", Modifier.padding(vertical = 8.dp))
                is Loadable.Loaded -> LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(listed.filter { it.login.contains(typed, ignoreCase = true) }, key = { it.login }) { person ->
                        PersonRow(person, person.login, onClick = { pick(person.login) }) {}
                    }
                }
            }
            if (typed.isNotEmpty() && listed.none { it.login.equals(typed, ignoreCase = true) }) {
                OutlinedButton(onClick = { pick(typed) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(typedAction(typed)) }
            }
        }
    }
}

@Composable
fun CheckMark(state: CheckState) {
    val colors = LocalStateColors.current
    val (icon, color) = when (state) {
        CheckState.SUCCESS -> Icons.Default.Check to colors.open
        CheckState.FAILURE -> Icons.Default.Close to colors.closed
        CheckState.PENDING -> Glyphs.Clock to colors.pending
        CheckState.CANCELLED, CheckState.SKIPPED, CheckState.NEUTRAL -> Icons.Default.Close to colors.draft
    }
    Icon(icon, contentDescription = state.name.lowercase(), tint = color, modifier = Modifier.size(20.dp))
}

/** "1m 12s" for a check that ran, nothing for one that reports no times. */
fun duration(check: Check): String? = duration(check.startedAt, check.completedAt)

fun duration(startedAt: Instant?, completedAt: Instant?): String? {
    val seconds = (completedAt ?: return null).epochSeconds - (startedAt ?: return null).epochSeconds
    return if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s"
}

/**
 * The checks of a commit or of a release: the verdict, how many ended how, and the list, which opens by itself
 * when something needs a look. A check run opens inside the app; a commit status is only a link.
 */
@Composable
fun ChecksSection(checks: Loadable<List<Check>>, onOpen: (Check.Run) -> Unit) {
    val uriHandler = LocalUriHandler.current
    when (checks) {
        Loadable.Idle, Loadable.Loading -> Unit
        is Loadable.Failed -> Section("Checks") {
            Text(
                "The checks could not be loaded. ${ErrorText.describe(checks.error)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        is Loadable.Loaded -> {
            val summary = CheckSummary.of(checks.value) ?: return
            var open by remember(summary.state) { mutableStateOf(summary.state == CheckState.FAILURE || summary.state == CheckState.PENDING) }
            Column(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { open = !open }.heightIn(min = 56.dp),
                ) {
                    CheckMark(summary.state)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(summary.title, style = MaterialTheme.typography.titleSmall)
                        Text(summary.counts, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = if (open) "Hide the checks" else "Show the checks")
                }
                if (open) {
                    for (check in checks.value) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable(enabled = check.run != null || check.url != null) {
                                check.run?.let(onOpen) ?: uriHandler.openWeb(check.url)
                            }.heightIn(min = 48.dp),
                        ) {
                            CheckMark(check.state)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(check.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                listOfNotNull(check.detail, duration(check)).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Whether the pull request can be merged, and everything that changes its state. */
@Composable
fun MergeSection(state: PullRequestState, pullRequest: PullRequest, store: PullRequestStore, act: Act) {
    var merging by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val wide = Modifier.fillMaxWidth().heightIn(min = 48.dp)

    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (pullRequest.status) {
            PullRequestStatus.OPEN, PullRequestStatus.DRAFT -> {
                val isDraft = pullRequest.status == PullRequestStatus.DRAFT
                // A draft cannot be merged whatever GitHub says about its branch, so it is not "blocked" here.
                val standing = (state.mergeStanding ?: MergeStanding.CHECKING).let { if (isDraft && it == MergeStanding.BLOCKED) MergeStanding.CHECKING else it }
                Text(if (isDraft) "This pull request is a draft" else standing.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    if (isDraft) "Mark it ready for review to merge it." else standing.reason,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val canMerge = !isDraft && standing != MergeStanding.CONFLICTS && !state.isSending
                // Filled only when GitHub reports the pull request as ready.
                if (standing == MergeStanding.READY && !isDraft) {
                    Button(onClick = { merging = true }, enabled = canMerge, modifier = wide) { Text(standing.mergeLabel) }
                } else {
                    OutlinedButton(onClick = { merging = true }, enabled = canMerge, modifier = wide) { Text(standing.mergeLabel) }
                }
                standing.mergeNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                // Draft and ready need the node id, which GitHub may leave out.
                if (pullRequest.nodeId != null) {
                    OutlinedButton(onClick = { act { setDraft(!isDraft) } }, enabled = !state.isSending, modifier = wide) {
                        Text(if (isDraft) "Ready for review" else "Convert to draft")
                    }
                }
                OutlinedButton(onClick = { closing = true }, enabled = !state.isSending, modifier = wide) { Text("Close pull request") }
            }
            PullRequestStatus.CLOSED -> {
                Text("This pull request is closed", style = MaterialTheme.typography.titleSmall)
                OutlinedButton(onClick = { act { setOpen(true) } }, enabled = !state.isSending, modifier = wide) { Text("Reopen pull request") }
            }
            PullRequestStatus.MERGED -> {
                Text("This pull request is merged", style = MaterialTheme.typography.titleSmall)
                // Knowing whether GitHub deletes merged branches itself takes the repository settings.
                LaunchedEffect(Unit) { act { loadMergeSettings() } }
                store.deletableBranch?.let { branch ->
                    OutlinedButton(onClick = { deleting = true }, enabled = !state.isSending, modifier = wide) { Text("Delete branch $branch") }
                }
                if (state.branchDeleted) Text("The branch is deleted.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    if (closing) {
        ConfirmDialog("Close this pull request?", "It can be reopened later.", "Close pull request", onConfirm = { act { setOpen(false) } }, onDismiss = { closing = false })
    }
    if (deleting) {
        ConfirmDialog(
            "Delete the branch?", "${pullRequest.head.ref} is deleted from ${store.ref.repository}.", "Delete branch",
            onConfirm = { act { deleteBranch() } }, onDismiss = { deleting = false },
        )
    }
    if (merging) MergeSheet(state, pullRequest, act, onDismiss = { merging = false })
}

/** The last step of a merge: the method, and a button that names it. */
@Composable
private fun MergeSheet(state: PullRequestState, pullRequest: PullRequest, act: Act, onDismiss: () -> Unit) {
    LaunchedEffect(Unit) { act { loadMergeSettings() } }
    val methods = state.mergeSettings?.methods ?: MergeMethod.entries
    var chosen by remember { mutableStateOf<MergeMethod?>(null) }
    val method = chosen?.takeIf { it in methods } ?: methods.first()

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text("Merge into ${pullRequest.base.ref}", style = MaterialTheme.typography.titleMedium)
            Text(
                "The commit on screen is merged. If the branch moved since, GitHub refuses and the pull request has to be reloaded.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (option in methods) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { chosen = option }.heightIn(min = 48.dp),
                ) {
                    RadioButton(selected = option == method, onClick = { chosen = option })
                    Text(option.action, style = MaterialTheme.typography.bodyLarge)
                }
            }
            Button(
                onClick = {
                    onDismiss()
                    act { merge(method) }
                },
                enabled = !state.isSending,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 52.dp),
            ) { Text(method.action) }
        }
    }
}

/** The last step of a review: the verdict, a summary, and a button named after the verdict. */
@Composable
fun ReviewSheet(state: PullRequestState, act: Act, onDismiss: () -> Unit) {
    var event by remember { mutableStateOf(ReviewEvent.COMMENT) }
    var summary by remember { mutableStateOf("") }
    val pending = state.pending.size
    val problem = ReviewRules.problem(event, summary, pending)

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text("Review", style = MaterialTheme.typography.titleMedium)
            for (option in ReviewEvent.entries) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { event = option }.heightIn(min = 48.dp),
                ) {
                    RadioButton(selected = option == event, onClick = { event = option })
                    Text(option.title, style = MaterialTheme.typography.bodyLarge)
                }
            }
            OutlinedTextField(value = summary, onValueChange = { summary = it }, label = { Text("Summary") }, minLines = 3, modifier = Modifier.fillMaxWidth())
            if (pending > 0) {
                Text(
                    if (pending == 1) "1 pending comment on a line is sent with it." else "$pending pending comments on lines are sent with it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            problem?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
            Button(
                onClick = {
                    act { if (submitReview(event, summary)) onDismiss() }
                },
                enabled = problem == null && !state.isSending,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 52.dp),
            ) { Text(event.action, fontWeight = FontWeight.SemiBold) }
        }
    }
}
