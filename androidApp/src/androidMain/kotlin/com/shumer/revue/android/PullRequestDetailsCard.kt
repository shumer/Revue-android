package com.shumer.revue.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shumer.revue.ErrorText
import com.shumer.revue.Loadable
import com.shumer.revue.Owner
import com.shumer.revue.PullRequestDetails
import com.shumer.revue.PullRequestState
import com.shumer.revue.valueOrNull

private enum class DetailsSheet { ASSIGNEES, LABELS, MILESTONE }

/**
 * Who is assigned, the labels, the milestone, the projects, the issues it closes, notifications, who took
 * part, the lock. Folded until asked for, and read only then. Every change is sent at once.
 */
@Composable
fun DetailsSection(state: PullRequestState, viewer: String, act: Act) {
    var open by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<DetailsSheet?>(null) }
    var removing by remember { mutableStateOf<Owner?>(null) }
    var locking by remember { mutableStateOf(false) }

    Section(
        "Details",
        trailing = {
            TextButton(onClick = {
                open = !open
                if (open) act { loadDetails() }
            }) { Text(if (open) "Hide" else "Show") }
        },
    ) {
        if (!open) return@Section
        when (val details = state.details) {
            Loadable.Idle, Loadable.Loading -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            is Loadable.Failed -> Column {
                Text("The details could not be loaded. ${ErrorText.describe(details.error)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { act { loadDetails() } }) { Text("Try again") }
            }
            is Loadable.Loaded -> DetailsBody(details.value, state, viewer, act, onSheet = { sheet = it }, onRemove = { removing = it }, onLock = { locking = true })
        }
    }

    val details = state.details.valueOrNull
    when (sheet) {
        DetailsSheet.ASSIGNEES -> PeopleSheet(
            title = "Assign",
            note = "The person is notified at once.",
            typedAction = { "Assign $it" },
            candidates = state.reviewerCandidates,
            listed = state.reviewerCandidates.valueOrNull.orEmpty().filter { person -> details?.assignees.orEmpty().none { it.login == person.login } },
            act = act,
            onPick = { act { setAssigned(true, it) } },
            onDismiss = { sheet = null },
        )
        DetailsSheet.LABELS -> LabelsSheet(state, act) { sheet = null }
        DetailsSheet.MILESTONE -> MilestoneSheet(state, act) { sheet = null }
        null -> Unit
    }
    removing?.let { person ->
        ConfirmDialog(
            title = "Remove ${person.login}?",
            text = "${person.login} is no longer assigned to this pull request.",
            confirm = "Remove",
            onConfirm = { act { setAssigned(false, person.login) } },
            onDismiss = { removing = null },
        )
    }
    if (locking) {
        ConfirmDialog(
            title = "Lock the conversation?",
            text = "Only people with write access to the repository can comment until it is unlocked.",
            confirm = "Lock",
            onConfirm = { act { setLocked(true) } },
            onDismiss = { locking = false },
        )
    }
}

/** One block of the details: its name, what can be done with it, and what it holds. */
@Composable
private fun DetailBlock(title: String, action: String? = null, enabled: Boolean = true, onAction: () -> Unit = {}, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 40.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            if (action != null) TextButton(onClick = onAction, enabled = enabled) { Text(action) }
        }
        content()
    }
}

