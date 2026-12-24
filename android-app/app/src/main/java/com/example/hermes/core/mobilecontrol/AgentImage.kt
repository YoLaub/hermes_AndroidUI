package com.example.hermes.core.mobilecontrol

import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/** Who may have an image saved on this phone, and what an image id looks like. */
object AgentImageRules {
    const val MAX_IMAGE_BYTES = 10L * 1024 * 1024
    private val IMAGE_ID = Regex("[A-Za-z0-9_-]{20,100}")

    fun rejection(policy: ControlPolicy, profile: String, imageId: String?): String? = when {
        !policy.trustRelaySession || profile != "phone-agent" -> "PROFILE_DENIED"
        imageId == null || !IMAGE_ID.matches(imageId) -> "INVALID_ARGUMENTS"
        else -> null
    }
}

/** Fetches one image from the relay with this phone's own credentials. Never follows a redirect. */
class AgentImageDownloader(client: OkHttpClient = OkHttpClient()) {
    private val client = client.newBuilder()
        .followRedirects(false).followSslRedirects(false)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    val followsRedirects: Boolean get() = client.followRedirects || client.followSslRedirects

    suspend fun download(relayUrl: String, imageId: String, deviceId: String, deviceToken: String, output: OutputStream) =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url("${relayUrl.trim().trimEnd('/')}/api/phone-images/$imageId")
                .header("X-Device-Id", deviceId)
                .header("X-Device-Token", deviceToken)
                .build()
            client.newCall(request).execute().use { response ->
                if (response.code != 200) throw IOException("Image indisponible sur le relais (HTTP ${response.code})")
                val input = response.body?.byteStream() ?: throw IOException("Image vide")
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > AgentImageRules.MAX_IMAGE_BYTES) throw IOException("Image trop volumineuse")
                    output.write(buffer, 0, read)
                }
                if (total == 0L) throw IOException("Image vide")
            }
        }
}

/** Saves a verified JPEG/PNG under Pictures/Hermes, where every app's picker finds it. No permission needed on Android 10+. */
class AgentImageSaver(private val context: Context) {
    suspend fun save(fetch: suspend (OutputStream) -> Unit) = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) throw IOException("Enregistrement possible à partir d'Android 10 seulement")
        val file = File.createTempFile("agent-image-", null, context.cacheDir)
        try {
            file.outputStream().use { fetch(it) }
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, options)
            if (!LinkedInDraftRules.validImage(options.outMimeType, options.outWidth, options.outHeight)) {
                throw IOException("Image JPEG/PNG invalide ou dimensions trop grandes")
            }
            insert(file, options.outMimeType)
        } finally {
            file.delete()
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun insert(file: File, mime: String) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "hermes-${System.currentTimeMillis()}" + if (mime == "image/png") ".png" else ".jpg")
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Hermes")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IOException("La galerie a refusé l'image")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("La galerie a refusé l'image")).use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            // Other apps see the image only from here on, once it is complete.
            val visible = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            if (resolver.update(uri, visible, null, null) != 1) throw IOException("La galerie n'a pas validé l'image")
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }
}
