package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

fun repositoryJson(id: Int, name: String, owner: String = "octo", extra: String = "") =
    """{"id": $id, "name": "$name", "full_name": "$owner/$name", "owner": {"login": "$owner"}, "private": true, "default_branch": "trunk",
        "pushed_at": "2026-12-01T10:00:00Z", "html_url": "https://github.com/$owner/$name"$extra}"""

class RepositoriesTest {
    private fun client(transport: StubTransport) = GitHubClient(token = "t", transport = transport)
    private val user = RepositoryScope(RepositoryScope.Kind.USER, "octo")
    private val org = RepositoryScope(RepositoryScope.Kind.ORGANIZATION, "acme")

    @Test
    fun listsRepositoriesOfTheUserAndOfAnOrganization() = runTest {
        val transport = StubTransport.replies(
            "/user/repos" to Reply(body = "[${repositoryJson(1, "revue")}]"),
            "/orgs/acme/repos" to Reply(body = "[${repositoryJson(2, "site", "acme")}]"),
        )
        val mine = client(transport).repositories(user, page = 2)
        assertEquals("trunk", mine.items.single().defaultBranch)
        assertTrue(mine.items.single().isPrivate)
        assertEquals(listOf("pushed", "owner", "2", "30"), listOf("sort", "affiliation", "page", "per_page").map { transport.requests[0].queryValue(it) })
        assertEquals("acme/site", client(transport).repositories(org, page = 1).items.single().fullName)
        assertNull(transport.requests[1].queryValue("affiliation"))
    }

    @Test
    fun searchRunsOnGitHubAndLeavesOutOwnersThatDoNotFit() = runTest {
        val transport = StubTransport.replies("/search/repositories" to Reply(body = """{"total_count": 1, "items": [${repositoryJson(1, "revue")}]}"""))
        client(transport).searchRepositories(listOf(user, org), "rev", page = 1)
        assertEquals("rev in:name fork:true user:octo org:acme", transport.requests.single().queryValue("q"))

        val many = (1..40).map { RepositoryScope(RepositoryScope.Kind.ORGANIZATION, "organization-number-$it") }
        client(transport).searchRepositories(many, "rev", page = 1)
        val query = transport.requests.last().queryValue("q")!!
        assertTrue(query.length <= 256 && query.endsWith("org:organization-number-9") && "organization-number-1 " in query)
    }

    @Test
    fun aRepositoryThatDoesNotDecodeIsAnErrorAndAForkNamesItsParent() = runTest {
        val transport = StubTransport.sequences(
            "/repos/octo/revue" to listOf(
                Reply(body = repositoryJson(1, "revue", extra = """, "fork": true, "parent": {"full_name": "up/revue", "default_branch": "main"}""")),
                Reply(body = """{"id": 1}"""),
                Reply(status = 404, body = """{"message": "Not Found"}"""),
            ),
        )
        assertEquals("up/revue", client(transport).repository("octo/revue").parent?.fullName)
        assertFailsWith<Exception> { client(transport).repository("octo/revue") }
        assertEquals(GitHubError.Http(404, "Not Found"), assertFailsWith<GitHubError> { client(transport).repository("octo/revue") })
    }

    @Test
    fun readsAFileFromBase64AndRefusesWhatIsNotOne() = runTest {
        val transport = StubTransport.sequences(
            "/repos/octo/revue/contents/docs/a%20b%23.md" to listOf(
                // "Hello\n", broken into lines the way GitHub sends it.
                Reply(body = """{"size": 6, "encoding": "base64", "content": "SGVs\nbG8K\n"}"""),
                Reply(body = """{"size": 2000000, "encoding": "none", "content": ""}"""),
                Reply(body = """{"size": 6, "encoding": "base64", "content": "A"}"""),
            ),
        )
        assertEquals("Hello\n", client(transport).fileBytes("octo/revue", "docs/a b#.md", "main").decodeToString())
        assertEquals("main", transport.requests.single().queryValue("ref"))
        assertFailsWith<GitHubError.InvalidResponse> { client(transport).fileBytes("octo/revue", "docs/a b#.md", "main") }
        assertFailsWith<GitHubError.InvalidResponse> { client(transport).fileBytes("octo/revue", "docs/a b#.md", "main") }
        assertEquals("feature/x%2B1", encodedPath("feature/x+1"))
    }

