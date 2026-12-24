package com.example.hermes.core.mobilecontrol

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException

/** The agent phone fetches an image from the relay to save it in its gallery (MOBILE_CONTROL_SPEC.md 2.15). */
class AgentImageTest {
    private val id = "a".repeat(43)

    @Test fun onlyAnAgentPhoneInItsStandingSessionSavesAnImage() {
        assertNull(AgentImageRules.rejection(ControlPolicy.LITE, "phone-agent", id))
        assertEquals("PROFILE_DENIED", AgentImageRules.rejection(ControlPolicy.FULL, "phone-agent", id))
        assertEquals("PROFILE_DENIED", AgentImageRules.rejection(ControlPolicy.LITE, "john", id))
    }

    @Test fun anIdThatCouldPointElsewhereIsRefused() {
        for (bad in listOf(null, "", "short", "../../etc/passwd/aaaaaaaaaaaaaaaaa", id + "?x=1", "a".repeat(200))) {
            assertEquals("INVALID_ARGUMENTS", AgentImageRules.rejection(ControlPolicy.LITE, "phone-agent", bad))
        }
    }

    @Test fun savingAnImageNeedsNoParticularAppInFront() {
        assertFalse(CommandSessionGuard.needsTargetInForeground("image_save"))
    }

    private var seen: Request? = null
    private fun downloader(code: Int, body: ByteArray, location: String? = null) = AgentImageDownloader(
        OkHttpClient.Builder().addInterceptor { chain ->
            seen = chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("m")
                .apply { if (location != null) header("Location", location) }
                .body(body.toResponseBody("image/png".toMediaType())).build()
        }.build()
    )

    @Test fun theImageComesFromTheRelayWithThePhonesOwnCredentials() = runBlocking {
        val bytes = byteArrayOf(1, 2, 3, -1)
        val out = ByteArrayOutputStream()
        downloader(200, bytes).download("https://relay.example/", id, "dev_1", "tok_1", out)
        assertArrayEquals(bytes, out.toByteArray())
        assertEquals("https://relay.example/api/phone-images/$id", seen!!.url.toString())
        assertEquals("dev_1", seen!!.header("X-Device-Id"))
        assertEquals("tok_1", seen!!.header("X-Device-Token"))
    }

    private fun assertFails(code: Int, body: ByteArray, location: String? = null) {
        assertThrows(IOException::class.java) {
            runBlocking { downloader(code, body, location).download("https://relay.example", id, "d", "t", ByteArrayOutputStream()) }
        }
    }

    @Test fun aRefusalARedirectOrAnEmptyImageIsAFailure() {
        assertFails(404, byteArrayOf(1))
        assertFails(302, byteArrayOf(1), "https://evil.example/x")
        assertFails(200, byteArrayOf())
    }

    @Test fun anOversizedImageIsAbandoned() = assertFails(200, ByteArray(10 * 1024 * 1024 + 1))

    @Test fun redirectsAreNeverFollowedSoTheTokenStaysWithTheRelay() {
        assertFalse(AgentImageDownloader().followsRedirects)
    }
}
