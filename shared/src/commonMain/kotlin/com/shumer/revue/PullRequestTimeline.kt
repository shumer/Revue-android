package com.shumer.revue

import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class IssueComment(
    val id: Long,
    val user: Owner? = null,
    val body: String? = null,
    @SerialName("created_at") @Serializable(InstantSerializer::class) val createdAt: Instant,
    @SerialName("html_url") val htmlUrl: String,
)

@Serializable
data class Review(
    val id: Long,
    val user: Owner? = null,
    val body: String? = null,
    /** APPROVED, CHANGES_REQUESTED, COMMENTED, DISMISSED or PENDING. */
    val state: String,
    /** Null for a review that was not submitted yet. */
    @SerialName("submitted_at") @Serializable(InstantSerializer::class) val submittedAt: Instant? = null,
    @SerialName("html_url") val htmlUrl: String,
)

/**
 * Something that happened to a pull request and is neither a comment, a review nor a commit:
 * a label, a review request, a force push. Which of the optional fields is set depends on `event`.
 */
@Serializable
data class IssueEvent(
    val id: Long,
    val event: String,
    val actor: Owner? = null,
    @SerialName("created_at") @Serializable(InstantSerializer::class) val createdAt: Instant,
    val label: IssueLabel? = null,
    val assignee: Owner? = null,
    @SerialName("requested_reviewer") val requestedReviewer: Owner? = null,
    @SerialName("requested_team") val requestedTeam: Team? = null,
    val rename: Rename? = null,
) {
    @Serializable
    data class Team(val name: String)

    @Serializable
    data class Rename(val from: String, val to: String)
}

@Serializable
data class CommitSummary(
    val sha: String,
    val commit: Details,
    /** The GitHub user, when the commit email is linked to an account. */
    val author: Owner? = null,
    @SerialName("html_url") val htmlUrl: String,
) {
    @Serializable
    data class Details(val message: String, val author: Signature? = null)

    @Serializable
    data class Signature(val name: String? = null, @Serializable(InstantSerializer::class) val date: Instant? = null)

    val title: String get() = commit.message.substringBefore("\n")
}

/** Comments of the conversation, oldest first. Like the three lists below: all of it, up to 500, and `hasNext` says that there is more. */
suspend fun GitHubClient.issueComments(ref: PullRequestRef): Page<IssueComment> =
    listAll("repos/${ref.repository}/issues/${ref.number}/comments", itemSerializer = IssueComment.serializer())

suspend fun GitHubClient.reviews(ref: PullRequestRef): Page<Review> =
    listAll("repos/${ref.repository}/pulls/${ref.number}/reviews", itemSerializer = Review.serializer())

/** Labels, review requests, force pushes and the like, oldest first. */
suspend fun GitHubClient.events(ref: PullRequestRef): Page<IssueEvent> =
    listAll("repos/${ref.repository}/issues/${ref.number}/events", itemSerializer = IssueEvent.serializer())

/** GitHub itself lists at most 250 commits of a pull request. */
suspend fun GitHubClient.commits(ref: PullRequestRef): Page<CommitSummary> =
    listAll("repos/${ref.repository}/pulls/${ref.number}/commits", itemSerializer = CommitSummary.serializer())

/** One entry of a pull request conversation: a comment or a submitted review. */
data class TimelineEntry(
    val id: String,
    val kind: Kind,
    val author: Owner?,
    val body: String,
    val date: Instant,
    val htmlUrl: String,
    /** What to change or delete on GitHub. */
    val commentId: CommentId? = null,
) {
    enum class Kind { COMMENT, APPROVED, CHANGES_REQUESTED, REVIEWED, DISMISSED }

    /** Set for a review; its threads are shown under it. */
    val reviewId: Long? get() = (commentId as? CommentId.Review)?.id

    /** What Edit changes. A review without a summary has no text to change: GitHub takes none for it later. */
    val editable: CommentId? get() = commentId.takeIf { body.isNotEmpty() }
}

/** One line of a pull request conversation: someone asked for a review, added a label, pushed over the branch. */
data class TimelineEvent(
    val id: String,
    val actor: Owner?,
    /** What the actor did, to be read after their name: "added the label bug". */
    val text: String,
    val date: Instant,
)

/** What the conversation shows after the description, in the order it happened. */
sealed interface TimelineItem {
    val id: String

    data class Entry(val entry: TimelineEntry) : TimelineItem {
        override val id get() = entry.id
    }

    /** Commits pushed one after another, shown as one block. */
    data class Commits(val commits: List<CommitSummary>) : TimelineItem {
        override val id get() = "commits-${commits.firstOrNull()?.sha.orEmpty()}"
    }

