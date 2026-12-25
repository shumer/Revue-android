package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class RepositoryStoresTest {
    private val account = Account("id-1", "octo", apiBaseUrl = "https://api.github.com", tokenKind = TokenKind.CLASSIC)
    private fun client(transport: StubTransport) = GitHubClient(token = "t", transport = transport)

    @Test
    fun ownersAreTheUserThenTheOrganizationsAndTheChoiceIsRemembered() = runTest {
        val transport = StubTransport.replies(
            "/user/orgs" to Reply(body = """[{"login": "zeta"}, {"login": "Acme", "avatar_url": "https://a/acme"}]"""),
            "/user/repos" to Reply(body = "[${repositoryJson(1, "revue")}]"),
            "/orgs/Acme/repos" to Reply(body = "[${repositoryJson(2, "site", "Acme")}]"),
            "/search/repositories" to Reply(body = """{"total_count": 1, "items": [${repositoryJson(3, "found", "Acme")}]}"""),
        )
        val file = MemoryFile()
        val store = RepositoryListStore(account, client(transport), PreferencesFile(file))
        assertEquals(listOf("octo"), store.state.value.scopes.map { it.login })
        store.open()
        assertEquals(listOf("octo", "Acme", "zeta"), store.state.value.scopes.map { it.login })
        assertEquals(listOf("My repositories", "Acme", "zeta"), store.state.value.scopes.map { it.title })
        // Nobody chose yet, so the first organization is on screen, not the user's own repositories.
        assertEquals("Acme", store.state.value.selectedScope.login)
        assertEquals(listOf("site"), store.list.state.value.items.map { it.name })

        store.select(store.state.value.scopes[0])
        assertEquals(listOf("revue"), store.list.state.value.items.map { it.name })
        store.select(store.state.value.scopes[1])
        assertEquals(listOf("site"), store.list.state.value.items.map { it.name })
        store.search(" fou ")
        assertEquals(listOf("found"), store.list.state.value.items.map { it.name })
        assertEquals("fou in:name fork:true org:Acme", transport.requests.last().queryValue("q"))
        val asked = transport.requests.size
        store.search("fou")
        store.select(store.state.value.selectedScope)
        assertEquals(asked, transport.requests.size)
        store.search("")
        assertEquals(listOf("site"), store.list.state.value.items.map { it.name })

        // A new store of the same account starts with the remembered owner, known by its login alone.
        val again = RepositoryListStore(account, client(transport), PreferencesFile(file))
        assertEquals("Acme" to RepositoryScope.Kind.ORGANIZATION, again.state.value.selectedScope.let { it.login to it.kind })
        again.loadScopes()
        assertEquals("https://a/acme", again.state.value.selectedScope.avatarUrl)
    }

    @Test
    fun organizationsThatFailLeaveTheUserAndStarsAreKeptPerAccount() = runTest {
        val transport = StubTransport.replies("/user/orgs" to Reply(status = 403, body = """{"message": "Forbidden"}"""))
        val file = MemoryFile()
        val preferences = PreferencesFile(file)
        val store = RepositoryListStore(account, client(transport), preferences)
        store.loadScopes()
        assertEquals(listOf("octo"), store.state.value.scopes.map { it.login })

        val repository = GitHubClient.json.decodeFromString(Repository.serializer(), repositoryJson(1, "revue"))
        assertFalse(store.isStarred(repository))
        store.toggleStar(repository)
        assertTrue(store.isStarred(repository))
        assertEquals(listOf("revue"), RepositoryListStore(account, client(transport), PreferencesFile(file)).state.value.starred.map { it.name })
        assertTrue(RepositoryListStore(account.copy(id = "id-2"), client(transport), PreferencesFile(file)).state.value.starred.isEmpty())
        store.toggleStar(repository)
        assertFalse(store.isStarred(repository))

        preferences.forget(account.id)
        assertEquals(AccountPreferences(), PreferencesFile(file).of(account.id))
        // A file that cannot be read starts empty instead of failing the app.
        assertEquals(AccountPreferences(), PreferencesFile(MemoryFile("not json")).of(account.id))
    }

    private val treeJson = """{"sha": "t", "truncated": true, "tree": [
        {"path": "README.md", "type": "blob", "size": 6}, {"path": "src", "type": "tree"},
        {"path": "src/a.kt", "type": "blob", "size": 6}, {"path": "big.bin", "type": "blob", "size": 2000000}]}"""
    private val hello = """{"size": 6, "encoding": "base64", "content": "SGVsbG8K"}"""

    @Test
    fun theBrowserLoadsTheDefaultBranchOpensFilesAndFollowsABranch() = runTest {
        val transport = StubTransport.sequences(
            "/repos/octo/revue" to listOf(Reply(body = repositoryJson(1, "revue"))),
            "/repos/octo/revue/git/trees/trunk" to listOf(Reply(body = treeJson)),
            "/repos/octo/revue/git/trees/feature/x" to listOf(Reply(body = """{"tree": [{"path": "README.md", "type": "blob", "size": 6}]}""")),
            "/repos/octo/revue/contents/src/a.kt" to listOf(Reply(body = hello)),
            "/repos/octo/revue/contents/README.md" to listOf(Reply(body = hello)),
            "/repos/octo/revue/branches" to listOf(Reply(body = """[{"name": "trunk"}, {"name": "feature/x"}]""")),
            "/graphql" to listOf(Reply(body = """{"data": {"repository": {"object": {"blame": {"ranges": []}}}}}""")),
            "/repos/octo/revue/commits" to listOf(Reply(body = "[]")),
        )
        val browser = RepositoryBrowser("octo/revue", client(transport))
        browser.load()
        assertEquals("trunk", browser.state.value.ref)
        assertTrue(browser.state.value.tree.valueOrNull!!.isTruncated)
        // The README at the top is read with the tree, to be shown under the list.
        assertEquals("Hello\n", browser.state.value.readme.valueOrNull)
        assertNull(browser.webUrl("src/a.kt")?.takeIf { "blob/trunk/src/a.kt" !in it })
        assertEquals("https://github.com/octo/revue", browser.webUrl(null))

        browser.open("big.bin")
        assertEquals(FileContent.TooLarge(2000000), browser.state.value.file.valueOrNull)
        browser.open("src")
        assertIs<Loadable.Idle>(browser.state.value.file)
        browser.loadBlame()
        assertIs<Loadable.Idle>(browser.state.value.blame)

        browser.open("src/a.kt")
        assertEquals(FileContent.Text("Hello\n"), browser.state.value.file.valueOrNull)
        browser.loadBlame()
        assertEquals(listOf("Hello"), browser.state.value.blame.valueOrNull?.map { it.text })

        browser.loadBranches()
        assertEquals(listOf("trunk", "feature/x"), browser.state.value.branches.map { it.name })
        // The open file is not on the other branch, so it is closed.
        browser.select("feature/x")
        assertNull(browser.state.value.filePath)
        assertFalse(browser.state.value.tree.valueOrNull!!.isTruncated)
        browser.open("README.md")
        assertEquals("feature/x", transport.requests.last().queryValue("ref"))

        browser.history("README.md").reload()
        assertEquals("feature/x" to "README.md", transport.requests.last().let { it.queryValue("sha") to it.queryValue("path") })
        browser.open(null)
        assertNull(browser.state.value.filePath)
    }

    @Test
    fun aRepositoryATreeAndAFileFailOnTheirOwn() = runTest {
        val missing = Reply(status = 404, body = """{"message": "Not Found"}""")
        val gone = RepositoryBrowser("octo/revue", client(StubTransport.replies("/repos/octo/revue" to missing)))
        gone.load()
        assertIs<Loadable.Failed>(gone.state.value.repository)
        assertIs<Loadable.Idle>(gone.state.value.tree)

        val transport = StubTransport.sequences(
            "/repos/octo/revue" to listOf(Reply(body = repositoryJson(1, "revue"))),
            "/repos/octo/revue/git/trees/trunk" to listOf(missing, Reply(body = treeJson)),
            "/repos/octo/revue/contents/README.md" to listOf(Reply(status = 500, body = "{}")),
            "/repos/octo/revue/branches" to listOf(missing),
        )
        val browser = RepositoryBrowser("octo/revue", client(transport))
        browser.load()
        assertIs<Loadable.Failed>(browser.state.value.tree)
        browser.loadBranches()
        assertTrue(browser.state.value.branches.isEmpty())
        browser.loadTree()
        // A README that cannot be read does not take the list of files with it.
        assertIs<Loadable.Failed>(browser.state.value.readme)
        browser.open("README.md")
        assertIs<Loadable.Failed>(browser.state.value.file)
        assertIs<Loadable.Loaded<*>>(browser.state.value.tree)
    }

    @Test
    fun aChosenOwnerIsKeptAndWithoutOrganizationsTheUserStays() = runTest {
        val transport = StubTransport.replies(
            "/user/orgs" to Reply(body = """[{"login": "Acme"}]"""),
            "/user/repos" to Reply(body = "[${repositoryJson(1, "revue")}]"),
        )
        val file = MemoryFile()
        PreferencesFile(file).update(account.id) { it.copy(scopeLogin = "octo") }
        val chosen = RepositoryListStore(account, client(transport), PreferencesFile(file))
        chosen.open()
        assertEquals("octo", chosen.state.value.selectedScope.login)
        assertEquals(listOf("revue"), chosen.list.state.value.items.map { it.name })

        val alone = RepositoryListStore(account, client(StubTransport.replies("/user/orgs" to Reply(body = "[]"), "/user/repos" to Reply(body = "[]"))), PreferencesFile(MemoryFile()))
        alone.open()
        assertEquals(RepositoryScope.Kind.USER, alone.state.value.selectedScope.kind)
        assertTrue(alone.list.state.value.items.isEmpty())
    }

    @Test
    fun aStarredRepositoryIsListedOnceAndAStarredForkLearnsItsOriginal() = runTest {
        fun fork(parent: String = "") = repositoryJson(5, "site", extra = """, "fork": true$parent""")
        val transport = StubTransport.sequences(
            "/repos/octo/site" to listOf(Reply(status = 500, body = """{"message": "Boom"}"""), Reply(body = fork(""", "parent": ${repositoryJson(9, "site", "Acme")}"""))),
        )
        val file = MemoryFile()
        val store = RepositoryListStore(account, client(transport), PreferencesFile(file))
        val starred = GitHubClient.json.decodeFromString(Repository.serializer(), fork())
        val other = GitHubClient.json.decodeFromString(Repository.serializer(), repositoryJson(6, "tools"))
        assertTrue(starred.fork)
        assertNull(other.forkNote)
        assertEquals(listOf(5L, 6L), store.state.value.listed(listOf(starred, other)).map { it.id })
        store.toggleStar(starred)
        assertEquals(listOf(6L), store.state.value.listed(listOf(starred, other)).map { it.id })
        assertEquals(listOf(5L, 6L), store.state.value.copy(search = "s").listed(listOf(starred, other)).map { it.id })

        // The first look fails and the row keeps saying "fork"; the next one finds the original and keeps it.
        store.completeStars()
        assertEquals("fork", store.state.value.starred.single().forkNote)
        store.completeStars()
        assertEquals("fork of Acme/site", store.state.value.starred.single().forkNote)
        assertEquals("fork of Acme/site", RepositoryListStore(account, client(transport), PreferencesFile(file)).state.value.starred.single().forkNote)
        val asked = transport.requests.size
        store.completeStars()
        assertEquals(asked, transport.requests.size)
    }
}
