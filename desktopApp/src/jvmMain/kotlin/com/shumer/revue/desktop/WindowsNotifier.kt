package com.shumer.revue.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.shumer.revue.ReviewRequestMessage
import com.shumer.revue.ReviewRequestNotifier
import com.shumer.revue.ReviewRequests
import com.shumer.revue.ui.OpenTarget
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Puts one notification on the screen: the icon next to the clock in the app, a list in a test. */
fun interface Toast {
    fun show(title: String, text: String)
}

/**
 * The notifications of Windows. The window gives it the three things it cannot have at its creation: the
 * way to show a notification, the look at the queues, and whether the person is in the window now.
 */
class WindowsNotifier(private val scope: CoroutineScope, private val interval: Duration = ReviewRequests.INTERVAL) : ReviewRequestNotifier {
    /** Null until the icon next to the clock is there, and for ever where Windows has no such place. */
    var toast: Toast? = null

    /** Reads the review queues and posts what is new. */
    var look: suspend () -> Unit = {}

    /** While the person is in the window the screens look at the queues themselves. */
    var isInFront: () -> Boolean = { true }

    /** Where the notification that was clicked leads. The window opens it and sets this back to null. */
    var target by mutableStateOf<OpenTarget?>(null)

    private var shown: OpenTarget? = null
    private var looking: Job? = null

    override val cadence = "Every account is looked at every 5 minutes while Revue is running, also behind other windows and minimized."

    // Windows asks nothing before a notification and does not say whether the person switched them off.
    override val isAllowed: Boolean get() = toast != null

    override fun post(messages: List<ReviewRequestMessage>) {
        val toast = toast ?: return
        if (messages.isEmpty()) return
        messages.forEach { toast.show(it.title, listOf(it.subtitle, it.body).filter(String::isNotBlank).joinToString("\n")) }
        // Windows does not say which of several notifications was clicked, so several lead to the queue.
        shown = messages.singleOrNull()?.let { OpenTarget(it.account, it.ref) } ?: OpenTarget(messages.first().account, null)
    }

    /** A notification was clicked. It leads somewhere once: a later click on the icon is not a click on it. */
    fun clicked() {
        target = shown
        shown = null
    }

    override fun schedule(enabled: Boolean) {
        looking?.cancel()
        looking = if (!enabled) null else scope.launch {
            while (true) {
                delay(interval)
                if (!isInFront()) look()
            }
        }
    }
}