    @Test
    fun historyOfABranchAndOfAFileAndOneCommit() = runTest {
        val commit = """{"sha": "abc", "commit": {"message": "Fix it\n\nBecause.\n", "author": {"name": "A", "date": "2026-12-01T10:00:00Z"}}, "author": null, "html_url": "https://github.com/c/abc""""
        val transport = StubTransport.replies(
            "/repos/octo/revue/commits" to Reply(body = "[$commit}]"),
            "/repos/octo/revue/commits/abc" to Reply(body = """$commit, "stats": {"additions": 2, "deletions": 1}, "parents": [{"sha": "p1"}, {"sha": "p2"}],
                "files": [{"filename": "a.kt", "status": "modified", "additions": 2, "deletions": 1, "patch": "@@ -1 +1,2 @@\n-a\n+b\n+c"}]}"""),
        )
        client(transport).commits("octo/revue", "main", page = 1)
        assertEquals("main" to null, transport.requests[0].queryValue("sha") to transport.requests[0].queryValue("path"))
        client(transport).commits("octo/revue", "main", "src/a.kt", page = 3)
        assertEquals("src/a.kt" to "3", transport.requests[1].queryValue("path") to transport.requests[1].queryValue("page"))

        val store = CommitStore(CommitRef("octo/revue", "abc"), client(transport))
        store.load()
        val detail = store.state.value.commit.valueOrNull!!
        assertEquals(listOf("Fix it", "Because."), listOf(detail.title, detail.body))
        assertTrue(detail.isMerge)
        assertEquals(4, store.state.value.files.single().lines.size)
        assertFalse(store.state.value.filesTruncated)
    }

    @Test
    fun aCommitThatFailsSaysWhy() = runTest {
        val store = CommitStore(CommitRef("octo/revue", "abc"), client(StubTransport.replies("/repos/octo/revue/commits/abc" to Reply(status = 404, body = "{}"))))
        store.load()
        assertIs<Loadable.Failed>(store.state.value.commit)
    }

    private fun entries(vararg paths: String) = paths.map { path ->
        when {
            path.endsWith("/") -> GitTree.Entry(path.dropLast(1), "tree")
            path.endsWith("@") -> GitTree.Entry(path.dropLast(1), "commit")
            else -> GitTree.Entry(path, "blob", size = 10)
        }
    }

    @Test
    fun theTreeIsNestedWithFoldersFirstAndFoundByPath() {
        val nodes = FileTree.build(entries("b.txt", "src/", "src/z.kt", "src/App.kt", "README.md", "vendor@", "src/ui/", "src/ui/Row.kt"))
        assertEquals(listOf("src", "b.txt", "README.md", "vendor"), nodes.map { it.name })
        assertEquals(listOf("ui", "App.kt", "z.kt"), FileTree.children("src", nodes)?.map { it.name })
        assertEquals(nodes, FileTree.children("", nodes))
        assertNull(FileTree.children("b.txt", nodes))
        assertNull(FileTree.children("nope", nodes))
        assertEquals(FileNode.Kind.SUBMODULE, FileTree.node("vendor", nodes)?.kind)
        assertEquals("src/ui/Row.kt", FileTree.node("src/ui/Row.kt", nodes)?.path)
        assertEquals("README.md", FileTree.readme(nodes)?.path)
        assertNull(FileTree.readme(FileTree.build(entries("src/", "src/README.md"))))
        assertTrue(FileTree.build(emptyList()).isEmpty())
    }

