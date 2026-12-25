package com.shumer.revue

/** What a key of a keyboard can ask of the screen in front. Which keys ask for it is the platform's business. */
enum class Shortcut {
    /** Read the open screen again. */
    RELOAD,

    /** Open what is on screen on GitHub. */
    OPEN_ON_GITHUB,

    /** Go to the field that searches the file or the log. */
    FIND,
    TAB_1, TAB_2, TAB_3, TAB_4,
}

/**
 * The actions the screens offer to a keyboard. A screen adds an entry while it is shown; the platform
 * calls `run` when its key is pressed. Several screens stay composed at once and offer the same shortcut,
 * so the one added last among the enabled ones answers: that is the screen in front.
 */
class Shortcuts {
    /** One action of one screen. `enabled` is switched off while the screen is under another or cannot act. */
    class Entry(val shortcut: Shortcut, var enabled: Boolean, val action: () -> Unit)

    private val entries = mutableListOf<Entry>()

    fun add(entry: Entry) {
        entries += entry
    }

    fun remove(entry: Entry) {
        entries -= entry
    }

    /** Runs the action for the shortcut. False when no screen offers it now, so the key can mean something else. */
    fun run(shortcut: Shortcut): Boolean {
        val entry = entries.lastOrNull { it.shortcut == shortcut && it.enabled } ?: return false
        entry.action()
        return true
    }
}
