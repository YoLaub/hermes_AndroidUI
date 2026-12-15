package com.example.hermes.core.network

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException

class MediaApiTest {
    private fun client(code: Int = 200, body: ByteArray = byteArrayOf(1, 2, 3), seen: (Request) -> Unit = {}) =
        OkHttpClient.Builder().addInterceptor { chain ->
            seen(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody("audio/mpeg".toMediaType())).build()
        }.build()

    @Test
    fun `an agent audio file is fetched through the media route with its absolute path`() = runBlocking {
        var seen: Request? = null
        val out = ByteArrayOutputStream()
        MediaApi(client { seen = it }).download("https://h.example/", "/home/h/.hermes/profiles/john/audio_cache/tts 1.mp3", out)
        assertEquals("/api/media", seen!!.url.encodedPath)
        assertEquals("/home/h/.hermes/profiles/john/audio_cache/tts 1.mp3", seen!!.url.queryParameter("path"))
        assertArrayEquals(byteArrayOf(1, 2, 3), out.toByteArray())
    }

    @Test
    fun `a refused file is an error`() {
        val error = runCatching { runBlocking { MediaApi(client(code = 403)).download("https://h.example", "/etc/passwd", ByteArrayOutputStream()) } }
            .exceptionOrNull()
        assertTrue(error is IOException)
        assertTrue(error!!.message!!.contains("403"))
    }

    @Test
    fun `an empty file is an error`() {
        val error = runCatching { runBlocking { MediaApi(client(body = ByteArray(0))).download("https://h.example", "/a.mp3", ByteArrayOutputStream()) } }
            .exceptionOrNull()
        assertTrue(error is IOException)
    }

    @Test
    fun `speaking posts the text and returns the server file path`() = runBlocking {
        var seen: Request? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            seen = chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"path": "/h/audio_cache/webui_tts_1.mp3"}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val path = MediaApi(client).speak("https://h.example/", "Bonjour \"Yoann\"")
        assertEquals("/h/audio_cache/webui_tts_1.mp3", path)
        assertEquals("/api/voice/speak", seen!!.url.encodedPath)
        assertEquals("POST", seen!!.method)
        val buffer = okio.Buffer(); seen!!.body!!.writeTo(buffer)
        val sent = kotlinx.serialization.json.Json.parseToJsonElement(buffer.readUtf8()).jsonObject["text"]!!.jsonPrimitive.content
        assertEquals("Bonjour \"Yoann\"", sent)
    }

    @Test
    fun `a synthesis error carries the server message`() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(502).message("x")
                .body("""{"error": "402 no credit"}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val error = runCatching { runBlocking { MediaApi(client).speak("https://h.example", "x") } }.exceptionOrNull()
        assertTrue(error is IOException)
        assertTrue(error!!.message!!.contains("402 no credit"))
    }

    @Test
    fun `an older server without the voice route is asked on its former route`() = runBlocking {
        val paths = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            paths += path
            val (code, body) = if (path == "/api/voice/speak") 404 to """{"error": "not found"}""" else 200 to """{"path": "/h/a.mp3"}"""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        assertEquals("/h/a.mp3", MediaApi(client).speak("https://h.example", "x"))
        assertEquals(listOf("/api/voice/speak", "/api/tts"), paths)
    }
}
