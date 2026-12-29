package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

class PullRequestStoreTest {
    private val ref = PullRequestRef("octo/revue", 7)

    private fun pullJson(extra: String = "", state: String = "open", mergedAt: String = "null", repo: String = "octo/revue") = """
        {"number": 7, "node_id": "PR_7", "title": "Add pager", "state": "$state", "draft": false, "user": {"login": "octo"}, "body": "Text",
         "created_at": "2026-12-01T10:00:00Z", "updated_at": "2026-12-02T10:00:00Z", "merged_at": $mergedAt,
         "html_url": "https://github.com/octo/revue/pull/7", "labels": [],
         "head": {"ref": "pager", "sha": "abc", "repo": {"full_name": "$repo"}}, "base": {"ref": "main", "sha": "def"}$extra}
    """

    private fun review(id: Int, state: String, body: String = "", at: String? = "2026-12-01T12:00:00Z", by: String = "b") =
        """{"id": $id, "user": {"login": "$by"}, "body": "$body", "state": "$state", "submitted_at": ${at?.let { "\"$it\"" }}, "html_url": "https://github.com/r/$id"}"""

    private fun commit(sha: String, at: String?) =
        """{"sha": "$sha", "commit": {"message": "Change $sha\n\nMore", "author": {"name": "A", "date": ${at?.let { "\"$it\"" }}}}, "author": null, "html_url": "https://github.com/c/$sha"}"""

    private fun event(id: Int, kind: String, at: String, extra: String = "", by: String = "a") =
        """{"id": $id, "event": "$kind", "actor": {"login": "$by"}, "created_at": "$at"$extra}"""

    private fun thread(id: String, resolved: Boolean = false, review: Int? = null) = """
        {"id": "$id", "isResolved": $resolved, "isOutdated": false, "path": "a.swift", "line": 11, "diffSide": "RIGHT", "viewerCanResolve": true,
         "viewerCanUnresolve": true, "comments": {"nodes": [{"databaseId": 11, "body": "Why?", "createdAt": "2026-12-01T10:00:00Z",
         "url": "https://github.com/c/$id", "author": {"login": "a"}, "pullRequestReview": ${review?.let { """{"databaseId": $it}""" }}}]}}
    """

    private fun threadsJson(vararg nodes: String, next: String? = null) =
        """{"data": {"repository": {"pullRequest": {"reviewThreads": {"pageInfo": {"hasNextPage": ${next != null}, "endCursor": ${next?.let { "\"$it\"" }}}, "nodes": [${nodes.joinToString(",")}]}}}}}"""

    private val noCopilot = """{"data": {"repository": {"repositoryCopilotCodeReviewSettings": null, "pullRequest": {"reviewRequests": {"nodes": []}}}}}"""

    /** A pull request with nothing in it; a test replaces the parts it is about. */
    private fun replies(vararg changed: Pair<String, List<Reply>>, repository: String = "octo/revue"): StubTransport {
        val base = mapOf(
            "/repos/$repository/pulls/7" to listOf(Reply(body = pullJson(repo = repository))),
            "/repos/$repository/issues/7/comments" to listOf(Reply(body = "[]")),
            "/repos/$repository/pulls/7/reviews" to listOf(Reply(body = "[]")),
            "/repos/$repository/pulls/7/commits" to listOf(Reply(body = "[]")),
            "/repos/$repository/issues/7/events" to listOf(Reply(body = "[]")),
            "/repos/$repository/commits/abc/check-runs" to listOf(Reply(body = """{"check_runs": []}""")),
            "/repos/$repository/commits/abc/status" to listOf(Reply(body = """{"statuses": []}""")),
            // Threads first, then Copilot: the order the store asks in.
            "/graphql" to listOf(Reply(body = threadsJson()), Reply(body = noCopilot)),
        )
        return StubTransport.sequences(*(base + changed.toMap()).toList().toTypedArray())
    }

    private fun store(transport: StubTransport, repository: String = "octo/revue", viewer: String = "viewer") =
        PullRequestStore(PullRequestRef(repository, 7), GitHubClient(token = "t", transport = transport), viewer)

    @Test
    fun timelineMergesByDateAndDropsWhatIsNotConversation() = runTest {
        val comments = """[{"id": 1, "user": {"login": "a"}, "body": "Later", "created_at": "2026-12-01T13:00:00Z", "html_url": "https://github.com/c/1"}]"""
        val reviews = listOf(
            review(2, "APPROVED"), review(3, "COMMENTED"), review(4, "COMMENTED", body = "Summary", at = "2026-12-01T11:00:00Z"),
            review(5, "PENDING", at = null), review(6, "CHANGES_REQUESTED", at = "2026-12-01T14:00:00Z"),
        )
        val commits = listOf(
            commit("a1", "2026-12-01T09:00:00Z"), commit("a2", "2026-12-01T09:30:00Z"), commit("a3", "2026-12-01T13:30:00Z"), commit("a0", null),
        )
        val transport = replies(
            "/repos/octo/revue/issues/7/comments" to listOf(Reply(body = comments)),
            "/repos/octo/revue/pulls/7/reviews" to listOf(Reply(body = "[${reviews.joinToString(",")}]")),
            "/repos/octo/revue/pulls/7/commits" to listOf(Reply(body = "[${commits.joinToString(",")}]")),
        )
        val store = store(transport)
        store.load()

        val state = store.state.value
        assertEquals("Add pager", state.pullRequest.valueOrNull?.title)
        // Commits with nothing between them are one block, and a commit without a date goes first.
        assertEquals(listOf("commits-a0", "review-4", "review-2", "comment-1", "commits-a3", "review-6"), state.timeline?.map { it.id })
        val first = state.timeline?.first() as TimelineItem.Commits
        assertEquals(listOf("a0", "a1", "a2"), first.commits.map { it.sha })
        assertEquals("Change a0", first.commits.first().title)
        // The last word of the reviewer stands.
        assertEquals(listOf(ReviewVerdict(Owner("b"), approved = false)), state.verdicts)
        assertFalse(state.conversation.valueOrNull!!.isCut)
    }

