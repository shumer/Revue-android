package com.shumer.revue

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class MergeMethod(val action: String) {
    MERGE("Create a merge commit"), SQUASH("Squash and merge"), REBASE("Rebase and merge"),
}

/** What a repository allows when merging. */
@Serializable
data class MergeSettings(
    @SerialName("allow_merge_commit") val allowMergeCommit: Boolean? = null,
    @SerialName("allow_squash_merge") val allowSquashMerge: Boolean? = null,
    @SerialName("allow_rebase_merge") val allowRebaseMerge: Boolean? = null,
    /** GitHub deletes the head branch itself after a merge. */
    @SerialName("delete_branch_on_merge") val deleteBranchOnMerge: Boolean? = null,
) {
    /**
     * The allowed methods. GitHub leaves the fields out for tokens without push access; then all are offered
     * and GitHub decides.
     */
    val methods: List<MergeMethod>
        get() = listOf(MergeMethod.MERGE to allowMergeCommit, MergeMethod.SQUASH to allowSquashMerge, MergeMethod.REBASE to allowRebaseMerge)
            .filter { it.second == true }.map { it.first }.ifEmpty { MergeMethod.entries }
}

/** Adds a comment to the conversation of a pull request, not tied to a line. Everyone subscribed is notified. */
suspend fun GitHubClient.comment(ref: PullRequestRef, body: String): IssueComment =
    send("POST", "repos/${ref.repository}/issues/${ref.number}/comments", buildJsonObject { put("body", body) }, IssueComment.serializer())

/** Closes or reopens a pull request and returns it as GitHub now has it. */
suspend fun GitHubClient.setOpen(open: Boolean, ref: PullRequestRef): PullRequest =
    send(
        "PATCH", "repos/${ref.repository}/pulls/${ref.number}",
        buildJsonObject { put("state", if (open) "open" else "closed") }, PullRequest.serializer(),
    )

@Serializable
private class DraftResult(val change: Payload? = null) {
    @Serializable
    class Payload(val pullRequest: State? = null)

    @Serializable
    class State(val isDraft: Boolean)
}

/**
 * Turns a pull request into a draft or marks it ready for review, and returns whether it is a draft now.
 * REST has no call for this; GraphQL wants the node id of the pull request.
 */
suspend fun GitHubClient.setDraft(draft: Boolean, pullRequestId: String): Boolean {
    val mutation = if (draft) "convertPullRequestToDraft" else "markPullRequestReadyForReview"
    val query = "mutation(\$id: ID!) { change: $mutation(input: {pullRequestId: \$id}) { pullRequest { isDraft } } }"
    return graphQL(query, buildJsonObject { put("id", pullRequestId) }, DraftResult.serializer()).change?.pullRequest?.isDraft
        ?: throw GitHubError.InvalidResponse
}

suspend fun GitHubClient.mergeSettings(repository: String): MergeSettings = get<MergeSettings>("repos/$repository").value

/** Merges a pull request. `sha` is the head commit the user saw; GitHub refuses when the branch moved since. */
suspend fun GitHubClient.merge(ref: PullRequestRef, method: MergeMethod, sha: String) {
    send(
        "PUT", "repos/${ref.repository}/pulls/${ref.number}/merge",
        buildJsonObject {
            put("merge_method", method.name.lowercase())
            put("sha", sha)
        },
    )
}

/** Deletes a branch. `repository` is where the branch lives, which for a fork is not the pull request's repository. */
suspend fun GitHubClient.deleteBranch(name: String, repository: String) {
    send("DELETE", "repos/$repository/git/refs/heads/$name")
}

/** People who can be asked for a review: those who can be assigned in the repository. The first 100. */
suspend fun GitHubClient.reviewerCandidates(repository: String): List<Owner> =
    list("repos/$repository/assignees", itemSerializer = Owner.serializer()).items

/** Asks people for a review, or takes the request back. GitHub notifies them. */
suspend fun GitHubClient.setReviewRequested(requested: Boolean, logins: List<String>, ref: PullRequestRef) {
    send(
        if (requested) "POST" else "DELETE", "repos/${ref.repository}/pulls/${ref.number}/requested_reviewers",
        buildJsonObject { put("reviewers", JsonArray(logins.map(::JsonPrimitive))) },
    )
}
