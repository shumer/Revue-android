package com.shumer.revue

import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One file attached to a release. */
@Serializable
data class ReleaseAsset(val id: Long, val name: String, val size: Long = 0)

/** A release of a repository. */
@Serializable
data class Release(
    val id: Long,
    @SerialName("tag_name") val tagName: String,
    @SerialName("html_url") val htmlUrl: String,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<ReleaseAsset> = emptyList(),
    val name: String? = null,
    val body: String? = null,
    val author: Owner? = null,
    /** The branch or commit the tag was made from. */
    @SerialName("target_commitish") val targetCommitish: String? = null,
    /** Null for a draft. */
    @SerialName("published_at") @Serializable(InstantSerializer::class) val publishedAt: Instant? = null,
    @SerialName("created_at") @Serializable(InstantSerializer::class) val createdAt: Instant? = null,
    /** Where files are sent to, as a URI template: "https://uploads.github.com/.../assets{?name,label}". */
    @SerialName("upload_url") val uploadUrl: String? = null,
    /** Whether GitHub shows this one as the latest. Not part of a release; the list adds it. */
    @Transient val isLatest: Boolean = false,
    /** How the workflows this release started ended. Not part of a release either; null when it started none or they are not known. */
    @Transient val build: CheckState? = null,
) {
    /** The title, or the tag for a release without one. */
    val title: String get() = name?.takeIf { it.isNotBlank() } ?: tagName
}

@Serializable
private class Tag(val name: String)

/** What a release is made of when it is created or changed. */
data class ReleaseDraft(
    val tagName: String,
    /** The branch a new tag is made from. Null keeps the tag where it is, or lets GitHub take the default branch. */
    val targetCommitish: String?,
    val name: String,
    val body: String,
    val draft: Boolean,
    val prerelease: Boolean,
) {
    internal val json
        get() = buildJsonObject {
            put("tag_name", tagName)
            if (targetCommitish != null) put("target_commitish", targetCommitish)
            put("name", name)
            put("body", body)
            put("draft", draft)
            put("prerelease", prerelease)
        }
}

/** The title and the description GitHub writes for a release from the pull requests merged since the one before. */
@Serializable
data class ReleaseNotes(val name: String, val body: String)

/** The latest published release. A repository that has none answers 404. */
suspend fun GitHubClient.latestRelease(repository: String): Release = get("repos/$repository/releases/latest", serializer = Release.serializer()).value

/** The releases of a repository, newest first. Drafts are included for a token that may write. */
suspend fun GitHubClient.releases(repository: String, page: Int): Page<Release> =
    list("repos/$repository/releases", page = page, perPage = 30, itemSerializer = Release.serializer())

suspend fun GitHubClient.release(id: Long, repository: String): Release = get("repos/$repository/releases/$id", serializer = Release.serializer()).value

/** The newest 100 tags. */
suspend fun GitHubClient.tags(repository: String): List<String> = list("repos/$repository/tags", itemSerializer = Tag.serializer()).items.map { it.name }

/** Asks GitHub for the notes of a release that is not made yet. A null `previousTag` lets GitHub pick the release before. */
suspend fun GitHubClient.generateReleaseNotes(repository: String, tag: String, target: String?, previousTag: String?): ReleaseNotes {
    val payload = buildJsonObject {
        put("tag_name", tag)
        if (target != null) put("target_commitish", target)
        if (previousTag != null) put("previous_tag_name", previousTag)
    }
    return send("POST", "repos/$repository/releases/generate-notes", payload, ReleaseNotes.serializer())
}

/** Creates a release, and its tag when the tag does not exist. Publishing notifies the watchers. */
suspend fun GitHubClient.createRelease(draft: ReleaseDraft, repository: String): Release =
    send("POST", "repos/$repository/releases", draft.json, Release.serializer())

suspend fun GitHubClient.updateRelease(id: Long, draft: ReleaseDraft, repository: String): Release =
    send("PATCH", "repos/$repository/releases/$id", draft.json, Release.serializer())

/** Deletes the release. Its tag stays. */
suspend fun GitHubClient.deleteRelease(id: Long, repository: String) = send("DELETE", "repos/$repository/releases/$id")

