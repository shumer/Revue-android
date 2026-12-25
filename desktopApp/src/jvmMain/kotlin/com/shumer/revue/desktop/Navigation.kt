package com.shumer.revue.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.shumer.revue.CheckRef
import com.shumer.revue.CommitRef
import com.shumer.revue.PullRequestRef
import com.shumer.revue.ui.HomeTab

/** What is opened in the right part of the window. A copy of the private `Screen` of `ui/AppRoot.kt`. */
sealed interface Screen {
    data object AddAccount : Screen
    data class PullRequest(val ref: PullRequestRef) : Screen
    data class Repository(val fullName: String) : Screen
    data class Commit(val ref: CommitRef) : Screen
    data class NewPullRequest(val repository: String) : Screen
    data object Settings : Screen
    data class Check(val ref: CheckRef) : Screen
    data class Release(val repository: String, val id: Long) : Screen

    /** `editing` is null for a new release. */
    data class ReleaseForm(val repository: String, val editing: com.shumer.revue.Release?) : Screen
}

/**
 * Where the person is in a wide window: the list chosen in the side panel, and the screens opened in the
 * right part, the last one on top. The list stays on show whatever is opened.
 */
class Navigation {
    var tab by mutableStateOf(HomeTab.REVIEW)

    var stack by mutableStateOf(emptyList<Screen>())
        private set

    /** Opened from a list or the side panel: the right part starts over with it. */
    fun show(screen: Screen) {
        stack = listOf(screen)
    }

    /** Opened from a screen of the right part: it goes on top of that screen. */
    fun push(screen: Screen) {
        stack = stack + screen
    }

    /** Leaves the screen at `index` and every screen above it. */
    fun close(index: Int) {
        stack = stack.take(index.coerceAtLeast(0))
    }

    /** Puts `screen` in place of the one at `index` and everything above it, or only closes them when it is null. */
    fun replace(index: Int, screen: Screen?) {
        stack = stack.take(index.coerceAtLeast(0)) + listOfNotNull(screen)
    }
}
