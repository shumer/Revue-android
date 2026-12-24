package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.test.runTest

class PagedStoreTest {
    private class Failure : Exception()

    /** Answers in the order given; a null is a failure. Every answer says there is a next page unless told otherwise. */
    private class Script(vararg answers: List<String>?, private val lastPage: Int = 3) {
        private val answers = answers.toMutableList()
        val asked = mutableListOf<Int>()

        fun next(page: Int): Page<String> {
            asked += page
            val items = answers.removeFirst() ?: throw Failure()
            return Page(items, hasNext = page < lastPage)
        }
    }

    private fun store(script: Script) = PagedStore<String>(key = { it }) { script.next(it) }

    @Test
    fun loadsPagesOneUnderAnotherWithoutRepeatingARow() = runTest {
        val script = Script(listOf("a", "b"), listOf("b", "c"), listOf("d"))
        val store = store(script)
        assertEquals(Loadable.Idle, store.state.value.first)
        // Nothing was loaded yet, so there is nothing to add to.
        store.loadMore()
        assertTrue(script.asked.isEmpty())

        store.reload()
        store.loadMore()
        // A row that moved to the next page between the two requests is shown once.
        assertEquals(listOf("a", "b", "c"), store.state.value.items)
        assertTrue(store.state.value.hasNext)
        store.loadMore()
        assertEquals(listOf("a", "b", "c", "d"), store.state.value.items)
        assertFalse(store.state.value.hasNext)
        // The end of the list asks for nothing.
        store.loadMore()
        assertEquals(listOf(1, 2, 3), script.asked)
    }

    @Test
    fun aFailedFirstLoadIsShownAndARetryRecovers() = runTest {
        val store = store(Script(null, listOf("a")))
        store.reload()
        assertTrue(store.state.value.first is Loadable.Failed && store.state.value.items.isEmpty())
        store.reload()
        assertEquals(listOf("a"), store.state.value.items)
        assertEquals(Loadable.Loaded(Unit), store.state.value.first)
    }

    @Test
    fun aFailedReloadOrNextPageKeepsTheRowsAndSaysSo() = runTest {
        val script = Script(listOf("a"), null, null, listOf("b"))
        val store = store(script)
        store.reload()

        store.loadMore()
        assertTrue(store.state.value.moreError is Failure)
        assertEquals(listOf("a"), store.state.value.items)
        assertFalse(store.state.value.isLoadingMore)

        store.reload()
        assertTrue(store.state.value.reloadError is Failure)
        assertEquals(listOf("a"), store.state.value.items)
        assertFalse(store.state.value.isReloading)

        // The page that failed is the one asked for again.
        store.loadMore()
        assertEquals(listOf("a", "b"), store.state.value.items)
        assertEquals(listOf(1, 2, 1, 2), script.asked)
    }

    @Test
    fun refreshChangesTheRowsInPlaceAndKeepsThemWhenItFails() = runTest {
        val script = Script(listOf("a"), listOf("b"), listOf("a2"), listOf("b2"), listOf("x"), null)
        val store = store(script)

        // Nothing was loaded yet, so there is nothing to refresh.
        store.refresh()
        assertTrue(script.asked.isEmpty())

        store.reload()
        store.loadMore()
        // Every page on screen is read again.
        store.refresh()
        assertEquals(listOf("a2", "b2"), store.state.value.items)
        assertEquals(listOf(1, 2, 1, 2), script.asked)

        // A failed refresh leaves the list and shows no error.
        store.refresh()
        assertEquals(listOf("a2", "b2"), store.state.value.items)
        assertNull(store.state.value.reloadError)
        assertEquals(Loadable.Loaded(Unit), store.state.value.first)
    }

    @Test
    fun refreshDoesNotRetryAFailure() = runTest {
        val script = Script(null, listOf("late"))
        val store = store(script)
        store.reload()
        store.refresh()
        // The person sees the failure and retries it; a quiet read does not hide it.
        assertTrue(store.state.value.first is Loadable.Failed)
        assertEquals(listOf(1), script.asked)
    }

    @Test
    fun anAnswerToAnOlderLoadIsDropped() = runTest {
        val slow = CompletableDeferred<Page<String>>()
        var calls = 0
        val store = PagedStore<String>(key = { it }) { page ->
            calls += 1
            if (calls == 2) slow.await() else Page(listOf("fresh$page"), hasNext = true)
        }
        store.reload()
        // The next page is on its way when the person pulls to refresh.
        val more = launch { store.loadMore() }
        yield()
        assertTrue(store.state.value.isLoadingMore)
        store.reload()
        slow.complete(Page(listOf("stale"), hasNext = false))
        more.join()

        assertEquals(listOf("fresh1"), store.state.value.items)
        assertTrue(store.state.value.hasNext)
        assertFalse(store.state.value.isLoadingMore)
    }
}
