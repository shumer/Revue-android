package com.shumer.revue.desktop

import androidx.compose.ui.input.key.Key
import com.shumer.revue.Shortcut

/**
 * What a key press can ask the window for. One with a `shortcut` is offered to the screen in front
 * first, and is the window's own only when no screen takes it.
 */
enum class Command(val shortcut: Shortcut? = null) {
    BACK,
    SETTINGS,
    RELOAD(Shortcut.RELOAD),
    OPEN_ON_GITHUB(Shortcut.OPEN_ON_GITHUB),
    FIND(Shortcut.FIND),
    TAB_1(Shortcut.TAB_1),
    TAB_2(Shortcut.TAB_2),
    TAB_3(Shortcut.TAB_3),
    TAB_4(Shortcut.TAB_4),
}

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
        onlyCtrl && key == Key.F -> Command.FIND
        ctrl && shift && !alt && key == Key.O -> Command.OPEN_ON_GITHUB
        onlyCtrl && key == Key.One -> Command.TAB_1
        onlyCtrl && key == Key.Two -> Command.TAB_2
        onlyCtrl && key == Key.Three -> Command.TAB_3
        onlyCtrl && key == Key.Four -> Command.TAB_4
        else -> null
    }
}
