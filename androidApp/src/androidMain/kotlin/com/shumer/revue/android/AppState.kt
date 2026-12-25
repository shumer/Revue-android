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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.shumer.revue.ReviewRequestWatcher
import com.shumer.revue.ReviewRequests
import com.shumer.revue.SettingsStore
import com.shumer.revue.UpdateStore

/** Everything that outlives a screen: the accounts, the lists already loaded, the scope loads run in. */
class AppState private constructor(context: Context) {
    /**
     * Loads run here, not in the scope of a composable: a load cancelled because its screen left
     * composition would leave the store saying "loading" for ever.
     */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val transport = KtorTransport()

    val settings = SettingsStore(PrivateFile(File(context.filesDir, "settings.json")))

    /** What waits for the review of each account, and what is new there. */
    val reviewRequests = ReviewRequestWatcher(PrivateFile(File(context.filesDir, "review-requests.json")))
    private val looking = Mutex()
    private val appContext = context.applicationContext

    /** Without a token: the repository of the app is public, and the check should not depend on an account. */
    val updates = UpdateStore(BuildInfo.version(context), GitHubClient(token = null, transport = transport)) { update, bytes ->
        Updater.install(appContext, update, bytes)
    }

    /** Looks at the review queue of every account and announces what is new, when the settings ask for it. */
    suspend fun checkReviewRequests() {
        // One look at a time: the screen and the background job may both ask.
        looking.withLock {
            val news = reviewRequests.check(accounts.state.value.accounts) { accounts.client(it) }
            if (settings.settings.value.notifiesReviewRequests) Notifications.post(appContext, news.flatMap(ReviewRequests::messages))
        }
    }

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

    companion object {
        @Volatile
        private var shared: AppState? = null

        /** One for the whole process: the screen and the background look share the accounts and what was seen. */
        fun get(context: Context): AppState = shared ?: synchronized(this) {
            shared ?: AppState(context.applicationContext).also { shared = it }
        }
    }

    private fun forgetQueues(accountId: String) {
        queues.keys.removeAll { it.first == accountId }
        repositoryLists.remove(accountId)
    }
}
