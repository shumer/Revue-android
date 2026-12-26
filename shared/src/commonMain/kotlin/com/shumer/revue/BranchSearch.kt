package com.shumer.revue

import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
private class BranchesResult(val repository: Repository? = null) {
    @Serializable
    class Repository(val refs: Refs? = null)

    @Serializable
    class Refs(val nodes: List<Node> = emptyList())

    @Serializable
    class Node(val name: String)
}

private const val BRANCHES_QUERY = """
query(${'$'}owner: String!, ${'$'}name: String!, ${'$'}text: String!, ${'$'}limit: Int!) {
  repository(owner: ${'$'}owner, name: ${'$'}name) { refs(refPrefix: "refs/heads/", query: ${'$'}text, first: ${'$'}limit) { nodes { name } } }
}
"""

/**
 * The branches whose name holds `text` anywhere, or the first ones for an empty text. REST lists branches
 * by pages in the order of the alphabet and cannot search, so a repository with thousands needs GraphQL.
 */
suspend fun GitHubClient.searchBranches(repository: String, text: String, limit: Int = 50): List<String> {
    val (owner, name) = GitHubClient.ownerAndName(repository)
    val variables = buildJsonObject {
        put("owner", owner)
        put("name", name)
        put("text", text)
        put("limit", limit)
    }
    // A repository the token cannot see comes back as null, not as an error.
    val refs = graphQL(BRANCHES_QUERY, variables, BranchesResult.serializer()).repository?.refs ?: throw GitHubError.Http(404, null)
    return refs.nodes.map { it.name }
}

/** The branches a branch picker offers: the first ones of a repository, or the ones GitHub finds for the typed text. */
class BranchSearch(private val client: GitHubClient, private val pause: Duration = 350.milliseconds) {
    private val current = MutableStateFlow<Loadable<List<String>>>(Loadable.Idle)
    val names: StateFlow<Loadable<List<String>>> = current.asStateFlow()

    /**
     * Called for every change of the text, in a coroutine that the next change cancels. That cancellation is
     * the wait between key presses: GitHub is asked only for a text that stayed for `pause`. So this one is
     * launched by the picker itself, which lives no longer than the search does.
     */
    suspend fun update(repository: String, text: String) {
        val typed = text.trim()
        // The list found before stays while the next one is on its way, so the rows do not blink.
        if (current.value !is Loadable.Loaded) current.value = Loadable.Loading
        current.value = try {
            if (typed.isNotEmpty()) delay(pause)
            Loadable.Loaded(client.searchBranches(repository, typed))
        } catch (e: CancellationException) {
            // The text changed; the next call takes over.
            throw e
        } catch (e: Exception) {
            Loadable.Failed(e)
        }
    }
}
