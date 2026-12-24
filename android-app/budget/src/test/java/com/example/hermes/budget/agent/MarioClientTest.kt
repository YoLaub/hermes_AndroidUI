package com.example.hermes.budget.agent

import com.example.hermes.core.model.ChatAttachment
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

/** The WebUI calls of the Agent tab, against a fake server: always the `mario` profile, one re-login on 401. */
class MarioClientTest {

    private class FakeWebUi : Interceptor {
        val seen = mutableListOf<Triple<String, String?, String>>() // path, Cookie header, body
        val replies = ArrayDeque<Pair<Int, String>>()
        var loginStatus = 200

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val body = request.body?.let { Buffer().also(it::writeTo).readUtf8() } ?: ""
            seen += Triple(request.url.encodedPath, request.header("Cookie"), body)
            val (code, json) = if (request.url.encodedPath == "/api/auth/login") {
                loginStatus to """{"ok":${loginStatus == 200}}"""
            } else if (request.url.encodedPath == "/api/profile/switch") 200 to "{}"
            else replies.removeFirstOrNull() ?: (200 to "{}")
            val builder = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(json.toResponseBody("application/json".toMediaType()))
            if (request.url.encodedPath == "/api/auth/login" && code == 200) {
                builder.header("Set-Cookie", "hermes_session=fresh; Path=/; HttpOnly")
            }
            return builder.build()
        }
    }

    private val fake = FakeWebUi()
    private val auth = AuthInterceptor()
    private val client = MarioClient("https://webui.test", { "pw" }, auth, transport = fake)

    @Test
    fun loginPostsThePasswordAndKeepsTheSessionCookie() = runTest {
        client.login().getOrThrow()
        assertEquals("/api/auth/login", fake.seen.single().first)
        assertTrue(fake.seen.single().third.contains("\"password\":\"pw\""))
        assertEquals("fresh", auth.sessionCookie)
    }

    @Test
    fun aWrongPasswordIsAFailure() = runTest {
        fake.loginStatus = 401
        assertTrue(client.login().isFailure)
    }

    @Test
    fun aNewSessionIsAMarioSession() = runTest {
        fake.replies += 200 to """{"session":{"session_id":"s1","profile":"mario"}}"""
        assertEquals("s1", client.newSession())
        val (path, cookie, body) = fake.seen.single()
        assertEquals("/api/session/new", path)
        assertTrue(body.contains("\"profile\":\"mario\""))
        assertTrue(cookie!!.contains("hermes_profile=mario"))
    }

    @Test
    fun startingATurnSendsTheMessageToMarioAndReturnsTheStream() = runTest {
        fake.replies += 200 to """{"stream_id":"st1","session_id":"s1"}"""
        assertEquals("st1", client.start("s1", "Ajoute 42,50 € de courses"))
        val (path, cookie, body) = fake.seen.single()
        assertEquals("/api/chat/start", path)
        assertTrue(body.contains("\"session_id\":\"s1\"") && body.contains("\"profile\":\"mario\""))
        assertTrue(body.contains("Ajoute 42,50 € de courses"))
        assertTrue(cookie!!.contains("hermes_profile=mario"))
    }

    @Test
    fun aFileIsUploadedToTheSessionAsMario() = runTest {
        fake.replies += 200 to """{"filename":"ticket.jpg","path":"/att/s1/ticket.jpg","size":3,"mime":"image/jpeg","is_image":true}"""
        val upload = client.upload("s1", "ticket.jpg", byteArrayOf(1, 2, 3), "image/jpeg")
        assertEquals("/att/s1/ticket.jpg", upload.path)
        assertTrue(upload.isImage)
        val (path, cookie, body) = fake.seen.single()
        assertEquals("/api/upload", path)
        assertTrue(body.contains("name=\"session_id\"") && body.contains("filename=\"ticket.jpg\""))
        assertTrue(cookie!!.contains("hermes_profile=mario"))
    }

    @Test
    fun aTurnCarriesItsAttachmentsAndNamesNonImagesInTheText() = runTest {
        fake.replies += 200 to """{"stream_id":"st1"}"""
        val statement = ChatAttachment("releve.csv", "/att/s1/releve.csv", "text/csv", 10, false)
        client.start("s1", "Importe ce relevé", listOf(statement))
        val body = fake.seen.single().third
        assertTrue(body.contains("\"attachments\":[{\"filename\":\"releve.csv\",\"path\":\"/att/s1/releve.csv\""))
        assertTrue(body.contains("Importe ce relevé\\n\\n[Attached files: /att/s1/releve.csv]"))
    }

    @Test
    fun anExpiredSessionLogsInOnceAndRetries() = runTest {
        fake.replies += 401 to """{"error":"auth"}"""
        fake.replies += 200 to """{"stream_id":"st2"}"""
        assertEquals("st2", client.start("s1", "hello"))
        // The new login voids the signed profile cookie: it is asked again before the retry.
        assertEquals(listOf("/api/chat/start", "/api/auth/login", "/api/profile/switch", "/api/chat/start"), fake.seen.map { it.first })
        assertTrue(fake.seen.last().second!!.contains("hermes_session=fresh"))
    }

    @Test
    fun theProfileStaysMarioEvenIfTheServerSetsAnother() = runTest {
        auth.activeProfile = "john"
        fake.replies += 200 to """{"stream_id":"st1"}"""
        client.start("s1", "x")
        assertTrue(fake.seen.single().second!!.contains("hermes_profile=mario"))
        assertTrue(!fake.seen.single().second!!.contains("john"))
    }

    @Test
    fun historyReadsTheSessionMessages() = runTest {
        fake.replies += 200 to """{"session":{"session_id":"s1","messages":[{"role":"user","content":"Bonjour"}]}}"""
        assertEquals("Bonjour", client.history("s1").single().content)
        assertTrue(fake.seen.single().first == "/api/session")
    }

    @Test
    fun quickRepliesAndApprovalsGoToTheirEndpoints() = runTest {
        client.answer("s1", "Santé")
        client.approve("s1", "ap1", approved = false)
        assertEquals(listOf("/api/clarify/respond", "/api/approval/respond"), fake.seen.map { it.first })
        assertTrue(fake.seen[0].third.contains("Santé"))
        assertTrue(fake.seen[1].third.contains("\"choice\":\"deny\""))
    }

    @Test
    fun stoppingAReplyIsAGetWithTheStreamIdInTheQuery() = runTest {
        client.cancel("st1")
        assertEquals("/api/chat/cancel", fake.seen.single().first)
        assertEquals("", fake.seen.single().third)
    }

    @Test
    fun aSessionTheWebUiNoLongerServesIsGone() = runTest {
        fake.replies += 404 to """{"error":"Session not found"}"""
        assertTrue(runCatching { client.upload("old", "a.pdf", byteArrayOf(1), "application/pdf") }
            .exceptionOrNull() is SessionGone)
        fake.replies += 409 to "{}"
        assertTrue(runCatching { client.history("old") }.exceptionOrNull() is SessionGone)
        fake.replies += 404 to "{}"
        assertTrue(runCatching { client.start("old", "salut") }.exceptionOrNull() is SessionGone)
    }

    @Test
    fun otherFailuresAreNotAGoneSession() = runTest {
        fake.replies += 500 to "{}"
        val error = runCatching { client.upload("s", "a.pdf", byteArrayOf(1), "application/pdf") }.exceptionOrNull()
        assertTrue(error != null && error !is SessionGone)
    }
}
