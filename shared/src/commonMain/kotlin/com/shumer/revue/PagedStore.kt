package com.shumer.revue

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The state of something fetched from GitHub. */
sealed interface Loadable<out Value> {
    data object Idle : Loadable<Nothing>
    data object Loading : Loadable<Nothing>
    data class Loaded<Value>(val value: Value) : Loadable<Value>
    data class Failed(val error: Throwable) : Loadable<Nothing>
}

/** A state that shows a change on its way to GitHub and the last one GitHub refused. */
interface SendingState<Self> {
    val isSending: Boolean
    fun sending(isSending: Boolean): Self
    fun refused(error: Throwable?): Self
}

/**
 * Sends one change at a time and keeps a refusal for the screen to show. Returns the result, or null when
 * another change is on its way or GitHub refused. Every store that changes something goes through this.
 */
suspend fun <State : SendingState<State>, Value> MutableStateFlow<State>.send(change: suspend () -> Value): Value? {
    if (value.isSending) return null
    update { it.sending(true).refused(null) }
    return try {
        change()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        update { it.refused(e) }
        null
    } finally {
        update { it.sending(false) }
    }
}

data class PagedState<Item>(
    val items: List<Item> = emptyList(),
    /** The first page: not asked for yet, on its way, on screen, or failed with nothing to show. */
    val first: Loadable<Unit> = Loadable.Idle,
    val hasNext: Boolean = false,
    /** A reload the person asked for is on its way and the rows stay on screen meanwhile. */
    val isReloading: Boolean = false,
    /** That reload failed. The rows are kept, so the failure is shown next to them. */
    val reloadError: Throwable? = null,
    val isLoadingMore: Boolean = false,
    val moreError: Throwable? = null,
)

/**
 * A list from GitHub that grows a page at a time as the person scrolls, the way a phone shows one.
 * Every paged screen uses this, so the stale-answer guard and the page arithmetic exist once.
 * Not thread-safe: it is used from the main thread only.
 */
class PagedStore<Item>(
    /** What makes two rows the same one. A search can return a row again on the next page. */
    private val key: (Item) -> Any,
    private val loader: suspend (page: Int) -> Page<Item>,
) {
    private val current = MutableStateFlow(PagedState<Item>())
    val state: StateFlow<PagedState<Item>> = current.asStateFlow()

    /** How many pages are on screen. */
    private var pages = 0

    /** Grows with every load that starts over, so an answer to an older one is dropped. */
    private var generation = 0

    /** The first load, a retry after a failure and a pull to refresh. Starts over from the first page. */
    suspend fun reload() {
        val mine = ++generation
        val hadRows = current.value.first is Loadable.Loaded
        current.value = if (hadRows) {
            current.value.copy(isReloading = true, reloadError = null, isLoadingMore = false, moreError = null)
        } else {
            PagedState(first = Loadable.Loading)
        }
        try {
            val result = loader(1)
            if (mine != generation) return
            pages = 1
            current.value = PagedState(result.items.distinctBy(key), Loadable.Loaded(Unit), result.hasNext)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (mine != generation) return
            current.value = if (hadRows) {
                current.value.copy(isReloading = false, reloadError = e)
            } else {
                PagedState(first = Loadable.Failed(e))
            }
        }
    }

    /** Adds the next page under the rows on screen. */
    suspend fun loadMore() {
        val before = current.value
        if (before.first !is Loadable.Loaded || !before.hasNext || before.isLoadingMore || before.isReloading) return
        val mine = generation
        current.value = before.copy(isLoadingMore = true, moreError = null)
        try {
            val result = loader(pages + 1)
            if (mine != generation) return
            pages += 1
            current.value = current.value.copy(
                items = (current.value.items + result.items).distinctBy(key),
                hasNext = result.hasNext,
                isLoadingMore = false,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (mine != generation) return
            current.value = current.value.copy(isLoadingMore = false, moreError = e)
        }
    }

    /**
     * Reads the pages on screen again without showing that it loads: the rows change in place.
     * For a list that is looked at again when the app comes to the front. Does nothing before the
     * first load, while one is on its way and after a failure, which the person sees and retries.
     */
    suspend fun refresh() {
        val before = current.value
        if (before.first !is Loadable.Loaded || before.isReloading || before.isLoadingMore) return
        val mine = generation
        val count = pages
        val items = mutableListOf<Item>()
        var hasNext = false
        try {
            for (page in 1..count) {
                val result = loader(page)
                items += result.items
                hasNext = result.hasNext
                if (!hasNext) break
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Losing this error is right: the list on screen stays as it is, nobody asked for this read,
            // and the next load the person starts shows the failure.
            return
        }
        // The person moved on while this was on its way; what they asked for wins.
        val now = current.value
        if (mine != generation || count != pages || now.isReloading || now.isLoadingMore) return
        current.value = now.copy(items = items.distinctBy(key), hasNext = hasNext)
    }
}
