package com.shumer.revue

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** All checks of a commit rolled into one. */
enum class CheckState { SUCCESS, FAILURE, PENDING }

/** Where the review of a pull request stands, for a row of a list. */
enum class ReviewStanding {
    APPROVED, CHANGES_REQUESTED,

    /** The branch rules ask for a review and nobody gave a verdict yet. */
    REVIEW_REQUIRED,
}

/** What a list row says about a pull request beyond its own state: the checks, the review and the talk. */
data class PullRequestSignals(
    /** Null when the last commit has no checks. */
    val checks: CheckState?,
    val review: ReviewStanding?,
    /** Every comment: on the conversation, on lines and in reviews. */
    val comments: Int = 0,
    /** Threads on lines that nobody resolved, among the first hundred threads. */
    val openThreads: Int = 0,
) {
    companion object {
        /**
         * `rollup` is GitHub's `StatusState`, `decision` its `PullRequestReviewDecision` (null when the
         * branch asks for no review), `verdicts` the latest review state of each reviewer.
         */
        internal fun of(rollup: String?, decision: String?, verdicts: List<String>, comments: Int = 0, openThreads: Int = 0) =
            PullRequestSignals(
                checks = when (rollup) {
                    "SUCCESS" -> CheckState.SUCCESS
                    "FAILURE", "ERROR" -> CheckState.FAILURE
                    "PENDING", "EXPECTED" -> CheckState.PENDING
                    else -> null
                },
                // A repository without a required review has no decision, so the verdicts speak for themselves.
                review = when {
                    decision == "CHANGES_REQUESTED" || "CHANGES_REQUESTED" in verdicts -> ReviewStanding.CHANGES_REQUESTED
                    decision == "APPROVED" || (decision == null && "APPROVED" in verdicts) -> ReviewStanding.APPROVED
                    decision == "REVIEW_REQUIRED" -> ReviewStanding.REVIEW_REQUIRED
                    else -> null
                },
                comments = comments,
                openThreads = openThreads,
            )
    }
}

@Serializable
private class SignalsResult(
    // A node the token cannot see comes back as null.
    val nodes: List<Node?>,
) {
    @Serializable
    class Node(
        // Null for a node that is not a pull request.
        val id: String? = null,
        val reviewDecision: String? = null,
        val commits: Commits? = null,
        val latestOpinionatedReviews: Reviews? = null,
        val totalCommentsCount: Int? = null,
        val reviewThreads: Threads? = null,
    )

    @Serializable
    class Commits(val nodes: List<CommitNode>)

    @Serializable
    class CommitNode(val commit: Commit)

    @Serializable
    class Commit(val statusCheckRollup: Rollup? = null)

    @Serializable
    class Rollup(val state: String)

    @Serializable
    class Reviews(val nodes: List<ReviewNode>)

    @Serializable
    class ReviewNode(val state: String)

    @Serializable
    class Threads(val nodes: List<ThreadNode>)

    @Serializable
    class ThreadNode(val isResolved: Boolean)
}

private const val SIGNALS_QUERY = """
query(${'$'}ids: [ID!]!) {
  nodes(ids: ${'$'}ids) { ... on PullRequest {
    id reviewDecision
    commits(last: 1) { nodes { commit { statusCheckRollup { state } } } }
    latestOpinionatedReviews(first: 20) { nodes { state } }
    totalCommentsCount
    reviewThreads(first: 100) { nodes { isResolved } }
  } }
}
"""

/**
 * The checks, the review and the comment counts of many pull requests in one request, keyed by node id.
 * REST has no such thing: it would take two calls for every row of a list.
 */
suspend fun GitHubClient.signals(ofPullRequests: List<String>): Map<String, PullRequestSignals> {
    if (ofPullRequests.isEmpty()) return emptyMap()
    val variables = buildJsonObject { put("ids", JsonArray(ofPullRequests.map(::JsonPrimitive))) }
    val result = graphQL(SIGNALS_QUERY, variables, SignalsResult.serializer())
    return result.nodes.mapNotNull { node ->
        val id = node?.id ?: return@mapNotNull null
        id to PullRequestSignals.of(
            rollup = node.commits?.nodes?.lastOrNull()?.commit?.statusCheckRollup?.state,
            decision = node.reviewDecision,
            verdicts = node.latestOpinionatedReviews?.nodes?.map { it.state } ?: emptyList(),
            comments = node.totalCommentsCount ?: 0,
            openThreads = node.reviewThreads?.nodes?.count { !it.isResolved } ?: 0,
        )
    }.toMap()
}
