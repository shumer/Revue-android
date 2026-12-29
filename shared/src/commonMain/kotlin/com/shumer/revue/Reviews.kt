package com.shumer.revue

import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Which version of a file a line number refers to. */
@Serializable
enum class DiffSide {
    /** The file before the change; deleted lines live here. */
    LEFT,

    /** The file after the change; added and unchanged lines live here. */
    RIGHT,
}

/** A conversation attached to one line of a pull request. */
@Serializable
data class ReviewThread(
    val id: String,
    val isResolved: Boolean,
    /** The code under the thread has changed since it was written. */
    val isOutdated: Boolean,
    val path: String,
    /** Null when the line is no longer part of the diff. */
    val line: Int? = null,
    val diffSide: DiffSide,
    val viewerCanResolve: Boolean,
    val viewerCanUnresolve: Boolean,
    private val comments: Comments,
) {
    @Serializable
    data class Comment(
        /** The REST id, needed to reply. */
        val databaseId: Long? = null,
        val body: String,
        @Serializable(InstantSerializer::class) val createdAt: Instant,
        val url: String,
        val author: Author? = null,
        /** The review this comment was sent with. */
        internal val pullRequestReview: ReviewId? = null,
        /** The part of the diff the comment was written on, up to its line. */
        val diffHunk: String? = null,
    ) {
        /** What to change or delete. Null for a comment GitHub gives no number for. */
        val commentId: CommentId? get() = databaseId?.let { CommentId.Line(it) }
    }

    /** GraphQL names the avatar in camel case, so this is not the REST `Owner`. */
    @Serializable
    data class Author(val login: String, val avatarUrl: String? = null) {
        val owner get() = Owner(login, avatarUrl)
    }

    @Serializable
    data class ReviewId(val databaseId: Long? = null)

    @Serializable
    data class Comments(val nodes: List<Comment>)

    val replies: List<Comment> get() = comments.nodes

    /** The review that started the thread; the conversation shows the thread under it. */
    val reviewId: Long? get() = replies.firstOrNull()?.pullRequestReview?.databaseId
}

enum class ReviewEvent(val title: String, val action: String) {
    COMMENT("Comment", "Send comment"),
    APPROVE("Approve", "Approve"),
    REQUEST_CHANGES("Request changes", "Request changes"),
}

object ReviewRules {
    /** Why GitHub would refuse this review, or null when it can be sent. */
    fun problem(event: ReviewEvent, body: String, pendingCount: Int = 0): String? = when {
        body.isNotBlank() || event == ReviewEvent.APPROVE -> null
        event == ReviewEvent.REQUEST_CHANGES -> "Requesting changes needs a summary that says what to change."
        pendingCount > 0 -> null
        else -> "Write a summary or add a comment on a line first."
    }
}

@Serializable
private class ThreadsResult(val repository: Repository? = null) {
    @Serializable
    class Repository(val pullRequest: PullRequest? = null)

    @Serializable
    class PullRequest(val reviewThreads: Threads)

    @Serializable
    class Threads(val pageInfo: PageInfo, val nodes: List<ReviewThread>)

    @Serializable
    class PageInfo(val hasNextPage: Boolean, val endCursor: String? = null)
}

private const val THREADS_QUERY = """
query(${'$'}owner: String!, ${'$'}name: String!, ${'$'}number: Int!, ${'$'}after: String) {
  repository(owner: ${'$'}owner, name: ${'$'}name) { pullRequest(number: ${'$'}number) {
    reviewThreads(first: 50, after: ${'$'}after) {
      pageInfo { hasNextPage endCursor }
      nodes { id isResolved isOutdated path line diffSide viewerCanResolve viewerCanUnresolve
        comments(first: 100) { nodes { databaseId body createdAt url diffHunk author { login avatarUrl }
          pullRequestReview { databaseId } } } }
    } } }
}
"""

/** One page of review threads with their comments, and the cursor of the next page. REST has no notion of a thread. */
suspend fun GitHubClient.reviewThreads(ref: PullRequestRef, after: String?): Pair<List<ReviewThread>, String?> {
    val (owner, name) = GitHubClient.ownerAndName(ref.repository)
    val variables = buildJsonObject {
        put("owner", owner)
        put("name", name)
        put("number", ref.number)
        put("after", after)
    }
    // A repository the token cannot see comes back as null, not as an error.
    val threads = graphQL(THREADS_QUERY, variables, ThreadsResult.serializer()).repository?.pullRequest?.reviewThreads
        ?: throw GitHubError.Http(404, null)
    return threads.nodes to threads.pageInfo.endCursor.takeIf { threads.pageInfo.hasNextPage }
}

