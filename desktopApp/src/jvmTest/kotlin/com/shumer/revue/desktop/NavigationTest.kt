package com.shumer.revue.desktop

import com.shumer.revue.PullRequestRef
import com.shumer.revue.ui.HomeTab
import kotlin.test.Test
import kotlin.test.assertEquals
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
    }

    @Test
    fun whatIsOpenedFromAListStartsTheRightPartOver() {
        navigation.show(first)
        navigation.push(repository)

        navigation.show(second)

        assertEquals(listOf<Screen>(second), navigation.stack)
    }

    @Test
    fun whatIsOpenedFromAScreenGoesOnTopOfIt() {
        navigation.show(repository)
        navigation.push(first)

        assertEquals(listOf(repository, first), navigation.stack)
    }

    @Test
    fun closingAScreenClosesTheOnesAboveItToo() {
        navigation.show(repository)
        navigation.push(first)
        navigation.push(second)

        navigation.close(1)

        assertEquals(listOf<Screen>(repository), navigation.stack)
    }

    @Test
    fun closingWhenNothingIsOpenOrBelowTheFirstScreenLeavesNothing() {
        navigation.close(0)
        navigation.close(-1)
        assertTrue(navigation.stack.isEmpty())

        navigation.show(first)
        navigation.close(-1)
        assertTrue(navigation.stack.isEmpty())
    }

    @Test
    fun aFormGivesWayToWhatItMadeOrOnlyCloses() {
        navigation.show(repository)
        navigation.push(Screen.NewPullRequest("someone/project"))

        navigation.replace(1, first)
        assertEquals(listOf(repository, first), navigation.stack)

        navigation.replace(1, null)
        assertEquals(listOf<Screen>(repository), navigation.stack)
    }

    @Test
    fun choosingAnotherListKeepsWhatIsOpen() {
        navigation.show(first)

        navigation.tab = HomeTab.REPOSITORIES

        assertEquals(listOf<Screen>(first), navigation.stack)
    }
}