    @Test
    fun filteringFindsEveryWordInThePathNamesFirstAndStopsAtTheLimit() {
        val nodes = FileTree.build(entries("src/", "src/row/", "src/row/List.kt", "src/RowView.kt", "docs/", "docs/row.md", "src/Other.kt"))
        assertEquals(listOf("docs/row.md", "src/RowView.kt", "src/row/List.kt"), FileTree.files("ROW", nodes).map { it.path })
        assertEquals(listOf("src/RowView.kt"), FileTree.files("src view", nodes).map { it.path })
        assertTrue(FileTree.files("  ", nodes).isEmpty() && FileTree.files("zzz", nodes).isEmpty())
        assertEquals(1, FileTree.files("row", nodes, limit = 1).size)
    }

    @Test
    fun contentIsTextAnImageOrBinary() {
        assertEquals(FileContent.Text("héllo"), FileContent.classify("héllo".encodeToByteArray(), "a.txt"))
        assertIs<FileContent.Image>(FileContent.classify(byteArrayOf(1, 2), "Logo.PNG"))
        assertEquals(FileContent.Binary, FileContent.classify(byteArrayOf(65, 0, 66), "a.bin"))
        assertEquals(FileContent.Binary, FileContent.classify(byteArrayOf(0xC3.toByte(), 0x28), "a.txt"))
        assertEquals(FileContent.Text(""), FileContent.classify(ByteArray(0), "empty"))
        assertTrue(FileContent.isViewable(null) && FileContent.isViewable(FileContent.SIZE_LIMIT) && !FileContent.isViewable(FileContent.SIZE_LIMIT + 1))
        assertTrue(FileContent.isMarkdown("docs/README.MD") && !FileContent.isMarkdown("md"))
    }

    @Test
    fun blameIsReadThroughGraphQLAndLaidOverTheLines() = runTest {
        fun range(first: Int, last: Int, oid: String, author: String) =
            """{"startingLine": $first, "endingLine": $last, "commit": {"oid": "$oid", "messageHeadline": "Change $oid", "committedDate": "2026-12-01T10:00:00Z", "author": $author}}"""
        val transport = StubTransport.sequences(
            "/graphql" to listOf(
                Reply(body = """{"data": {"repository": {"object": {"blame": {"ranges": [${range(1, 2, "a", """{"name": "Ann", "user": {"login": "ann"}}""")}, ${range(3, 9, "b", """{"name": "Bob", "user": null}""")}, ${range(0, 0, "c", "null")}]}}}}}"""),
                Reply(body = """{"data": {"repository": {"object": {}}}}"""),
            ),
        )
        val ranges = client(transport).blame("octo/revue", "main", "a.kt")
        assertEquals(listOf("ann", "Bob", "Unknown"), ranges.map { it.commit.authorName })
        val rows = BlameLayout.rows("one\ntwo\nthree\nfour\n", ranges)
        assertEquals(listOf("a", "a", "b", "b"), rows.map { it.commit?.oid })
        assertEquals(listOf(true, false, true, false), rows.map { it.startsRange })
        assertEquals(listOf(1, 2, 3, 4), rows.map { it.number })
        assertEquals(GitHubError.Http(404, null), assertFailsWith<GitHubError> { client(transport).blame("octo/revue", "main", "a.kt") })

        assertEquals(listOf(""), BlameLayout.lines(""))
        assertEquals(listOf("a", ""), BlameLayout.lines("a\n\n"))
        assertNull(BlameLayout.rows("x", emptyList()).single().commit)
    }

    @Test
    fun quickOpenReadsAPullRequestFromANameOrAnAddress() {
        assertEquals(PullRequestRef("octo/revue", 12), QuickOpen.pullRequest(" octo/revue#12 "))
        assertEquals(PullRequestRef("octo/revue", 12), QuickOpen.pullRequest("https://github.com/octo/revue/pull/12/files?w=1"))
        for (text in listOf("", "revue", "#12", "octo/revue#", "octo/revue#0", "octo/revue#x", "a/b/c#1", "o cto/revue#1", "https://github.com/octo/revue/issues/12", "https://github.com/octo/revue")) {
            assertNull(QuickOpen.pullRequest(text), text)
        }
    }
}
