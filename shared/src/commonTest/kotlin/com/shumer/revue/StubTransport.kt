package com.shumer.revue

/** Answers requests from a table keyed by URL path and records what was asked. */
class StubTransport private constructor(private val replies: MutableMap<String, List<Reply>>) : HttpTransport {
    class Reply(val status: Int = 200, val headers: Map<String, String> = emptyMap(), val body: String = "{}", val bytes: ByteArray? = null)

    class MissingReply(path: String) : Exception("No reply for $path")

    val requests = mutableListOf<HttpRequest>()

    override suspend fun send(request: HttpRequest): HttpReply {
        requests += request
        val queue = replies[request.path] ?: throw MissingReply(request.path)
        // Replies come in order; the last one repeats.
        if (queue.size > 1) replies[request.path] = queue.drop(1)
        val reply = queue.first()
        return HttpReply(reply.status, ResponseHeaders(reply.headers), reply.body, reply.bytes)
    }

    companion object {
        /** Every request for a path gets the same reply. */
        fun replies(vararg replies: Pair<String, Reply>) = StubTransport(replies.associate { it.first to listOf(it.second) }.toMutableMap())

        /** Requests for a path get the replies in order. */
        fun sequences(vararg replies: Pair<String, List<Reply>>) = StubTransport(replies.toMap().toMutableMap())
    }
}

typealias Reply = StubTransport.Reply

fun HttpRequest.queryValue(name: String): String? = query.firstOrNull { it.first == name }?.second

/** The JSON body of a request, for checking what a change sent. */
val HttpRequest.json: kotlinx.serialization.json.JsonObject
    get() = kotlinx.serialization.json.Json.parseToJsonElement(body!!) as kotlinx.serialization.json.JsonObject

fun kotlinx.serialization.json.JsonObject.text(key: String): String? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
