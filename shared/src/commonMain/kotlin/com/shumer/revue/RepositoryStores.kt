package com.shumer.revue

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** What the app remembers for one account between launches. */
@Serializable
data class AccountPreferences(
    /** Kept in the app, not on GitHub: starring here does not change the stars on GitHub. */
    val starred: List<Repository> = emptyList(),
    /** Login of the owner whose repositories were shown last. */
    val scopeLogin: String? = null,
)

/** The preferences of every account, by account id, in one file. */
class PreferencesFile(private val file: TextFile) {
    private val serializer = MapSerializer(String.serializer(), AccountPreferences.serializer())

    // Losing stars is not worth blocking the app, so an unreadable file starts empty.
    private var all: Map<String, AccountPreferences> = try {
        file.read()?.let { GitHubClient.json.decodeFromString(serializer, it) }.orEmpty()
    } catch (e: Exception) {
        emptyMap()
    }

    fun of(accountId: String): AccountPreferences = all[accountId] ?: AccountPreferences()

    fun update(accountId: String, change: (AccountPreferences) -> AccountPreferences) {
        all = all + (accountId to change(of(accountId)))
        file.write(GitHubClient.json.encodeToString(serializer, all))
    }

    fun forget(accountId: String) {
        all = all - accountId
        file.write(GitHubClient.json.encodeToString(serializer, all))
    }
}

data class RepositoryListState(
    /** The user first, then their organizations. */
    val scopes: List<RepositoryScope>,
    val selectedScope: RepositoryScope,
    val starred: List<Repository> = emptyList(),
    /** What the list is searched for by name; empty shows the most recently pushed. */
    val search: String = "",
) {
    /** The rows under the starred ones: a starred repository is shown once, at the top. A search shows everything it found. */
    fun listed(items: List<Repository>): List<Repository> =
        if (search.isEmpty()) items.filter { item -> starred.none { it.id == item.id } } else items
}

/**
 * The repositories of one account: who owns them, the starred ones, and the list of one owner, paged.
 * An account can see thousands of repositories, so the list is never read whole and search runs on GitHub.
 */
class RepositoryListStore(private val account: Account, private val client: GitHubClient, private val preferences: PreferencesFile) {
    private val user = RepositoryScope(RepositoryScope.Kind.USER, account.login, account.avatarUrl)
    private val current: MutableStateFlow<RepositoryListState>
    val state: StateFlow<RepositoryListState>

    init {
        val stored = preferences.of(account.id)
        // The remembered owner is only a login until the organizations arrive.
        val scope = stored.scopeLogin?.takeIf { it != user.login }?.let { RepositoryScope(RepositoryScope.Kind.ORGANIZATION, it) } ?: user
        current = MutableStateFlow(RepositoryListState(listOf(user), scope, stored.starred))
        state = current.asStateFlow()
    }

    /** The repositories of the selected owner: the most recently pushed, or those GitHub finds by name. */
    val list = PagedStore<Repository>(key = { it.id }) { page ->
        val now = current.value
        if (now.search.isEmpty()) client.repositories(now.selectedScope, page) else client.searchRepositories(listOf(now.selectedScope), now.search, page)
    }

    /**
     * Reads the owners and the first page. Until an owner was chosen the organizations are read first,
     * because they decide whose list it is; afterwards both are read at once.
     */
    suspend fun open() = coroutineScope {
        if (preferences.of(account.id).scopeLogin == null) loadScopes() else launch { loadScopes() }
        launch { completeStars() }
        if (list.state.value.first is Loadable.Idle) list.reload()
    }

