package com.example.hermes.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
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

    private companion object {
        const val MAX_BYTES = 25L * 1024 * 1024
    }
}
