package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

class ReviewRequestsTest {
    private val file = MemoryFile()
    private val account = Account("id-1", "octo", apiBaseUrl = GitHubClient.DEFAULT_BASE_URL, tokenKind = TokenKind.CLASSIC)

    private fun search(numbers: List<Int>, headers: Map<String, String> = emptyMap()): Reply {
        val items = numbers.joinToString(",") {
            """{"number": $it, "title": "Change $it", "state": "open", "user": {"login": "ann"}, "labels": [],
                "updated_at": "2026-12-02T10:00:00Z", "repository_url": "https://api.github.com/repos/acme/site", "pull_request": {"merged_at": null}}"""
        }
        return Reply(headers = headers, body = """{"total_count": ${numbers.size}, "items": [$items]}""")
    }

    private fun pull(number: Int, author: String? = "ann") =
        PullRequestSummary(PullRequestRef("acme/site", number), "Change $number", PullRequestStatus.OPEN, author?.let { Owner(it) }, Instant.fromEpochSeconds(0))

    private fun numbers(news: List<ReviewRequestNews>) = news.firstOrNull()?.pullRequests?.map { it.ref.number }

    @Test
    fun theFirstLookIsNotNewsAndLaterOnesReportOnlyWhatAppeared() = runTest {
        val transport = StubTransport.sequences("/search/issues" to listOf(search(listOf(1, 2)), search(listOf(1, 2)), search(listOf(2, 3)), search(listOf(1, 2, 3))))
        val client = GitHubClient(token = "t", transport = transport)
        val watcher = ReviewRequestWatcher(file)

        assertTrue(watcher.waiting.value.isEmpty())
        assertTrue(watcher.check(listOf(account)) { client }.isEmpty())
        assertEquals(Waiting(2, hasMore = false), watcher.waiting.value[account.id])
        assertEquals("2", watcher.waiting.value[account.id]?.text)
        assertTrue(watcher.check(listOf(account)) { client }.isEmpty())
        val news = watcher.check(listOf(account)) { client }
        assertEquals(listOf(account), news.map { it.account })
        assertEquals(listOf(3), numbers(news))
        assertNull(watcher.error)
        assertTrue(transport.requests.first().queryValue("q")!!.contains("review-requested:@me"))
        // One request a look: the marks of the rows are not asked for.
        assertEquals(3, transport.requests.size)

        // What was seen survives a restart, and a request that left the queue and came back is news again.
        assertEquals(listOf(1), numbers(ReviewRequestWatcher(file).check(listOf(account)) { client }))
    }

    @Test
    fun aFailedLookKeepsWhatWasSeenAndShowsTheError() = runTest {
        val transport = StubTransport.sequences("/search/issues" to listOf(search(listOf(1)), Reply(status = 401, body = """{"message": "Bad credentials"}"""), search(listOf(1, 2))))
        val client = GitHubClient(token = "t", transport = transport)
        val watcher = ReviewRequestWatcher(file)

        watcher.check(listOf(account)) { client }
        assertTrue(watcher.check(listOf(account)) { client }.isEmpty())
        assertEquals(GitHubError.Unauthorized, watcher.error)
        // A count from before the failure is not shown as current.
        assertNull(watcher.waiting.value[account.id])
        assertEquals(listOf(2), numbers(watcher.check(listOf(account)) { client }))
        assertNull(watcher.error)

        assertTrue(watcher.check(listOf(account)) { throw AccountStoreError.MissingToken }.isEmpty())
        assertIs<AccountStoreError>(watcher.error)
    }

