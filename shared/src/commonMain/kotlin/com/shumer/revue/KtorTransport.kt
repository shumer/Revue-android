package com.shumer.revue

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpMethod
import io.ktor.util.toMap
import kotlinx.coroutines.CancellationException

/**
 * The real network. The engine comes from the platform (OkHttp on Android and on the JVM).
 * Nothing is installed on the client: no cookies, no cache, no logging, because tokens travel in
 * headers and must not be written anywhere.
 */
class KtorTransport : HttpTransport {
    // Not a constructor parameter, so the modules that use this one do not need Ktor themselves.
    private val client = HttpClient()

    override suspend fun send(request: HttpRequest): HttpReply {
        try {
            val response = client.request(request.url) {
                method = HttpMethod.parse(request.method)
                request.query.forEach { (name, value) -> parameter(name, value) }
                request.headers.forEach { (name, value) -> header(name, value) }
                request.body?.let { setBody(it) }
                request.bytes?.let { setBody(it) }
            }
            val headers = response.headers.toMap().mapValues { it.value.joinToString(", ") }
            // A refusal is text even where a file was asked for, and its reason is what the person is shown.
            if (request.wantsBytes && response.status.value in 200..299) {
                return HttpReply(response.status.value, ResponseHeaders(headers), "", response.readRawBytes())
            }
            return HttpReply(response.status.value, ResponseHeaders(headers), response.bodyAsText())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // What the engine throws differs per platform, so it becomes one error the app has words for.
            throw GitHubError.Network(e.message)
        }
    }
}
