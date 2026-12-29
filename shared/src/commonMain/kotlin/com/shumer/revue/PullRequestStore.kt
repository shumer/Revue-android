package com.shumer.revue

import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the conversation is built from, as GitHub sent it. */
data class Conversation(
    val comments: List<IssueComment>,
    val reviews: List<Review>,
    val commits: List<CommitSummary>,
    val events: List<TimelineEvent>,
    /** True when the conversation is longer than what was loaded, so its newest part is missing. */
    val isCut: Boolean,
)

/** Everything the pull request screen shows. The parts load and fail on their own. */
data class PullRequestState(
    /** Login of the account the screen is open under. Nobody mentions themself, so it is left out of the suggestions. */
    val viewer: String? = null,
    val pullRequest: Loadable<PullRequest> = Loadable.Idle,
    val conversation: Loadable<Conversation> = Loadable.Idle,
    val threads: Loadable<List<ReviewThread>> = Loadable.Idle,
    /** The checks of the head commit: GitHub Actions jobs and commit statuses. */
    val checks: Loadable<List<Check>> = Loadable.Idle,
    /** Where Copilot stands as a reviewer here. */
    val copilot: Loadable<CopilotReview> = Loadable.Idle,
    /** Null until loaded; the merge form then offers every method and GitHub decides. */
    val mergeSettings: MergeSettings? = null,
    val reviewerCandidates: Loadable<List<Owner>> = Loadable.Idle,
    /** Assignees, labels, milestone and the rest of the details. Read when the details are opened. */
    val details: Loadable<PullRequestDetails> = Loadable.Idle,
    /** The projects the pull request is in. Apart from the details, because a classic token needs a scope of its own for them. */
    val projects: Loadable<List<String>> = Loadable.Idle,
    /** The first 100 labels of the repository, for the picker. */
    val repositoryLabels: Loadable<List<IssueLabel>> = Loadable.Idle,
    /** The first 100 open milestones of the repository, for the picker. */
    val milestones: Loadable<List<Milestone>> = Loadable.Idle,
    /** True once the head branch was deleted from here, so the button is not offered twice. */
    val branchDeleted: Boolean = false,
    /** Comments on lines kept for the review. They live only while the pull request is on screen. */
    val pending: List<PendingComment> = emptyList(),
    /** True while a change is on its way to GitHub. */
    override val isSending: Boolean = false,
    /** The last change GitHub refused. The screen shows it and clears it. */
    val actionError: Throwable? = null,
) : SendingState<PullRequestState> {
    override fun sending(isSending: Boolean) = copy(isSending = isSending)
    override fun refused(error: Throwable?) = copy(actionError = error)

    private val allThreads: List<ReviewThread> get() = threads.valueOrNull.orEmpty()

    /**
     * The conversation in the order it happened. A review without a summary is in it only when it started
     * a thread, which is known once the threads are loaded.
     */
    val timeline: List<TimelineItem>? by lazy {
        conversation.valueOrNull?.let {
            val entries = Timeline.merge(it.comments, it.reviews, withThreads = allThreads.mapNotNull { thread -> thread.reviewId }.toSet())
            Timeline.items(entries, it.commits, it.events)
        }
    }

    /** Who approved and who asked for changes, from the loaded conversation. */
    val verdicts: List<ReviewVerdict> get() = Timeline.verdicts(timeline.orEmpty())

    /**
     * Who a comment here can mention: the author, the reviewers and everyone who wrote in the
     * conversation, then the people of the repository once they are loaded.
     */
    val mentionPeople: List<Owner> by lazy {
        val pull = pullRequest.valueOrNull
        val inPullRequest = listOfNotNull(pull?.user) + pull?.requestedReviewers.orEmpty() +
            timeline.orEmpty().mapNotNull { (it as? TimelineItem.Entry)?.entry?.author }
        Mention.people(inPullRequest, reviewerCandidates.valueOrNull.orEmpty(), except = viewer)
    }

    /** The newest review Copilot left in the conversation, to scroll to. Null when it has left none. */
    val lastCopilotReview: TimelineItem? by lazy {
        timeline.orEmpty().lastOrNull { item -> (item as? TimelineItem.Entry)?.entry?.let { it.reviewId != null && it.author?.shownName == "Copilot" } == true }
    }

    /** The threads a review started, in the order GitHub lists them. */
    fun threads(startedBy: Long): List<ReviewThread> = allThreads.filter { it.reviewId == startedBy }

    /** Threads that belong to no review of the conversation on screen. They are listed after it, so none is lost. */
    val looseThreads: List<ReviewThread> by lazy {
        val shown = timeline.orEmpty().mapNotNull { (it as? TimelineItem.Entry)?.entry?.reviewId }.toSet()
        allThreads.filter { it.reviewId !in shown }
    }

    /**
     * The people a review can be asked of: not the author, whom GitHub refuses, and not those already asked.
     * Null until the list is loaded.
     */
    val askableReviewers: List<Owner>?
        get() {
            val pull = pullRequest.valueOrNull
            val taken = (pull?.requestedReviewers.orEmpty().map { it.login } + listOfNotNull(pull?.user?.login)).map { it.lowercase() }.toSet()
            return reviewerCandidates.valueOrNull?.filter { it.login.lowercase() !in taken }
        }

    /** The threads on one line of a file. */
    fun threads(at: DiffAnchor, path: String): List<ReviewThread> =
        allThreads.filter { it.path == path && it.line == at.line && it.diffSide == at.side }

    /** Threads of a file whose line is not in the diff any more: outdated ones, and ones on lines GitHub no longer shows. */
    fun detachedThreads(file: ReviewFile): List<ReviewThread> = allThreads.filter { thread ->
        thread.path == file.path && (thread.line == null || DiffAnchor(thread.line, thread.diffSide) !in file.anchors)
    }

    /** How many threads of a file nobody resolved yet. */
    fun openThreadCount(path: String): Int = allThreads.count { it.path == path && !it.isResolved }

    fun pending(at: DiffAnchor, path: String): List<PendingComment> = pending.filter { it.path == path && it.anchor == at }

    /**
     * Whether the account that is looking wrote it. Only an own text can be changed or deleted here, also where
     * GitHub would let a maintainer change the text of somebody else.
     */
    fun isOwn(author: Owner?): Boolean = viewer != null && author != null && author.login.equals(viewer, ignoreCase = true)

    /** The threads nobody resolved yet. */
    val openThreads: List<ReviewThread> get() = allThreads.filter { !it.isResolved }

    val hasRunningChecks: Boolean get() = checks.valueOrNull?.any { it.state == CheckState.PENDING } == true

    val mergeStanding: MergeStanding? get() = pullRequest.valueOrNull?.let { MergeStanding.of(it.mergeable, it.mergeableState) }
}