@Composable
private fun Nothing(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun DetailsBody(
    details: PullRequestDetails,
    state: PullRequestState,
    viewer: String,
    act: Act,
    onSheet: (DetailsSheet) -> Unit,
    onRemove: (Owner) -> Unit,
    onLock: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val free = !state.isSending
    Column {
        DetailBlock("Assignees", "Edit", free, { onSheet(DetailsSheet.ASSIGNEES) }) {
            if (details.assignees.isEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Nothing("No one.")
                    TextButton(onClick = { act { setAssigned(true, viewer) } }, enabled = free) { Text("Assign yourself") }
                }
            }
            // A tap on a person offers to take them off.
            for (person in details.assignees) PersonRow(person, person.login, onClick = { onRemove(person) }) {}
        }
        DetailBlock("Labels", "Edit", free, { onSheet(DetailsSheet.LABELS) }) {
            if (details.labels.isEmpty()) Nothing("None yet.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (label in details.labels) LabelChip(label)
            }
        }
        DetailBlock("Projects") {
            when (val projects = state.projects) {
                Loadable.Idle, Loadable.Loading -> Nothing("Loading.")
                // A classic token reads projects only with the read:project scope.
                is Loadable.Failed -> Nothing("The projects could not be read. A classic token needs the read:project scope for them.")
                is Loadable.Loaded -> if (projects.value.isEmpty()) Nothing("None yet.") else Text(projects.value.joinToString(", "), style = MaterialTheme.typography.bodyLarge)
            }
        }
        DetailBlock("Milestone", "Edit", free, { onSheet(DetailsSheet.MILESTONE) }) {
            details.milestone?.let { Text(it.title, style = MaterialTheme.typography.bodyLarge) } ?: Nothing("No milestone.")
        }
        DetailBlock("Development") {
            if (details.closingIssues.isEmpty()) Nothing("Merging closes no issues.")
            // Issues are not part of this app, so one opens on GitHub.
            for (issue in details.closingIssues) {
                Text(
                    "#${issue.number} ${issue.title}" + if (issue.state == "CLOSED") " (closed)" else "",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().clickable { uriHandler.openWeb(issue.url) }.padding(vertical = 8.dp),
                )
            }
        }
        if (details.canSubscribe) {
            DetailBlock("Notifications", if (details.isSubscribed) "Unsubscribe" else "Subscribe", free, { act { setSubscribed(!details.isSubscribed) } }) {
                Nothing(if (details.isSubscribed) "You get notifications about this pull request." else "You get notifications only when you take part or are mentioned.")
            }
        }
        DetailBlock(if (details.participants.size == 1) "1 participant" else "${details.participants.size} participants") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (person in details.participants) {
                    // The login next to the avatar: a phone has no hover to ask for it.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(person, 22.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(person.login, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        if (details.isFromFork) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Maintainers can edit", style = MaterialTheme.typography.bodyLarge)
                    Nothing(if (details.isOwn) "Whether the maintainers of the repository may push to your branch." else "Only the author of the pull request can change this.")
                }
                Switch(checked = details.maintainerCanModify, onCheckedChange = { act { setMaintainerCanModify(it) } }, enabled = details.isOwn && free)
            }
        }
        if (details.isLocked) {
            TextButton(onClick = { act { setLocked(false) } }, enabled = free) { Text("Unlock conversation") }
        } else {
            TextButton(onClick = onLock, enabled = free) { Text("Lock conversation...") }
        }
    }
}

/** The first 100 labels of the repository. A tap sets or clears one, and the list stays open. */
@Composable
private fun LabelsSheet(state: PullRequestState, act: Act, onDismiss: () -> Unit) {
    var filter by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { act { loadRepositoryLabels() } }
    val set = state.details.valueOrNull?.labels.orEmpty().map { it.name }.toSet()

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text("Labels", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.size(12.dp))
            OutlinedTextField(value = filter, onValueChange = { filter = it }, label = { Text("Filter") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            when (val labels = state.repositoryLabels) {
                Loadable.Idle, Loadable.Loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                is Loadable.Failed -> ErrorNotice("The labels could not be loaded. ${ErrorText.describe(labels.error)}", Modifier.padding(vertical = 8.dp))
                is Loadable.Loaded -> LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(labels.value.filter { it.name.contains(filter.trim(), ignoreCase = true) }, key = { it.name }) { label ->
                        val isSet = label.name in set
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable(enabled = !state.isSending) { act { setLabel(label.name, !isSet) } }.heightIn(min = 48.dp),
                        ) {
                            Box(Modifier.weight(1f)) { LabelChip(label) }
                            if (isSet) Icon(Icons.Default.Check, contentDescription = "Set", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

/** The first 100 open milestones of the repository, and "No milestone". */
@Composable
private fun MilestoneSheet(state: PullRequestState, act: Act, onDismiss: () -> Unit) {
    LaunchedEffect(Unit) { act { loadMilestones() } }
    val current = state.details.valueOrNull?.milestone

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text("Milestone", style = MaterialTheme.typography.titleMedium)
            when (val milestones = state.milestones) {
                Loadable.Idle, Loadable.Loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                is Loadable.Failed -> ErrorNotice("The milestones could not be loaded. ${ErrorText.describe(milestones.error)}", Modifier.padding(vertical = 8.dp))
                is Loadable.Loaded -> LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(listOf(null) + milestones.value, key = { it?.number ?: 0 }) { milestone ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable {
                                onDismiss()
                                act { setMilestone(milestone) }
                            }.heightIn(min = 48.dp),
                        ) {
                            Text(milestone?.title ?: "No milestone", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            if (milestone?.number == current?.number) Icon(Icons.Default.Check, contentDescription = "Chosen", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}