    /** Reads the organizations, a few pages at most. The owner menu works with the user alone, so a failure only shortens it. */
    suspend fun loadScopes() {
        val organizations = mutableListOf<RepositoryScope>()
        try {
            for (page in 1..ORGANIZATION_PAGE_LIMIT) {
                val batch = client.organizations(page)
                organizations += batch.items.map { RepositoryScope(RepositoryScope.Kind.ORGANIZATION, it.login, it.avatarUrl) }
                if (!batch.hasNext) break
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Losing this error is right: what was read so far is still offered, and the list itself reports its own failures.
        }
        val scopes = listOf(user) + organizations.sortedBy { it.login.lowercase() }
        // Nobody chose yet: someone with organizations works in them, and their own list holds forks named like the originals.
        val first = scopes.getOrNull(1)?.takeIf { preferences.of(account.id).scopeLogin == null }
        if (first != null) preferences.update(account.id) { it.copy(scopeLogin = first.login) }
        current.update { state -> state.copy(scopes = scopes, selectedScope = first ?: scopes.firstOrNull { it.login == state.selectedScope.login } ?: state.selectedScope) }
    }

    suspend fun select(scope: RepositoryScope) {
        if (scope.login == current.value.selectedScope.login) return
        current.update { it.copy(selectedScope = scope) }
        preferences.update(account.id) { it.copy(scopeLogin = scope.login) }
        list.reload()
    }

    /** Searches the selected owner by name on GitHub. An empty text goes back to the most recently pushed. */
    suspend fun search(text: String) {
        val name = text.trim()
        if (name == current.value.search) return
        current.update { it.copy(search = name) }
        list.reload()
    }

    fun isStarred(repository: Repository): Boolean = current.value.starred.any { it.id == repository.id }

    fun toggleStar(repository: Repository) {
        val starred = current.value.starred.let { all -> if (all.any { it.id == repository.id }) all.filter { it.id != repository.id } else all + repository }
        current.update { it.copy(starred = starred) }
        preferences.update(account.id) { it.copy(starred = starred) }
    }

    /** Finds what the starred forks were made from: a list does not say, one repository does. */
    suspend fun completeStars() {
        for (fork in current.value.starred.filter { it.fork && it.parent == null }) {
            val whole = try {
                client.repository(fork.fullName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Losing this error is right: the row keeps saying "fork" and the next opening tries again.
                continue
            }
            val starred = current.value.starred.map { if (it.id == whole.id) whole else it }
            current.update { it.copy(starred = starred) }
            preferences.update(account.id) { it.copy(starred = starred) }
        }
    }

    companion object {
        /** Stop after this many pages of organizations. */
        const val ORGANIZATION_PAGE_LIMIT = 5
    }
}

object QuickOpen {
    /** A pull request named by the text: "owner/name#12", or the address of its page on GitHub. */
    fun pullRequest(text: String): PullRequestRef? {
        val trimmed = text.trim()
        if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
            // "host/owner/name/pull/12", possibly with "/files" or a query after it.
            val parts = trimmed.substringAfter("://").substringBefore('?').substringBefore('#').split("/").filter { it.isNotEmpty() }
            val number = parts.getOrNull(4)?.let(::positive)
            return if (parts.size >= 5 && parts[3] == "pull" && number != null) PullRequestRef("${parts[1]}/${parts[2]}", number) else null
        }
        val pieces = trimmed.split("#")
        val number = pieces.getOrNull(1)?.let(::positive)
        val path = pieces[0].split("/")
        if (pieces.size != 2 || number == null || path.size != 2 || path.any { it.isEmpty() || ' ' in it }) return null
        return PullRequestRef(pieces[0], number)
    }

    private fun positive(text: String): Int? = text.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.toIntOrNull()?.takeIf { it > 0 }
}

/** The tree of a branch, built once. */
data class RepositoryTree(val nodes: List<FileNode>, val isTruncated: Boolean)

data class BrowserState(
    val repository: Loadable<Repository> = Loadable.Idle,
    /** The branch on screen. Empty until the repository said its default branch. */
    val ref: String = "",
    val branches: List<Branch> = emptyList(),
    val tree: Loadable<RepositoryTree> = Loadable.Idle,
    /** The open file, or null while a folder is looked at. */
    val filePath: String? = null,
    val file: Loadable<FileContent> = Loadable.Idle,
    /** Blame of the open file. Loaded when the blame view asks for it. */
    val blame: Loadable<List<BlameLine>> = Loadable.Idle,
    /** The text of the README at the top of the branch, shown under the list of files. Idle when there is none to show. */
    val readme: Loadable<String> = Loadable.Idle,
)

/** One repository: its branches, the files of the branch on screen and the open file. */
class RepositoryBrowser(val fullName: String, private val client: GitHubClient) {
    private val current = MutableStateFlow(BrowserState())
    val state: StateFlow<BrowserState> = current.asStateFlow()

    private suspend fun <Value> loadable(read: suspend () -> Value): Loadable<Value> = try {
        Loadable.Loaded(read())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Loadable.Failed(e)
    }

    /** The repository, then the tree of its default branch, or of the branch already chosen. */
    suspend fun load() {
        if (current.value.repository.valueOrNull == null) current.update { it.copy(repository = Loadable.Loading) }
        val repository = loadable { client.repository(fullName) }
        current.update { it.copy(repository = repository, ref = it.ref.ifEmpty { repository.valueOrNull?.defaultBranch.orEmpty() }) }
        if (repository is Loadable.Loaded) loadTree()
    }

    suspend fun loadTree() {
        val ref = current.value.ref
        if (ref.isEmpty()) return
        current.update { it.copy(tree = Loadable.Loading, readme = Loadable.Idle) }
        val tree = loadable { client.tree(fullName, ref).let { RepositoryTree(FileTree.build(it.tree), it.truncated) } }
        // The branch changed while this was on its way; the newer load wins.
        if (ref != current.value.ref) return
        current.update { it.copy(tree = tree) }
        // A file that was open and is not on this branch is closed.
        val open = current.value.filePath
        if (open != null && tree.valueOrNull?.let { FileTree.node(open, it.nodes) } == null) current.update { it.copy(filePath = null, file = Loadable.Idle, blame = Loadable.Idle) }
        loadReadme(ref)
    }

