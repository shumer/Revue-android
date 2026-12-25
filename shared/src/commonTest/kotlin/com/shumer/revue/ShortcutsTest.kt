package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShortcutsTest {
    private val ran = mutableListOf<String>()
    private fun entry(shortcut: Shortcut, name: String, enabled: Boolean = true) = Shortcuts.Entry(shortcut, enabled) { ran += name }

    @Test
    fun theScreenAddedLastAnswers() {
        val shortcuts = Shortcuts()
        shortcuts.add(entry(Shortcut.RELOAD, "repository"))
        shortcuts.add(entry(Shortcut.RELOAD, "pull request"))
        assertTrue(shortcuts.run(Shortcut.RELOAD))
        assertEquals(listOf("pull request"), ran)
    }

    @Test
    fun aScreenUnderAnotherOrUnableToActIsPassedOver() {
        val shortcuts = Shortcuts()
        val under = entry(Shortcut.RELOAD, "under")
        val top = entry(Shortcut.RELOAD, "top", enabled = false)
        shortcuts.add(under)
        shortcuts.add(top)
        assertTrue(shortcuts.run(Shortcut.RELOAD))
        assertEquals(listOf("under"), ran)
        // Switched on again, the one on top answers, and off again for both, nobody does.
        top.enabled = true
        shortcuts.run(Shortcut.RELOAD)
        assertEquals(listOf("under", "top"), ran)
        top.enabled = false
        under.enabled = false
        assertFalse(shortcuts.run(Shortcut.RELOAD))
        assertEquals(2, ran.size)
    }

    @Test
    fun aScreenThatLeftNoLongerAnswersAndAnotherShortcutIsNotItsBusiness() {
        val shortcuts = Shortcuts()
        assertFalse(shortcuts.run(Shortcut.FIND))
        val find = entry(Shortcut.FIND, "find")
        shortcuts.add(find)
        assertFalse(shortcuts.run(Shortcut.RELOAD))
        assertFalse(shortcuts.run(Shortcut.TAB_4))
        assertTrue(shortcuts.run(Shortcut.FIND))
        shortcuts.remove(find)
        assertFalse(shortcuts.run(Shortcut.FIND))
        // Removing what is not there is not an error: a screen may leave twice.
        shortcuts.remove(find)
        assertEquals(listOf("find"), ran)
    }
}
