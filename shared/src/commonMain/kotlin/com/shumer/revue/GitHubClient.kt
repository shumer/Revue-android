package com.shumer.revue

import kotlin.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.serializer

/**
 * A request ready to send. Deliberately not a data class: a generated `toString` would print the
 * `Authorization` header, and a token must never reach a log or an error message.
 * The query is kept apart from the URL, so the transport is the only place that encodes it.
 */
class HttpRequest(
    val method: String,
    val url: String,
    val query: List<Pair<String, String>>,
    val headers: Map<String, String>,
    val body: String?,
    /** A file being sent, in place of `body`. */
    val bytes: ByteArray? = null,
    /** True when the answer is a file, to be read as bytes and not as text. */
    val wantsBytes: Boolean = false,
) {
    /** The path of the URL, starting with "/". */
    val path: String get() = "/" + url.substringAfter("://").substringAfter("/", "")
}

/** `bytes` is set for a successful answer to a request that asked for a file; `body` is then empty. */
class HttpReply(val status: Int, val headers: ResponseHeaders, val body: String, val bytes: ByteArray? = null)

/** Sends a prepared request and returns the raw answer. */
fun interface HttpTransport {
    suspend fun send(request: HttpRequest): HttpReply
}

sealed class GitHubError : Exception() {
    data object InvalidResponse : GitHubError()
    data object Unauthorized : GitHubError()
    data class SsoRequired(val authorizationUrl: String?) : GitHubError()
    data class RateLimited(val resetAt: Instant?) : GitHubError()
    data class Http(val status: Int, override val message: String?) : GitHubError()

    /** GraphQL answers 200 and reports the failure in the body. */
    data class GraphQL(override val message: String) : GitHubError()

    /** The request never got an answer: no connection, a timeout, an unknown host. */
    data class Network(override val message: String?) : GitHubError()
}

/** Response headers with case-insensitive lookup. */
class ResponseHeaders(fields: Map<String, String>) {
    private val fields = fields.entries.associate { it.key.lowercase() to it.value }

    operator fun get(name: String): String? = fields[name.lowercase()]
}

class GitHubResponse<Value>(val value: Value, val headers: ResponseHeaders)

data class Page<Item>(
    val items: List<Item>,
    val hasNext: Boolean,
    /** The number of pages, when GitHub reported it. */
    val pageCount: Int? = null,
)

/** Bodies kept in memory for conditional requests. One cache belongs to one client, so to one account. */
private class ResponseCache {
    data class Key(val url: String, val query: List<Pair<String, String>>, val accept: String)
    class Entry(val etag: String, val body: String, val headers: ResponseHeaders)

    private val lock = Mutex()
    private val entries = mutableMapOf<Key, Entry>()

    suspend fun entry(key: Key): Entry? = lock.withLock { entries[key] }

    suspend fun store(entry: Entry, key: Key) {
        if (entry.body.length > BODY_LIMIT) return
        lock.withLock {
            // The cache only saves requests, so dropping everything at the limit is safe.
            if (entries.size >= ENTRY_LIMIT) entries.clear()
            entries[key] = entry
        }
    }

    private companion object {
        const val ENTRY_LIMIT = 300
        const val BODY_LIMIT = 2_000_000
    }
}

