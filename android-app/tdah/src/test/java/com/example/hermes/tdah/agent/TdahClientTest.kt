package com.example.hermes.tdah.agent

import com.example.hermes.core.network.AuthInterceptor
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The WebUI calls of the Agent tab, against a fake server: always the `tdah` profile, one re-login on 401. */
class TdahClientTest {

    private class FakeWebUi : Interceptor {
        val seen = mutableListOf<Triple<String, String?, String>>() // path, Cookie header, body
        val replies = ArrayDeque<Pair<Int, String>>()

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val body = request.body?.let { Buffer().also(it::writeTo).readUtf8() } ?: ""
            seen += Triple(request.url.encodedPath, request.header("Cookie"), body)
            val (code, json) = if (request.url.encodedPath == "/api/auth/login") 200 to """{"ok":true}"""
            else if (request.url.encodedPath == "/api/profile/switch") 200 to "{}"
            else replies.removeFirstOrNull() ?: (200 to "{}")
            val builder = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(json.toResponseBody("application/json".toMediaType()))
            if (request.url.encodedPath == "/api/auth/login") builder.header("Set-Cookie", "hermes_session=fresh; Path=/")
            return builder.build()
        }
    }

    private val fake = FakeWebUi()
    private val client = TdahClient("https://webui.test", { "pw" }, AuthInterceptor(), transport = fake)

    @Test
    fun aNewSessionIsATdahSession() = runTest {
        fake.replies += 200 to """{"session":{"session_id":"s1","profile":"tdah"}}"""
        assertEquals("s1", client.newSession())
        val (path, cookie, body) = fake.seen.single()
        assertEquals("/api/session/new", path)
        assertTrue(body.contains("\"profile\":\"tdah\""))
        assertTrue(cookie!!.contains("hermes_profile=tdah"))
    }

    @Test
    fun aTurnGoesToTheTdahProfile() = runTest {
        fake.replies += 200 to """{"stream_id":"st1","session_id":"s1"}"""
        assertEquals("st1", client.start("s1", "Appeler le garage avant jeudi"))
        val (path, cookie, body) = fake.seen.single()
        assertEquals("/api/chat/start", path)
        assertTrue(body.contains("\"profile\":\"tdah\"") && body.contains("Appeler le garage avant jeudi"))
        assertTrue(cookie!!.contains("hermes_profile=tdah"))
    }

    @Test
    fun anExpiredSessionLogsInOnceAndRetries() = runTest {
        fake.replies += 401 to "{}"
        fake.replies += 200 to """{"stream_id":"st2"}"""
        assertEquals("st2", client.start("s1", "x"))
        // The new login voids the signed profile cookie: it is asked again before the retry.
        assertEquals(listOf("/api/chat/start", "/api/auth/login", "/api/profile/switch", "/api/chat/start"), fake.seen.map { it.first })
    }

    @Test
    fun stoppingAReplyIsAGetWithTheStreamIdInTheQuery() = runTest {
        client.cancel("st1")
        assertEquals("/api/chat/cancel", fake.seen.single().first)
        assertEquals("", fake.seen.single().third)
    }

    @Test
    fun aPhotoIsUploadedToTheTdahSessionForTheAgentToSee() = runTest {
        fake.replies += 200 to """{"filename":"photo.jpg","path":"/att/s1/photo.jpg","mime":"image/jpeg","size":4,"is_image":true}"""
        val upload = client.upload("s1", "photo.jpg", byteArrayOf(-1, -40, -1, 0), "image/jpeg")
        assertEquals("photo.jpg", upload.filename)
        assertTrue(upload.isImage)
        val (path, cookie, body) = fake.seen.single()
        assertEquals("/api/upload", path)
        assertTrue(body.contains("name=\"session_id\"") && body.contains("s1") && body.contains("filename=\"photo.jpg\""))
        assertTrue(cookie!!.contains("hermes_profile=tdah"))
    }
}
