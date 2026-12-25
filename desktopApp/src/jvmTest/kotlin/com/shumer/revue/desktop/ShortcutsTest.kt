package com.shumer.revue.desktop

import androidx.compose.ui.input.key.Key
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ShortcutsTest {
    private fun press(key: Key, ctrl: Boolean = false, alt: Boolean = false, shift: Boolean = false) = command(key, ctrl, alt, shift)

    @Test
    fun theWaysBack() {
        assertEquals(Command.BACK, press(Key.Escape))
        assertEquals(Command.BACK, press(Key.DirectionLeft, alt = true))
        assertEquals(Command.BACK, press(Key.LeftBracket, ctrl = true))
    }

    @Test
    fun theWaysToReload() {
        assertEquals(Command.RELOAD, press(Key.R, ctrl = true))
        assertEquals(Command.RELOAD, press(Key.F5))
    }

    @Test
    fun theSettings() {
        assertEquals(Command.SETTINGS, press(Key.Comma, ctrl = true))
    }

    @Test
    fun aKeyWithoutItsModifierIsTyping() {
        for (key in listOf(Key.DirectionLeft, Key.LeftBracket, Key.R, Key.Comma)) assertNull(press(key))
    }

    @Test
    fun aKeyWithAnotherModifierIsSomebodyElses() {
        assertNull(press(Key.R, ctrl = true, shift = true))
        assertNull(press(Key.R, ctrl = true, alt = true))
        assertNull(press(Key.DirectionLeft, alt = true, shift = true))
        assertNull(press(Key.DirectionLeft, ctrl = true))
        assertNull(press(Key.F5, ctrl = true))
        assertNull(press(Key.Comma, alt = true))
        assertNull(press(Key.K, ctrl = true))
        assertNull(press(Key.Escape, ctrl = true))
    }
}