object Polling {
    /**
     * How often a running check, or a review awaited from Copilot, is looked at again. Two requests each
     * time for the checks and one for Copilot, far from the rate limit.
     */
    val CHECKS_INTERVAL = 15.seconds

    /**
     * How often a list of pull requests or releases on screen is read again. The queues go through
     * GitHub's search, which allows 30 requests a minute.
     */
    val LIST_INTERVAL = 60.seconds
}

val <Value> Loadable<Value>.valueOrNull: Value? get() = (this as? Loadable.Loaded)?.value

/** Repositories where GitHub refused a Copilot review for the repository itself. Kept while the app runs. */
private val withoutCopilot = mutableSetOf<String>()

/**
 * One pull request: reading it, and every change the screen can make to it.
 * Not thread-safe: like every store, it is used from the main thread only.
 */
class PullRequestStore(val ref: PullRequestRef, private val client: GitHubClient, viewer: String) {
    private val current = MutableStateFlow(PullRequestState(viewer = viewer))
    val state: StateFlow<PullRequestState> = current.asStateFlow()

    /** The changed files, a page at a time. The list can be thousands long, so it is never read whole. */
    val files = PagedStore<ReviewFile>(key = { it.path }) { page ->
        val result = client.files(ref, page)
        Page(result.items.map(::ReviewFile), result.hasNext, result.pageCount)
    }

    /** Runs a read and keeps its failure as a state of that part of the screen. */
    private suspend fun <Value> loadable(read: suspend () -> Value): Loadable<Value> = try {
        Loadable.Loaded(read())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Loadable.Failed(e)
    }

