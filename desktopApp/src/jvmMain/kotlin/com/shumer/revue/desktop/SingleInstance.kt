package com.shumer.revue.desktop

import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** What the running copy answers a knock with, so a stranger on a reused port is not taken for it. */
private const val GREETING = "revue"

/**
 * Keeps the app to one running copy. The first copy listens on a port of this machine only and writes
 * its number to `file`. A later copy knocks there: the first one is asked to show its window, and the
 * later one is told to leave. Nothing but the knock itself crosses the connection.
 */
class SingleInstance(private val file: File) : AutoCloseable {
    private var server: ServerSocket? = null

    /** False when another copy is running: it was asked to show itself, and this one should end. */
    fun claim(onAsked: () -> Unit): Boolean {
        val port = file.takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull()?.takeIf { it in 1..65535 }
        if (port != null && knock(port)) return false
        val listening = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        server = listening
        file.parentFile.mkdirs()
        file.writeText(listening.localPort.toString())
        thread(isDaemon = true, name = "single-instance") {
            while (true) {
                try {
                    listening.accept().use { it.getOutputStream().write(GREETING.toByteArray()) }
                } catch (e: IOException) {
                    // A closed socket ends the wait. A knock that broke off is not a reason to stop listening.
                    if (listening.isClosed) break else continue
                }
                onAsked()
            }
        }
        return true
    }

    private fun knock(port: Int): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1000)
            socket.soTimeout = 1000
            String(socket.getInputStream().readNBytes(GREETING.length)) == GREETING
        }
    } catch (e: IOException) {
        // Nobody answers there: the copy that wrote the number is gone.
        false
    }

    override fun close() {
        server?.close()
    }
}
