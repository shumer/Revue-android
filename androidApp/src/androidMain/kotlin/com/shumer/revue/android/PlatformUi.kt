package com.shumer.revue.android

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/** A file the person chose on the device. Its bytes are read only when asked for: it may be too large to take. */
class PickedFile(
    val name: String,
    /** Null when the device does not say. */
    val size: Long?,
    val contentType: String,
    /** The whole file, or null when it cannot be opened. Throws when reading fails on the way. */
    val read: suspend () -> ByteArray?,
)

/** A place the person chose to save a file to. Throws when it cannot be written. */
fun interface FileSink {
    suspend fun write(bytes: ByteArray)
}

/**
 * What the screens need from the platform they are shown on: the things that are a system dialog or a
 * system gesture. The Android app and the desktop app each provide one through `LocalPlatformUi`.
 */
interface PlatformUi {
    /** Calls `onBack` for the platform's way of going back (the back gesture, a key) while `enabled`. */
    @Composable
    fun BackHandler(enabled: Boolean, onBack: () -> Unit)

    /** Lets the person choose a file. Null when they chose none. */
    suspend fun pickFile(): PickedFile?

    /** Lets the person choose where a file with this name goes. Null when they chose nowhere. */
    suspend fun saveFile(name: String): FileSink?

    /**
     * Asks the person to allow notifications, on a platform that wants that asked and when they are not
     * allowed yet. Returns whether notifications are allowed afterwards.
     */
    suspend fun askForNotifications(): Boolean
}

val LocalPlatformUi = staticCompositionLocalOf<PlatformUi> { error("No PlatformUi was provided above the screens.") }
