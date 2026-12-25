package com.shumer.revue

import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * A version as a tag and `VERSION` state it: "v0.10", "0.9.1".
 * Compared by number, not by string: 0.10 is newer than 0.9, and 1.0 is 1.0.0.
 */
class SemanticVersion private constructor(val components: List<Int>) : Comparable<SemanticVersion> {
    override fun compareTo(other: SemanticVersion): Int {
        for (index in 0 until maxOf(components.size, other.components.size)) {
            val difference = (components.getOrNull(index) ?: 0).compareTo(other.components.getOrNull(index) ?: 0)
            if (difference != 0) return difference
        }
        return 0
    }

    override fun equals(other: Any?): Boolean = other is SemanticVersion && compareTo(other) == 0

    // Trailing zeros do not count, as in equals.
    override fun hashCode(): Int = components.dropLastWhile { it == 0 }.hashCode()

    override fun toString(): String = components.joinToString(".")

    companion object {
        /** Null for anything that is not numbers between dots. */
        fun parse(text: String): SemanticVersion? {
            val parts = text.trim().removePrefix("v").removePrefix("V").split(".").map { part -> part.takeIf { it.all(Char::isDigit) }?.toIntOrNull() }
            return if (parts.any { it == null }) null else SemanticVersion(parts.filterNotNull())
        }
    }
}

/** A release worth installing: newer than what is running, with a build attached. */
data class AvailableUpdate(
    val version: SemanticVersion,
    /** The release page, for "What's new". */
    val pageUrl: String,
    val asset: ReleaseAsset,
)

/** Which release counts as an update, and how often to look. */
object UpdateCheck {
    const val REPOSITORY = "shumer/Revue-android"

    /** A release is a rare thing, and the anonymous limit is sixty requests an hour per address. */
    val INTERVAL: Duration = 6.hours

    /** Not at launch: the app is busy putting itself on screen, and an update is the least urgent thing it does. */
    val FIRST_CHECK_DELAY: Duration = 30.seconds

    /** The build of a release for one platform. A release holds a file for each, and the platform knows its own. */
    fun asset(release: Release, isBuild: (String) -> Boolean): ReleaseAsset? = release.assets.firstOrNull { isBuild(it.name) }

    /**
     * Null when there is nothing to do: a draft, a prerelease, no build for this platform attached, a tag that is not a
     * version, or not newer than what is running. Not newer rather than not equal: a copy built from a
     * commit past the last tag runs a version the tag also names, and must not be offered itself.
     */
    fun available(current: String, release: Release, isBuild: (String) -> Boolean): AvailableUpdate? {
        if (release.draft || release.prerelease) return null
        val latest = SemanticVersion.parse(release.tagName) ?: return null
        val running = SemanticVersion.parse(current) ?: return null
        val asset = asset(release, isBuild) ?: return null
        return if (latest > running) AvailableUpdate(latest, release.htmlUrl, asset) else null
    }
}

data class UpdateState(
    val isChecking: Boolean = false,
    /** While the build is downloaded and handed to the installer. */
    val isInstalling: Boolean = false,
    /** Whether a look has finished, so "up to date" can be said. */
    val isChecked: Boolean = false,
    val available: AvailableUpdate? = null,
    /** Why the last check or install failed. */
    val error: Throwable? = null,
) {
    val isBusy: Boolean get() = isChecking || isInstalling
}

/**
 * Watches for a newer release and hands its build to the installer when the owner asks.
 * Nothing is downloaded without that tap. The client is anonymous on purpose: the repository is public,
 * and a token would tie the check to an account.
 */
class UpdateStore(
    private val currentVersion: String,
    private val client: GitHubClient,
    private val installer: UpdateInstaller,
    private val repository: String = UpdateCheck.REPOSITORY,
) {
    private val current = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = current.asStateFlow()

    suspend fun check() {
        if (current.value.isBusy) return
        current.update { it.copy(isChecking = true, error = null) }
        try {
            val available = try {
                UpdateCheck.available(currentVersion, client.latestRelease(repository), installer::isBuild)
            } catch (e: GitHubError.Http) {
                // No release was published yet, so there is nothing newer.
                if (e.status == 404) null else throw e
            }
            current.update { it.copy(isChecking = false, isChecked = true, available = available) }
        } catch (e: CancellationException) {
            current.update { it.copy(isChecking = false) }
            throw e
        } catch (e: Exception) {
            current.update { it.copy(isChecking = false, error = e) }
        }
    }

    /** The update stays on offer afterwards: the person may still say no to the installer. */
    suspend fun install() {
        val update = current.value.available ?: return
        if (current.value.isBusy) return
        current.update { it.copy(isInstalling = true, error = null) }
        try {
            installer.install(update, client.assetBytes(update.asset.id, repository))
            current.update { it.copy(isInstalling = false) }
        } catch (e: CancellationException) {
            current.update { it.copy(isInstalling = false) }
            throw e
        } catch (e: Exception) {
            current.update { it.copy(isInstalling = false, error = e) }
        }
    }
}
