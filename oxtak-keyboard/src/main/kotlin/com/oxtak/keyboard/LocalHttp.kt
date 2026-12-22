package com.oxtak.keyboard

import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Socket

internal object LocalHttp {
    data class Request(val method: String, val path: String, val headers: Map<String, String>)

    fun readHeaders(input: InputStream, deadline: Long): Request? {
        val buffer = ByteArrayOutputStream()
        var tail = 0
        while (buffer.size() < 8_192) {
            if (SystemClock.elapsedRealtime() > deadline) return null
            val value = input.read()
            if (value < 0) return null
            buffer.write(value)
            tail = (tail shl 8) or value
            if (tail == 0x0d0a0d0a) {
                val lines = buffer.toString(Charsets.ISO_8859_1.name()).split("\r\n")
                val start = lines.first().split(' ')
                if (start.size != 3 || start[2] != "HTTP/1.1") return null
                val headers = mutableMapOf<String, String>()
                for (line in lines.drop(1)) {
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon < 1) return null
                    val key = line.substring(0, colon).lowercase()
                    if (headers.put(key, line.substring(colon + 1).trim()) != null) return null
                }
                return Request(start[0], start[1], headers)
            }
        }
        return null
    }

    fun respond(
        socket: Socket,
        status: String,
        body: ByteArray = EMPTY_BODY,
        contentType: String = "text/plain; charset=utf-8",
    ) {
        val headers = listOf(
            "HTTP/1.1 $status",
            "Content-Type: $contentType",
            "Content-Length: ${body.size}",
            "Cache-Control: no-store",
            "X-Content-Type-Options: nosniff",
            "Referrer-Policy: no-referrer",
            "Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
                "connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'",
            "Connection: close",
        ).joinToString("\r\n", postfix = "\r\n\r\n")
        socket.getOutputStream().apply {
            write(headers.toByteArray(Charsets.US_ASCII))
            write(body)
            flush()
        }
    }
    private val EMPTY_BODY = byteArrayOf()
}
