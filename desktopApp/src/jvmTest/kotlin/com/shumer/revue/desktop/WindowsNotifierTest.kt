package com.shumer.revue.desktop

import com.shumer.revue.PullRequestRef
import com.shumer.revue.ReviewRequestMessage
import com.shumer.revue.ui.OpenTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class WindowsNotifierTest {
    private val shown = mutableListOf<Pair<String, String>>()
    private val ref = PullRequestRef("someone/project", 7)

    private fun message(account: String = "a1", ref: PullRequestRef? = this.ref, subtitle: String = "someone/project#7") =
        ReviewRequestMessage(id = "id", title = "Review requested", subtitle = subtitle, body = "Fix the thing, by someone", account = account, ref = ref)

    @Test
    fun withoutAPlaceToShowThemNotificationsAreNotAllowedAndNothingIsShown() = runTest {
        val notifier = WindowsNotifier(backgroundScope)

        assertFalse(notifier.isAllowed)
        notifier.post(listOf(message()))
        notifier.clicked()

        assertNull(notifier.target)
    }

    @Test
    fun aMessageIsShownWithItsTitleAndTheRestBelow() = runTest {
        val notifier = WindowsNotifier(backgroundScope).apply { toast = Toast { title, text -> shown += title to text } }

        assertTrue(notifier.isAllowed)
        notifier.post(listOf(message(), message(subtitle = "")))

        assertEquals(
            listOf("Review requested" to "someone/project#7\nFix the thing, by someone", "Review requested" to "Fix the thing, by someone"),
            shown,
        )
    }

    @Test
    fun aClickOnTheOnlyNotificationLeadsToItsPullRequest() = runTest {
        val notifier = WindowsNotifier(backgroundScope).apply { toast = Toast { _, _ -> } }
        notifier.post(listOf(message()))
        assertNull(notifier.target)

        notifier.clicked()

        assertEquals(OpenTarget("a1", ref), notifier.target)
    }

    @Test
    fun aClickAfterSeveralNotificationsLeadsToTheQueueOfTheFirstAccount() = runTest {
        val notifier = WindowsNotifier(backgroundScope).apply { toast = Toast { _, _ -> } }
        notifier.post(listOf(message(account = "a1"), message(account = "a2")))
        // An empty post changes nothing: there was no notification to click.
        notifier.post(emptyList())

        notifier.clicked()

        assertEquals(OpenTarget("a1", null), notifier.target)
    }

    @Test
    fun aSecondClickLeadsNowhereAgain() = runTest {
        val notifier = WindowsNotifier(backgroundScope).apply { toast = Toast { _, _ -> } }
        notifier.post(listOf(message()))
        notifier.clicked()
        notifier.target = null

        notifier.clicked()

        assertNull(notifier.target)
    }

    @Test
    fun aClickBeforeAnyNotificationLeadsNowhere() = runTest {
        val notifier = WindowsNotifier(backgroundScope).apply { toast = Toast { _, _ -> } }

        notifier.clicked()

        assertNull(notifier.target)
    }

    @Test
    fun theQueuesAreLookedAtOnlyWhileThePersonIsNotInTheWindow() = runTest {
        var looks = 0
        var inFront = true
        val notifier = WindowsNotifier(backgroundScope, interval = 5.minutes).apply {
            look = { looks++ }
            isInFront = { inFront }
        }

        notifier.schedule(true)
        advanceTimeBy(11.minutes)
        assertEquals(0, looks)

        inFront = false
        advanceTimeBy(10.minutes)
        assertEquals(2, looks)
    }

    @Test
    fun switchedOffItLooksNoMoreAndSwitchedOnTwiceItLooksOnce() = runTest {
        var looks = 0
        val notifier = WindowsNotifier(backgroundScope, interval = 5.minutes).apply {
            look = { looks++ }
            isInFront = { false }
        }

        notifier.schedule(true)
        notifier.schedule(true)
        advanceTimeBy(6.minutes)
        assertEquals(1, looks)

        notifier.schedule(false)
        advanceTimeBy(20.minutes)
        assertEquals(1, looks)
    }
}
