package com.shumer.revue.android

import com.shumer.revue.PreferencesFile
import com.shumer.revue.RepositoryListStore
import android.content.Context
import com.shumer.revue.Account
import com.shumer.revue.AccountStore
import com.shumer.revue.GitHubClient
import com.shumer.revue.KtorTransport
import com.shumer.revue.PagedStore
import com.shumer.revue.PullRequestQueue
import com.shumer.revue.PullRequestSummary
import com.shumer.revue.TokenReport
import com.shumer.revue.page
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** Everything that outlives a screen: the accounts, the lists already loaded, the scope loads run in. */
class AppState(context: Context) {
    /**
     * Loads run here, not in the scope of a composable: a load cancelled because its screen left
     * composition would leave the store saying "loading" for ever.
     */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val transport = KtorTransport()

    val accounts = AccountStore(
        file = PrivateFile(File(context.filesDir, "accounts.json")),
        vault = KeystoreTokenVault(context),
        makeClient = { baseUrl, token -> GitHubClient(baseUrl, token, transport) },
    )

    private val preferences = PreferencesFile(PrivateFile(File(context.filesDir, "preferences.json")))
    private val repositoryLists = mutableMapOf<String, RepositoryListStore>()

    /** The repositories of an account. Kept, so the list is where it was. Throws when the token cannot be read. */
    fun repositories(account: Account): RepositoryListStore =
        repositoryLists.getOrPut(account.id) { RepositoryListStore(account, accounts.client(account), preferences) }

    private val queues = mutableMapOf<Pair<String, PullRequestQueue>, PagedStore<PullRequestSummary>>()

    /** The list of one queue of one account. Kept, so coming back to it shows the rows at once. */
    fun queue(account: Account, queue: PullRequestQueue): PagedStore<PullRequestSummary> =
        queues.getOrPut(account.id to queue) {
            PagedStore(key = { it.ref }) { page -> accounts.client(account).page(queue, page) }
        }

    fun add(token: String, baseUrl: String, report: TokenReport) {
        val account = accounts.add(token, baseUrl, report)
        // A new token may see other pull requests than the one it replaces.
        forgetQueues(account.id)
    }

    fun remove(account: Account) {
        accounts.remove(account.id)
        preferences.forget(account.id)
        forgetQueues(account.id)
    }

    fun close() = scope.cancel()

    private fun forgetQueues(accountId: String) {
        queues.keys.removeAll { it.first == accountId }
        repositoryLists.remove(accountId)
    }
}
