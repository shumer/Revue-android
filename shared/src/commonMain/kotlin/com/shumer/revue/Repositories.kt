package com.shumer.revue

import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Whose repositories are listed: the user or one organization. */
@Serializable
data class RepositoryScope(val kind: Kind, val login: String, val avatarUrl: String? = null) {
    enum class Kind { USER, ORGANIZATION }

    val owner: Owner get() = Owner(login, avatarUrl)

    /** What the owner picker calls it. The user's own entry is not their login: that reads as the name of the account. */
    val title: String get() = if (kind == Kind.USER) "My repositories" else login
}

@Serializable
data class Repository(
    val id: Long,
    val name: String,
    @SerialName("full_name") val fullName: String,
    val owner: Owner,
    @SerialName("private") val isPrivate: Boolean = false,
    val description: String? = null,
    @SerialName("default_branch") val defaultBranch: String = "main",
    val fork: Boolean = false,
    val archived: Boolean = false,
    @SerialName("pushed_at") @Serializable(InstantSerializer::class) val pushedAt: Instant? = null,
    val language: String? = null,
    @SerialName("html_url") val htmlUrl: String,
    /** The repository a fork was made from. Only a single repository carries it, not a row of a list. */
    val parent: Repository? = null,
) {
    /** "fork of owner/name" once the original is known, "fork" until then, null for a repository that is not one. */
    val forkNote: String? get() = if (fork) parent?.let { "fork of ${it.fullName}" } ?: "fork" else null
}

@Serializable
data class Branch(val name: String)

@Serializable
data class GitTree(
    val tree: List<Entry>,
    /** True when the repository has more entries than GitHub returns in one answer. */
    val truncated: Boolean = false,
) {
    @Serializable
    data class Entry(
        val path: String,
        /** "blob" for a file, "tree" for a directory, "commit" for a submodule. */
        val type: String,
        val size: Int? = null,
    )
}

/** Identifies a commit without needing the repository object. */
data class CommitRef(val repository: String, val sha: String)

/** A commit with what it changed. */
@Serializable
data class CommitDetail(
    val sha: String,
    val commit: CommitSummary.Details,
    val author: Owner? = null,
    @SerialName("html_url") val htmlUrl: String,
    val stats: Stats? = null,
    val parents: List<Parent> = emptyList(),
    val files: List<PullRequestFile>? = null,
) {
    @Serializable
    data class Stats(val additions: Int = 0, val deletions: Int = 0)

    @Serializable
    data class Parent(val sha: String)

    val title: String get() = commit.message.substringBefore("\n")

    /** The message after its first line. */
    val body: String get() = commit.message.substringAfter("\n", "").trim()

    val isMerge: Boolean get() = parents.size > 1
}

/** A file as the contents endpoint sends it: its bytes in Base64 when it is small enough. */
@Serializable
internal class ContentFile(val size: Int = 0, val content: String? = null, val encoding: String? = null)

/** A path as part of an address: every piece of it encoded, the slashes kept. */
internal fun encodedPath(path: String): String = path.split("/").joinToString("/") { piece ->
    buildString {
        for (byte in piece.encodeToByteArray()) {
            val char = byte.toInt().toChar()
            if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-._~") append(char)
            else append('%').append((byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0'))
        }
    }
}

/** Organizations the user belongs to. Ones that need SSO authorization are left out by GitHub. */
suspend fun GitHubClient.organizations(page: Int): Page<Owner> = list("user/orgs", page = page, itemSerializer = Owner.serializer())

/** Repositories of one owner, most recently pushed first. */
suspend fun GitHubClient.repositories(scope: RepositoryScope, page: Int, perPage: Int = 30): Page<Repository> = when (scope.kind) {
    RepositoryScope.Kind.USER ->
        list("user/repos", listOf("sort" to "pushed", "affiliation" to "owner"), page, perPage, Repository.serializer())
    RepositoryScope.Kind.ORGANIZATION ->
        list("orgs/${scope.login}/repos", listOf("sort" to "pushed"), page, perPage, Repository.serializer())
}

/**
 * Repositories of any of the owners whose name contains `name`. Runs on GitHub, so it works for thousands.
 * GitHub takes a query of at most 256 characters, so owners that do not fit are left out, the first ones kept.
 */
suspend fun GitHubClient.searchRepositories(scopes: List<RepositoryScope>, name: String, page: Int, perPage: Int = 30): Page<Repository> {
    var query = "$name in:name fork:true"
    for (scope in scopes) {
        val qualifier = " ${if (scope.kind == RepositoryScope.Kind.USER) "user" else "org"}:${scope.login}"
        if (query.length + qualifier.length > 256) break
        query += qualifier
    }
    return search("repositories", query, page, perPage, Repository.serializer())
}

/** One repository, with the repository it was forked from when it is a fork. */
suspend fun GitHubClient.repository(fullName: String): Repository = get("repos/$fullName", serializer = Repository.serializer()).value

/** The first 100 branches. */
suspend fun GitHubClient.branches(repository: String): List<Branch> =
    list("repos/$repository/branches", itemSerializer = Branch.serializer()).items

/** The whole file tree of a branch, tag or commit in one call. */
suspend fun GitHubClient.tree(repository: String, ref: String): GitTree =
    get("repos/$repository/git/trees/${encodedPath(ref)}", listOf("recursive" to "1"), GitTree.serializer()).value

/** The bytes of a file of at most 1 MB, which is as much as GitHub sends this way. */
suspend fun GitHubClient.fileBytes(repository: String, path: String, ref: String): ByteArray {
    val file = get("repos/$repository/contents/${encodedPath(path)}", listOf("ref" to ref), ContentFile.serializer()).value
    if (file.encoding != "base64" || file.content == null) throw GitHubError.InvalidResponse
    return try {
        // GitHub breaks the text into lines, which the MIME variant skips.
        kotlin.io.encoding.Base64.Mime.decode(file.content)
    } catch (e: IllegalArgumentException) {
        throw GitHubError.InvalidResponse
    }
}

/** The history of a branch, or of one file or folder in it when `path` is given. */
suspend fun GitHubClient.commits(repository: String, ref: String, path: String? = null, page: Int, perPage: Int = 30): Page<CommitSummary> =
    list("repos/$repository/commits", listOfNotNull("sha" to ref, path?.let { "path" to it }), page, perPage, CommitSummary.serializer())

/** One commit with the files it changed. GitHub sends the first 300 files. */
suspend fun GitHubClient.commit(ref: CommitRef): CommitDetail =
    get("repos/${ref.repository}/commits/${ref.sha}", serializer = CommitDetail.serializer()).value