@Serializable
private class ResolveResult(val change: Payload? = null) {
    @Serializable
    class Payload(val thread: Thread? = null)

    @Serializable
    class Thread(val isResolved: Boolean)
}

/** Marks a thread resolved or open again and returns its new state. */
suspend fun GitHubClient.setResolved(resolved: Boolean, threadId: String): Boolean {
    val mutation = if (resolved) "resolveReviewThread" else "unresolveReviewThread"
    val query = "mutation(\$id: ID!) { change: $mutation(input: {threadId: \$id}) { thread { isResolved } } }"
    return graphQL(query, buildJsonObject { put("id", threadId) }, ResolveResult.serializer()).change?.thread?.isResolved
        ?: throw GitHubError.InvalidResponse
}

/** Submits a review of the commit on screen: a verdict, an optional summary and the comments on lines, in one request. */
suspend fun GitHubClient.submitReview(
    ref: PullRequestRef,
    commitId: String,
    event: ReviewEvent,
    body: String,
    comments: List<PendingComment> = emptyList(),
): Review {
    val payload = buildJsonObject {
        put("commit_id", commitId)
        put("event", event.name)
        if (body.isNotEmpty()) put("body", body)
        if (comments.isNotEmpty()) {
            putJsonArray("comments") {
                for (comment in comments) {
                    addJsonObject {
                        put("path", comment.path)
                        put("line", comment.anchor.line)
                        put("side", comment.anchor.side.name)
                        put("body", comment.body)
                    }
                }
            }
        }
    }
    return send("POST", "repos/${ref.repository}/pulls/${ref.number}/reviews", payload, Review.serializer())
}

/** Adds a reply to a thread. `commentId` is the REST id of any comment in it. */
suspend fun GitHubClient.reply(commentId: Long, ref: PullRequestRef, body: String) {
    send("POST", "repos/${ref.repository}/pulls/${ref.number}/comments/$commentId/replies", buildJsonObject { put("body", body) })
}

/** One line of a diff. */
data class DiffLine(
    val kind: Kind,
    val oldNumber: Int?,
    val newNumber: Int?,
    /** The line without its leading marker. */
    val text: String,
) {
    enum class Kind {
        /** The "@@ -1,4 +1,6 @@" line that starts a hunk. */
        HUNK, CONTEXT, ADDITION, DELETION,
    }

    /** How many characters of `text` are indentation. A wrapped line continues under its code, not under this. */
    val indentation: Int get() = text.takeWhile { it == ' ' || it == '\t' }.length

    /** Where GitHub attaches a comment on this line. A hunk header takes none. */
    val anchor: DiffAnchor?
        get() = when (kind) {
            Kind.HUNK -> null
            Kind.DELETION -> oldNumber?.let { DiffAnchor(it, DiffSide.LEFT) }
            Kind.CONTEXT, Kind.ADDITION -> newNumber?.let { DiffAnchor(it, DiffSide.RIGHT) }
        }
}

object DiffParser {
    private val hunkHeader = Regex("""^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@""")

    /** The last lines of the hunk a comment was written on: the commented line and a few before it. */
    fun tail(hunk: String, lines: Int = 4): List<DiffLine> = parse(hunk).filter { it.kind != DiffLine.Kind.HUNK }.takeLast(lines)

    /** Turns a patch into lines with their numbers on both sides. */
    fun parse(patch: String): List<DiffLine> {
        val lines = mutableListOf<DiffLine>()
        var old = 0
        var new = 0
        var insideHunk = false
        for (raw in patch.split("\n")) {
            val start = if (raw.startsWith("@@")) hunkHeader.find(raw) else null
            if (start != null) {
                old = start.groupValues[1].toInt()
                new = start.groupValues[2].toInt()
                insideHunk = true
                lines += DiffLine(DiffLine.Kind.HUNK, null, null, raw)
                continue
            }
            // Text before the first hunk and "\ No newline at end of file" are not lines of the file.
            if (!insideHunk || raw.startsWith("\\")) continue
            val text = raw.drop(1)
            when (raw.firstOrNull()) {
                '+' -> lines += DiffLine(DiffLine.Kind.ADDITION, null, new++, text)
                '-' -> lines += DiffLine(DiffLine.Kind.DELETION, old++, null, text)
                ' ' -> lines += DiffLine(DiffLine.Kind.CONTEXT, old++, new++, text)
                // A patch never ends a hunk with an empty string except after the final newline.
                else -> Unit
            }
        }
        return lines
    }
}