    /** Reads the README at the top of the branch, when there is one small enough to show and it is text. */
    private suspend fun loadReadme(ref: String) {
        val node = FileTree.readme(current.value.tree.valueOrNull?.nodes.orEmpty()) ?: return
        if (!FileContent.isViewable(node.size)) return
        current.update { it.copy(readme = Loadable.Loading) }
        val content = loadable { FileContent.classify(client.fileBytes(fullName, node.path, ref), node.path) }
        if (ref != current.value.ref) return
        val readme = when (content) {
            is Loadable.Loaded -> (content.value as? FileContent.Text)?.let { Loadable.Loaded(it.text) } ?: Loadable.Idle
            is Loadable.Failed -> content
            else -> Loadable.Idle
        }
        current.update { it.copy(readme = readme) }
    }

    /** The branch menu is a convenience; the default branch stays usable when this fails. */
    suspend fun loadBranches() {
        val branches = try {
            client.branches(fullName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Losing this error is right: the menu then offers only the branch on screen.
            return
        }
        current.update { it.copy(branches = branches) }
    }

    suspend fun select(ref: String) {
        if (ref == current.value.ref) return
        current.update { it.copy(ref = ref) }
        loadTree()
        current.value.filePath?.let { open(it) }
    }

    /** Opens a file of the tree, or closes the open one with null. */
    suspend fun open(path: String?) {
        current.update { it.copy(filePath = path, file = Loadable.Idle, blame = Loadable.Idle) }
        val node = path?.let { FileTree.node(it, current.value.tree.valueOrNull?.nodes.orEmpty()) }
        if (path == null || node?.kind != FileNode.Kind.FILE) return
        if (!FileContent.isViewable(node.size)) {
            current.update { it.copy(file = Loadable.Loaded(FileContent.TooLarge(node.size ?: 0))) }
            return
        }
        val ref = current.value.ref
        current.update { it.copy(file = Loadable.Loading) }
        val file = loadable { FileContent.classify(client.fileBytes(fullName, path, ref), path) }
        if (path == current.value.filePath && ref == current.value.ref) current.update { it.copy(file = file) }
    }

    /** Loads who last changed each line of the open text file. */
    suspend fun loadBlame() {
        val now = current.value
        val path = now.filePath ?: return
        val text = (now.file.valueOrNull as? FileContent.Text)?.text ?: return
        current.update { it.copy(blame = Loadable.Loading) }
        val blame = loadable { BlameLayout.rows(text, client.blame(fullName, now.ref, path)) }
        if (path == current.value.filePath && now.ref == current.value.ref) current.update { it.copy(blame = blame) }
    }

    /** The history of the branch on screen, or of one file of it. A new store for each, so each keeps its place. */
    fun history(path: String? = null): PagedStore<CommitSummary> {
        val ref = current.value.ref
        return PagedStore(key = { it.sha }) { page -> client.commits(fullName, ref, path, page) }
    }

    /** The page of the open file, or of the repository, on github.com. */
    fun webUrl(path: String?): String? {
        val repository = current.value.repository.valueOrNull ?: return null
        val node = path?.let { FileTree.node(it, current.value.tree.valueOrNull?.nodes.orEmpty()) } ?: return repository.htmlUrl
        val kind = if (node.kind == FileNode.Kind.DIRECTORY) "tree" else "blob"
        return "${repository.htmlUrl}/$kind/${encodedPath(current.value.ref)}/${encodedPath(node.path)}"
    }
}

data class CommitState(val commit: Loadable<CommitDetail> = Loadable.Idle, val files: List<ReviewFile> = emptyList()) {
    /** True when the commit likely changes more files than GitHub sent. */
    val filesTruncated: Boolean get() = files.size >= CommitStore.FILE_LIMIT
}

/** One commit and the diffs of the files it changed. */
class CommitStore(val ref: CommitRef, private val client: GitHubClient) {
    private val current = MutableStateFlow(CommitState())
    val state: StateFlow<CommitState> = current.asStateFlow()

    suspend fun load() {
        if (current.value.commit.valueOrNull == null) current.update { it.copy(commit = Loadable.Loading) }
        try {
            val detail = client.commit(ref)
            current.value = CommitState(Loadable.Loaded(detail), detail.files.orEmpty().map(::ReviewFile))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            current.update { it.copy(commit = Loadable.Failed(e)) }
        }
    }

    companion object {
        /** GitHub sends at most this many files with a commit. */
        const val FILE_LIMIT = 300
    }
}
