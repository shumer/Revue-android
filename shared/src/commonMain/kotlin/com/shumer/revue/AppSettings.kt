package com.shumer.revue

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

enum class Appearance(val title: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

/** The font of code. The system has one monospaced font; the others travel inside the app. */
enum class CodeFont(val title: String) { SYSTEM("System"), JETBRAINS_MONO("JetBrains Mono"), IBM_PLEX_MONO("IBM Plex Mono") }

/** What the person chose in the settings. Every field has a default, so a file written by an older version still reads. */
@Serializable
data class AppSettings(
    val appearance: Appearance = Appearance.SYSTEM,
    /** In scaled pixels, for files, diffs, blame and logs. */
    val codeFontSize: Int = DEFAULT_CODE_FONT_SIZE,
    /** A notification when a pull request starts waiting for the review of an account. */
    val notifiesReviewRequests: Boolean = true,
    /** Whether the app looks for a newer release by itself. "Check now" works either way. */
    val checksForUpdates: Boolean = true,
    val codeFont: CodeFont = CodeFont.SYSTEM,
    /** The line number of the old file next to the one of the new file. Off: a phone is narrow, and a comment names one. */
    val showsBothLineNumbers: Boolean = false,
    /** The size of a job's log. Null until it is chosen: until then the log follows the size of code, set smaller. */
    val logFontSize: Int? = null,
) {
    /** The size a log is drawn at. */
    val effectiveLogFontSize: Int get() = logFontSize ?: defaultLogFontSize(codeFontSize)

    /** With every size inside what the sliders offer, whatever a file or a caller put there. */
    fun normalized(): AppSettings = copy(codeFontSize = clamped(codeFontSize), logFontSize = logFontSize?.coerceIn(LOG_FONT_SIZES))

    companion object {
        const val DEFAULT_CODE_FONT_SIZE = 12
        val CODE_FONT_SIZES = 9..24

        fun clamped(size: Int): Int = size.coerceIn(CODE_FONT_SIZES)

        /** A log is skimmed, not read: it is set smaller than code so that more of a line fits, down to the smallest size. */
        fun defaultLogFontSize(codeFontSize: Int): Int = ((codeFontSize * 4 + 2) / 5).coerceAtLeast(CODE_FONT_SIZES.first)

        /** Goes lower than code does: at 7 a narrow phone with large system text still fits a whole entry of a log in a line. */
        val LOG_FONT_SIZES = 7..24
    }
}

/** The settings, kept in a file. A file that cannot be read gives the defaults and says why. */
class SettingsStore(private val file: TextFile) {
    /** Why the settings could not be read or saved. The screen shows it. */
    var error: Throwable? = null
        private set

    private val current = MutableStateFlow(
        try {
            file.read()?.let { GitHubClient.json.decodeFromString(AppSettings.serializer(), it) }?.normalized() ?: AppSettings()
        } catch (e: Exception) {
            error = e
            AppSettings()
        },
    )
    val settings: StateFlow<AppSettings> = current.asStateFlow()

    fun update(change: (AppSettings) -> AppSettings) {
        val next = change(current.value).normalized()
        current.value = next
        error = try {
            file.write(GitHubClient.json.encodeToString(AppSettings.serializer(), next))
            null
        } catch (e: Exception) {
            // The choice still holds until the app is closed, and the screen says it was not saved.
            e
        }
    }
}