    @Test
    fun aReviewWithoutASummaryIsShownOnlyForTheThreadsItStarted() = runTest {
        val transport = replies(
            "/repos/octo/revue/pulls/7/reviews" to listOf(Reply(body = "[${review(3, "COMMENTED")}, ${review(4, "COMMENTED")}]")),
            "/graphql" to listOf(
                Reply(body = threadsJson(thread("T1", review = 3), next = "c1")),
                Reply(body = threadsJson(thread("T2", resolved = true, review = 3), thread("T3", review = 99), thread("T4"))),
                Reply(body = noCopilot),
            ),
        )
        val store = store(transport)
        // The threads are read before the store is asked for Copilot, so the answers come in this order.
        store.loadThreads()
        store.loadConversation()

        val state = store.state.value
        assertEquals(listOf("review-3"), state.timeline?.map { it.id })
        assertEquals(listOf("T1", "T2"), state.threads(startedBy = 3).map { it.id })
        assertTrue(state.threads(startedBy = 7).isEmpty())
        // A thread of a review that is not in the conversation, and one tied to no review, are not lost.
        assertEquals(listOf("T3", "T4"), state.looseThreads.map { it.id })
        assertEquals(listOf("T1", "T3", "T4"), state.openThreads.map { it.id })
        // The second page was asked for with the cursor of the first.
        assertTrue(transport.requests.filter { it.path == "/graphql" }[1].body!!.contains(""""after":"c1""""))
    }

    @Test
    fun eventsAreWordedPlacedByTimeAndUnknownOnesLeftOut() = runTest {
        val events = listOf(
            event(1, "review_requested", "2026-12-01T10:00:00Z", """, "requested_reviewer": {"login": "b"}"""),
            event(2, "review_requested", "2026-12-01T10:00:01Z", """, "requested_team": {"name": "core"}"""),
            event(3, "review_request_removed", "2026-12-01T10:00:02Z", """, "requested_reviewer": {"login": "b"}"""),
            event(4, "labeled", "2026-12-01T10:00:03Z", """, "label": {"name": "bug", "color": "ff0000"}"""),
            event(5, "unlabeled", "2026-12-01T10:00:04Z", """, "label": {"name": "bug", "color": "ff0000"}"""),
            event(6, "renamed", "2026-12-01T10:00:05Z", """, "rename": {"from": "Old", "to": "New"}"""),
            event(7, "head_ref_force_pushed", "2026-12-01T10:00:06Z"),
            event(8, "assigned", "2026-12-01T10:00:07Z", """, "assignee": {"login": "c"}"""),
            event(9, "closed", "2026-12-01T10:00:08Z"),
            event(10, "reopened", "2026-12-01T10:00:09Z"),
            event(11, "subscribed", "2026-12-01T10:00:10Z"),
            // A label event that lost its label has nothing to say.
            event(12, "labeled", "2026-12-01T10:00:11Z"),
            event(13, "merged", "2026-12-01T15:00:00Z"),
            event(14, "closed", "2026-12-01T15:00:01Z"),
            event(15, "head_ref_deleted", "2026-12-01T15:00:30Z"),
        )
        val next = """<https://api.github.com/repos/octo/revue/issues/7/events?per_page=100&page=2>; rel="next""""
        val transport = replies(
            "/repos/octo/revue/issues/7/comments" to listOf(
                Reply(body = """[{"id": 1, "user": {"login": "a"}, "body": "Hi", "created_at": "2026-12-01T13:00:00Z", "html_url": "https://github.com/c/1"}]"""),
            ),
            "/repos/octo/revue/pulls/7/commits" to listOf(Reply(body = "[${commit("a1", "2026-12-01T09:00:00Z")}]")),
            "/repos/octo/revue/issues/7/events" to listOf(Reply(headers = mapOf("Link" to next), body = "[${events.joinToString(",")}]")),
        )
        val store = store(transport)
        store.loadConversation()

        val items = store.state.value.timeline.orEmpty()
        assertEquals(
            listOf("commits-a1", "event-1", "event-3", "event-4", "event-5", "event-6", "event-7", "event-8", "event-9", "event-10", "comment-1", "event-13", "event-15"),
            items.map { it.id }.distinct(),
        )
        assertEquals(
            listOf(
                "requested a review from b and the team core", "removed the review request for b", "added the label bug", "removed the label bug",
                "changed the title from \"Old\" to \"New\"", "force-pushed the branch", "assigned c", "closed this pull request",
                "reopened this pull request", "merged this pull request", "deleted the branch",
            ),
            items.mapNotNull { (it as? TimelineItem.Event)?.event?.text }.distinct(),
        )
        // The events list never ends in this stub, so the conversation says that it is cut.
        assertTrue(store.state.value.conversation.valueOrNull!!.isCut)
        assertTrue(Timeline.events(emptyList()).isEmpty())
    }

    @Test
    fun eventsOfOneKindByOnePersonAtOnceReadAsOne() {
        fun decode(json: String) = GitHubClient.json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(IssueEvent.serializer()), json)
        val json = "[" + listOf(
            event(1, "review_requested", "2026-12-01T10:00:00Z", """, "requested_reviewer": {"login": "b"}"""),
            event(2, "review_requested", "2026-12-01T10:00:01Z", """, "requested_reviewer": {"login": "c"}"""),
            event(3, "review_requested", "2026-12-01T10:00:02Z", """, "requested_reviewer": {"login": "d"}"""),
            // Later than a minute after the last one: a request of its own.
            event(4, "review_requested", "2026-12-01T10:05:00Z", """, "requested_reviewer": {"login": "e"}"""),
            event(5, "labeled", "2026-12-01T10:05:01Z", """, "label": {"name": "bug", "color": "ff0000"}"""),
            event(6, "labeled", "2026-12-01T10:05:02Z", """, "label": {"name": "ui", "color": "00ff00"}"""),
            // Force pushes are never joined, however close.
            event(7, "head_ref_force_pushed", "2026-12-01T10:05:03Z"),
            event(8, "head_ref_force_pushed", "2026-12-01T10:05:04Z"),
        ).joinToString(",") + "]"
        val worded = Timeline.events(decode(json))
        assertEquals(
            listOf("requested a review from b, c and d", "requested a review from e", "added the labels bug and ui", "force-pushed the branch", "force-pushed the branch"),
            worded.map { it.text },
        )
        assertEquals(listOf("event-1", "event-4", "event-5", "event-7", "event-8"), worded.map { it.id })
        // Another person in between breaks the run.
        val broken = json.replace(""""id": 2, "event": "review_requested", "actor": {"login": "a"}""", """"id": 2, "event": "review_requested", "actor": {"login": "z"}""")
        assertEquals(
            listOf("requested a review from b", "requested a review from c", "requested a review from d"),
            Timeline.events(decode(broken)).take(3).map { it.text },
        )
    }

    @Test
    fun theLastVerdictOfEachReviewerStands() {
        fun entry(id: Long, kind: TimelineEntry.Kind, by: String?) =
            TimelineItem.Entry(TimelineEntry("review-$id", kind, by?.let { Owner(it) }, "", Instant.fromEpochSeconds(id), "https://github.com/r/$id"))
        val items = listOf(
            entry(1, TimelineEntry.Kind.APPROVED, "ann"), entry(2, TimelineEntry.Kind.CHANGES_REQUESTED, "bob"),
            entry(3, TimelineEntry.Kind.COMMENT, "bob"), entry(4, TimelineEntry.Kind.REVIEWED, "ann"),
            entry(5, TimelineEntry.Kind.CHANGES_REQUESTED, "ann"), entry(6, TimelineEntry.Kind.APPROVED, "cy"),
            entry(7, TimelineEntry.Kind.DISMISSED, "cy"), entry(8, TimelineEntry.Kind.APPROVED, null), entry(9, TimelineEntry.Kind.APPROVED, "bob"),
        )
        // Comments change nothing, a dismissal takes the verdict away, and the order is that of the last word.
        assertEquals(listOf(ReviewVerdict(Owner("ann"), false), ReviewVerdict(Owner("bob"), true)), Timeline.verdicts(items))
        assertTrue(Timeline.verdicts(emptyList()).isEmpty())
    }

    @Test
    fun mergeStandingReadsWhatGitHubReportsAndADescriptionLosesARepeatedTitle() {
        assertEquals(MergeStanding.CHECKING, MergeStanding.of(null, "unknown"))
        assertEquals(MergeStanding.CONFLICTS, MergeStanding.of(false, "dirty"))
        assertEquals(MergeStanding.READY, MergeStanding.of(true, "clean"))
        assertEquals(MergeStanding.BLOCKED, MergeStanding.of(true, "blocked"))
        // Only a blocked pull request changes what the button says; it can still be merged by someone who may bypass the rules.
        assertEquals("Merge anyway...", MergeStanding.BLOCKED.mergeLabel)
        assertEquals("GitHub will refuse unless you may bypass the branch rules.", MergeStanding.BLOCKED.mergeNote)
        for (other in MergeStanding.entries - MergeStanding.BLOCKED) {
            assertEquals("Merge...", other.mergeLabel, other.name)
            assertNull(other.mergeNote, other.name)
        }
        assertEquals(MergeStanding.BEHIND, MergeStanding.of(true, "behind"))
        assertEquals(MergeStanding.UNSTABLE, MergeStanding.of(true, "unstable"))
        assertEquals(MergeStanding.NO_CONFLICTS, MergeStanding.of(true, "has_hooks"))

        assertEquals("Body", PullRequestBody.withoutRepeatedTitle("\n# add pager \n\nBody", title = "Add pager"))
        assertEquals("# Other\nBody", PullRequestBody.withoutRepeatedTitle("# Other\nBody", title = "Add pager"))
        assertEquals("Add pager\nBody", PullRequestBody.withoutRepeatedTitle("Add pager\nBody", title = "Add pager"))
        assertEquals("", PullRequestBody.withoutRepeatedTitle("", title = "Add pager"))
    }

    @Test
    fun aFailedPullRequestStopsBeforeTheRestAndPartsFailOnTheirOwn() = runTest {
        val missing = replies("/repos/octo/revue/pulls/7" to listOf(Reply(status = 404, body = """{"message": "Not Found"}""")))
        val failed = store(missing)
        failed.load()
        assertEquals(Loadable.Failed(GitHubError.Http(404, "Not Found")), failed.state.value.pullRequest)
        assertEquals(1, missing.requests.size)
        assertNull(failed.state.value.timeline)

        val partial = replies(
            "/repos/octo/revue/pulls/7/reviews" to listOf(Reply(status = 502)),
            "/repos/octo/revue/commits/abc/check-runs" to listOf(Reply(status = 403, body = """{"message": "Resource not accessible by personal access token"}""")),
            "/graphql" to listOf(Reply(body = """{"errors": [{"message": "Forbidden"}]}""")),
        )
        val store = store(partial)
        store.load()
        val state = store.state.value
        assertTrue(state.pullRequest is Loadable.Loaded)
        assertTrue(state.conversation is Loadable.Failed && state.threads is Loadable.Failed && state.copilot is Loadable.Failed)
        assertEquals(Loadable.Failed(GitHubError.Http(403, "Resource not accessible by personal access token")), state.checks)
        assertFalse(store.offersCopilot)
    }

    private val running = """{"check_runs": [{"id": 2, "name": "lint", "status": "in_progress", "conclusion": null}]}"""
    private val passed = """{"check_runs": [{"id": 2, "name": "lint", "status": "completed", "conclusion": "success"}]}"""

    @Test
    fun runningChecksAreFetchedAgainUntilTheyFinishAndThenThePullRequestIs() = runTest {
        val transport = replies(
            "/repos/octo/revue/pulls/7" to listOf(Reply(body = pullJson()), Reply(body = pullJson(""", "mergeable": true, "mergeable_state": "clean""""))),
            "/repos/octo/revue/commits/abc/check-runs" to listOf(Reply(body = running), Reply(body = running), Reply(body = passed)),
        )
        val store = store(transport)
        store.load()
        assertTrue(store.state.value.hasRunningChecks)
        assertEquals(MergeStanding.CHECKING, store.state.value.mergeStanding)

        store.refreshRunningChecks()
        assertTrue(store.state.value.hasRunningChecks)
        assertEquals(1, transport.requests.count { it.path == "/repos/octo/revue/pulls/7" })

        store.refreshRunningChecks()
        assertFalse(store.state.value.hasRunningChecks)
        assertEquals(MergeStanding.READY, store.state.value.mergeStanding)

        // Nothing is running any more, so nothing is asked.
        val asked = transport.requests.size
        store.refreshRunningChecks()
        assertEquals(asked, transport.requests.size)
    }

    @Test
    fun aCommentIsSentTrimmedShownAndARefusalKeepsTheReason() = runTest {
        val comment = """{"id": 5, "user": {"login": "octo"}, "body": "Looks good", "created_at": "2026-12-01T13:00:00Z", "html_url": "https://github.com/c/5"}"""
        val transport = replies(
            "/repos/octo/revue/issues/7/comments" to listOf(
                Reply(status = 201, body = comment), Reply(body = "[$comment]"), Reply(status = 403, body = """{"message": "Not allowed"}"""),
            ),
        )
        val store = store(transport)

        assertFalse(store.comment("  \n "))
        assertTrue(transport.requests.isEmpty())
        assertTrue(store.comment("  Looks good\n"))
        assertEquals("Looks good", transport.requests.first().json.text("body"))
        assertEquals(listOf("comment-5"), store.state.value.timeline?.map { it.id })

        assertFalse(store.comment("Again"))
        assertEquals(GitHubError.Http(403, "Not allowed"), store.state.value.actionError)
        assertFalse(store.state.value.isSending)
        // What was on screen stays.
        assertEquals(listOf("comment-5"), store.state.value.timeline?.map { it.id })
        store.clearActionError()
        assertNull(store.state.value.actionError)
    }

    @Test
    fun aReviewIsSentForTheCommitOnScreenAndOnlyWhenItCanBe() = runTest {
        val transport = replies(
            "/repos/octo/revue/pulls/7/reviews" to listOf(Reply(body = "[]"), Reply(body = review(9, "APPROVED")), Reply(body = "[${review(9, "APPROVED")}]")),
        )
        val store = store(transport)
        // Before the pull request is loaded there is no commit to review.
        assertFalse(store.submitReview(ReviewEvent.APPROVE, ""))
        store.load()
        val asked = transport.requests.size
        assertFalse(store.submitReview(ReviewEvent.REQUEST_CHANGES, "  "))
        assertEquals(asked, transport.requests.size)

        assertTrue(store.submitReview(ReviewEvent.APPROVE, " "))
        val sent = transport.requests.first { it.method == "POST" && it.path.endsWith("/reviews") }
        assertEquals("abc", sent.json.text("commit_id"))
        assertEquals("APPROVE", sent.json.text("event"))
        assertEquals(listOf(ReviewVerdict(Owner("b"), approved = true)), store.state.value.verdicts)
    }

    @Test
    fun replyAndResolveReloadThreads() = runTest {
        val transport = replies(
            "/repos/octo/revue/pulls/7/comments/11/replies" to listOf(Reply(status = 201, body = """{"id": 12}""")),
            "/graphql" to listOf(
                Reply(body = threadsJson(thread("T1"))), Reply(body = threadsJson(thread("T1"))),
                Reply(body = """{"data": {"change": {"thread": {"isResolved": true}}}}"""), Reply(body = threadsJson(thread("T1", resolved = true))),
            ),
        )
        val store = store(transport)
        store.loadThreads()
        val thread = store.state.value.openThreads.single()

        assertFalse(store.reply("  ", thread))
        assertTrue(store.reply(" Done ", thread))
        assertEquals("Done", transport.requests.first { it.path.endsWith("/replies") }.json.text("body"))
        store.setResolved(true, thread)
        assertTrue(store.state.value.openThreads.isEmpty())
        assertNull(store.state.value.actionError)
    }

    @Test
    fun mergeSendsTheCommitOnScreenAndReportsRefusal() = runTest {
        val transport = replies(
            "/repos/octo/revue/pulls/7" to listOf(Reply(body = pullJson()), Reply(body = pullJson(state = "closed", mergedAt = "\"2026-12-03T10:00:00Z\""))),
            "/repos/octo/revue/pulls/7/merge" to listOf(Reply(body = """{"merged": true}"""), Reply(status = 405, body = """{"message": "Pull Request is not mergeable"}""")),
            "/repos/octo/revue" to listOf(Reply(body = """{"allow_squash_merge": true}""")),
        )
        val store = store(transport)
        assertFalse(store.merge(MergeMethod.SQUASH))
        store.load()
        store.loadMergeSettings()
        store.loadMergeSettings()
        assertEquals(listOf(MergeMethod.SQUASH), store.state.value.mergeSettings?.methods)
        assertEquals(1, transport.requests.count { it.path == "/repos/octo/revue" })
        // An open pull request has no branch to delete.
        assertNull(store.deletableBranch)

        assertTrue(store.merge(MergeMethod.SQUASH))
        assertEquals("abc", transport.requests.first { it.method == "PUT" }.json.text("sha"))
        assertEquals(PullRequestStatus.MERGED, store.state.value.pullRequest.valueOrNull?.status)
        assertEquals("pager", store.deletableBranch)

        assertFalse(store.merge(MergeMethod.SQUASH))
        assertEquals(GitHubError.Http(405, "Pull Request is not mergeable"), store.state.value.actionError)
    }

    @Test
    fun branchIsDeletedOnceNeverInAForkAndNotWhenGitHubDeletesItItself() = runTest {
        val merged = pullJson(state = "closed", mergedAt = "\"2026-12-03T10:00:00Z\"")
        val transport = replies(
            "/repos/octo/revue/pulls/7" to listOf(Reply(body = merged)),
            "/repos/octo/revue/git/refs/heads/pager" to listOf(Reply(status = 204, body = "")),
        )
        val store = store(transport)
        store.load()
        store.deleteBranch()
        assertTrue(store.state.value.branchDeleted)
        assertNull(store.deletableBranch)
        store.deleteBranch()
        assertEquals(1, transport.requests.count { it.method == "DELETE" })

        val fork = store(replies("/repos/octo/revue/pulls/7" to listOf(Reply(body = pullJson(state = "closed", mergedAt = "\"2026-12-03T10:00:00Z\"", repo = "fork/revue")))))
        fork.load()
        assertNull(fork.deletableBranch)

        val automatic = store(
            replies(
                "/repos/octo/revue/pulls/7" to listOf(Reply(body = merged)),
                "/repos/octo/revue" to listOf(Reply(body = """{"delete_branch_on_merge": true}""")),
            ),
        )
        automatic.load()
        automatic.loadMergeSettings()
        assertNull(automatic.deletableBranch)
    }

    @Test
    fun closeDraftAndReviewersAskGitHubAndReadThePullRequestAgain() = runTest {
        val transport = replies(
            "/repos/octo/revue/pulls/7/requested_reviewers" to listOf(Reply(status = 201, body = pullJson())),
            "/repos/octo/revue/assignees" to listOf(Reply(body = """[{"login": "ann"}]""")),
            "/graphql" to listOf(
                Reply(body = threadsJson()), Reply(body = noCopilot),
                Reply(body = """{"data": {"change": {"pullRequest": {"isDraft": true}}}}"""), Reply(body = threadsJson()), Reply(body = noCopilot),
            ),
        )
        val store = store(transport)
        // Without a node id nothing is asked about drafts.
        store.setDraft(true)
        assertTrue(transport.requests.isEmpty())
        store.load()

        store.setDraft(true)
        assertTrue(transport.requests.any { it.body?.contains("convertPullRequestToDraft") == true })
        store.setOpen(false)
        assertEquals("closed", transport.requests.last { it.method == "PATCH" }.json.text("state"))

        store.loadReviewerCandidates()
        store.loadReviewerCandidates()
        assertEquals(listOf("ann"), store.state.value.reviewerCandidates.valueOrNull?.map { it.login })
        assertEquals(1, transport.requests.count { it.path.endsWith("/assignees") })
        store.setReviewRequested(true, "  ")
        store.setReviewRequested(true, " ann ")
        store.setReviewRequested(false, "ann")
        val asked = transport.requests.filter { it.path.endsWith("/requested_reviewers") }
        assertEquals(listOf("POST", "DELETE"), asked.map { it.method })
        assertTrue(asked.all { it.body == """{"reviewers":["ann"]}""" })
        assertNull(store.state.value.actionError)
    }

    private fun copilot(requested: Boolean) = Reply(
        body = """{"data": {"repository": {"repositoryCopilotCodeReviewSettings": {"availableReviewEfforts": ["LITE", "MAX"], "reviewEffort": {"effective": "LITE"}},
            "pullRequest": {"reviewRequests": {"nodes": [${if (requested) """{"requestedReviewer": {"login": "copilot-pull-request-reviewer"}}""" else ""}]}}}}}""",
    )

    @Test
    fun copilotIsOfferedAskedAwaitedAndGivenUpOnWhereTheRepositoryHasNone() = runTest {
        val transport = replies(
            "/repos/octo/copilot/pulls/7/reviews" to listOf(Reply(body = "[]"), Reply(body = "[]"), Reply(body = "[${review(8, "COMMENTED", body = "Found one", by = "copilot-pull-request-reviewer[bot]")}]")),
            "/graphql" to listOf(
                Reply(body = threadsJson()), copilot(requested = false),
                Reply(body = """{"data": {"request": {"success": true}}}"""), copilot(requested = true),
                // Still awaited, then the review came and the threads are read again.
                copilot(requested = true), copilot(requested = false), Reply(body = threadsJson(thread("T9", review = 8))),
                Reply(body = """{"data": {"request": {"success": false, "failureReason": "REPOSITORY_INELIGIBLE"}}}"""), copilot(requested = false),
            ),
            repository = "octo/copilot",
        )
        val store = store(transport, "octo/copilot")
        store.load()
        assertTrue(store.offersCopilot)
        // Nobody is asked, so nothing is polled.
        val asked = transport.requests.size
        store.refreshAwaitedCopilot()
        assertEquals(asked, transport.requests.size)

        store.requestCopilotReview(CopilotEffort.MAX)
        assertTrue(transport.requests.any { it.body?.contains(""""effort":"MAX"""") == true })
        assertEquals(true, store.state.value.copilot.valueOrNull?.isRequested)

        store.refreshAwaitedCopilot()
        assertTrue(store.state.value.timeline.orEmpty().isEmpty())
        store.refreshAwaitedCopilot()
        assertEquals(listOf("review-8"), store.state.value.timeline?.map { it.id })
        assertEquals(listOf("T9"), store.state.value.threads(startedBy = 8).map { it.id })

        store.requestCopilotReview(CopilotEffort.LITE)
        assertEquals(CopilotReviewRefusal("REPOSITORY_INELIGIBLE"), store.state.value.actionError)
        // The repository gets no Copilot reviews, so it is not offered there again while the app runs.
        assertFalse(store.offersCopilot)
    }

    @Test
    fun filesLoadAPageAtATimeAndThreadsStandOnTheirLinesOrBelow() = runTest {
        fun file(name: String) = """{"filename": "$name", "status": "modified", "additions": 2, "deletions": 1, "patch": "@@ -10,3 +10,4 @@\n keep\n-old\n+new\n+more\n last"}"""
        fun at(id: String, line: String, side: String = "RIGHT", resolved: Boolean = false) =
            thread(id, resolved).replace("\"line\": 11", "\"line\": $line").replace("\"diffSide\": \"RIGHT\"", "\"diffSide\": \"$side\"")
        val transport = replies(
            "/repos/octo/revue/pulls/7/files" to listOf(
                Reply(headers = mapOf("Link" to """<https://api.github.com/x?page=2>; rel="next""""), body = "[${file("a.swift")}]"),
                Reply(body = "[${file("b.swift")}]"),
            ),
            "/graphql" to listOf(Reply(body = threadsJson(at("T1", "11", "LEFT"), at("T2", "99"), at("T3", "null", resolved = true))), Reply(body = noCopilot)),
        )
        val store = store(transport)
        store.load()
        assertTrue(transport.requests.none { it.path.endsWith("/files") })

        store.files.reload()
        assertEquals(listOf("a.swift"), store.files.state.value.items.map { it.path })
        assertTrue(store.files.state.value.hasNext)
        store.files.loadMore()
        assertEquals(listOf("a.swift", "b.swift"), store.files.state.value.items.map { it.path })
        assertFalse(store.files.state.value.hasNext)

        val state = store.state.value
        val file = store.files.state.value.items.first()
        assertEquals(listOf("T1"), state.threads(DiffAnchor(11, DiffSide.LEFT), "a.swift").map { it.id })
        assertTrue(state.threads(DiffAnchor(11, DiffSide.RIGHT), "a.swift").isEmpty())
        assertTrue(state.threads(DiffAnchor(11, DiffSide.LEFT), "b.swift").isEmpty())
        assertEquals(listOf("T2", "T3"), state.detachedThreads(file).map { it.id })
        assertEquals(2, state.openThreadCount("a.swift"))
        assertEquals(0, state.openThreadCount("b.swift"))
    }

    @Test
    fun filesThatFailSayWhyAndTheRestStays() = runTest {
        val transport = replies("/repos/octo/revue/pulls/7/files" to listOf(Reply(status = 500, body = """{"message": "Server Error"}""")))
        val store = store(transport)
        store.load()
        store.files.reload()
        assertEquals(GitHubError.Http(500, "Server Error"), (store.files.state.value.first as Loadable.Failed).error)
        assertNotNull(store.state.value.pullRequest.valueOrNull)
    }

    @Test
    fun pendingCommentsAreSentOnceAndKeptWhenRefused() = runTest {
        val accepted = review(5, "COMMENTED")
        val transport = replies(
            "/repos/octo/revue/pulls/7/reviews" to listOf(
                Reply(body = "[]"), Reply(status = 422, body = """{"message": "Line must be part of the diff"}"""), Reply(body = accepted), Reply(body = "[$accepted]"),
            ),
        )
        val store = store(transport)
        store.load()
        val anchor = DiffAnchor(11, DiffSide.RIGHT)
        store.addPending("   ", anchor, "a.swift")
        store.addPending(" Typo \n", anchor, "a.swift")
        store.addPending("Remove me", anchor, "a.swift")
        store.addPending("Elsewhere", DiffAnchor(11, DiffSide.LEFT), "a.swift")
        store.removePending(store.state.value.pending[1].id)
        assertEquals(listOf("Typo"), store.state.value.pending(anchor, "a.swift").map { it.body })
        assertTrue(store.state.value.pending(anchor, "b.swift").isEmpty())

        // Requesting changes still needs a summary, and nothing is asked of GitHub.
        val asked = transport.requests.size
        assertFalse(store.submitReview(ReviewEvent.REQUEST_CHANGES, ""))
        assertEquals(asked, transport.requests.size)

        assertFalse(store.submitReview(ReviewEvent.COMMENT, ""))
        assertEquals(GitHubError.Http(422, "Line must be part of the diff"), store.state.value.actionError)
        assertEquals(2, store.state.value.pending.size)
        assertFalse(store.state.value.isSending)

        assertTrue(store.submitReview(ReviewEvent.COMMENT, ""))
        assertTrue(store.state.value.pending.isEmpty())
        val sent = transport.requests.last { it.method == "POST" && it.path.endsWith("/reviews") }
        assertEquals(2, (sent.json["comments"] as kotlinx.serialization.json.JsonArray).size)
    }

    @Test
    fun aReviewIsNotOfferedFromTheAuthorOrFromThoseAlreadyAsked() = runTest {
        val transport = replies(
            "/repos/octo/revue/pulls/7" to listOf(Reply(body = pullJson(extra = """, "requested_reviewers": [{"login": "Ann"}]"""))),
            "/repos/octo/revue/assignees" to listOf(Reply(body = """[{"login": "ann"}, {"login": "bob"}, {"login": "Octo"}]""")),
        )
        val store = store(transport)
        store.load()
        assertNull(store.state.value.askableReviewers)
        store.loadReviewerCandidates()
        assertEquals(listOf("bob"), store.state.value.askableReviewers?.map { it.login })
    }

    @Test
    fun copilotIsSignedShortAndAMissingAuthorIsAGhost() {
        assertEquals("Copilot", Owner(CopilotReview.LOGIN).shownName)
        assertEquals("Copilot", Owner("copilot-pull-request-reviewer").shownName)
        assertEquals("mona", Owner("mona").shownName)
        assertEquals("ghost", (null as Owner?).shownName)
    }

    private fun details(labels: String = """{"name": "bug", "color": "ff0000"}""", subscription: String = "SUBSCRIBED", locked: Boolean = false) = Reply(
        body = """{"data": {"repository": {"pullRequest": {"locked": $locked, "maintainerCanModify": true, "isCrossRepository": true, "viewerDidAuthor": false,
            "viewerCanSubscribe": true, "viewerSubscription": "$subscription", "milestone": {"number": 3, "title": "1.0"},
            "assignees": {"nodes": [{"login": "ann", "avatarUrl": "https://a/ann"}]}, "labels": {"nodes": [$labels]},
            "participants": {"nodes": [{"login": "ann"}, {"login": "octo"}]},
            "closingIssuesReferences": {"nodes": [{"number": 5, "title": "Pager", "url": "https://github.com/octo/revue/issues/5", "state": "OPEN"}]}}}}}""",
    )

    private val projects = Reply(body = """{"data": {"repository": {"pullRequest": {"projectItems": {"nodes": [{"project": {"title": "Roadmap"}}, {"project": null}]}}}}}""")

    @Test
    fun detailsAreReadInOneRequestAndTheProjectsFailOnTheirOwn() = runTest {
        val refused = Reply(body = """{"errors": [{"message": "Your token has not been granted the required scopes: read:project"}]}""")
        val transport = StubTransport.sequences("/graphql" to listOf(details(), refused, details(), projects))
        val store = store(transport)
        store.loadDetails()

        val loaded = store.state.value.details.valueOrNull!!
        assertEquals(listOf(Owner("ann", "https://a/ann")), loaded.assignees)
        assertEquals(listOf(IssueLabel("bug", "ff0000")), loaded.labels)
        assertEquals(Milestone(3, "1.0"), loaded.milestone)
        assertEquals(listOf("ann", "octo"), loaded.participants.map { it.login })
        assertEquals(listOf(5), loaded.closingIssues.map { it.number })
        assertTrue(loaded.isSubscribed && loaded.canSubscribe && loaded.isFromFork && loaded.maintainerCanModify)
        assertFalse(loaded.isLocked || loaded.isOwn)
        assertIs<Loadable.Failed>(store.state.value.projects)
        assertEquals(7, transport.requests.first().json["variables"].let { (it as kotlinx.serialization.json.JsonObject)["number"].toString().toInt() })

        store.loadDetails()
        assertEquals(listOf("Roadmap"), store.state.value.projects.valueOrNull)
    }

    @Test
    fun aPullRequestTheTokenCannotSeeFailsTheDetailsOnly() = runTest {
        val hidden = Reply(body = """{"data": {"repository": null}}""")
        val store = store(StubTransport.sequences("/graphql" to listOf(hidden, hidden)))
        store.loadDetails()
        assertEquals(GitHubError.Http(404, null), (store.state.value.details as Loadable.Failed).error)
        assertIs<Loadable.Failed>(store.state.value.projects)
        assertEquals(Loadable.Idle, store.state.value.pullRequest)
    }

    @Test
    fun everyChangeOfTheDetailsIsSentAndTheDetailsAreReadAgain() = runTest {
        val subscribed = Reply(body = """{"data": {"change": {"subscribable": {"viewerSubscription": "UNSUBSCRIBED"}}}}""")
        val transport = replies(
            // Threads and Copilot of the first load, the details and projects, then one pair after every change, with the subscription between.
            "/graphql" to listOf(Reply(body = threadsJson()), Reply(body = noCopilot), details(), projects) +
                List(4) { listOf(details(), projects) }.flatten() + listOf(subscribed, details(subscription = "UNSUBSCRIBED"), projects) +
                List(2) { listOf(details(), projects) }.flatten(),
            "/repos/octo/revue/issues/7/assignees" to listOf(Reply(status = 201)),
            "/repos/octo/revue/issues/7/labels" to listOf(Reply(body = "[]")),
            "/repos/octo/revue/issues/7" to listOf(Reply(body = "{}")),
            "/repos/octo/revue/issues/7/lock" to listOf(Reply(status = 204, body = "")),
        )
        val store = store(transport)
        store.load()
        store.loadDetails()
        fun last() = transport.requests.last { !it.path.endsWith("/graphql") }

        store.setAssigned(true, " octo ")
        assertEquals(listOf("POST", """{"assignees":["octo"]}"""), listOf(last().method, last().body))
        store.setAssigned(false, "ann")
        assertEquals("DELETE", last().method)
        store.setAssigned(true, "  ")

        store.setLabel("ui", true)
        assertEquals(listOf("PUT", """{"labels":["bug","ui"]}"""), listOf(last().method, last().body))
        store.setLabel("bug", false)
        assertEquals("""{"labels":[]}""", last().body)

        store.setSubscribed(false)
        val mutation = transport.requests.last { it.body.orEmpty().contains("updateSubscription") }
        assertTrue(mutation.body!!.contains("PR_7") && mutation.body!!.contains("UNSUBSCRIBED"))
        assertEquals(false, store.state.value.details.valueOrNull?.isSubscribed)

        store.setMilestone(null)
        assertEquals(listOf("PATCH", """{"milestone":null}"""), listOf(last().method, last().body))
        store.setLocked(true)
        assertEquals(listOf("PUT", "/repos/octo/revue/issues/7/lock"), listOf(last().method, last().path))
        assertNull(store.state.value.actionError)
    }

    @Test
    fun aRefusedChangeOfTheDetailsIsShownAndLabelsNeedTheDetailsFirst() = runTest {
        val transport = replies(
            "/graphql" to listOf(Reply(body = threadsJson()), Reply(body = noCopilot), details(), projects),
            "/repos/octo/revue/pulls/7" to listOf(Reply(body = pullJson()), Reply(status = 403, body = """{"message": "Must have admin rights"}""")),
            "/repos/octo/revue/labels" to listOf(Reply(body = """[{"name": "bug", "color": "ff0000"}]"""), Reply(status = 500)),
            "/repos/octo/revue/milestones" to listOf(Reply(status = 404, body = "{}")),
        )
        val store = store(transport)
        // Without the labels that are set now, a list would wipe them: nothing is sent.
        store.setLabel("ui", true)
        assertTrue(transport.requests.isEmpty())

        store.load()
        store.loadDetails()
        val before = transport.requests.count { it.path.endsWith("/graphql") }
        store.setMaintainerCanModify(false)
        assertEquals("""{"maintainer_can_modify":false}""", transport.requests.last().body)
        assertIs<GitHubError>(store.state.value.actionError)
        assertEquals(before, transport.requests.count { it.path.endsWith("/graphql") })

        store.loadRepositoryLabels()
        store.loadRepositoryLabels()
        assertEquals(listOf("bug"), store.state.value.repositoryLabels.valueOrNull?.map { it.name })
        assertEquals(1, transport.requests.count { it.path.endsWith("/labels") })
        store.loadMilestones()
        assertIs<Loadable.Failed>(store.state.value.milestones)
    }

    @Test
    fun mentionsOfferThePeopleOfThePullRequestBeforeTheRepository() = runTest {
        val transport = replies(
            "/repos/octo/revue/pulls/7" to listOf(Reply(body = pullJson(""", "requested_reviewers": [{"login": "ann"}]"""))),
            "/repos/octo/revue/issues/7/comments" to listOf(Reply(body = """[{"id": 1, "user": {"login": "bob"}, "body": "Hi", "created_at": "2026-12-01T11:00:00Z", "html_url": "https://github.com/c/1"}]""")),
            "/repos/octo/revue/assignees" to listOf(Reply(body = """[{"login": "ANN"}, {"login": "zed"}]""")),
        )
        val store = store(transport)
        store.load()
        assertEquals(listOf("octo", "ann", "bob"), store.state.value.mentionPeople.map { it.login })
        store.loadReviewerCandidates()
        assertEquals(listOf("octo", "ann", "bob", "zed"), store.state.value.mentionPeople.map { it.login })
    }

    @Test
    fun mentionsLeaveOutTheOneWhoIsWriting() = runTest {
        fun transport() = replies(
            "/repos/octo/revue/pulls/7" to listOf(Reply(body = pullJson(""", "requested_reviewers": [{"login": "ann"}]"""))),
            "/repos/octo/revue/issues/7/comments" to listOf(Reply(body = """[{"id": 1, "user": {"login": "bob"}, "body": "Hi", "created_at": "2026-12-01T11:00:00Z", "html_url": "https://github.com/c/1"}]""")),
            "/repos/octo/revue/assignees" to listOf(Reply(body = """[{"login": "Bob"}, {"login": "zed"}]""")),
        )
        // The account's login is compared without case, in the pull request and in the repository alike.
        val commenter = store(transport(), viewer = "BOB")
        commenter.load()
        commenter.loadReviewerCandidates()
        assertEquals(listOf("octo", "ann", "zed"), commenter.state.value.mentionPeople.map { it.login })
        // The author writing in their own pull request is not offered either.
        val author = store(transport(), viewer = "octo")
        author.load()
        assertEquals(listOf("ann", "bob"), author.state.value.mentionPeople.map { it.login })
    }

    private fun comment(id: Int, body: String, by: String = "viewer") =
        """{"id": $id, "user": {"login": "$by"}, "body": "$body", "created_at": "2026-12-01T13:00:00Z", "html_url": "https://github.com/c/$id"}"""

    private val refused = Reply(status = 403, body = """{"message": "Not allowed"}""")

    private fun StubTransport.changes() = requests.filter { it.method != "GET" && !it.path.endsWith("/graphql") }

    @Test
    fun onlyOwnTextsCanBeChangedAndAReviewWithoutASummaryHasNoneToChange() = runTest {
        val transport = replies(
            "/repos/octo/revue/issues/7/comments" to listOf(Reply(body = "[${comment(5, "Mine", by = "Viewer")}, ${comment(6, "Theirs", by = "bob")}]")),
            "/repos/octo/revue/pulls/7/reviews" to listOf(Reply(body = "[${review(8, "APPROVED", by = "viewer")}, ${review(9, "APPROVED", body = "Fine", by = "viewer")}]")),
            "/graphql" to listOf(Reply(body = threadsJson(thread("T1"))), Reply(body = noCopilot)),
        )
        val store = store(transport)
        store.load()
        val state = store.state.value
        val entries = state.timeline.orEmpty().map { (it as TimelineItem.Entry).entry }.associateBy { it.id }

        // The login is compared without case; an unknown author is nobody's own.
        assertTrue(state.isOwn(entries.getValue("comment-5").author))
        assertFalse(state.isOwn(entries.getValue("comment-6").author))
        assertFalse(state.isOwn(null))
        assertFalse(PullRequestState().isOwn(Owner("viewer")))

        assertEquals(CommentId.Conversation(5), entries.getValue("comment-5").editable)
        assertNull(entries.getValue("review-8").editable)
        assertEquals(CommentId.Review(9), entries.getValue("review-9").editable)
        assertEquals(8, entries.getValue("review-8").reviewId)
        assertEquals(CommentId.Line(11), state.openThreads.single().replies.single().commentId)
        assertNull(ReviewThread.Comment(body = "x", createdAt = Instant.fromEpochSeconds(0), url = "u").commentId)
    }

    @Test
    fun anEditIsSentTrimmedOnlyWhenTheTextChangedAndARefusalKeepsTheReason() = runTest {
        val transport = replies(
            "/repos/octo/revue/issues/7/comments" to listOf(Reply(body = "[${comment(5, "Old")}]"), Reply(body = "[${comment(5, "New")}]")),
            "/repos/octo/revue/issues/comments/5" to listOf(Reply(), refused),
            "/repos/octo/revue/pulls/comments/11" to listOf(Reply()),
            "/repos/octo/revue/pulls/7/reviews/9" to listOf(Reply()),
        )
        val store = store(transport)
        store.loadConversation()
        val id = CommentId.Conversation(5)

        assertFalse(store.edit(id, " \n ", "Old"))
        assertTrue(store.edit(id, " Old ", "Old"))
        assertTrue(transport.changes().isEmpty())

        assertTrue(store.edit(id, "  New\n", "Old"))
        assertEquals("New", transport.changes().single().json.text("body"))
        assertEquals("New", (store.state.value.timeline?.single() as TimelineItem.Entry).entry.body)

        assertFalse(store.edit(id, "Newer", "New"))
        assertEquals(GitHubError.Http(403, "Not allowed"), store.state.value.actionError)
        assertFalse(store.state.value.isSending)
        assertEquals("New", (store.state.value.timeline?.single() as TimelineItem.Entry).entry.body)
        store.clearActionError()

        // A comment on a line reads the threads again, the summary of a review the conversation.
        val threadsAsked = transport.requests.count { it.path.endsWith("/graphql") }
        assertTrue(store.edit(CommentId.Line(11), "Because", "Why?"))
        assertEquals(threadsAsked + 1, transport.requests.count { it.path.endsWith("/graphql") })
        assertTrue(store.edit(CommentId.Review(9), "Summary", "Fine"))
        assertEquals(listOf("PATCH", "PATCH", "PATCH", "PUT"), transport.changes().map { it.method })
    }

    @Test
    fun aDeleteReadsAgainARefusalIsShownAndAReviewIsNeverDeleted() = runTest {
        val transport = replies(
            "/repos/octo/revue/issues/7/comments" to listOf(Reply(body = "[${comment(5, "Old")}]"), Reply(body = "[]")),
            "/repos/octo/revue/issues/comments/5" to listOf(Reply(status = 204, body = ""), refused),
            "/repos/octo/revue/pulls/comments/11" to listOf(Reply(status = 204, body = "")),
            "/graphql" to listOf(Reply(body = threadsJson(thread("T1"))), Reply(body = threadsJson())),
        )
        val store = store(transport)
        store.loadConversation()
        store.loadThreads()

        store.delete(CommentId.Review(9))
        assertTrue(transport.changes().isEmpty())

        store.delete(CommentId.Conversation(5))
        assertEquals("DELETE", transport.changes().single().method)
        assertEquals(emptyList(), store.state.value.timeline)
        store.delete(CommentId.Line(11))
        assertTrue(store.state.value.openThreads.isEmpty())

        store.delete(CommentId.Conversation(5))
        assertEquals(GitHubError.Http(403, "Not allowed"), store.state.value.actionError)
    }

    @Test
    fun theDescriptionIsReplacedByWhatGitHubReturnsAndARefusalLeavesIt() = runTest {
        val transport = replies(
            "/repos/octo/revue/pulls/7" to listOf(Reply(body = pullJson()), Reply(body = pullJson().replace("\"Text\"", "\"About\"")), refused),
        )
        val store = store(transport)
        store.load()

        assertFalse(store.editDescription("  "))
        assertTrue(store.editDescription(" Text "))
        assertTrue(transport.changes().isEmpty())

        assertTrue(store.editDescription(" About\n"))
        assertEquals("PATCH", transport.changes().single().method)
        assertEquals("About", transport.changes().single().json.text("body"))
        assertEquals("About", store.state.value.pullRequest.valueOrNull?.body)

        assertFalse(store.editDescription("More"))
        assertEquals(GitHubError.Http(403, "Not allowed"), store.state.value.actionError)
        assertEquals("About", store.state.value.pullRequest.valueOrNull?.body)
    }
}
