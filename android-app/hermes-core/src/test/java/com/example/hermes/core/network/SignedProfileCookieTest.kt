package com.example.hermes.core.network

import okhttp3.Call
import okhttp3.Connection
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Servers from WebUI v0.52 only accept a profile cookie they signed themselves: "name.<hmac>". */
class SignedProfileCookieTest {

    private val sig = "55f25d0c747d1f3fa8654a9b1e62df41e21858452a625400a2329c573b1e258e"

    /** Answers like a signing server and records every request it receives. */
    private class Server(private val switchCode: Int = 200, private val sign: (String) -> String) {
        val requests = mutableListOf<Request>()
        fun chain(request: Request, interceptor: AuthInterceptor) = interceptor.intercept(Chain(request))

        inner class Chain(private val request: Request) : Interceptor.Chain {
            override fun request(): Request = request
            override fun proceed(request: Request): Response {
                requests += request
                val builder = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                if (request.url.encodedPath == "/api/profile/switch") {
                    val name = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                        .substringAfter("\"name\":\"").substringBefore("\"")
                    builder.code(switchCode)
                    if (switchCode == 200) builder.addHeader("Set-Cookie", "hermes_profile=${sign(name)}; Path=/; HttpOnly")
                } else {
                    builder.code(200)
                }
                return builder.build()
            }
            override fun connection(): Connection? = null
            override fun call(): Call = throw NotImplementedError()
            override fun connectTimeoutMillis(): Int = 0
            override fun withConnectTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
            override fun readTimeoutMillis(): Int = 0
            override fun withReadTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
            override fun writeTimeoutMillis(): Int = 0
            override fun withWriteTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        }
    }

    private fun get(path: String, profile: String? = null) = Request.Builder().url("http://h$path").apply {
        profile?.let { tag(RequestProfile::class.java, RequestProfile(it)) }
    }.build()

    private fun Request.profileCookie() = header("Cookie")!!.split("; ").first { it.startsWith("hermes_profile=") }
        .removePrefix("hermes_profile=")

    @Test
    fun `a signed profile cookie from the server keeps the plain name as active profile`() {
        val auth = AuthInterceptor().apply { sessionCookie = "s" }
        var saved: String? = null
        auth.onProfileCookieUpdated = { saved = it }
        val server = Server { "$it.$sig" }

        server.chain(Request.Builder().url("http://h/api/profile/switch").post(okhttp3.RequestBody.create(null, """{"name":"gaston"}""")).build(), auth)

        assertEquals("gaston", auth.activeProfile)
        assertEquals("gaston", saved)
    }

    @Test
    fun `the active profile is sent with the signature the server gave for it`() {
        val auth = AuthInterceptor().apply { sessionCookie = "s"; activeProfile = "john" }
        val server = Server { "$it.$sig" }

        server.chain(get("/api/chat/start"), auth)
        server.chain(get("/api/sessions"), auth)

        val paths = server.requests.map { it.url.encodedPath }
        assertEquals(listOf("/api/profile/switch", "/api/chat/start", "/api/sessions"), paths)
        assertEquals("john.$sig", server.requests[1].profileCookie())
        assertEquals("john.$sig", server.requests[2].profileCookie())
    }

    @Test
    fun `a request for another profile gets that profile's signature and leaves the active profile alone`() {
        val auth = AuthInterceptor().apply { sessionCookie = "s"; activeProfile = "john" }
        val server = Server { "$it.$sig" }

        server.chain(get("/api/budget", profile = "mario"), auth)

        assertEquals("mario.$sig", server.requests.last().profileCookie())
        assertEquals("john", auth.activeProfile)
    }

    @Test
    fun `a new login asks again, since the signature is tied to the login session`() {
        val auth = AuthInterceptor().apply { sessionCookie = "s1"; activeProfile = "john" }
        val server = Server { "$it.$sig" }
        server.chain(get("/api/sessions"), auth)

        auth.sessionCookie = "s2"
        server.chain(get("/api/sessions"), auth)

        assertEquals(2, server.requests.count { it.url.encodedPath == "/api/profile/switch" })
    }

    @Test
    fun `an older server without signatures gets the plain name`() {
        val auth = AuthInterceptor().apply { sessionCookie = "s"; activeProfile = "john" }
        val server = Server { it }

        server.chain(get("/api/sessions"), auth)

        assertEquals("john", server.requests.last().profileCookie())
    }

    @Test
    fun `a refused switch falls back to the plain name`() {
        val auth = AuthInterceptor().apply { sessionCookie = "s"; activeProfile = "john" }
        val server = Server(switchCode = 403) { "$it.$sig" }

        server.chain(get("/api/sessions"), auth)

        assertEquals("john", server.requests.last().profileCookie())
    }

    @Test
    fun `no signature is fetched before login`() {
        val auth = AuthInterceptor().apply { activeProfile = "john" }
        val server = Server { "$it.$sig" }

        server.chain(get("/api/auth/status"), auth)

        assertEquals(listOf("/api/auth/status"), server.requests.map { it.url.encodedPath })
    }
}
