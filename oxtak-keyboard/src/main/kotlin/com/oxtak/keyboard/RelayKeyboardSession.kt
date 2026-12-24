package com.oxtak.keyboard

import android.os.SystemClock
import android.util.Base64
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.net.URL
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HttpsURLConnection

/** Receives one encrypted text entry through the internet relay. */
internal class RelayKeyboardSession(
    private val field: RemoteField,
    private val onReady: (String, String) -> Unit,
    private val onText: (String) -> Unit,
    private val onFailure: () -> Unit,
    private val onDisconnect: () -> Unit,
) : Closeable {
    private val worker = Thread(::receive, "OxtakKeyboardRelay").apply { isDaemon = true }

    @Volatile private var closed = false

    fun start() = worker.start()

    override fun close() {
        closed = true
        worker.interrupt()
    }

    private fun receive() {
        var path: String? = null
        var receiveToken: String? = null
        val key = ByteArray(16).also(SecureRandom()::nextBytes)
        try {
            val (created, body) = request("/demo/sessions", "POST")
            if (created != 201 || body == null) throw IOException("Relay unavailable")
            val session = JSONObject(body)
            val id = session.getString("id")
            val sendToken = session.getString("sendToken")
            val watchToken = session.getString("receiveToken")
            if (listOf(id, sendToken, watchToken).any { !tokenFormat.matches(it) }) {
                throw IOException("Invalid relay session")
            }
            val receivePath = "/demo/sessions/$id/watch"
            path = receivePath
            receiveToken = watchToken
            if (closed) return
            val fragment = "$id.$sendToken.${Base64.encodeToString(key, base64Flags)}.${field.name}"
            // The storefront proxy does not forward the relay's Content-Security-Policy header.
            val pairingPage = if (field.isPassword) BuildConfig.OXTAK_RELAY_ORIGIN else BuildConfig.OXTAK_RELAY_PAGE
            onReady(pairingPage, fragment)

            val deadline = SystemClock.elapsedRealtime() + LIFETIME_MILLIS
            while (!closed && SystemClock.elapsedRealtime() < deadline) {
                val (status, envelope) = request(receivePath, "GET", watchToken)
                when (status) {
                    200 -> {
                        val text = decrypt(JSONObject(envelope ?: throw IOException("Missing envelope")), id, key)
                        if (text.isEmpty() || text.length > MAX_CHARACTERS ||
                            text.any { it.isISOControl() && (field != RemoteField.MULTILINE || it !in "\n\t") }
                        ) {
                            throw IOException("Invalid text for this field")
                        }
                        if (!closed) onText(text)
                        return
                    }
                    204 -> Thread.sleep(850)
                    404 -> {
                        if (!closed) onDisconnect()
                        return
                    }
                    else -> throw IOException("Could not receive text")
                }
            }
            if (!closed) onDisconnect()
        } catch (_: Exception) {
            if (!closed) onFailure()
        } finally {
            key.fill(0)
            Thread.interrupted()
            if (path != null && receiveToken != null) runCatching { request(path, "DELETE", receiveToken) }
        }
    }

    private fun request(path: String, method: String, token: String? = null): Pair<Int, String?> {
        val connection = URL(BuildConfig.OXTAK_RELAY_ORIGIN + path).openConnection() as HttpsURLConnection
        return try {
            connection.requestMethod = method
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 4_000
            connection.readTimeout = 4_000
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            val code = connection.responseCode
            val response = if (code == 200 || code == 201) {
                connection.inputStream.use {
                    val bytes = it.readNBytes(MAX_ENVELOPE_BYTES + 1)
                    if (bytes.size > MAX_ENVELOPE_BYTES) throw IOException("Relay response too large")
                    bytes.toString(Charsets.UTF_8)
                }
            } else null
            code to response
        } finally {
            connection.disconnect()
        }
    }

    private fun decrypt(envelope: JSONObject, id: String, key: ByteArray): String {
        val iv = Base64.decode(envelope.getString("iv"), base64Flags)
        val encrypted = Base64.decode(envelope.getString("ciphertext"), base64Flags)
        if (iv.size != 12 || encrypted.size !in (GCM_TAG_BYTES + 1)..(MAX_TEXT_BYTES + GCM_TAG_BYTES)) {
            throw IOException("Invalid encrypted text")
        }

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BYTES * Byte.SIZE_BITS, iv))
        cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
        val cleartext = cipher.doFinal(encrypted)
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(cleartext)).toString()
        } finally {
            cleartext.fill(0)
        }
    }

    companion object {
        const val LIFETIME_MILLIS = 120_000L
        private const val MAX_CHARACTERS = 2048
        private const val MAX_TEXT_BYTES = 8192
        private const val MAX_ENVELOPE_BYTES = 11 * 1024
        private const val GCM_TAG_BYTES = 16
        private val tokenFormat = Regex("[A-Za-z0-9_-]{22}")
        private const val base64Flags = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP

        fun supports(field: RemoteField?) = BuildConfig.OXTAK_RELAY_ORIGIN.isNotEmpty() &&
            when (field) {
                RemoteField.EMAIL, RemoteField.TEXT, RemoteField.MULTILINE,
                RemoteField.WEB_ADDRESS, RemoteField.PASSWORD, RemoteField.PIN -> true
                else -> false
            }
    }
}
