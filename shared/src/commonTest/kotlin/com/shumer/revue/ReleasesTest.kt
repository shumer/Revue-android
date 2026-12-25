package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException

class ReleasesTest {
    private fun client(transport: StubTransport, baseUrl: String = GitHubClient.DEFAULT_BASE_URL) = GitHubClient(baseUrl, token = "t", transport = transport)

    private fun release(id: Int, tag: String, draft: Boolean = false, assets: String = "[]", upload: String = "https://uploads.github.com/repos/octo/revue/releases/$id/assets{?name,label}") =
        """{"id": $id, "tag_name": "$tag", "html_url": "https://github.com/octo/revue/releases/$tag", "draft": $draft, "prerelease": false, "assets": $assets,
            "name": "Revue $tag", "body": "Notes", "author": {"login": "octo"}, "target_commitish": "main", "published_at": ${if (draft) "null" else "\"2026-12-01T10:00:00Z\""},
            "upload_url": "$upload"}"""

    private fun decoded(json: String) = GitHubClient.json.decodeFromString(Release.serializer(), json)

    @Test
    fun aTagIsNeededAndCannotHoldSpaces() {
        assertEquals("Choose a tag or type the name of a new one.", ReleaseRules.problem("  "))
        assertEquals("A tag name cannot contain spaces.", ReleaseRules.problem("v1 beta"))
        assertNull(ReleaseRules.problem(" v1.0.0 "))
    }

