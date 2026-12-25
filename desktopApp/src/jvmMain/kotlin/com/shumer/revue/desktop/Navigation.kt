package com.shumer.revue.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.shumer.revue.PullRequestRef
import com.shumer.revue.ui.HomeTab
import com.shumer.revue.ui.Screen

/**
 * Where the person is in a wide window: the list chosen in the side panel, and the screens opened in the
 * right part, the last one on top. The list stays on show whatever is opened.
 */
class Navigation {
    var tab by mutableStateOf(HomeTab.REVIEW)

    /** The screens of the right part. `ScreenStack` of `ui` changes it as screens open and close each other. */
    var stack by mutableStateOf(emptyList<Screen>())

    /** Opened from a list or the side panel: the right part starts over with it. */
    fun show(screen: Screen) {
        stack = listOf(screen)
    }

    /** Where a clicked notification leads: the review queue, with the pull request next to it when there is one. */
    fun open(ref: PullRequestRef?) {
        tab = HomeTab.REVIEW
        stack = listOfNotNull(ref?.let { Screen.PullRequest(it) })
    }

    /** One step back: the screen on top leaves. */
    fun back() {
        stack = stack.dropLast(1)
    }

    /** The pull request the right part started with, which is the row of the list to mark. */
    val openedFromList: PullRequestRef? get() = (stack.firstOrNull() as? Screen.PullRequest)?.ref
}
