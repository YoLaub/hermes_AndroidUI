package com.example.hermes.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.io.OutputStream

/** Files the agent wrote on the server (voice replies), served by the WebUI `/api/media` route. */
class MediaApi(client: OkHttpClient) {
    // Do not forward the WebUI cookie to any redirect target.
    private val client = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    suspend fun download(base: String, absolutePath: String, output: OutputStream) = withContext(Dispatchers.IO) {
        val url = "${base.trimEnd('/')}/api/media".toHttpUrl().newBuilder()
            .addQueryParameter("path", absolutePath).build()
        client.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Audio inaccessible (HTTP ${response.code})")
            val body = response.body ?: throw IOException("Audio vide")
            var total = 0L
            body.byteStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) throw IOException("Audio trop volumineux")
                    output.write(buffer, 0, n)
                }
            }
            if (total == 0L) throw IOException("Audio vide")
        }
    }

    /** Has the server speak [text] with the active profile's voice; returns the audio file's server path. */
    suspend fun speak(base: String, text: String): String = withContext(Dispatchers.IO) {
        val json = buildJsonObject { put("text", JsonPrimitive(text)) }.toString()
        fun post(path: String) = client.newCall(
            Request.Builder().url("${base.trimEnd('/')}$path")
                .post(json.toRequestBody("application/json; charset=utf-8".toMediaType())).build(),
        ).execute()
        // Servers before the upstream merge only know the former route, which upstream now uses for another TTS.
        val first = post(VOICE_ROUTE)
        val response = if (first.code == 404) first.use { post(FORMER_VOICE_ROUTE) } else first
        response.use { response ->
            val raw = response.body?.string().orEmpty()
            val payload = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
            if (!response.isSuccessful) {
                val reason = payload?.get("error")?.jsonPrimitive?.content ?: raw.take(300)
                throw IOException("Synthèse vocale refusée (HTTP ${response.code}) : $reason")
            }
            payload?.get("path")?.jsonPrimitive?.content ?: throw IOException("Synthèse vocale sans fichier")
        }
    }

    private companion object {
        const val MAX_BYTES = 25L * 1024 * 1024
        const val VOICE_ROUTE = "/api/voice/speak"
        const val FORMER_VOICE_ROUTE = "/api/tts"
    }
}
