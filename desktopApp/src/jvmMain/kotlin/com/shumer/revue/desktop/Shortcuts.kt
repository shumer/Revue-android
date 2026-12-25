package com.shumer.revue.desktop

import androidx.compose.ui.input.key.Key

/** What a key press can ask the window for. */
enum class Command { BACK, RELOAD, SETTINGS }

/**
 * The keys of the Mac app with Control in place of Command, and the ones Windows itself is used to
 * (Alt and Left to go back, F5 to reload). Null for a press that is nobody's command.
 */
fun command(key: Key, ctrl: Boolean, alt: Boolean, shift: Boolean): Command? {
    val plain = !ctrl && !alt && !shift
    val onlyCtrl = ctrl && !alt && !shift
    val onlyAlt = alt && !ctrl && !shift
    return when {
        plain && key == Key.Escape -> Command.BACK
        onlyAlt && key == Key.DirectionLeft -> Command.BACK
        onlyCtrl && key == Key.LeftBracket -> Command.BACK
        onlyCtrl && key == Key.R -> Command.RELOAD
        plain && key == Key.F5 -> Command.RELOAD
        onlyCtrl && key == Key.Comma -> Command.SETTINGS
        else -> null
    }
}
