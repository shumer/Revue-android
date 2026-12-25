package com.shumer.revue.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shumer.revue.Account
import com.shumer.revue.ErrorText
import com.shumer.revue.PullRequestRef
import com.shumer.revue.QuickOpen
import com.shumer.revue.RelativeTime
import com.shumer.revue.Repository
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The repositories of the account: an owner to choose, a search that runs on GitHub, the starred ones
 * and the list of the owner, paged. Typing "owner/name#12" or the address of a pull request offers to open it.
 */
@Composable
fun RepositoriesList(
    app: AppState,
    account: Account,
    onOpen: (String) -> Unit,
    onOpenPullRequest: (PullRequestRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The client needs the token of the account, and reading it can fail.
    val created = remember(account.id) { runCatching { app.repositories(account) } }
    val store = created.getOrElse {
        MessageState("Could not load the repositories", ErrorText.describe(it), modifier)
        return
    }
    val state by store.state.collectAsState()
    val list by store.list.state.collectAsState()
    val listState = rememberLazyListState()
    var text by remember(account.id) { mutableStateOf(state.search) }
    var owners by remember { mutableStateOf(false) }
    val now = remember(list.items) { Clock.System.now() }
    val pullRequest = QuickOpen.pullRequest(text)

    LaunchedEffect(store) {
        app.scope.launch { store.open() }
    }
    // GitHub is asked only for a text that stayed for a moment; every key press restarts the wait.
    LaunchedEffect(text) {
        if (pullRequest != null) return@LaunchedEffect
        delay(400)
        app.scope.launch { store.search(text) }
    }

    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
            Box {
                TextButton(onClick = { owners = true }) {
                    Avatar(state.selectedScope.owner, 24.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(state.selectedScope.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Choose the owner")
                }
                DropdownMenu(expanded = owners, onDismissRequest = { owners = false }) {
                    for (scope in state.scopes) {
                        DropdownMenuItem(
                            text = { Text(scope.title) },
                            leadingIcon = { Avatar(scope.owner, 24.dp) },
                            onClick = {
                                owners = false
                                app.scope.launch { store.select(scope) }
                            },
                        )
                    }
                }
            }
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Search by name, or owner/name#12") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp),
        )
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            if (pullRequest != null) {
                item(key = "pull-request") {
                    ListItem(
                        headlineContent = { Text("Open pull request ${pullRequest.repository} #${pullRequest.number}") },
                        modifier = Modifier.clickable { onOpenPullRequest(pullRequest) },
                    )
                }
                return@LazyColumn
            }
            if (state.search.isEmpty() && state.starred.isNotEmpty()) {
                item(key = "starred-title") { ListTitle("Starred") }
                items(state.starred.size, key = { "starred-${state.starred[it].id}" }) { index ->
                    val repository = state.starred[index]
                    RepositoryRow(repository, now, starred = true, onStar = { store.toggleStar(repository) }, onClick = { onOpen(repository.fullName) })
                }
                item(key = "list-title") { ListTitle("Most recently pushed") }
            }
            pagedItems(
                // A starred repository stands at the top and is not repeated here.
                state = list.copy(items = state.listed(list.items)),
                key = { it.id },
                failure = "Could not load the repositories",
                onReload = { app.scope.launch { store.list.reload() } },
                onLoadMore = { app.scope.launch { store.list.loadMore() } },
                empty = {
                    // Every repository of the owner is starred and stands above: there is nothing to say here.
                    if (list.items.isEmpty()) MessageState(
                        "No repositories",
                        if (state.search.isEmpty()) "${state.selectedScope.login} has no repositories this token can see." else "GitHub found no repository of ${state.selectedScope.login} with \"${state.search}\" in its name.",
                        Modifier.fillMaxWidth(),
                    )
                },
            ) { repository ->
                RepositoryRow(repository, now, starred = state.starred.any { it.id == repository.id },
                    onStar = {
                        store.toggleStar(repository)
                        // A list does not say what a fork was made from, so a starred fork asks for it.
                        app.scope.launch { store.completeStars() }
                    }, onClick = { onOpen(repository.fullName) })
            }
        }
    }
}

@Composable
fun ListTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun RepositoryRow(repository: Repository, now: Instant, starred: Boolean, onStar: () -> Unit, onClick: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 64.dp).padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    // The name alone, the same in every section. The owner is in the line under it, which may be cut.
                    repository.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (repository.isPrivate) {
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Default.Lock, contentDescription = "Private", tint = muted, modifier = Modifier.size(14.dp))
                }
            }
            repository.description?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val notes = listOfNotNull(
                repository.owner.login,
                repository.language,
                repository.pushedAt?.let { "pushed ${RelativeTime.describe(it, now)}" },
                repository.forkNote,
                "archived".takeIf { repository.archived },
            )
            Text(notes.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onStar) {
            Icon(
                Icons.Default.Star,
                contentDescription = if (starred) "Remove the star" else "Star",
                tint = if (starred) LocalStateColors.current.pending else MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}
