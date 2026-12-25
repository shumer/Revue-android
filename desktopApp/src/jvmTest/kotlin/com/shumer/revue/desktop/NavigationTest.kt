package com.shumer.revue.desktop

import com.shumer.revue.PullRequestRef
import com.shumer.revue.ui.HomeTab
import com.shumer.revue.ui.Screen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavigationTest {
    private val navigation = Navigation()
    private val first = Screen.PullRequest(PullRequestRef("someone/project", 1))
    private val second = Screen.PullRequest(PullRequestRef("someone/project", 2))
    private val repository = Screen.Repository("someone/project")

    @Test
    fun itStartsAtTheReviewQueueWithNothingOpen() {
        assertEquals(HomeTab.REVIEW, navigation.tab)
        assertTrue(navigation.stack.isEmpty())
        assertNull(navigation.openedFromList)
    }

    @Test
    fun whatIsOpenedFromAListStartsTheRightPartOver() {
        navigation.show(first)
        navigation.stack += repository

        navigation.show(second)

        assertEquals(listOf<Screen>(second), navigation.stack)
    }

    @Test
    fun backLeavesTheScreenOnTopAndIsFineWithNothingOpen() {
        navigation.show(repository)
        navigation.stack += first

        navigation.back()
        assertEquals(listOf<Screen>(repository), navigation.stack)

        navigation.back()
        navigation.back()
        assertTrue(navigation.stack.isEmpty())
    }

    @Test
    fun theRowToMarkIsThePullRequestTheRightPartStartedWith() {
        navigation.show(first)
        navigation.stack += second
        assertEquals(first.ref, navigation.openedFromList)

        // A pull request opened from a repository is not a row of the list on show.
        navigation.show(repository)
        navigation.stack += first
        assertNull(navigation.openedFromList)
    }

    @Test
    fun choosingAnotherListKeepsWhatIsOpen() {
        navigation.show(first)

        navigation.tab = HomeTab.REPOSITORIES

        assertEquals(listOf<Screen>(first), navigation.stack)
    }
}

class NavigationOpenTest {
    private val navigation = Navigation()
    private val ref = PullRequestRef("someone/project", 7)

    @Test
    fun aNotificationOfOnePullRequestOpensItNextToTheReviewQueue() {
        navigation.tab = HomeTab.REPOSITORIES
        navigation.show(Screen.Repository("someone/project"))

        navigation.open(ref)

        assertEquals(HomeTab.REVIEW, navigation.tab)
        assertEquals(listOf<Screen>(Screen.PullRequest(ref)), navigation.stack)
    }

    @Test
    fun aNotificationOfManyOpensTheReviewQueueWithNothingNextToIt() {
        navigation.tab = HomeTab.MINE
        navigation.show(Screen.PullRequest(ref))

        navigation.open(null)

        assertEquals(HomeTab.REVIEW, navigation.tab)
        assertTrue(navigation.stack.isEmpty())
    }
}
