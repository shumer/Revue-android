package com.shumer.revue

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object NewPullRequestRules {
    /** Why this pull request cannot be created, or null when it can. */
    fun problem(title: String, head: String?, base: String?, sameRepository: Boolean): String? = when {
        head == null || base == null -> "Choose the branch with the changes and the branch they go into."
        // Across a fork the same name is normal: "main" of the fork into "main" of the original.
        sameRepository && head == base -> "The two branches are the same; there is nothing to merge."
        title.isBlank() -> "Give the pull request a title."
        else -> null
    }

    /**
     * The repositories a pull request can go between, the original first: the original, the repository on
     * screen when it is a fork, and the user's own fork.
     */
    fun candidates(current: Repository, viewerFork: Repository?): List<Repository> {
        val root = current.parent ?: current
        val result = mutableListOf(root)
        if (current.id != root.id) result += current
        // Only a fork of this very repository counts; a repository that merely shares the name does not.
        if (viewerFork != null && viewerFork.parent?.id == root.id && result.none { it.id == viewerFork.id }) result += viewerFork
        return result
    }

    /** What GitHub wants as `head`: the bare branch inside one repository, "owner:branch" from a fork. */
    fun head(branch: String, source: Repository, target: Repository): String =
        if (source.id == target.id) branch else "${source.owner.login}:$branch"
}

/** Creates a pull request in the repository the changes go into. */
suspend fun GitHubClient.createPullRequest(repository: String, title: String, head: String, base: String, body: String?, draft: Boolean): PullRequest {
    val payload = buildJsonObject {
        put("title", title)
        put("head", head)
        put("base", base)
        if (body != null) put("body", body)
        put("draft", draft)
    }
    return send("POST", "repos/$repository/pulls", payload, PullRequest.serializer())
}

data class NewPullRequestState(
    /** The repositories to choose from, the original first. */
    val repositories: Loadable<List<Repository>> = Loadable.Idle,
    val source: Repository? = null,
    val target: Repository? = null,
    val sourceBranches: Loadable<List<String>> = Loadable.Idle,
    val targetBranches: Loadable<List<String>> = Loadable.Idle,
    val head: String? = null,
    val base: String? = null,
    val isSending: Boolean = false,
    /** GitHub refused to create it. The form keeps what was typed. */
    val error: Throwable? = null,
) {
    fun problem(title: String): String? = NewPullRequestRules.problem(title, head, base, sameRepository = source?.id == target?.id)
}

/** The form for a new pull request: inside one repository, or from a fork into the original. */
class NewPullRequestStore(
    /** The repository the form was opened from. */
    private val repository: String,
    /** The login of the account in use; its fork of the repository is offered as a source. */
    private val viewer: String,
    private val client: GitHubClient,
) {
    private val current = MutableStateFlow(NewPullRequestState())
    val state: StateFlow<NewPullRequestState> = current.asStateFlow()

    /** Finds the original and the forks, then loads the branches. Changes go from a fork into the original by default. */
    suspend fun load() {
        current.update { it.copy(repositories = Loadable.Loading) }
        try {
            val opened = client.repository(repository)
            val root = opened.parent ?: opened
            val viewerFork = if (!viewer.equals(root.owner.login, true) && !viewer.equals(opened.owner.login, true)) {
                try {
                    client.repository("$viewer/${root.name}")
                } catch (e: GitHubError) {
                    // Losing this error is right: most people have no fork, and a 404 here means exactly that.
                    null
                }
            } else {
                null
            }
            val all = NewPullRequestRules.candidates(opened, viewerFork)
            current.update {
                it.copy(repositories = Loadable.Loaded(all), target = root, source = all.firstOrNull { each -> each.id != root.id } ?: root, base = root.defaultBranch, head = null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            current.update { it.copy(repositories = Loadable.Failed(e)) }
            return
        }
        coroutineScope {
            val source = async { loadSourceBranches() }
            loadTargetBranches()
            source.await()
        }
    }

    suspend fun selectSource(repository: Repository) {
        if (repository.id == current.value.source?.id) return
        current.update { it.copy(source = repository, head = null) }
        loadSourceBranches()
    }

    suspend fun selectTarget(repository: Repository) {
        if (repository.id == current.value.target?.id) return
        current.update { it.copy(target = repository, base = repository.defaultBranch) }
        loadTargetBranches()
    }

    fun selectHead(branch: String) = current.update { it.copy(head = branch) }

    fun selectBase(branch: String) = current.update { it.copy(base = branch) }

    fun clearError() = current.update { it.copy(error = null) }

    private suspend fun loadSourceBranches() {
        val repository = current.value.source ?: return
        current.update { it.copy(sourceBranches = Loadable.Loading) }
        val result = branchNames(repository)
        if (repository.id == current.value.source?.id) current.update { it.copy(sourceBranches = result) }
    }

    private suspend fun loadTargetBranches() {
        val repository = current.value.target ?: return
        current.update { it.copy(targetBranches = Loadable.Loading) }
        val result = branchNames(repository)
        if (repository.id == current.value.target?.id) current.update { it.copy(targetBranches = result) }
    }

    /** The first 100 branches; a repository with more needs the pull request opened on GitHub. */
    private suspend fun branchNames(repository: Repository): Loadable<List<String>> = try {
        Loadable.Loaded(client.branches(repository.fullName).map { it.name })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Loadable.Failed(e)
    }

    /** Creates the pull request in the target repository and returns where it is, or null when it cannot be or GitHub refused. */
    suspend fun create(title: String, body: String, draft: Boolean): PullRequestRef? {
        val now = current.value
        val source = now.source
        val target = now.target
        if (now.isSending || now.problem(title) != null || source == null || target == null || now.head == null || now.base == null) return null
        current.update { it.copy(isSending = true, error = null) }
        return try {
            val head = NewPullRequestRules.head(now.head, source, target)
            val created = client.createPullRequest(target.fullName, title.trim(), head, now.base, body.trim().ifEmpty { null }, draft)
            PullRequestRef(target.fullName, created.number)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            current.update { it.copy(error = e) }
            null
        } finally {
            current.update { it.copy(isSending = false) }
        }
    }
}