/** Attaches a file to a release. A name the release already has is refused by GitHub. */
suspend fun GitHubClient.uploadAsset(bytes: ByteArray, name: String, contentType: String, release: Release): ReleaseAsset {
    // The address comes as a URI template; the part in braces names the query it takes.
    val address = release.uploadUrl?.substringBefore("{")?.takeIf { it.isNotEmpty() } ?: throw GitHubError.InvalidResponse
    return upload(address, listOf("name" to name), bytes, contentType, ReleaseAsset.serializer())
}

/** The bytes of an attached file. Asked from the API, because the public address of a file in a private repository takes no token. */
suspend fun GitHubClient.assetBytes(id: Long, repository: String): ByteArray = getBytes("repos/$repository/releases/assets/$id", "application/octet-stream")

/** The decisions of the Releases tab, apart from the screens so they are under tests. */
object ReleaseRules {
    /** Files above this size are not downloaded or attached here: they would not fit in the memory of a phone. */
    const val ASSET_LIMIT = 50_000_000L

    /** Why a release with this tag cannot be sent, or null. GitHub checks the rest of the name itself. */
    fun problem(tag: String): String? {
        val name = tag.trim()
        return when {
            name.isEmpty() -> "Choose a tag or type the name of a new one."
            name.any { it.isWhitespace() } -> "A tag name cannot contain spaces."
            else -> null
        }
    }

    /** The releases with the one GitHub calls the latest marked, and with how their workflows ended. */
    fun marking(latest: String?, runs: Map<String, List<Check>>, releases: List<Release>): List<Release> = releases.map { release ->
        release.copy(
            isLatest = latest != null && release.tagName == latest && !release.draft,
            // A draft has no tag yet, so a run under its name belongs to something else.
            build = if (release.draft) null else runs[release.tagName]?.let(CheckSummary::of)?.state,
        )
    }

    /** What is sent to publish a release as it stands. */
    fun published(release: Release) = ReleaseDraft(release.tagName, null, release.name.orEmpty(), release.body.orEmpty(), draft = false, prerelease = release.prerelease)
}

/** One page of the releases of a repository with the latest one and the builds marked. */
suspend fun GitHubClient.releasePage(repository: String, page: Int): Page<Release> = coroutineScope {
    val latest = async {
        try {
            latestRelease(repository).tagName
        } catch (e: GitHubError) {
            // A repository without a published release answers 404 here; the list then marks none.
            null
        }
    }
    val started = async {
        try {
            releaseRunsByTag(repository)
        } catch (e: GitHubError) {
            // Actions may be off, or the token may not read them; the rows then show no build mark.
            emptyMap()
        }
    }
    val releases = releases(repository, page)
    Page(ReleaseRules.marking(latest.await(), started.await(), releases.items), releases.hasNext, releases.pageCount)
}

data class ReleaseFormState(
    /** The first hundred tags of the repository, newest first. */
    val tags: Loadable<List<String>> = Loadable.Idle,
    /** The branches a new tag can be made from, the first hundred. Empty until they are known, or when they cannot be read. */
    val branches: List<String> = emptyList(),
    override val isSending: Boolean = false,
    val error: Throwable? = null,
) : SendingState<ReleaseFormState> {
    override fun sending(isSending: Boolean) = copy(isSending = isSending)
    override fun refused(error: Throwable?) = copy(error = error)
}

/** The form of a new release, or of a change to one. The typed text lives in the screen; this sends it. */
class ReleaseFormStore(
    private val repository: String,
    /** The release being changed. Null for a new one. */
    val editing: Release?,
    private val client: GitHubClient,
) {
    private val current = MutableStateFlow(ReleaseFormState())
    val state: StateFlow<ReleaseFormState> = current.asStateFlow()

    /** True when publishing makes the tag. Unknown tags count as new: GitHub ignores the branch for a tag that exists. */
    fun isNewTag(tag: String): Boolean = editing == null && current.value.tags.valueOrNull?.contains(tag.trim()) != true

    suspend fun loadTags() {
        if (current.value.tags.let { it is Loadable.Loaded || it is Loadable.Loading }) return
        current.update { it.copy(tags = Loadable.Loading) }
        val tags = try {
            Loadable.Loaded(client.tags(repository))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Loadable.Failed(e)
        }
        current.update { it.copy(tags = tags) }
    }

    suspend fun loadBranches() {
        val branches = try {
            client.branches(repository).map { it.name }
        } catch (e: GitHubError) {
            // Without the list the form offers no branch, and GitHub makes a new tag from the default one.
            emptyList()
        }
        current.update { it.copy(branches = branches) }
    }

    private suspend fun <Value> send(change: suspend () -> Value): Value? = current.send(change)

    fun clearError() = current.update { it.copy(error = null) }

    /** The notes GitHub writes, or null when the tag is not usable or GitHub refused. */
    suspend fun generateNotes(tag: String, target: String?, previousTag: String?): ReleaseNotes? {
        if (ReleaseRules.problem(tag) != null) return null
        return send { client.generateReleaseNotes(repository, tag.trim(), target?.takeIf { isNewTag(tag) }, previousTag) }
    }

    /** Creates the release or saves the change. Null when it cannot be sent or GitHub refused. */
    suspend fun save(tag: String, target: String?, title: String, body: String, draft: Boolean, prerelease: Boolean): Release? {
        if (ReleaseRules.problem(tag) != null) return null
        val release = ReleaseDraft(tag.trim(), target?.takeIf { isNewTag(tag) }, title.trim(), body, draft, prerelease)
        return send { if (editing != null) client.updateRelease(editing.id, release, repository) else client.createRelease(release, repository) }
    }
}

