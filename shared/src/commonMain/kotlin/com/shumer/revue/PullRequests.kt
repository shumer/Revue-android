package com.shumer.revue

import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** GitHub writes times as ISO 8601. A time that does not parse fails the whole response. */
internal object InstantSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("Instant", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeString(value.toString())

    override fun deserialize(decoder: Decoder): Instant {
        val text = decoder.decodeString()
        return try {
            Instant.parse(text)
        } catch (e: IllegalArgumentException) {
            throw SerializationException("Not a time: $text", e)
        }
    }
}

@Serializable
data class Owner(val login: String, @SerialName("avatar_url") val avatarUrl: String? = null)

/** Identifies a pull request without needing the repository object. */
data class PullRequestRef(
    /** "owner/name". */
    val repository: String,
    val number: Int,
)

enum class PullRequestStatus {
    OPEN, DRAFT, MERGED, CLOSED;

    companion object {
        fun of(state: String, draft: Boolean?, isMerged: Boolean): PullRequestStatus = when {
            isMerged -> MERGED
            state == "closed" -> CLOSED
            draft == true -> DRAFT
            else -> OPEN
        }
    }
}

@Serializable
data class IssueLabel(
    val name: String,
    /** Six hex digits, no "#". */
    val color: String,
)

/** A row of any pull request list, whichever endpoint it came from. */
data class PullRequestSummary(
    val ref: PullRequestRef,
    val title: String,
    val status: PullRequestStatus,
    val author: Owner?,
    val updatedAt: Instant,
    val labels: List<IssueLabel> = emptyList(),
    /** The id GraphQL knows the pull request by. */
    val nodeId: String? = null,
    /** The checks and the review. They come from a second request, so a row can be without them. */
    val signals: PullRequestSignals? = null,
)

@Serializable
data class PullRequest(
    val number: Int,
    @SerialName("node_id") val nodeId: String? = null,
    val title: String,
    val state: String,
    val draft: Boolean? = null,
    val user: Owner? = null,
    val body: String? = null,
    @SerialName("created_at") @Serializable(InstantSerializer::class) val createdAt: Instant,
    @SerialName("updated_at") @Serializable(InstantSerializer::class) val updatedAt: Instant,
    @SerialName("merged_at") @Serializable(InstantSerializer::class) val mergedAt: Instant? = null,
    @SerialName("html_url") val htmlUrl: String,
    val head: Side,
    val base: Side,
    val labels: List<IssueLabel> = emptyList(),
    /** People whose review was asked for and who have not reviewed yet. */
    @SerialName("requested_reviewers") val requestedReviewers: List<Owner>? = null,
    // The fields below come only with a single pull request, not with a list.
    val commits: Int? = null,
    val additions: Int? = null,
    val deletions: Int? = null,
    @SerialName("changed_files") val changedFiles: Int? = null,
    /** Null while GitHub is still computing it. */
    val mergeable: Boolean? = null,
    @SerialName("mergeable_state") val mergeableState: String? = null,
) {
    @Serializable
    data class Side(
        val ref: String,
        val sha: String,
        /** "owner:branch", which also names the fork a branch lives in. */
        val label: String? = null,
        /** Null when the fork the branch lived in was deleted. */
        val repo: RepositoryName? = null,
    )

    @Serializable
    data class RepositoryName(@SerialName("full_name") val fullName: String)

    val status: PullRequestStatus get() = PullRequestStatus.of(state, draft, isMerged = mergedAt != null)
}

/** A pull request as the issue search returns it. */
@Serializable
internal class PullRequestSearchItem(
    val number: Int,
    @SerialName("node_id") val nodeId: String? = null,
    val title: String,
    val state: String,
    val draft: Boolean? = null,
    val user: Owner? = null,
    @SerialName("updated_at") @Serializable(InstantSerializer::class) val updatedAt: Instant,
    @SerialName("repository_url") val repositoryUrl: String,
    @SerialName("pull_request") val pullRequest: Links? = null,
    val labels: List<IssueLabel>,
) {
    @Serializable
    class Links(@SerialName("merged_at") @Serializable(InstantSerializer::class) val mergedAt: Instant? = null)

    val summary: PullRequestSummary
        get() = PullRequestSummary(
            // The URL ends in "/repos/{owner}/{name}".
            ref = PullRequestRef(repositoryUrl.trimEnd('/').split("/").takeLast(2).joinToString("/"), number),
            title = title,
            status = PullRequestStatus.of(state, draft, isMerged = pullRequest?.mergedAt != null),
            author = user,
            updatedAt = updatedAt,
            labels = labels,
            nodeId = nodeId,
        )
}

/** Pull requests across repositories. The query uses GitHub search syntax; "is:pr" is added here. */
suspend fun GitHubClient.searchPullRequests(query: String, page: Int): Page<PullRequestSummary> {
    val result = search("issues", "is:pr $query", page, itemSerializer = PullRequestSearchItem.serializer())
    return Page(result.items.map { it.summary }, result.hasNext, result.pageCount)
}

suspend fun GitHubClient.pullRequest(ref: PullRequestRef): PullRequest =
    get<PullRequest>("repos/${ref.repository}/pulls/${ref.number}").value

/** The queues of the first screen. Both run on GitHub search, most recently updated first. */
enum class PullRequestQueue(val title: String, internal val searchText: String) {
    /** Open pull requests that wait for the user's review, across repositories. */
    REVIEW_REQUESTED("Waiting for review", "is:open review-requested:@me archived:false"),

    /** Open pull requests the user opened, across repositories. */
    AUTHORED("My pull requests", "is:open author:@me archived:false"),
}

/** One page of a queue, with the checks and the review of every row. */
suspend fun GitHubClient.page(queue: PullRequestQueue, page: Int): Page<PullRequestSummary> = withSignals(searchPullRequests(queue.searchText, page))

/** Which pull requests of a repository are listed. */
enum class PullRequestFilter(val title: String, internal val state: String) {
    OPEN("Open", "open"), CLOSED("Closed", "closed"), ALL("All", "all"),
}

/** One page of the pull requests of a repository, most recently updated first, with the marks of every row. */
suspend fun GitHubClient.pullRequests(repository: String, filter: PullRequestFilter, page: Int): Page<PullRequestSummary> {
    val query = listOf("state" to filter.state, "sort" to "updated", "direction" to "desc")
    val result = list("repos/$repository/pulls", query, page, 30, PullRequest.serializer())
    val rows = result.items.map { PullRequestSummary(PullRequestRef(repository, it.number), it.title, it.status, it.user, it.updatedAt, it.labels, it.nodeId) }
    return withSignals(Page(rows, result.hasNext, result.pageCount))
}

/** Adds the checks and the review of every row, in one more request. */
private suspend fun GitHubClient.withSignals(result: Page<PullRequestSummary>): Page<PullRequestSummary> {
    val signals = try {
        signals(result.items.mapNotNull { it.nodeId })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The list is worth showing without its marks, so a failure here only leaves them out.
        return result
    }
    return result.copy(items = result.items.map { it.copy(signals = it.nodeId?.let(signals::get)) })
}
