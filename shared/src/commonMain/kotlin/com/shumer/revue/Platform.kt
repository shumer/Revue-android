package com.shumer.revue

import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.time.Instant

/**
 * What the app needs from the device it runs on, outside the screen. The Android app and the desktop app
 * each implement it; nothing else in `shared` or in the screens knows which of them it runs in.
 */
interface Platform {
    /** The version of this copy of the app, as `VERSION` states it. */
    val version: String

    /** Where the tokens are kept. */
    val vault: TokenVault

    val installer: UpdateInstaller

    val notifier: ReviewRequestNotifier

    /** A file of the app's own, private to it, by name: "accounts.json", "settings.json". */
    fun file(name: String): TextFile

    /**
     * A day as the device writes dates, for the day a token expires. Both platforms are JVMs and write it
     * the same way, so the one implementation is here; a platform overrides it only to write dates otherwise.
     */
    fun formatDate(instant: Instant): String =
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(java.time.Instant.ofEpochSecond(instant.epochSeconds).atZone(ZoneId.systemDefault()))
}

/** Hands a downloaded build to whatever installs applications on the platform. */
interface UpdateInstaller {
    /** Whether a file of a release is the build for this platform. A release carries one for each. */
    fun isBuild(assetName: String): Boolean

    /** Puts the build in front of the person to install. Throws when it is not what the release promised. */
    suspend fun install(update: AvailableUpdate, bytes: ByteArray)
}

/** Tells the person about pull requests that started waiting for their review. */
interface ReviewRequestNotifier {
    /**
     * How often the review queues are looked at on this platform, as a sentence for the settings: it depends
     * on what the system lets an app do while it is not on screen.
     */
    val cadence: String

    /** Whether a notification would be shown now: allowed by the person and by the system. */
    val isAllowed: Boolean

    /** Shows the messages. Does nothing when notifications are not allowed. */
    fun post(messages: List<ReviewRequestMessage>)

    /** Starts or stops the look at the review queues that runs while the app is not on screen. */
    fun schedule(enabled: Boolean)
}