    @Test
    fun aQueueLongerThanOnePageIsCountedAsAtLeastThatManyAndARemovedAccountIsForgotten() = runTest {
        val reply = search(listOf(1, 2, 3), mapOf("Link" to """<https://api.github.com/search/issues?page=2>; rel="next""""))
        val client = GitHubClient(token = "t", transport = StubTransport.replies("/search/issues" to reply))
        val watcher = ReviewRequestWatcher(file)

        watcher.check(listOf(account)) { client }
        assertEquals("3+", watcher.waiting.value[account.id]?.text)
        watcher.check(emptyList()) { client }
        assertTrue(watcher.waiting.value.isEmpty())
        assertEquals("{}", file.text)
    }

    @Test
    fun aRecordThatCannotBeReadStartsOverAndSaysSo() = runTest {
        val watcher = ReviewRequestWatcher(MemoryFile("not json"))
        assertTrue(watcher.error != null)
        val client = GitHubClient(token = "t", transport = StubTransport.replies("/search/issues" to search(listOf(1))))
        // A first look again: nothing is announced.
        assertTrue(watcher.check(listOf(account)) { client }.isEmpty())
        assertNull(watcher.error)
    }

    @Test
    fun aFewRequestsGetANotificationEachAndManyGetOne() {
        val few = ReviewRequests.messages(ReviewRequestNews(account, listOf(pull(1), pull(2, author = null))))
        assertEquals(listOf(PullRequestRef("acme/site", 1), PullRequestRef("acme/site", 2)), few.map { it.ref })
        assertEquals(listOf("acme/site#1", "Change 1, by ann", "Change 2"), listOf(few.first().subtitle, few.first().body, few.last().body))
        assertEquals(2, few.map { it.id }.toSet().size)
        assertTrue(few.all { it.account == account.id })

        val many = ReviewRequests.messages(ReviewRequestNews(account, (1..4).map { pull(it) })).single()
        assertNull(many.ref)
        assertEquals(listOf("4 pull requests are waiting for your review", "octo", "acme/site#1, acme/site#2, acme/site#3 and more"), listOf(many.title, many.subtitle, many.body))

        assertTrue(ReviewRequests.fresh(listOf(pull(1)), seen = null).isEmpty())
        assertEquals(listOf(1), ReviewRequests.fresh(listOf(pull(1)), seen = emptyList()).map { it.ref.number })
        assertTrue(ReviewRequests.fresh(listOf(pull(1)), seen = listOf("acme/site#1")).isEmpty())
    }

    @Test
    fun settingsKeepWhatWasChosenAndSurviveABadFile() {
        val file = MemoryFile()
        val store = SettingsStore(file)
        assertEquals(AppSettings(), store.settings.value)
        store.update { it.copy(appearance = Appearance.DARK, codeFontSize = 40, notifiesReviewRequests = false) }
        assertEquals(AppSettings(Appearance.DARK, 24, false), SettingsStore(file).settings.value)
        store.update { it.copy(codeFontSize = 2) }
        assertEquals(9, store.settings.value.codeFontSize)

        // A file from an older version has fewer fields, and one that is not ours gives the defaults.
        assertEquals(AppSettings(appearance = Appearance.LIGHT), SettingsStore(MemoryFile("""{"appearance": "LIGHT"}""")).settings.value)
        assertEquals(AppSettings(codeFontSize = 24), SettingsStore(MemoryFile("""{"codeFontSize": 99}""")).settings.value)
        // A file of an older version has neither of the newer choices and still reads.
        assertEquals(CodeFont.SYSTEM to false, SettingsStore(MemoryFile("""{"appearance": "DARK"}""")).settings.value.let { it.codeFont to it.showsBothLineNumbers })
        // The size of the log is kept once chosen, and a file cannot carry one outside the slider.
        assertEquals(7, SettingsStore(MemoryFile("""{"logFontSize": 1}""")).settings.value.logFontSize)
        val chosen = MemoryFile()
        SettingsStore(chosen).update { it.copy(codeFont = CodeFont.IBM_PLEX_MONO, showsBothLineNumbers = true) }
        assertEquals(CodeFont.IBM_PLEX_MONO to true, SettingsStore(chosen).settings.value.let { it.codeFont to it.showsBothLineNumbers })
        val broken = SettingsStore(MemoryFile("{"))
        assertEquals(AppSettings(), broken.settings.value)
        assertTrue(broken.error != null)
    }
}
