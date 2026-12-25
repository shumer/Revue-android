package com.shumer.revue.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shumer.revue.Account
import com.shumer.revue.ErrorText
import com.shumer.revue.Loadable
import com.shumer.revue.NewPullRequestState
import com.shumer.revue.NewPullRequestStore
import com.shumer.revue.PullRequestRef
import com.shumer.revue.valueOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** A button that shows a choice and opens the list to choose from. */
@Composable
fun <Option> Picker(label: String, value: String?, options: List<Option>, name: (Option) -> String, onPick: (Option) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, enabled = options.isNotEmpty(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(value ?: label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = label)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (option in options) {
                DropdownMenuItem(text = { Text(name(option)) }, onClick = {
                    open = false
                    onPick(option)
                })
            }
        }
    }
}

/** The form for a new pull request: where the changes come from, where they go, a title and a description. */
@Composable
fun NewPullRequestScreen(app: AppState, account: Account, repository: String, onBack: () -> Unit, onCreated: (PullRequestRef) -> Unit) {
    val created = remember(repository, account.id) { runCatching { NewPullRequestStore(repository, account.login, app.accounts.client(account)) } }
    val store = created.getOrNull()
    val state by (store?.state ?: remember { MutableStateFlow(NewPullRequestState()) }).collectAsState()
    // Typed text lives in memory only; leaving the form drops it.
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf(false) }
    LaunchedEffect(store) { store?.let { app.scope.launch { it.load() } } }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("New pull request") },
                    navigationIcon = { BackButton(onBack) },
                )
                if (state.isSending) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
    ) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding)
        val failure = created.exceptionOrNull() ?: (state.repositories as? Loadable.Failed)?.error
        val repositories = state.repositories.valueOrNull
        when {
            failure != null -> MessageState("Could not load the repository", ErrorText.describe(failure), modifier, action = "Try again".takeIf { store != null }) {
                store?.let { app.scope.launch { it.load() } }
            }
            repositories == null || store == null -> Box(modifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> Column(
                modifier.imePadding().verticalScroll(rememberScrollState()).padding(16.dp)
                    .sendsOnCtrlEnter(state.problem(title) == null && !state.isSending) { app.scope.launch { store.create(title, body, draft)?.let(onCreated) } },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Changes from", style = MaterialTheme.typography.labelLarge)
                Picker("Repository", state.source?.fullName, repositories, { it.fullName }, { app.scope.launch { store.selectSource(it) } })
                BranchPicker("Branch with the changes", state.head, state.sourceBranches) { store.selectHead(it) }
                Text("Into", style = MaterialTheme.typography.labelLarge)
                Picker("Repository", state.target?.fullName, repositories, { it.fullName }, { app.scope.launch { store.selectTarget(it) } })
                BranchPicker("Branch they go into", state.base, state.targetBranches) { store.selectBase(it) }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Description") }, minLines = 4, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Create as draft", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Switch(checked = draft, onCheckedChange = { draft = it })
                }
                val problem = state.problem(title)
                problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Button(
                    onClick = { app.scope.launch { store.create(title, body, draft)?.let(onCreated) } },
                    enabled = problem == null && !state.isSending,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) { Text(if (draft) "Create draft pull request" else "Create pull request", fontWeight = FontWeight.SemiBold) }
            }
        }
    }

    state.error?.let { error ->
        AlertDialog(
            onDismissRequest = { store?.clearError() },
            title = { Text("GitHub did not create the pull request") },
            text = { Text(ErrorText.describe(error)) },
            confirmButton = { TextButton(onClick = { store?.clearError() }) { Text("OK") } },
        )
    }
}

@Composable
private fun BranchPicker(label: String, value: String?, branches: Loadable<List<String>>, onPick: (String) -> Unit) {
    when (branches) {
        is Loadable.Failed -> ErrorNotice("The branches could not be loaded. ${ErrorText.describe(branches.error)}")
        else -> Picker(if (branches is Loadable.Loaded) label else "Loading the branches", value, branches.valueOrNull.orEmpty(), { it }, onPick)
    }
}