    suspend fun load() {
        if (current.value.pullRequest.valueOrNull == null) current.update { it.copy(pullRequest = Loadable.Loading) }
        val pullRequest = loadable { client.pullRequest(ref) }
        current.update { it.copy(pullRequest = pullRequest) }
        if (pullRequest !is Loadable.Loaded) return
        coroutineScope {
            launch { loadConversation() }
            launch { loadThreads() }
            launch { loadChecks() }
            launch { loadCopilot() }
        }
    }

    suspend fun loadConversation() {
        if (current.value.conversation.valueOrNull == null) current.update { it.copy(conversation = Loadable.Loading) }
        val conversation = loadable {
            coroutineScope {
                val comments = async { client.issueComments(ref) }
                val reviews = async { client.reviews(ref) }
                val commits = async { client.commits(ref) }
                val events = async { client.events(ref) }
                Conversation(
                    comments.await().items, reviews.await().items, commits.await().items, Timeline.events(events.await().items),
                    isCut = comments.await().hasNext || reviews.await().hasNext || commits.await().hasNext || events.await().hasNext,
                )
            }
        }
        current.update { it.copy(conversation = conversation) }
    }

    /** Every thread, page after page. Fails on its own: the rest of the conversation stays. */
    suspend fun loadThreads() {
        if (current.value.threads.valueOrNull == null) current.update { it.copy(threads = Loadable.Loading) }
        val threads = loadable {
            val all = mutableListOf<ReviewThread>()
            var cursor: String? = null
            do {
                val (page, next) = client.reviewThreads(ref, cursor)
                all += page
                cursor = next
            } while (cursor != null)
            all.toList()
        }
        current.update { it.copy(threads = threads) }
    }

    /**
     * The checks of the commit that is on screen. A token may be allowed to read the pull request
     * and not its checks, so this fails on its own and the rest of the page stays.
     */
    suspend fun loadChecks() {
        val sha = current.value.pullRequest.valueOrNull?.head?.sha ?: return
        if (current.value.checks.valueOrNull == null) current.update { it.copy(checks = Loadable.Loading) }
        val checks = loadable { client.checks(ref.repository, sha) }
        current.update { it.copy(checks = checks) }
    }

    /** Fails on its own: the pull request is read and reviewed the same without it. */
    suspend fun loadCopilot() {
        val copilot = loadable { client.copilotReview(ref) }
        current.update { it.copy(copilot = copilot) }
    }

    /**
     * True when Copilot can be asked here: the repository allows an effort, and GitHub has not said,
     * since the app started, that this repository gets no Copilot reviews.
     */
    val offersCopilot: Boolean
        get() = current.value.copilot.valueOrNull?.efforts?.isNotEmpty() == true && ref.repository !in withoutCopilot

    /**
     * Called every few seconds while the screen is open. Does nothing unless a check is running; when the
     * last one finishes, the pull request is fetched again, because whether it can be merged depends on them.
     */
    suspend fun refreshRunningChecks() {
        if (!current.value.hasRunningChecks) return
        loadChecks()
        if (!current.value.hasRunningChecks) load()
    }

    /**
     * Called every few seconds while the screen is open. Does nothing unless Copilot is asked for a review;
     * once the review came, the conversation and the threads are read again.
     */
    suspend fun refreshAwaitedCopilot() {
        if (current.value.copilot.valueOrNull?.isRequested != true) return
        loadCopilot()
        if (current.value.copilot.valueOrNull?.isRequested != false) return
        reloadConversation()
    }

    private suspend fun reloadConversation() = coroutineScope {
        launch { loadConversation() }
        launch { loadThreads() }
    }

    // Changes. Each is sent once, and a refusal is kept for the screen to show.

    private suspend fun <Value> send(change: suspend () -> Value): Value? = current.send(change)

    fun clearActionError() = current.update { it.copy(actionError = null) }

    /** Adds a comment to the conversation. False when the text is empty or GitHub refused. */
    suspend fun comment(text: String): Boolean {
        val body = text.trim()
        if (body.isEmpty() || send { client.comment(ref, body) } == null) return false
        loadConversation()
        return true
    }

