package com.shumer.revue

import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class Account(
    val id: String,
    val login: String,
    val name: String? = null,
    val avatarUrl: String? = null,
    val apiBaseUrl: String,
    val tokenKind: TokenKind,
)

@Serializable
data class AccountSnapshot(val accounts: List<Account> = emptyList(), val selectedId: String? = null) {
    val selected: Account? get() = accounts.firstOrNull { it.id == selectedId }
}

/** Stores one token per account. Tokens never go into the accounts file. */
interface TokenVault {
    fun token(accountId: String): String?
    fun store(token: String, accountId: String)
    fun removeToken(accountId: String)
}

/** The place the account list is kept: a file on a device, memory in a test. */
interface TextFile {
    /** Null when nothing was written yet. */
    fun read(): String?
    fun write(text: String)
}

sealed class AccountStoreError : Exception() {
    data object MissingToken : AccountStoreError()
}

/** Not thread-safe: like every store, it is used from the main thread only. */
class AccountStore(
    private val file: TextFile,
    private val vault: TokenVault,
    private val makeClient: (baseUrl: String, token: String) -> GitHubClient,
) {
    private val snapshot = MutableStateFlow(AccountSnapshot())
    val state: StateFlow<AccountSnapshot> = snapshot.asStateFlow()

    /** Set when the saved account list could not be read at launch. */
    var loadError: Throwable? = null
        private set

    /** One client per account, so its response cache survives between screens. */
    private val clients = mutableMapOf<String, GitHubClient>()

    init {
        try {
            file.read()?.let { text ->
                val saved = json.decodeFromString(AccountSnapshot.serializer(), text)
                snapshot.value = saved.copy(selectedId = saved.selected?.id ?: saved.accounts.firstOrNull()?.id)
            }
        } catch (e: Exception) {
            // An unreadable file is shown at launch; the app then starts with no accounts.
            loadError = e
        }
    }

    suspend fun inspect(token: String, baseUrl: String): TokenReport {
        val normalized = token.trim()
        return TokenInspector.inspect(normalized, makeClient(baseUrl, normalized))
    }

    /** Saves an inspected token. A second token for the same user and host replaces the first. */
    fun add(token: String, baseUrl: String, report: TokenReport): Account {
        val accounts = snapshot.value.accounts
        val existing = accounts.firstOrNull { it.login == report.user.login && it.apiBaseUrl == baseUrl }
        val account = Account(
            id = existing?.id ?: Uuid.random().toString(),
            login = report.user.login,
            name = report.user.name,
            avatarUrl = report.user.avatarUrl,
            apiBaseUrl = baseUrl,
            tokenKind = report.kind,
        )
        vault.store(token.trim(), account.id)
        clients.remove(account.id)
        val updated = if (existing == null) accounts + account else accounts.map { if (it.id == account.id) account else it }
        persist(AccountSnapshot(updated, account.id))
        return account
    }

    fun remove(id: String) {
        vault.removeToken(id)
        clients.remove(id)
        val current = snapshot.value
        val accounts = current.accounts.filter { it.id != id }
        persist(AccountSnapshot(accounts, if (current.selectedId == id) accounts.firstOrNull()?.id else current.selectedId))
    }

    fun select(id: String) {
        val current = snapshot.value
        if (id == current.selectedId || current.accounts.none { it.id == id }) return
        persist(current.copy(selectedId = id))
    }

    fun client(account: Account): GitHubClient = clients.getOrPut(account.id) {
        makeClient(account.apiBaseUrl, vault.token(account.id) ?: throw AccountStoreError.MissingToken)
    }

    private fun persist(next: AccountSnapshot) {
        file.write(json.encodeToString(AccountSnapshot.serializer(), next))
        snapshot.value = next
    }

    private companion object {
        // An accounts file written by a newer version may carry fields this one does not know.
        val json = Json { ignoreUnknownKeys = true }
    }
}

/** The API address typed when adding an account. */
object ApiAddress {
    /**
     * The base URL to use, or null when the text is not one. Empty means github.com.
     * Only https is taken: the token travels in a header and must not cross the network in the clear.
     */
    fun parse(text: String): String? {
        val trimmed = text.trim().trimEnd('/')
        if (trimmed.isEmpty()) return GitHubClient.DEFAULT_BASE_URL
        val host = trimmed.removePrefix("https://").substringBefore("/")
        if (!trimmed.startsWith("https://") || host.isEmpty() || trimmed.any { it.isWhitespace() }) return null
        return trimmed
    }
}
