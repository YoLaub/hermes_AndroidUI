package com.example.hermes.core.network

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

/** The WebUI only serves the stop of a reply as GET /api/chat/cancel?stream_id=… (a POST is a 404). */
class CancelStreamApiTest {

    @Test
    fun stoppingAReplyIsAGetWithTheStreamIdInTheQuery() = runBlocking {
        val seen = mutableListOf<Request>()
        val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            seen.add(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("x")
                .body("""{"ok":true,"cancelled":true}""".toResponseBody("application/json".toMediaType())).build()
        }).build()
        val client = HermesApiClient(AuthInterceptor(), okHttpClient = http)

        client.cancelStream("https://hermes.example", "st 1").getOrThrow()

        assertEquals("GET", seen.single().method)
        assertEquals("/api/chat/cancel", seen.single().url.encodedPath)
        assertEquals("st 1", seen.single().url.queryParameter("stream_id"))
    }
}