/** The single entry point for GitHub calls. Screens never build requests themselves. */
class GitHubClient(
    baseUrl: String = DEFAULT_BASE_URL,
    private val token: String?,
    private val transport: HttpTransport,
) {
    val baseUrl: String = baseUrl.trimEnd('/')
    private val cache = ResponseCache()

    suspend fun <Value> get(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        serializer: KSerializer<Value>,
    ): GitHubResponse<Value> {
        val reply = perform(path, query, accept = "application/vnd.github+json")
        return GitHubResponse(json.decodeFromString(serializer, reply.body), reply.headers)
    }

    suspend inline fun <reified Value> get(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
    ): GitHubResponse<Value> = get(path, query, serializer<Value>())

    /** One page of a list endpoint. Pages start at 1. */
    suspend fun <Item> list(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        page: Int = 1,
        perPage: Int = 100,
        itemSerializer: KSerializer<Item>,
    ): Page<Item> {
        val paging = listOf("per_page" to perPage.toString(), "page" to page.toString())
        val response = get(path, query + paging, ListSerializer(itemSerializer))
        val link = response.headers["Link"]
        // The last page carries no "last" link, so there the current page is the count.
        return Page(response.value, hasNextPage(link), lastPage(link) ?: page)
    }

    /** Every page of a list, in order, up to `maxPages` of them. `hasNext` then says that GitHub has more. */
    suspend fun <Item> listAll(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        maxPages: Int = 5,
        itemSerializer: KSerializer<Item>,
    ): Page<Item> {
        val items = mutableListOf<Item>()
        var page = 1
        while (true) {
            val next = list(path, query, page, itemSerializer = itemSerializer)
            items += next.items
            if (!next.hasNext || page >= maxPages) return Page(items, next.hasNext, next.pageCount)
            page += 1
        }
    }

    /** Sends a change to GitHub and decodes the answer. Never cached, never repeated. */
    suspend fun <Value> send(method: String, path: String, body: JsonObject, serializer: KSerializer<Value>): Value =
        json.decodeFromString(serializer, perform(path, emptyList(), accept = "application/vnd.github+json", method = method, body = body.toString()).body)

    /** Sends a change whose answer carries nothing we use, or no body at all (204). */
    suspend fun send(method: String, path: String, body: JsonObject? = null) {
        perform(path, emptyList(), accept = "application/vnd.github+json", method = method, body = body?.toString())
    }

    /** An answer that is text and not JSON, such as the log of a job. */
    suspend fun getText(path: String): String = perform(path, emptyList(), accept = "application/vnd.github+json").body

    /** An answer that is a file. Never cached: a file can be large. */
    suspend fun getBytes(path: String, accept: String): ByteArray =
        perform(path, emptyList(), accept, wantsBytes = true).bytes ?: throw GitHubError.InvalidResponse

    /**
     * Sends a file to an address GitHub gave. The token goes with it, so the address is checked first: it has
     * to be the upload host of this very GitHub, over https. Anything else is refused before a byte is sent.
     */
    suspend fun <Value> upload(
        url: String,
        query: List<Pair<String, String>>,
        bytes: ByteArray,
        contentType: String,
        serializer: KSerializer<Value>,
    ): Value {
        val apiHost = baseUrl.substringAfter("://").substringBefore("/")
        val uploadHost = if (apiHost == "api.github.com") "uploads.github.com" else apiHost
        if (!url.startsWith("https://$uploadHost/")) throw GitHubError.InvalidResponse
        val reply = perform(url.removePrefix("https://$uploadHost/"), query, "application/vnd.github+json", "POST", bytes = bytes, contentType = contentType, base = "https://$uploadHost")
        return json.decodeFromString(serializer, reply.body)
    }

    /** One page of a search endpoint, most recently updated first. */
    suspend fun <Item> search(
        kind: String,
        query: String,
        page: Int,
        perPage: Int = 30,
        itemSerializer: KSerializer<Item>,
    ): Page<Item> {
        val items = listOf("q" to query, "sort" to "updated", "per_page" to perPage.toString(), "page" to page.toString())
        val response = get("search/$kind", items, SearchResult.serializer(itemSerializer))
        // GitHub search never returns more than the first 1000 results.
        val reachable = minOf(response.value.totalCount, 1000)
        return Page(response.value.items, hasNextPage(response.headers["Link"]), maxOf(1, (reachable + perPage - 1) / perPage))
    }

    /** Runs a GraphQL query. Used only where REST has no equivalent. */
    suspend fun <Value> graphQL(query: String, variables: JsonObject, serializer: KSerializer<Value>): Value {
        val body = buildJsonObject {
            put("query", query)
            put("variables", variables)
        }
        val reply = perform("graphql", emptyList(), accept = "application/json", method = "POST", body = body.toString(), base = graphQLBaseUrl)
        val response = json.decodeFromString(GraphQLResponse.serializer(serializer), reply.body)
        response.errors?.firstOrNull()?.let { throw GitHubError.GraphQL(it.message) }
        return response.data ?: throw GitHubError.InvalidResponse
    }

    /** GitHub Enterprise Server keeps REST under "/api/v3" and GraphQL under "/api/graphql". */
    internal val graphQLBaseUrl: String
        get() = if (baseUrl.endsWith("/v3")) baseUrl.removeSuffix("/v3") else baseUrl

    private suspend fun perform(
        path: String,
        query: List<Pair<String, String>>,
        accept: String,
        method: String = "GET",
        body: String? = null,
        base: String = baseUrl,
        bytes: ByteArray? = null,
        contentType: String = "application/json",
        wantsBytes: Boolean = false,
    ): HttpReply {
        val url = "$base/$path"
        val cacheKey = ResponseCache.Key(url, query, accept)
        // Only reads are conditional; a change must always reach GitHub.
        val cached = if (method == "GET" && !wantsBytes) cache.entry(cacheKey) else null
        val headers = buildMap {
            if (body != null || bytes != null) put("Content-Type", contentType)
            if (token != null) put("Authorization", "Bearer $token")
            put("Accept", accept)
            put("X-GitHub-Api-Version", "2022-11-28")
            put("User-Agent", "Revue")
            if (cached != null) put("If-None-Match", cached.etag)
        }

        val reply = transport.send(HttpRequest(method, url, query, headers, body, bytes, wantsBytes))
        // A 304 does not count against the rate limit, so the stored body is reused.
        if (reply.status == 304 && cached != null) return HttpReply(200, cached.headers, cached.body)
        if (reply.status !in 200..299) throw error(reply.status, reply.headers, reply.body)
        val etag = reply.headers["ETag"]
        if (method == "GET" && !wantsBytes && etag != null) cache.store(ResponseCache.Entry(etag, reply.body, reply.headers), cacheKey)
        return reply
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.github.com"

        // GitHub sends far more fields than the app models, and adds new ones.
        internal val json = Json { ignoreUnknownKeys = true }

        /** "owner/name" taken apart, for GraphQL, which wants the two separately. */
        internal fun ownerAndName(repository: String): Pair<String, String> {
            val parts = repository.split("/")
            if (parts.size != 2 || parts.any { it.isEmpty() }) throw GitHubError.InvalidResponse
            return parts[0] to parts[1]
        }

        internal fun hasNextPage(linkHeader: String?): Boolean =
            linkHeader?.split(",")?.any { it.contains("rel=\"next\"") } ?: false

        /** The page number of the rel="last" link. */
        internal fun lastPage(linkHeader: String?): Int? {
            val last = linkHeader?.split(",")?.firstOrNull { it.contains("rel=\"last\"") } ?: return null
            return Regex("[?&]page=(\\d+)").find(last)?.groupValues?.get(1)?.toIntOrNull()
        }

        internal fun error(status: Int, headers: ResponseHeaders, body: String): GitHubError {
            if (status == 401) return GitHubError.Unauthorized
            val sso = SsoHeader.parse(headers["X-GitHub-SSO"])
            if (status == 403 && sso is SsoHeader.Required) return GitHubError.SsoRequired(sso.url)
            if ((status == 403 || status == 429) && headers["X-RateLimit-Remaining"] == "0") {
                return GitHubError.RateLimited(headers["X-RateLimit-Reset"]?.toLongOrNull()?.let(Instant::fromEpochSeconds))
            }
            val message = try {
                json.decodeFromString(ErrorPayload.serializer(), body).message
            } catch (e: SerializationException) {
                // An error page of a proxy is not JSON. The status alone is then what the person gets.
                null
            }
            return GitHubError.Http(status, message)
        }
    }
}

/** Parsed `X-GitHub-SSO` header, sent when a token lacks SAML authorization for an organization. */
internal sealed interface SsoHeader {
    data class Required(val url: String?) : SsoHeader
    data class PartialResults(val organizationCount: Int) : SsoHeader

    companion object {
        fun parse(raw: String?): SsoHeader? {
            val parts = raw?.split(";")?.map { it.trim() } ?: return null
            fun value(key: String): String? = parts.firstOrNull { it.startsWith("$key=") }?.removePrefix("$key=")
            return when (parts.firstOrNull()) {
                "required" -> Required(value("url"))
                "partial-results" -> PartialResults(value("organizations")?.split(",")?.size ?: 0)
                else -> null
            }
        }
    }
}

@Serializable
private class ErrorPayload(val message: String? = null)

@Serializable
private class SearchResult<Item>(
    @kotlinx.serialization.SerialName("total_count") val totalCount: Int,
    val items: List<Item>,
)

@Serializable
private class GraphQLResponse<Value>(val data: Value? = null, val errors: List<Failure>? = null) {
    @Serializable
    class Failure(val message: String)
}
