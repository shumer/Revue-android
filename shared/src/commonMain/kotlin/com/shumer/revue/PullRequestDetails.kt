package com.shumer.revue

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A milestone of a repository. */
@Serializable
data class Milestone(val number: Int, val title: String)

/** An issue that merging the pull request closes. */
@Serializable
data class LinkedIssue(val number: Int, val title: String, val url: String, /** OPEN or CLOSED. */ val state: String)

/** What a pull request shows besides its reviewers, checks and merge. */
data class PullRequestDetails(
    val assignees: List<Owner> = emptyList(),
    val labels: List<IssueLabel> = emptyList(),
    val milestone: Milestone? = null,
    val participants: List<Owner> = emptyList(),
    val closingIssues: List<LinkedIssue> = emptyList(),
    /** The user gets notifications about this pull request. */
    val isSubscribed: Boolean = false,
    val canSubscribe: Boolean = false,
    /** Only people with write access can comment. */
    val isLocked: Boolean = false,
    /** The pull request comes from a fork, where its author decides whether maintainers may push to it. */
    val isFromFork: Boolean = false,
    val isOwn: Boolean = false,
    val maintainerCanModify: Boolean = false,
) {
    /** The names to send to GitHub so that `label` is set or not; the rest stay as they are. */
    fun labelNames(setting: String, to: Boolean): List<String> {
        val others = labels.map { it.name }.filter { it != setting }
        return if (to) others + setting else others
    }
}

@Serializable
private class Nodes<Node>(val nodes: List<Node>)

@Serializable
private class DetailsResult(val repository: Repository? = null) {
    @Serializable
    class Repository(val pullRequest: Found? = null)

    @Serializable
    class Found(
        val locked: Boolean,
        val maintainerCanModify: Boolean,
        val isCrossRepository: Boolean,
        val viewerDidAuthor: Boolean,
        val viewerCanSubscribe: Boolean,
        val viewerSubscription: String? = null,
        val milestone: Milestone? = null,
        val assignees: Nodes<ReviewThread.Author>,
        val labels: Nodes<IssueLabel>? = null,
        val participants: Nodes<ReviewThread.Author>,
        val closingIssuesReferences: Nodes<LinkedIssue>? = null,
    )
}

@Serializable
private class ProjectsResult(val repository: Repository? = null) {
    @Serializable
    class Repository(val pullRequest: Found? = null)

    @Serializable
    class Found(val projectItems: Nodes<Item>)

    @Serializable
    class Item(val project: Project? = null)

    @Serializable
    class Project(val title: String)
}

@Serializable
private class SubscriptionResult(val change: Change? = null) {
    @Serializable
    class Change(val subscribable: Subscribable? = null)

    @Serializable
    class Subscribable(val viewerSubscription: String? = null)
}

private fun variables(ref: PullRequestRef): JsonObject {
    val (owner, name) = GitHubClient.ownerAndName(ref.repository)
    return buildJsonObject {
        put("owner", owner)
        put("name", name)
        put("number", ref.number)
    }
}

/**
 * Everything the details of a pull request show, in one request. GraphQL, because REST has no
 * participants, no subscription and no issues the pull request closes.
 */
suspend fun GitHubClient.details(ref: PullRequestRef): PullRequestDetails {
    val query = """
        query(${'$'}owner: String!, ${'$'}name: String!, ${'$'}number: Int!) {
          repository(owner: ${'$'}owner, name: ${'$'}name) { pullRequest(number: ${'$'}number) {
            locked maintainerCanModify isCrossRepository viewerDidAuthor viewerCanSubscribe viewerSubscription
            milestone { number title }
            assignees(first: 50) { nodes { login avatarUrl } }
            labels(first: 100) { nodes { name color } }
            participants(first: 50) { nodes { login avatarUrl } }
            closingIssuesReferences(first: 50) { nodes { number title url state } }
          } }
        }
    """.trimIndent()
    // A repository the token cannot see comes back as null, not as an error.
    val found = graphQL(query, variables(ref), DetailsResult.serializer()).repository?.pullRequest ?: throw GitHubError.Http(404, null)
    return PullRequestDetails(
        assignees = found.assignees.nodes.map { it.owner },
        labels = found.labels?.nodes.orEmpty(),
        milestone = found.milestone,
        participants = found.participants.nodes.map { it.owner },
        closingIssues = found.closingIssuesReferences?.nodes.orEmpty(),
        isSubscribed = found.viewerSubscription == "SUBSCRIBED",
        canSubscribe = found.viewerCanSubscribe,
        isLocked = found.locked,
        isFromFork = found.isCrossRepository,
        isOwn = found.viewerDidAuthor,
        maintainerCanModify = found.maintainerCanModify,
    )
}