data class ReleaseState(
    val release: Loadable<Release> = Loadable.Idle,
    /** The jobs of the workflows this release started. */
    val checks: Loadable<List<Check>> = Loadable.Idle,
    override val isSending: Boolean = false,
    val actionError: Throwable? = null,
    /** True once the release was deleted from here. */
    val isDeleted: Boolean = false,
) : SendingState<ReleaseState> {
    override fun sending(isSending: Boolean) = copy(isSending = isSending)
    override fun refused(error: Throwable?) = copy(actionError = error)
}

/** One release on screen and what can be done with it. */
class ReleaseStore(val repository: String, private val id: Long, private val client: GitHubClient) {
    private val current = MutableStateFlow(ReleaseState())
    val state: StateFlow<ReleaseState> = current.asStateFlow()

    suspend fun load() {
        if (current.value.release.valueOrNull == null) current.update { it.copy(release = Loadable.Loading) }
        try {
            show(client.release(id, repository))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            current.update { it.copy(release = Loadable.Failed(e)) }
            return
        }
        loadChecks()
    }

    /** Takes the release as GitHub now has it, after a change made here or in the form. */
    fun show(changed: Release) = current.update { it.copy(release = Loadable.Loaded(changed)) }

    /** A draft starts nothing: its tag does not exist yet. */
    suspend fun loadChecks() {
        val release = current.value.release.valueOrNull ?: return
        if (release.draft) return
        if (current.value.checks.valueOrNull == null) current.update { it.copy(checks = Loadable.Loading) }
        val checks = try {
            Loadable.Loaded(client.releaseChecks(repository, release.tagName))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Loadable.Failed(e)
        }
        current.update { it.copy(checks = checks) }
    }

    /** Called every few seconds while the screen is open. Does nothing unless a job is running. */
    suspend fun refreshRunningChecks() {
        if (current.value.checks.valueOrNull?.any { it.state == CheckState.PENDING } == true) loadChecks()
    }

    private suspend fun <Value> send(change: suspend () -> Value): Value? = current.send(change)

    fun clearActionError() = current.update { it.copy(actionError = null) }

    /** Makes a draft public. The watchers of the repository are notified. */
    suspend fun publish() {
        val release = current.value.release.valueOrNull ?: return
        val changed = send { client.updateRelease(release.id, ReleaseRules.published(release), repository) } ?: return
        show(changed)
        loadChecks()
    }

    /** Deletes the release. Its tag stays. */
    suspend fun delete() {
        val release = current.value.release.valueOrNull ?: return
        if (send { client.deleteRelease(release.id, repository) } != null) current.update { it.copy(isDeleted = true) }
    }

    /** Attaches a file and reads the release again, so the list of files is the one GitHub has. */
    suspend fun attach(bytes: ByteArray, name: String, contentType: String) {
        val release = current.value.release.valueOrNull ?: return
        val changed = send {
            client.uploadAsset(bytes, name, contentType, release)
            client.release(release.id, repository)
        }
        if (changed != null) show(changed)
    }

    /** The bytes of an attached file, or null when it is too large for a phone or GitHub refused. */
    suspend fun bytes(asset: ReleaseAsset): ByteArray? {
        if (asset.size > ReleaseRules.ASSET_LIMIT) return null
        return send { client.assetBytes(asset.id, repository) }
    }
}
