package com.watchai.groknative

import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class TestServerUnavailable(message: String) : IOException(message)

internal class GrokClient {
    val http = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(65, TimeUnit.SECONDS)
        .build()

    fun voiceToken(done: (Result<String>) -> Unit): Call =
        post("/voice-token", ByteArray(0).toRequestBody(), done) {
            JSONObject(it.body!!.string()).getString("value").also { token -> check(token.isNotBlank()) }
        }

    fun transcribe(wav: ByteArray, done: (Result<String>) -> Unit): Call =
        post("/transcribe", wav.toRequestBody("audio/wav".toMediaType()), done) {
            JSONObject(it.body!!.string()).getString("text")
        }

    fun sendText(
        message: String,
        onDelta: (String) -> Unit,
        done: (Result<Unit>) -> Unit,
    ): Call = post("/chat", JSONObject().put("text", message).toString().toRequestBody(json), done) {
        val source = it.body!!.source()
        while (true) {
            val line = source.readUtf8Line() ?: throw IOException("La réponse de Grok a été interrompue.")
            if (!line.startsWith("data:")) continue
            val event = JSONObject(line.substringAfter(':').trim())
            when (event.optString("type")) {
                "response.output_text.delta" -> onDelta(event.optString("delta"))
                "response.completed" -> break
                "error", "response.failed", "response.incomplete" ->
                    throw IOException("Grok n’a pas pu terminer la réponse.")
            }
        }
    }

    private fun <T> post(
        path: String,
        body: RequestBody,
        done: (Result<T>) -> Unit,
        read: (Response) -> T,
    ): Call {
        val request = Request.Builder()
            .url("http://127.0.0.1:8765" + path)
            .post(body)
            .build()
        return http.newCall(request).also { call ->
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    done(Result.failure(TestServerUnavailable("Serveur de test inaccessible.")))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            if (!it.isSuccessful) {
                                val message = runCatching { JSONObject(it.body!!.string()).getString("error") }
                                    .getOrDefault("Requête Grok impossible.")
                                if (it.code == 503) throw TestServerUnavailable(message)
                                throw IOException(message)
                            }
                            read(it)
                        }
                    }
                    done(result)
                }
            })
        }
    }

    private companion object {
        val json = "application/json; charset=utf-8".toMediaType()
    }
}