    data class Event(val event: TimelineEvent) : TimelineItem {
        override val id get() = event.id
    }
}

/** What GitHub says about merging a pull request, for the lines above the merge button. */
enum class MergeStanding(val title: String, val reason: String) {
    CHECKING("Checking whether this can be merged", "GitHub is still working it out. Reload in a moment."),
    CONFLICTS("This branch has conflicts", "They have to be resolved before merging."),
    READY("Ready to merge", "No conflicts, and every required review and check is in."),
    BLOCKED("Merging is blocked", "A required review or check is missing."),
    BEHIND("This branch is behind the base branch", "It has to be updated before merging."),
    UNSTABLE("Checks are failing or still running", "The branch has no conflicts, so it can still be merged."),
    NO_CONFLICTS("No conflicts with the base branch", "GitHub decides whether the merge goes through.");

    /**
     * What the merge button says. A blocked pull request can still be merged by someone who may bypass the
     * branch rules, and the app cannot tell whether that is the person, so the button stays and says so.
     */
    val mergeLabel: String get() = if (this == BLOCKED) "Merge anyway..." else "Merge..."

    /** What stands next to the merge button, when it needs a word. */
    val mergeNote: String? get() = if (this == BLOCKED) "GitHub will refuse unless you may bypass the branch rules." else null

    companion object {
        /** `mergeable` and `mergeable_state` of a pull request as GitHub sends them. */
        fun of(mergeable: Boolean?, state: String?): MergeStanding = when {
            mergeable == null -> CHECKING
            !mergeable -> CONFLICTS
            state == "clean" -> READY
            state == "blocked" -> BLOCKED
            state == "behind" -> BEHIND
            state == "unstable" -> UNSTABLE
            else -> NO_CONFLICTS
        }
    }
}

object PullRequestBody {
    /**
     * The description without a first line that only repeats the title as a heading. Many descriptions
     * start that way, and the title is already printed right above.
     */
    fun withoutRepeatedTitle(body: String, title: String): String {
        val lines = body.split("\n")
        val first = lines.indexOfFirst { it.isNotBlank() }
        if (first < 0) return body
        val line = lines[first].trim()
        if (!line.startsWith("#") || !line.trim('#').trim().equals(title.trim(), ignoreCase = true)) return body
        return lines.drop(first + 1).dropWhile { it.isBlank() }.joinToString("\n")
    }
}

/** Where a reviewer stands: their last approval or request for changes. */
data class ReviewVerdict(val reviewer: Owner, val approved: Boolean)

object Timeline {
    /**
     * The last verdict of every reviewer, in the order they were given. A review that only comments does
     * not change a verdict, and one that was dismissed takes it away.
     */
    fun verdicts(items: List<TimelineItem>): List<ReviewVerdict> {
        val latest = mutableListOf<ReviewVerdict>()
        for (item in items) {
            val entry = (item as? TimelineItem.Entry)?.entry ?: continue
            val reviewer = entry.author ?: continue
            val approved = when (entry.kind) {
                TimelineEntry.Kind.APPROVED -> true
                TimelineEntry.Kind.CHANGES_REQUESTED -> false
                TimelineEntry.Kind.DISMISSED -> null
                TimelineEntry.Kind.COMMENT, TimelineEntry.Kind.REVIEWED -> continue
            }
            latest.removeAll { it.reviewer.login == reviewer.login }
            if (approved != null) latest += ReviewVerdict(reviewer, approved)
        }
        return latest
    }

    /** "a", "a and b", "a, b and c". */
    internal fun list(names: List<String>): String =
        if (names.size < 2) names.firstOrNull().orEmpty() else names.dropLast(1).joinToString(", ") + " and " + names.last()

    private val joinable = setOf("review_requested", "review_request_removed", "labeled", "unlabeled", "assigned", "unassigned")

    /**
     * Events of one kind that one person made within a minute, one after another, read as one:
     * four review requests become "requested a review from a, b, c and d".
     */
    internal fun joined(events: List<IssueEvent>): List<List<IssueEvent>> {
        val groups = mutableListOf<MutableList<IssueEvent>>()
        for (event in events) {
            val last = groups.lastOrNull()?.last()
            if (last != null && event.event in joinable && last.event == event.event && last.actor?.login == event.actor?.login &&
                (event.createdAt - last.createdAt).absoluteValue <= 60.seconds
            ) {
                groups.last() += event
            } else {
                groups += mutableListOf(event)
            }
        }
        return groups
    }

