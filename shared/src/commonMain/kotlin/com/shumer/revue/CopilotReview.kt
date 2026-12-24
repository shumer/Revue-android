package com.shumer.revue

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** How deep a Copilot code review goes. GitHub offers no choice of a model, only this. */
enum class CopilotEffort(val title: String) {
    LITE("Lite"), BALANCED("Balanced"), MAX("Max"), ADAPTIVE("Adaptive");

    companion object {
        /** Null for an effort this app does not know yet. */
        fun of(name: String): CopilotEffort? = entries.firstOrNull { it.name == name }
    }
}

/** Where Copilot stands as a reviewer of one pull request. */
data class CopilotReview(
    /** A review was asked for and has not come yet. */
    val isRequested: Boolean,
    /** The efforts this repository allows, in the order GitHub shows them. Empty when it allows none. */
    val efforts: List<CopilotEffort>,
    /** The effort a review gets when none is chosen. */
    val defaultEffort: CopilotEffort?,
) {
    companion object {
        /** The login GitHub gives the reviews Copilot writes. */
        const val LOGIN = "copilot-pull-request-reviewer[bot]"
    }
}

/** The name to sign what someone wrote with. Copilot's reviews come under a long bot login, shown as "Copilot". */
val Owner?.shownName: String
    get() = when (this?.login) {
        null -> "ghost"
        CopilotReview.LOGIN, CopilotReview.LOGIN.removeSuffix("[bot]") -> "Copilot"
        else -> login
    }

/** GitHub answered a request for a Copilot review and did not take it. */
data class CopilotReviewRefusal(
    /** GitHub's code for the reason, for example NO_QUOTA_REMAINING. Null when it gave none. */
    val reason: String?,
) : Exception() {
    /** True when no pull request of this repository can get a Copilot review. */
    val isForRepository: Boolean get() = reason == "REPOSITORY_INELIGIBLE" || reason == "APP_NOT_INSTALLED"
}

@Serializable
private class CopilotResult(val repository: Repository? = null) {
    @Serializable
    class Repository(val repositoryCopilotCodeReviewSettings: Settings? = null, val pullRequest: PullRequest? = null)

    @Serializable
    class Settings(val availableReviewEfforts: List<String>? = null, val reviewEffort: Effort? = null)

    @Serializable
    class Effort(val effective: String? = null)

    @Serializable
    class PullRequest(val reviewRequests: Requests)

    @Serializable
    class Requests(val nodes: List<Node>)

    @Serializable
    class Node(val requestedReviewer: Reviewer? = null)

    @Serializable
    class Reviewer(val login: String? = null)
}

private const val COPILOT_QUERY = """
query(${'$'}owner: String!, ${'$'}name: String!, ${'$'}number: Int!) {
  repository(owner: ${'$'}owner, name: ${'$'}name) {
    repositoryCopilotCodeReviewSettings { availableReviewEfforts reviewEffort { effective } }
    pullRequest(number: ${'$'}number) {
      reviewRequests(first: 100) { nodes { requestedReviewer { ... on Bot { login } } } }
    } }
}
"""

/**
 * Whether Copilot is asked to review this pull request, and the efforts it can be asked with.
 * REST leaves bots out of the requested reviewers, so this is GraphQL.
 */
suspend fun GitHubClient.copilotReview(ref: PullRequestRef): CopilotReview {
    val (owner, name) = GitHubClient.ownerAndName(ref.repository)
    val variables = buildJsonObject {
        put("owner", owner)
        put("name", name)
        put("number", ref.number)
    }
    val repository = graphQL(COPILOT_QUERY, variables, CopilotResult.serializer()).repository
    // A repository the token cannot see comes back as null, not as an error.
    val pullRequest = repository?.pullRequest ?: throw GitHubError.Http(404, null)
    val settings = repository.repositoryCopilotCodeReviewSettings
    // In GraphQL the bot has no "[bot]" at the end of its login.
    val bot = CopilotReview.LOGIN.removeSuffix("[bot]")
    return CopilotReview(
        isRequested = pullRequest.reviewRequests.nodes.any { it.requestedReviewer?.login == bot },
        // An effort this app does not know yet is left out, not an error.
        efforts = settings?.availableReviewEfforts.orEmpty().mapNotNull(CopilotEffort::of),
        defaultEffort = settings?.reviewEffort?.effective?.let(CopilotEffort::of),
    )
}

@Serializable
private class CopilotRequestResult(val request: Answer? = null) {
    @Serializable
    class Answer(val success: Boolean? = null, val failureReason: String? = null)
}

/** Asks Copilot for a review of a pull request. `pullRequestId` is the node id of the pull request. */
suspend fun GitHubClient.requestCopilotReview(pullRequestId: String, effort: CopilotEffort) {
    val query = "mutation(\$id: ID!, \$effort: CopilotCodeReviewEffort) { " +
        "request: requestCopilotCodeReview(input: {pullRequestId: \$id, reviewEffort: \$effort}) { success failureReason } }"
    val variables = buildJsonObject {
        put("id", pullRequestId)
        put("effort", effort.name)
    }
    val answer = graphQL(query, variables, CopilotRequestResult.serializer()).request ?: throw GitHubError.InvalidResponse
    if (answer.success != true) throw CopilotReviewRefusal(answer.failureReason)
}
