package com.shumer.revue.ui

import com.shumer.revue.Shortcuts
import com.shumer.revue.PreferencesFile
import com.shumer.revue.RepositoryListStore
import com.shumer.revue.Platform
import com.shumer.revue.Account
import com.shumer.revue.AccountStore
import com.shumer.revue.GitHubClient
import com.shumer.revue.KtorTransport
import com.shumer.revue.PagedStore
import com.shumer.revue.PullRequestQueue
import com.shumer.revue.PullRequestSummary
import com.shumer.revue.TokenReport
import com.shumer.revue.page
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.shumer.revue.ReviewRequestWatcher
import com.shumer.revue.ReviewRequests
import com.shumer.revue.SettingsStore
import com.shumer.revue.UpdateStore

/** Everything that outlives a screen: the accounts, the lists already loaded, the scope loads run in. */
class AppState(val platform: Platform) {
    /** What the screens offer to a keyboard. The host calls `run` on it for the keys of its platform. */
    val shortcuts = Shortcuts()

    /**
     * Loads run here, not in the scope of a composable: a load cancelled because its screen left
     * composition would leave the store saying "loading" for ever.
     */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val transport = KtorTransport()

    val settings = SettingsStore(platform.file("settings.json"))

    /** What waits for the review of each account, and what is new there. */
    val reviewRequests = ReviewRequestWatcher(platform.file("review-requests.json"))
    private val looking = Mutex()

    /** Without a token: the repository of the app is public, and the check should not depend on an account. */
    val updates = UpdateStore(platform.version, GitHubClient(token = null, transport = transport), platform.installer)

    /** Looks at the review queue of every account and announces what is new, when the settings ask for it. */
    suspend fun checkReviewRequests() {
        // One look at a time: the screen and the background job may both ask.
        looking.withLock {
            val news = reviewRequests.check(accounts.state.value.accounts) { accounts.client(it) }
            if (settings.settings.value.notifiesReviewRequests) platform.notifier.post(news.flatMap(ReviewRequests::messages))
        }
    }

    val accounts = AccountStore(
        file = platform.file("accounts.json"),
        vault = platform.vault,
        makeClient = { baseUrl, token -> GitHubClient(baseUrl, token, transport) },
    )

    private val preferences = PreferencesFile(platform.file("preferences.json"))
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

    private fun forgetQueues(accountId: String) {
        queues.keys.removeAll { it.first == accountId }
        repositoryLists.remove(accountId)
    }
}
