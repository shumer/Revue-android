package com.shumer.revue

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** Pull requests that started waiting for the review of one account since the last look. */
data class ReviewRequestNews(val account: Account, val pullRequests: List<PullRequestSummary>)

/** One notification, and where a tap on it leads. */
data class ReviewRequestMessage(
    val id: String,
    val title: String,
    val subtitle: String,
    val body: String,
    val account: String,
    /** The pull request to open, or null to open the review queue. */
    val ref: PullRequestRef?,
)

object ReviewRequests {
    /** How often the queues are read while the app is open. One search request per account each time. */
    val INTERVAL: Duration = 5.minutes

    /** More new pull requests than this at once become one notification instead of a stack of them. */
    const val INDIVIDUAL_LIMIT = 3

    fun key(ref: PullRequestRef): String = "${ref.repository}#${ref.number}"

    /**
     * What is new in the queue. Nothing on the first look at an account: everything already waiting
     * when notifications were turned on is not news.
     */
    fun fresh(current: List<PullRequestSummary>, seen: List<String>?): List<PullRequestSummary> {
        val known = seen?.toSet() ?: return emptyList()
        return current.filter { key(it.ref) !in known }
    }

    fun messages(news: ReviewRequestNews): List<ReviewRequestMessage> {
        val pulls = news.pullRequests
        if (pulls.size > INDIVIDUAL_LIMIT) {
            return listOf(
                ReviewRequestMessage(
                    id = "queue-${news.account.id}",
                    title = "${pulls.size} pull requests are waiting for your review",
                    subtitle = news.account.login,
                    body = pulls.take(INDIVIDUAL_LIMIT).joinToString(", ") { key(it.ref) } + " and more",
                    account = news.account.id,
                    ref = null,
                ),
            )
        }
        return pulls.map { pull ->
            ReviewRequestMessage(
                id = "${news.account.id}-${key(pull.ref)}",
                title = "Review requested",
                subtitle = key(pull.ref),
                body = pull.author?.let { "${pull.title}, by ${it.login}" } ?: pull.title,
                account = news.account.id,
                ref = pull.ref,
            )
        }
    }
}

/** How many pull requests wait for the review of an account, as of the last look. */
data class Waiting(val count: Int, /** The queue is longer than the page that was read. */ val hasMore: Boolean) {
    /** "3", or "30+" for a queue longer than one page. */
    val text: String get() = if (hasMore) "$count+" else count.toString()
}

/**
 * Reads the review queue of every account and says what appeared in it since the last time.
 * What was already seen is kept in a file, so a request that arrived while the app was closed is still news.
 */
class ReviewRequestWatcher(private val file: TextFile) {
    private val serializer = MapSerializer(String.serializer(), ListSerializer(String.serializer()))
    private val counts = MutableStateFlow<Map<String, Waiting>>(emptyMap())

    /** By account id. An account that was not looked at yet, or whose look failed, has no entry. */
    val waiting: StateFlow<Map<String, Waiting>> = counts.asStateFlow()

    /** Why the last look failed, shown in the settings. Null after a look that worked. */
    var error: Throwable? = null
        private set

    private var seen: Map<String, List<String>> = try {
        file.read()?.let { GitHubClient.json.decodeFromString(serializer, it) }.orEmpty()
    } catch (e: Exception) {
        // Without the record every account gets a first look again, which announces nothing.
        error = e
        emptyMap()
    }

    /** Only the first page of each queue is read; a queue longer than that announces what is on it. */
    suspend fun check(accounts: List<Account>, client: (Account) -> GitHubClient): List<ReviewRequestNews> {
        val news = mutableListOf<ReviewRequestNews>()
        var failure: Throwable? = null
        var waiting = counts.value
        for (account in accounts) {
            try {
                // Without the marks of the rows: a look only needs to know which pull requests wait.
                val page = client(account).searchPullRequests(PullRequestQueue.REVIEW_REQUESTED.searchText, 1)
                waiting = waiting + (account.id to Waiting(page.items.size, page.hasNext))
                val fresh = ReviewRequests.fresh(page.items, seen[account.id])
                if (fresh.isNotEmpty()) news += ReviewRequestNews(account, fresh)
                seen = seen + (account.id to page.items.map { ReviewRequests.key(it.ref) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e
                // A number from an earlier look would be shown as current.
                waiting = waiting - account.id
            }
        }
        // Accounts that were removed do not need a record any more.
        val known = accounts.map { it.id }.toSet()
        counts.value = waiting.filterKeys { it in known }
        seen = seen.filterKeys { it in known }
        try {
            file.write(GitHubClient.json.encodeToString(serializer, seen))
        } catch (e: Exception) {
            failure = e
        }
        error = failure
        return news
    }
}