    @Test
    fun theListMarksTheLatestAndTheBuildsAndLivesWithoutEither() = runTest {
        val list = Reply(body = "[${release(3, "v3", draft = true)}, ${release(2, "v2")}, ${release(1, "v1")}]", headers = mapOf("Link" to """<https://api.github.com/x?page=2>; rel="next""""))
        val transport = StubTransport.replies(
            "/repos/octo/revue/releases" to list,
            "/repos/octo/revue/releases/latest" to Reply(body = release(2, "v2")),
            "/repos/octo/revue/actions/runs" to Reply(body = """{"workflow_runs": [
                {"id": 1, "head_branch": "v2", "status": "completed", "conclusion": "failure"},
                {"id": 2, "head_branch": "v3", "status": "completed", "conclusion": "success"}]}"""),
        )
        val page = client(transport).releasePage("octo/revue", 1)
        assertEquals(listOf(false, true, false), page.items.map { it.isLatest })
        // The draft has no tag yet, so the run under its name is not its build.
        assertEquals(listOf(null, CheckState.FAILURE, null), page.items.map { it.build })
        assertTrue(page.hasNext)
        assertEquals("30", transport.requests.first { it.path.endsWith("/releases") }.queryValue("per_page"))

        val bare = StubTransport.replies(
            "/repos/octo/revue/releases" to Reply(body = "[${release(1, "v1", draft = true)}]"),
            "/repos/octo/revue/releases/latest" to Reply(status = 404, body = """{"message": "Not Found"}"""),
            "/repos/octo/revue/actions/runs" to Reply(status = 403, body = """{"message": "Resource not accessible"}"""),
        )
        val unmarked = client(bare).releasePage("octo/revue", 1).items.single()
        assertFalse(unmarked.isLatest)
        assertNull(unmarked.build)
        assertNull(unmarked.publishedAt)
    }

    @Test
    fun aListThatCannotBeReadIsAnError() = runTest {
        val transport = StubTransport.replies(
            "/repos/octo/revue/releases" to Reply(body = """[{"id": 1}]"""),
            "/repos/octo/revue/releases/latest" to Reply(status = 404, body = "{}"),
            "/repos/octo/revue/actions/runs" to Reply(body = """{"workflow_runs": []}"""),
        )
        assertFailsWith<SerializationException> { client(transport).releasePage("octo/revue", 1) }
    }

    @Test
    fun aNewTagIsMadeFromTheChosenBranchAndAnExistingOneIsLeftAlone() = runTest {
        val transport = StubTransport.replies(
            "/repos/octo/revue/tags" to Reply(body = """[{"name": "v1.1.0"}, {"name": "v1.0.0"}]"""),
            "/repos/octo/revue/releases/generate-notes" to Reply(body = """{"name": "v1.2.0", "body": "## What changed"}"""),
            "/repos/octo/revue/releases" to Reply(status = 201, body = release(5, "v1.2.0")),
        )
        val store = ReleaseFormStore("octo/revue", editing = null, client(transport))
        // Before the tags are known every tag counts as new.
        assertTrue(store.isNewTag("v1.1.0"))
        store.loadTags()
        store.loadTags()
        assertEquals(1, transport.requests.count { it.path.endsWith("/tags") })
        assertFalse(store.isNewTag(" v1.1.0 "))
        assertTrue(store.isNewTag("v1.2.0"))

        assertNull(store.generateNotes("", "develop", null))
        assertEquals(ReleaseNotes("v1.2.0", "## What changed"), store.generateNotes("v1.2.0", "develop", "v1.0.0"))
        val notes = transport.requests.last().json
        assertEquals(listOf("v1.2.0", "develop", "v1.0.0"), listOf(notes.text("tag_name"), notes.text("target_commitish"), notes.text("previous_tag_name")))

        assertEquals(5, store.save(" v1.2.0 ", "develop", " Revue 1.2 ", "Body", draft = true, prerelease = false)?.id)
        val created = transport.requests.last()
        assertEquals("POST", created.method)
        assertEquals(listOf("v1.2.0", "develop", "Revue 1.2", "Body"), listOf("tag_name", "target_commitish", "name", "body").map { created.json.text(it) })
        assertEquals("true", created.json["draft"].toString())

        store.save("v1.1.0", "develop", "", "", draft = false, prerelease = true)
        assertFalse("target_commitish" in transport.requests.last().json)
        assertNull(store.save("v 1", "develop", "", "", draft = false, prerelease = false))
    }

    @Test
    fun theFormOffersTheBranchesAndLivesWithoutThem() = runTest {
        val transport = StubTransport.sequences(
            "/repos/octo/revue/branches" to listOf(Reply(body = """[{"name": "main"}, {"name": "develop"}]"""), Reply(status = 404, body = "{}")),
            "/repos/octo/revue/releases" to listOf(Reply(status = 201, body = release(5, "v1"))),
        )
        val store = ReleaseFormStore("octo/revue", editing = null, client(transport))
        store.loadBranches()
        assertEquals(listOf("main", "develop"), store.state.value.branches)
        store.loadBranches()
        assertEquals(emptyList(), store.state.value.branches)
        // No branch chosen: GitHub makes the tag from the default one.
        store.save("v1", null, "", "", draft = false, prerelease = false)
        assertFalse("target_commitish" in transport.requests.last().json)
    }

    @Test
    fun aChangeIsSentToTheReleaseAndARefusalStaysInTheForm() = runTest {
        val transport = StubTransport.sequences(
            "/repos/octo/revue/releases/5" to listOf(
                Reply(body = release(5, "v1.2.0")),
                Reply(status = 422, body = """{"message": "Validation Failed", "errors": [{"code": "already_exists", "field": "tag_name"}]}"""),
            ),
        )
        val store = ReleaseFormStore("octo/revue", editing = decoded(release(5, "v1.2.0")), client(transport))
        assertFalse(store.isNewTag("v9"))
        assertEquals(5, store.save("v1.2.0", "main", "New title", "Body", draft = false, prerelease = false)?.id)
        assertEquals("PATCH", transport.requests.last().method)
        assertFalse("target_commitish" in transport.requests.last().json)

        assertNull(store.save("v1.2.0", "main", "New title", "Body", draft = false, prerelease = false))
        assertIs<GitHubError>(store.state.value.error)
        assertFalse(store.state.value.isSending)
        store.clearError()
        assertNull(store.state.value.error)
    }

    @Test
    fun aDraftIsPublishedFilesComeAndGoAndTheReleaseIsDeleted() = runTest {
        val asset = """[{"id": 31, "name": "Revue.apk", "size": 4, "browser_download_url": "https://github.com/a"}]"""
        val transport = StubTransport.sequences(
            "/repos/octo/revue/releases/5" to listOf(
                Reply(body = release(5, "v1.2.0", draft = true)), Reply(body = release(5, "v1.2.0")),
                Reply(body = release(5, "v1.2.0", assets = asset)), Reply(status = 204, body = ""),
            ),
            "/repos/octo/revue/actions/runs" to listOf(Reply(body = """{"workflow_runs": []}""")),
            "/repos/octo/revue/releases/5/assets" to listOf(Reply(status = 201, body = """{"id": 31, "name": "Revue.apk", "size": 4}""")),
            "/repos/octo/revue/releases/assets/31" to listOf(Reply(bytes = byteArrayOf(1, 2, 3, 4))),
        )
        val store = ReleaseStore("octo/revue", 5, client(transport))
        store.load()
        // A draft starts nothing, so nothing is asked about its workflows.
        assertEquals(Loadable.Idle, store.state.value.checks)

        store.publish()
        val published = transport.requests.first { it.method == "PATCH" }
        assertEquals("false", published.json["draft"].toString())
        assertEquals("v1.2.0", published.json.text("tag_name"))
        assertEquals(false, store.state.value.release.valueOrNull?.draft)
        assertEquals(emptyList(), store.state.value.checks.valueOrNull)

        store.attach(byteArrayOf(1, 2, 3, 4), "Revue.apk", "application/vnd.android.package-archive")
        val upload = transport.requests.first { it.path.endsWith("/assets") }
        assertEquals("https://uploads.github.com/repos/octo/revue/releases/5/assets", upload.url)
        assertEquals("Revue.apk", upload.queryValue("name"))
        assertEquals("application/vnd.android.package-archive", upload.headers["Content-Type"])
        assertContentEquals(byteArrayOf(1, 2, 3, 4), upload.bytes)
        val attached = store.state.value.release.valueOrNull!!.assets.single()
        assertEquals("Revue.apk", attached.name)

        assertContentEquals(byteArrayOf(1, 2, 3, 4), store.bytes(attached))
        val download = transport.requests.last()
        assertEquals("application/octet-stream", download.headers["Accept"])
        assertTrue(download.wantsBytes)
        // A file too large for a phone is not asked for.
        assertNull(store.bytes(attached.copy(size = ReleaseRules.ASSET_LIMIT + 1)))
        assertEquals(download, transport.requests.last())

        store.delete()
        assertEquals("DELETE", transport.requests.last().method)
        assertTrue(store.state.value.isDeleted)
    }

    @Test
    fun aRefusedChangeLeavesTheReleaseAsItWas() = runTest {
        val transport = StubTransport.sequences(
            "/repos/octo/revue/releases/5" to listOf(Reply(body = release(5, "v1.2.0", draft = true)), Reply(status = 403, body = """{"message": "Must have admin rights"}""")),
            "/repos/octo/revue/releases/5/assets" to listOf(Reply(status = 422, body = """{"message": "Validation Failed", "errors": [{"code": "already_exists", "field": "name"}]}""")),
        )
        val store = ReleaseStore("octo/revue", 5, client(transport))
        store.load()
        store.delete()
        assertFalse(store.state.value.isDeleted)
        assertIs<GitHubError>(store.state.value.actionError)
        store.attach(byteArrayOf(1), "Revue.apk", "application/octet-stream")
        assertIs<GitHubError>(store.state.value.actionError)
        assertEquals(true, store.state.value.release.valueOrNull?.draft)

        val missing = ReleaseStore("octo/revue", 6, client(StubTransport.replies("/repos/octo/revue/releases/6" to Reply(status = 404, body = "{}"))))
        missing.load()
        assertIs<Loadable.Failed>(missing.state.value.release)
    }

    @Test
    fun theJobsOfAReleaseAreReadAgainOnlyWhileOneRuns() = runTest {
        fun runs(status: String, conclusion: String?) = Reply(body = """{"workflow_runs": [{"id": 90, "name": "Release", "head_branch": "v1", "status": "$status", "conclusion": ${conclusion?.let { "\"$it\"" }}}]}""")
        val transport = StubTransport.sequences(
            "/repos/octo/revue/releases/1" to listOf(Reply(body = release(1, "v1"))),
            "/repos/octo/revue/actions/runs" to listOf(runs("in_progress", null), runs("completed", "success")),
            "/repos/octo/revue/actions/runs/90/jobs" to listOf(Reply(body = """{"jobs": []}""")),
        )
        val store = ReleaseStore("octo/revue", 1, client(transport))
        store.load()
        assertEquals(listOf(CheckState.PENDING), store.state.value.checks.valueOrNull?.map { it.state })
        store.refreshRunningChecks()
        assertEquals(listOf(CheckState.SUCCESS), store.state.value.checks.valueOrNull?.map { it.state })
        val before = transport.requests.size
        store.refreshRunningChecks()
        assertEquals(before, transport.requests.size)
    }

    @Test
    fun theTokenIsNotSentToAnUploadHostThatIsNotGitHubs() = runTest {
        val transport = StubTransport.replies("/repos/octo/revue/releases/5/assets" to Reply(status = 201, body = """{"id": 31, "name": "a", "size": 1}"""))
        for (address in listOf("https://uploads.example.com/repos/octo/revue/releases/5/assets{?name,label}", "http://uploads.github.com/repos/octo/revue/releases/5/assets", "https://uploads.github.com.evil.io/x", "")) {
            assertFailsWith<GitHubError> { client(transport).uploadAsset(byteArrayOf(1), "a", "text/plain", decoded(release(5, "v1", upload = address))) }
        }
        assertFailsWith<GitHubError> { client(transport).uploadAsset(byteArrayOf(1), "a", "text/plain", decoded(release(5, "v1")).copy(uploadUrl = null)) }
        assertTrue(transport.requests.isEmpty())

        // A GitHub Enterprise server takes uploads on its own host.
        val enterprise = client(transport, "https://github.example.com/api/v3")
        enterprise.uploadAsset(byteArrayOf(1), "a", "text/plain", decoded(release(5, "v1", upload = "https://github.example.com/repos/octo/revue/releases/5/assets{?name}")))
        assertEquals("https://github.example.com/repos/octo/revue/releases/5/assets", transport.requests.single().url)
    }

    @Test
    fun aFileThatIsRefusedCarriesTheReason() = runTest {
        val transport = StubTransport.replies("/repos/octo/revue/releases/assets/31" to Reply(status = 404, body = """{"message": "Not Found"}"""))
        assertFailsWith<GitHubError> { client(transport).assetBytes(31, "octo/revue") }
        // An answer without the file is not an empty file.
        val empty = StubTransport.replies("/repos/octo/revue/releases/assets/31" to Reply(body = ""))
        assertFailsWith<GitHubError> { client(empty).assetBytes(31, "octo/revue") }
    }
}