    /** Keeps a comment on a line for the review. Nothing is sent until the review is. */
    fun addPending(text: String, at: DiffAnchor, path: String) {
        val body = text.trim()
        if (body.isEmpty()) return
        current.update { it.copy(pending = it.pending + PendingComment(Uuid.random(), path, at, body)) }
    }

    fun removePending(id: Uuid) = current.update { state -> state.copy(pending = state.pending.filter { it.id != id }) }

    /**
     * Sends a review of the commit on screen with every pending comment. False when it cannot be sent or
     * GitHub refused; the pending comments are then kept.
     */
    suspend fun submitReview(event: ReviewEvent, text: String): Boolean {
        val body = text.trim()
        val sha = current.value.pullRequest.valueOrNull?.head?.sha
        val comments = current.value.pending
        if (sha == null || ReviewRules.problem(event, body, comments.size) != null) return false
        if (send { client.submitReview(ref, sha, event, body, comments) } == null) return false
        // Only what was sent goes: a comment added while the review was on its way stays for the next one.
        current.update { state -> state.copy(pending = state.pending - comments.toSet()) }
        // The pull request as well: a verdict changes whether it can be merged.
        load()
        return true
    }

    suspend fun reply(text: String, thread: ReviewThread): Boolean {
        val body = text.trim()
        val commentId = thread.replies.firstOrNull()?.databaseId
        if (body.isEmpty() || commentId == null || send { client.reply(commentId, ref, body) } == null) return false
        loadThreads()
        return true
    }

    /** A comment on a line lives in a thread, the other texts in the conversation. */
    private suspend fun reload(changed: CommentId) = if (changed is CommentId.Line) loadThreads() else loadConversation()

    /**
     * Replaces the text of a comment or the summary of a review, which was `previous`. False when the text is
     * empty or GitHub refused; a text that did not change is not sent.
     */
    suspend fun edit(id: CommentId, text: String, previous: String): Boolean {
        val body = text.trim()
        if (body.isEmpty()) return false
        if (body == previous.trim()) return true
        if (send { client.editComment(id, ref, body) } == null) return false
        reload(id)
        return true
    }

    suspend fun delete(id: CommentId) {
        if (id.canBeDeleted && send { client.deleteComment(id, ref) } != null) reload(id)
    }

    /** Replaces the description, under the same rules as [edit]. */
    suspend fun editDescription(text: String): Boolean {
        val body = text.trim()
        if (body.isEmpty()) return false
        if (body == current.value.pullRequest.valueOrNull?.body.orEmpty().trim()) return true
        val updated = send { client.setDescription(body, ref) } ?: return false
        current.update { it.copy(pullRequest = Loadable.Loaded(updated)) }
        return true
    }

    suspend fun setResolved(resolved: Boolean, thread: ReviewThread) {
        if (send { client.setResolved(resolved, thread.id) } != null) loadThreads()
    }

    suspend fun setOpen(open: Boolean) {
        val updated = send { client.setOpen(open, ref) } ?: return
        current.update { it.copy(pullRequest = Loadable.Loaded(updated)) }
        load()
    }

    /** Makes the pull request a draft, or ready for review. Nothing happens while GitHub did not say its node id. */
    suspend fun setDraft(draft: Boolean) {
        val id = current.value.pullRequest.valueOrNull?.nodeId ?: return
        if (send { client.setDraft(draft, id) } != null) load()
    }

    suspend fun loadMergeSettings() {
        if (current.value.mergeSettings != null) return
        val settings = try {
            client.mergeSettings(ref.repository)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Losing this error is right: the settings only narrow the choice, and GitHub checks the method anyway.
            return
        }
        current.update { it.copy(mergeSettings = settings) }
    }

    /** Merges the commit that is on screen. Returns true when GitHub merged it. */
    suspend fun merge(method: MergeMethod): Boolean {
        val sha = current.value.pullRequest.valueOrNull?.head?.sha ?: return false
        if (send { client.merge(ref, method, sha) } == null) return false
        load()
        return true
    }

