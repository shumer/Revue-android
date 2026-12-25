package com.shumer.revue.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.shumer.revue.Account
import com.shumer.revue.AccountStore
import com.shumer.revue.ApiAddress
import com.shumer.revue.ErrorText
import com.shumer.revue.GitHubClient
import com.shumer.revue.KtorTransport
import com.shumer.revue.Loadable
import com.shumer.revue.PagedStore
import com.shumer.revue.PullRequestQueue
import com.shumer.revue.PullRequestSummary
import com.shumer.revue.page
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

// Everything below the window is temporary: it proves that the stores of `shared` run in a desktop window.
// The real screens come from the `ui` module, and its `AppState` replaces `DesktopState`.

fun main() = application {
    val state = remember { DesktopState(appDirectory()) }
    Window(onCloseRequest = ::exitApplication, title = "Revue", state = rememberWindowState(width = 1100.dp, height = 760.dp)) {
        MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
            Surface(Modifier.fillMaxSize()) { TemporaryRoot(state) }
        }
    }
}

/** Temporary. What outlives a screen: the accounts, the queues already loaded, the scope loads run in. */
class DesktopState(directory: File) {
    /** Loads run here, not in the scope of a composable, so a screen that leaves cannot cancel one. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val transport = KtorTransport()

    val accounts = AccountStore(
        file = PrivateFile(File(directory, "accounts.json")),
        vault = DpapiTokenVault(File(directory, "tokens")),
        makeClient = { baseUrl, token -> GitHubClient(baseUrl, token, transport) },
    )

    private val queues = mutableMapOf<Pair<String, PullRequestQueue>, PagedStore<PullRequestSummary>>()

    fun queue(account: Account, queue: PullRequestQueue): PagedStore<PullRequestSummary> =
        queues.getOrPut(account.id to queue) {
            PagedStore(key = { it.ref }) { page -> accounts.client(account).page(queue, page) }
        }

    /** A new token may see other pull requests, and a removed account has none. */
    fun forgetQueues(accountId: String) {
        queues.keys.removeAll { it.first == accountId }
    }
}

@Composable
private fun TemporaryRoot(state: DesktopState) {
    val snapshot by state.accounts.state.collectAsState()
    var adding by remember { mutableStateOf(false) }
    val account = snapshot.selected
    if (account == null || adding) {
        AddAccount(state, onDone = { adding = false }, canCancel = account != null)
        return
    }
    var queue by remember { mutableStateOf(PullRequestQueue.REVIEW_REQUESTED) }
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(260.dp).fillMaxHeight().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Queues", style = MaterialTheme.typography.labelLarge)
            for (entry in PullRequestQueue.entries) SideRow(entry.title, entry == queue) { queue = entry }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text("Accounts", style = MaterialTheme.typography.labelLarge)
            for (entry in snapshot.accounts) SideRow(entry.login, entry.id == account.id) { state.accounts.select(entry.id) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { adding = true }) { Text("Add account") }
            RemoveAccount(state, account)
        }
        Queue(state, state.queue(account, queue), Modifier.weight(1f))
    }
}

@Composable
private fun SideRow(title: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        title,
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(8.dp),
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
    )
}

@Composable
private fun RemoveAccount(state: DesktopState, account: Account) {
    var asking by remember { mutableStateOf(false) }
    TextButton(onClick = { asking = true }) { Text("Remove ${account.login}") }
    if (!asking) return
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Remove ${account.login}?") },
        text = { Text("Its token is deleted from this computer.") },
        confirmButton = {
            TextButton(onClick = {
                asking = false
                state.accounts.remove(account.id)
                state.forgetQueues(account.id)
            }) { Text("Remove") }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
    )
}

@Composable
private fun AddAccount(state: DesktopState, onDone: () -> Unit, canCancel: Boolean) {
    // The token lives in memory only, while it is being typed.
    var token by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    Column(Modifier.padding(24.dp).widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Add account", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(
            token, { token = it }, Modifier.fillMaxWidth(),
            label = { Text("Personal access token") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
        )
        OutlinedTextField(
            address, { address = it }, Modifier.fillMaxWidth(),
            label = { Text("API address (empty for github.com)") }, singleLine = true,
        )
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = token.isNotBlank() && !checking, onClick = {
                val baseUrl = ApiAddress.parse(address)
                if (baseUrl == null) {
                    error = "The API address must start with https://"
                    return@Button
                }
                checking = true
                error = null
                state.scope.launch {
                    try {
                        val account = state.accounts.add(token, baseUrl, state.accounts.inspect(token, baseUrl))
                        state.forgetQueues(account.id)
                        onDone()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = ErrorText.describe(e)
                    } finally {
                        checking = false
                    }
                }
            }) { Text(if (checking) "Checking..." else "Add account") }
            if (canCancel) TextButton(onClick = onDone) { Text("Cancel") }
        }
    }
}

@Composable
private fun Queue(state: DesktopState, store: PagedStore<PullRequestSummary>, modifier: Modifier) {
    val list by store.state.collectAsState()
    LaunchedEffect(store) {
        if (list.first == Loadable.Idle) state.scope.launch { store.reload() }
    }
    Column(modifier.padding(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(enabled = !list.isReloading, onClick = { state.scope.launch { store.reload() } }) { Text("Reload") }
            list.reloadError?.let { Text(ErrorText.describe(it), color = MaterialTheme.colorScheme.error) }
        }
        when (val first = list.first) {
            Loadable.Idle, Loadable.Loading -> CircularProgressIndicator(Modifier.padding(24.dp))
            is Loadable.Failed -> Text(ErrorText.describe(first.error), color = MaterialTheme.colorScheme.error)
            is Loadable.Loaded -> LazyColumn {
                if (list.items.isEmpty()) item { Text("Nothing here.", Modifier.padding(8.dp)) }
                items(list.items, key = { "${it.ref.repository}#${it.ref.number}" }) { row ->
                    Column(Modifier.fillMaxWidth().padding(8.dp)) {
                        Text(row.title, fontWeight = FontWeight.Medium)
                        Text(
                            "${row.ref.repository} #${row.ref.number}" + row.author?.let { " by ${it.login}" }.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    HorizontalDivider()
                }
                if (list.hasNext) item {
                    TextButton(enabled = !list.isLoadingMore, onClick = { state.scope.launch { store.loadMore() } }) { Text("Load more") }
                }
                list.moreError?.let { item { Text(ErrorText.describe(it), color = MaterialTheme.colorScheme.error) } }
            }
        }
    }
}
