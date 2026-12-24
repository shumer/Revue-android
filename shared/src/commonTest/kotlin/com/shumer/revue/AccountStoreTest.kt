package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class MemoryVault : TokenVault {
    private val tokens = mutableMapOf<String, String>()

    override fun token(accountId: String): String? = tokens[accountId]
    override fun store(token: String, accountId: String) { tokens[accountId] = token }
    override fun removeToken(accountId: String) { tokens.remove(accountId) }
}

class MemoryFile(var text: String? = null) : TextFile {
    override fun read(): String? = text
    override fun write(text: String) { this.text = text }
}

class AccountStoreTest {
    private val file = MemoryFile()
    private val vault = MemoryVault()
    private val baseUrl = GitHubClient.DEFAULT_BASE_URL
    private val transport = StubTransport.replies(
        "/user" to Reply(body = """{"id": 1, "login": "octo"}"""),
        "/user/orgs" to Reply(body = "[]"),
    )

    private fun makeStore() = AccountStore(file, vault) { base, token -> GitHubClient(base, token, transport) }

    private fun report(login: String, kind: TokenKind = TokenKind.CLASSIC) =
        TokenReport(User(1, login), kind, scopes = null, missingScopes = emptyList(), sso = SsoStatus.Authorized, expiresAt = null)

    @Test
    fun addsSelectsAndRestoresAccounts() {
        val store = makeStore()
        val first = store.add("  ghp_one\n", baseUrl, report("one"))
        val second = store.add("ghp_two", baseUrl, report("two"))
        assertEquals(second.id, store.state.value.selectedId)
        assertEquals("ghp_one", vault.token(first.id))

        store.select(first.id)
        // An account that does not exist cannot be selected.
        store.select("nobody")
        val restored = makeStore()
        assertEquals(listOf("one", "two"), restored.state.value.accounts.map { it.login })
        assertEquals("one", restored.state.value.selected?.login)
        assertNull(restored.loadError)
    }

    @Test
    fun tokenIsNotWrittenToTheAccountsFile() {
        makeStore().add("ghp_secret", baseUrl, report("one"))
        assertFalse(file.text!!.contains("ghp_secret"))
    }

    @Test
    fun secondTokenForSameUserReplacesTheFirst() {
        val store = makeStore()
        val first = store.add("ghp_old", baseUrl, report("one"))
        val second = store.add("github_pat_new", baseUrl, report("one", TokenKind.FINE_GRAINED))
        assertEquals(first.id, second.id)
        assertEquals(TokenKind.FINE_GRAINED, store.state.value.accounts.single().tokenKind)
        assertEquals("github_pat_new", vault.token(first.id))
        // The same user on another host is another account.
        store.add("ghp_ghe", "https://ghe.example.com/api/v3", report("one"))
        assertEquals(2, store.state.value.accounts.size)
    }

    @Test
    fun removingAccountDeletesTokenAndMovesSelection() {
        val store = makeStore()
        val first = store.add("ghp_one", baseUrl, report("one"))
        val second = store.add("ghp_two", baseUrl, report("two"))
        store.remove(second.id)
        assertNull(vault.token(second.id))
        assertEquals(first.id, store.state.value.selectedId)
        assertFailsWith<AccountStoreError.MissingToken> { store.client(second) }

        store.remove(first.id)
        assertNull(store.state.value.selected)
        assertTrue(makeStore().state.value.accounts.isEmpty())
    }

    @Test
    fun aClientIsMadeOnceAndCarriesTheStoredToken() = runTest {
        val store = makeStore()
        val account = store.add("ghp_one", baseUrl, report("octo"))
        assertTrue(store.client(account) === store.client(account))
        store.client(account).get<User>("user")
        assertEquals("Bearer ghp_one", transport.requests.last().headers["Authorization"])
    }

    @Test
    fun inspectTrimsTheTokenBeforeSendingIt() = runTest {
        val report = makeStore().inspect(" ghp_x \n", baseUrl)
        assertEquals("octo", report.user.login)
        assertEquals(TokenKind.CLASSIC, report.kind)
        assertEquals("Bearer ghp_x", transport.requests.first().headers["Authorization"])
    }

    @Test
    fun anUnreadableAccountsFileIsReportedAndStartsEmpty() {
        file.text = "not json"
        val store = makeStore()
        assertNotNull(store.loadError)
        assertTrue(store.state.value.accounts.isEmpty())
    }

    @Test
    fun apiAddressTakesOnlyHttps() {
        assertEquals(GitHubClient.DEFAULT_BASE_URL, ApiAddress.parse("  "))
        assertEquals("https://ghe.example.com/api/v3", ApiAddress.parse(" https://ghe.example.com/api/v3/ "))
        assertNull(ApiAddress.parse("http://ghe.example.com/api/v3"))
        assertNull(ApiAddress.parse("ghe.example.com"))
        assertNull(ApiAddress.parse("https://"))
        assertNull(ApiAddress.parse("https://ghe example.com"))
    }
}