    /** The head branch can be deleted from here: the pull request is merged and the branch is in the same repository. */
    val deletableBranch: String?
        get() {
            val state = current.value
            val pullRequest = state.pullRequest.valueOrNull ?: return null
            val deletable = pullRequest.status == PullRequestStatus.MERGED && !state.branchDeleted &&
                pullRequest.head.repo?.fullName == ref.repository && state.mergeSettings?.deleteBranchOnMerge != true
            return pullRequest.head.ref.takeIf { deletable }
        }

    suspend fun deleteBranch() {
        val branch = deletableBranch ?: return
        if (send { client.deleteBranch(branch, ref.repository) } != null) current.update { it.copy(branchDeleted = true) }
    }

    suspend fun loadReviewerCandidates() {
        val known = current.value.reviewerCandidates
        if (known is Loadable.Loaded || known is Loadable.Loading) return
        current.update { it.copy(reviewerCandidates = Loadable.Loading) }
        val candidates = loadable { client.reviewerCandidates(ref.repository) }
        current.update { it.copy(reviewerCandidates = candidates) }
    }

    suspend fun setReviewRequested(requested: Boolean, login: String) {
        val name = login.trim()
        if (name.isEmpty()) return
        if (send { client.setReviewRequested(requested, listOf(name), ref) } != null) load()
    }

    /** Reads the details, then the projects. Each fails on its own; the pull request stays on screen. */
    suspend fun loadDetails() {
        if (current.value.details.valueOrNull == null) current.update { it.copy(details = Loadable.Loading) }
        val details = loadable { client.details(ref) }
        current.update { it.copy(details = details) }
        val projects = loadable { client.projects(ref) }
        current.update { it.copy(projects = projects) }
    }

    /** The first 100 labels of the repository, for the picker. Asked once. */
    suspend fun loadRepositoryLabels() {
        if (current.value.repositoryLabels.let { it is Loadable.Loaded || it is Loadable.Loading }) return
        current.update { it.copy(repositoryLabels = Loadable.Loading) }
        val labels = loadable { client.labels(ref.repository) }
        current.update { it.copy(repositoryLabels = labels) }
    }

    /** The first 100 open milestones of the repository, for the picker. Asked once. */
    suspend fun loadMilestones() {
        if (current.value.milestones.let { it is Loadable.Loaded || it is Loadable.Loading }) return
        current.update { it.copy(milestones = Loadable.Loading) }
        val milestones = loadable { client.milestones(ref.repository) }
        current.update { it.copy(milestones = milestones) }
    }

    /** Sends a change to the details and, when GitHub took it, reads them again. A refusal is kept for the screen. */
    private suspend fun changeDetails(change: suspend () -> Unit) {
        if (send(change) != null) loadDetails()
    }

    suspend fun setAssigned(assigned: Boolean, login: String) {
        val name = login.trim()
        if (name.isNotEmpty()) changeDetails { client.setAssigned(assigned, listOf(name), ref) }
    }

    suspend fun setLabel(name: String, isSet: Boolean) {
        // Without the labels that are set now, sending a list would wipe them.
        val names = current.value.details.valueOrNull?.labelNames(name, isSet) ?: return
        changeDetails { client.setLabels(names, ref) }
    }

    suspend fun setMilestone(milestone: Milestone?) = changeDetails { client.setMilestone(milestone?.number, ref) }

    suspend fun setSubscribed(subscribed: Boolean) {
        val id = current.value.pullRequest.valueOrNull?.nodeId ?: return
        changeDetails { client.setSubscribed(subscribed, id) }
    }

    suspend fun setLocked(locked: Boolean) = changeDetails { client.setLocked(locked, ref) }

    suspend fun setMaintainerCanModify(allowed: Boolean) = changeDetails { client.setMaintainerCanModify(allowed, ref) }

    /** Asks Copilot for a review. GitHub spends the Copilot quota of the person on it. */
    suspend fun requestCopilotReview(effort: CopilotEffort) {
        val id = current.value.pullRequest.valueOrNull?.nodeId ?: return
        send { client.requestCopilotReview(id, effort) }
        if ((current.value.actionError as? CopilotReviewRefusal)?.isForRepository == true) withoutCopilot += ref.repository
        // The conversation as well: GitHub adds "requested a review from Copilot" to it.
        coroutineScope {
            launch { loadCopilot() }
            launch { loadConversation() }
        }
    }
}