/**
 * The titles of the projects a pull request is in. A classic token needs the `read:project` scope
 * for it, which is why this is asked apart from the rest: it fails on its own.
 */
suspend fun GitHubClient.projects(ref: PullRequestRef): List<String> {
    val query = """
        query(${'$'}owner: String!, ${'$'}name: String!, ${'$'}number: Int!) {
          repository(owner: ${'$'}owner, name: ${'$'}name) { pullRequest(number: ${'$'}number) {
            projectItems(first: 20) { nodes { project { title } } }
          } }
        }
    """.trimIndent()
    val found = graphQL(query, variables(ref), ProjectsResult.serializer()).repository?.pullRequest ?: throw GitHubError.Http(404, null)
    return found.projectItems.nodes.mapNotNull { it.project?.title }
}

/** The first 100 labels of a repository. */
suspend fun GitHubClient.labels(repository: String): List<IssueLabel> = list("repos/$repository/labels", itemSerializer = IssueLabel.serializer()).items

/** The first 100 open milestones of a repository. */
suspend fun GitHubClient.milestones(repository: String): List<Milestone> = list("repos/$repository/milestones", itemSerializer = Milestone.serializer()).items

private fun names(key: String, values: List<String>) = buildJsonObject { put(key, buildJsonArray { values.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }) }

/** Assigns people to a pull request, or takes them off it. GitHub notifies them. */
suspend fun GitHubClient.setAssigned(assigned: Boolean, logins: List<String>, ref: PullRequestRef) =
    send(if (assigned) "POST" else "DELETE", "repos/${ref.repository}/issues/${ref.number}/assignees", names("assignees", logins))

/** Replaces the labels of a pull request with these. */
suspend fun GitHubClient.setLabels(labels: List<String>, ref: PullRequestRef) =
    send("PUT", "repos/${ref.repository}/issues/${ref.number}/labels", names("labels", labels))

/** Puts a pull request into a milestone, or out of any with null, which has to be sent as null and not left out. */
suspend fun GitHubClient.setMilestone(number: Int?, ref: PullRequestRef) =
    send("PATCH", "repos/${ref.repository}/issues/${ref.number}", buildJsonObject { if (number != null) put("milestone", number) else put("milestone", JsonNull) })

/** Locks the conversation of a pull request, so only people with write access can comment, or unlocks it. */
suspend fun GitHubClient.setLocked(locked: Boolean, ref: PullRequestRef) =
    send(if (locked) "PUT" else "DELETE", "repos/${ref.repository}/issues/${ref.number}/lock")

/** Lets the maintainers of the repository push to the branch of a pull request from a fork, or not. */
suspend fun GitHubClient.setMaintainerCanModify(allowed: Boolean, ref: PullRequestRef) =
    send("PATCH", "repos/${ref.repository}/pulls/${ref.number}", buildJsonObject { put("maintainer_can_modify", allowed) })

/** Turns notifications about a pull request on or off for the user. `id` is the node id of the pull request. */
suspend fun GitHubClient.setSubscribed(subscribed: Boolean, id: String) {
    val query = "mutation(\$id: ID!, \$state: SubscriptionState!) { change: updateSubscription(input: {subscribableId: \$id, state: \$state}) { subscribable { viewerSubscription } } }"
    val variables = buildJsonObject {
        put("id", id)
        put("state", if (subscribed) "SUBSCRIBED" else "UNSUBSCRIBED")
    }
    graphQL(query, variables, SubscriptionResult.serializer()).change?.subscribable ?: throw GitHubError.InvalidResponse
}
