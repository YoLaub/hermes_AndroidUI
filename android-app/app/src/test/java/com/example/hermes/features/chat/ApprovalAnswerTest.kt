package com.example.hermes.features.chat

import com.example.hermes.core.network.AuthInterceptor
import com.example.hermes.core.network.HermesApiClient
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class ApprovalAnswerTest {
    /** Reply shapes read in the server's _handle_approval_respond. */
    private fun answer(body: String): Boolean = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("x")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }).build()
        HermesApiClient(AuthInterceptor(), okHttpClient = http).respondApproval("https://h.example", "s1", "a1", true).getOrThrow()
    }

    @Test
    fun anAcceptedAnswerIsAccepted() = assertEquals(true, answer("""{"ok":true,"choice":"once"}"""))

    @Test
    fun anExpiredRequestIsNotReportedAsAccepted() {
        assertEquals(false, answer("""{"ok":true,"choice":"once","stale_cleared":true}"""))
        assertEquals(false, answer("""{"ok":false,"choice":"once"}"""))
    }

    @Test
    fun aLateYesIsSaidToBeLate() = assertNotNull(unansweredApproval(Result.success(false), approved = true))

    @Test
    fun aLateNoChangesNothingForTheUser() = assertNull(unansweredApproval(Result.success(false), approved = false))

    @Test
    fun anAcceptedAnswerSaysNothing() = assertNull(unansweredApproval(Result.success(true), approved = true))

    @Test
    fun aLostAnswerIsAlwaysReported() = assertNotNull(unansweredApproval(Result.failure(IOException("x")), approved = false))
}
