package com.oxtak.keyboard

import android.os.SystemClock
import com.oxtak.keyboard.LocalHttp.readHeaders
import com.oxtak.keyboard.LocalHttp.respond
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom

/** A paired listener bound to the watch’s current Wi-Fi address. */
internal class LocalKeyboardSession(
    private val address: Inet4Address,
    private val page: String,
    private val field: RemoteField,
    private val onReady: (String, String) -> Unit,
    private val onText: (String) -> Unit,
    private val onFailure: () -> Unit,
    private val onDisconnect: () -> Unit,
) : Closeable {
    private val pairingCode = SecureRandom().nextInt(100_000_000).toString().padStart(8, '0')
    private val lock = Any()
    @Volatile private var closed = false
    private var listener: ServerSocket? = null
    private var client: Socket? = null
    private var failedPairings = 0
    private var acceptedText = false

    fun start() {
        Thread(::listen, "OxtakKeyboard").apply { isDaemon = true }.start()
    }

    private fun listen() {
        try {
            val responsePage = page
                .replace("__FIELD_KIND__", field.name)
                .replace("__PREVIEW_VALUE__", field.preview)
                .toByteArray()
            ServerSocket(0, 4, address).use { server ->
                synchronized(lock) {
                    if (closed) return
                    listener = server
                }
                val host = "${address.hostAddress}:${server.localPort}"
                val origin = "http://$host"
                onReady("$origin/", pairingCode)
                while (!closed) {
                    server.accept().use { socket ->
                        synchronized(lock) {
                            if (closed) return
                            client = socket
                        }
                        try {
                            handle(socket, host, origin, responsePage)
                        } catch (_: IOException) {
                            // Malformed, timed-out and interrupted clients can reconnect.
                        } finally {
                            synchronized(lock) { client = null }
                        }
                    }
                }
            }
        } catch (_: Exception) {
            if (!closed) onFailure()
        }
    }

    private fun handle(socket: Socket, host: String, origin: String, responsePage: ByteArray) {
        socket.soTimeout = 2_000
        val input = BufferedInputStream(socket.getInputStream())
        val deadline = SystemClock.elapsedRealtime() + 3_000
        val request = readHeaders(input, deadline) ?: return
        if (request.headers["host"] != host || request.headers.containsKey("transfer-encoding")) {
            respond(socket, "400 Bad Request")
            return
        }

        when {
            request.method == "GET" && request.path == "/" ->
                respond(socket, "200 OK", responsePage, "text/html; charset=utf-8")
            request.method == "POST" && request.path in PAIRED_PATHS -> {
                if (!authorize(socket, request.headers, origin)) return
                when (request.path) {
                    "/session" -> respond(socket, "204 No Content")
                    "/text" -> receiveText(socket, input, request.headers, deadline)
                    "/disconnect" -> {
                        respond(socket, "204 No Content")
                        close()
                        onDisconnect()
                    }
                }
            }
            else -> respond(socket, "404 Not Found")
        }
    }

    private fun authorize(socket: Socket, headers: Map<String, String>, origin: String): Boolean {
        if (headers["origin"] != origin) {
            respond(socket, "403 Forbidden")
            return false
        }
        if (failedPairings >= 8) {
            respond(socket, "429 Too Many Requests")
            return false
        }
        val provided = headers["x-oxtak-pairing"].orEmpty().toByteArray()
        if (!MessageDigest.isEqual(provided, pairingCode.toByteArray())) {
            failedPairings++
            respond(socket, "403 Forbidden")
            return false
        }
        return true
    }

    private fun receiveText(
        socket: Socket,
        input: InputStream,
        headers: Map<String, String>,
        deadline: Long,
    ) {
        if (acceptedText) {
            respond(socket, "409 Conflict")
            return
        }
        val length = headers["content-length"]?.toIntOrNull()
        if (length == null || length !in 1..MAX_BYTES ||
            headers["content-type"]?.substringBefore(';')?.trim() != "text/plain") {
            respond(socket, "400 Bad Request")
            return
        }

        val body = ByteArray(length)
        var offset = 0
        while (offset < length) {
            if (SystemClock.elapsedRealtime() > deadline) throw IOException("Request expired")
            val read = input.read(body, offset, length - offset)
            if (read < 0) throw EOFException()
            offset += read
        }
        val text = runCatching { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString() }.getOrNull()
        body.fill(0)
        if (text == null || text.isEmpty() || text.length > MAX_CHARACTERS ||
            text != field.preview ||
            text.any { it.isISOControl() && (field != RemoteField.MULTILINE || it !in "\n\t") }) {
            respond(socket, "400 Bad Request")
            return
        }
        if (closed) return
        acceptedText = true
        onText(text)
        respond(socket, "204 No Content")
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            runCatching { client?.close() }
            runCatching { listener?.close() }
        }
    }

    companion object {
        private const val MAX_CHARACTERS = 2048
        private const val MAX_BYTES = 8192
        private val PAIRED_PATHS = setOf("/session", "/text", "/disconnect")
    }
}

