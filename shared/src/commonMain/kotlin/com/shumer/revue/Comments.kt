package com.shumer.revue

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Which text of a pull request conversation is meant. GitHub keeps the three apart, each with its own address. */
sealed interface CommentId {
    val id: Long

    /** A comment on the pull request as a whole. */
    data class Conversation(override val id: Long) : CommentId

    /** A comment on a line, or a reply under one. */
    data class Line(override val id: Long) : CommentId

    /** The summary of a submitted review. */
    data class Review(override val id: Long) : CommentId

    /** GitHub never deletes a review that was submitted. */
    val canBeDeleted: Boolean get() = this !is Review

    fun path(ref: PullRequestRef): String = when (this) {
        is Conversation -> "repos/${ref.repository}/issues/comments/$id"
        is Line -> "repos/${ref.repository}/pulls/comments/$id"
        is Review -> "repos/${ref.repository}/pulls/${ref.number}/reviews/$id"
    }
}

/** Replaces the text of a comment or of the summary of a review. The verdict of a review does not change. */
suspend fun GitHubClient.editComment(id: CommentId, ref: PullRequestRef, body: String) {
    // The summary of a review is the one of the three that GitHub changes with PUT.
    send(if (id is CommentId.Review) "PUT" else "PATCH", id.path(ref), buildJsonObject { put("body", body) })
}

/** Deletes a comment for good. */
suspend fun GitHubClient.deleteComment(id: CommentId, ref: PullRequestRef) {
    send("DELETE", id.path(ref))
}

/** Replaces the description of a pull request and returns it as GitHub now has it. */
suspend fun GitHubClient.setDescription(body: String, ref: PullRequestRef): PullRequest =
    send("PATCH", "repos/${ref.repository}/pulls/${ref.number}", buildJsonObject { put("body", body) }, PullRequest.serializer())