    /**
     * Comments, reviews and commits in the order they happened. Commits with nothing between them
     * become one block. A commit without a date goes first: it cannot be newer than the pull request.
     */
    fun items(entries: List<TimelineEntry>, commits: List<CommitSummary>, events: List<TimelineEvent> = emptyList()): List<TimelineItem> {
        val dated: List<Pair<Instant, TimelineItem>> = entries.map { it.date to TimelineItem.Entry(it) } +
            commits.map { (it.commit.author?.date ?: Instant.DISTANT_PAST) to TimelineItem.Commits(listOf(it)) } +
            events.map { it.date to TimelineItem.Event(it) }
        val items = mutableListOf<TimelineItem>()
        // The sort is stable, so commits made in the same second keep the order GitHub gave them.
        for ((_, item) in dated.sortedBy { it.first }) {
            val last = items.lastOrNull()
            if (item is TimelineItem.Commits && last is TimelineItem.Commits) {
                items[items.size - 1] = TimelineItem.Commits(last.commits + item.commits)
            } else {
                items += item
            }
        }
        return items
    }

    /** The events worth a line in the conversation, worded. Kinds this app does not know are left out. */
    fun events(events: List<IssueEvent>): List<TimelineEvent> {
        val merges = events.filter { it.event == "merged" }.map { it.createdAt }
        return joined(events).mapNotNull { group ->
            val event = group.first()
            val text: String? = when (event.event) {
                "review_requested", "review_request_removed" -> {
                    val whom = group.mapNotNull { it.requestedReviewer?.login ?: it.requestedTeam?.let { team -> "the team ${team.name}" } }
                    when {
                        whom.isEmpty() -> null
                        event.event == "review_requested" -> "requested a review from ${list(whom)}"
                        else -> "removed the review request for ${list(whom)}"
                    }
                }
                "labeled", "unlabeled" -> {
                    val names = group.mapNotNull { it.label?.name }
                    val noun = if (names.size == 1) "label" else "labels"
                    if (names.isEmpty()) null else "${if (event.event == "labeled") "added" else "removed"} the $noun ${list(names)}"
                }
                "assigned", "unassigned" -> {
                    val people = group.mapNotNull { it.assignee?.login }
                    if (people.isEmpty()) null else "${event.event} ${list(people)}"
                }
                "renamed" -> event.rename?.let { "changed the title from \"${it.from}\" to \"${it.to}\"" }
                "head_ref_force_pushed" -> "force-pushed the branch"
                // A merge closes the pull request as well; one line about it is enough.
                "closed" -> if (merges.any { (it - event.createdAt).absoluteValue < 5.seconds }) null else "closed this pull request"
                "reopened" -> "reopened this pull request"
                "merged" -> "merged this pull request"
                "ready_for_review" -> "marked this pull request as ready for review"
                "convert_to_draft" -> "marked this pull request as a draft"
                "head_ref_deleted" -> "deleted the branch"
                "head_ref_restored" -> "restored the branch"
                "base_ref_changed" -> "changed the base branch"
                "review_dismissed" -> "dismissed a review"
                else -> null
            }
            text?.let { TimelineEvent("event-${event.id}", event.actor, it, event.createdAt) }
        }
    }

    /**
     * Comments and reviews in the order they happened.
     * A review that only comments and has no summary is left out, unless it started a thread
     * (`withThreads`): then it is where that thread is shown.
     */
    fun merge(comments: List<IssueComment>, reviews: List<Review>, withThreads: Set<Long> = emptySet()): List<TimelineEntry> {
        val fromComments = comments.map {
            TimelineEntry("comment-${it.id}", TimelineEntry.Kind.COMMENT, it.user, it.body.orEmpty(), it.createdAt, it.htmlUrl, CommentId.Conversation(it.id))
        }
        val fromReviews = reviews.mapNotNull { review ->
            // A pending review is a draft only its author sees.
            val date = review.submittedAt ?: return@mapNotNull null
            val body = review.body.orEmpty()
            val kind = when (review.state) {
                "APPROVED" -> TimelineEntry.Kind.APPROVED
                "CHANGES_REQUESTED" -> TimelineEntry.Kind.CHANGES_REQUESTED
                "DISMISSED" -> TimelineEntry.Kind.DISMISSED
                // Without a summary and without a thread of its own this review is only a reply in a thread.
                "COMMENTED" -> if (body.isNotEmpty() || review.id in withThreads) TimelineEntry.Kind.REVIEWED else return@mapNotNull null
                else -> return@mapNotNull null
            }
            TimelineEntry("review-${review.id}", kind, review.user, body, date, review.htmlUrl, CommentId.Review(review.id))
        }
        return (fromComments + fromReviews).sortedBy { it.date }
    }
}
