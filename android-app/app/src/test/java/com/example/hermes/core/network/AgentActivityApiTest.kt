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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the background check reads. Rows are those of the deployed WebUI, with names and texts replaced. */
class AgentActivityApiTest {
    private val seen = mutableListOf<Request>()

    private fun client(body: String) = HermesApiClient(AuthInterceptor(), okHttpClient = OkHttpClient.Builder()
        .addInterceptor(Interceptor { chain ->
            seen += chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("x")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }).build())

    @Test
    fun theJobsOfEveryAgentComeInOneCall() = runBlocking {
        val body = """{"jobs":[
            {"id":"37c01a752e66","name":"tri du soir","profile":null,"owner_profile":"archiviste","read_only":true,
             "last_run_at":"2026-12-24T06:06:07.851088+00:00","last_status":"ok","last_run_silent":true,
             "toast_notifications":true,"enabled":true},
            {"id":"5268b8262924","name":"veille","profile":"gaston","owner_profile":"default","read_only":true,
             "last_run_at":"2026-12-22T09:04:37.388425+00:00","last_status":"ok","last_run_silent":false,
             "toast_notifications":false,"enabled":true},
            {"id":"f96ba5d745db","name":"une fois","profile":"john","owner_profile":"default","last_run_at":null,
             "last_status":null,"enabled":false}],
            "all_profiles":true,"active_profile":"john","other_profile_count":0}"""

        val jobs = client(body).getCrons("https://h.example", allProfiles = true, profile = "john").getOrThrow().jobs

        assertEquals("https://h.example/api/crons?all_profiles=1", seen.single().url.toString())
        assertEquals(RequestProfile("john"), seen.single().tag(RequestProfile::class.java))
        assertEquals("archiviste", jobs[0].ownerProfile)
        assertEquals("2026-12-24T06:06:07.851088+00:00", jobs[0].lastRunAt)
        assertTrue(jobs[0].lastRunSilent)
        assertEquals(false, jobs[1].toastNotifications)
        assertNull(jobs[2].lastRunAt)
        assertEquals(false, jobs[2].lastRunSilent)
    }

    @Test
    fun aConversationSaysWhetherItsAgentWaits() = runBlocking {
        val body = """{"sessions":[
            {"session_id":"a","title":"Un","profile":"john","attention":{"kind":"approval","count":1,"severity":"critical"}},
            {"session_id":"b","title":"Deux","profile":"gaston","attention":null}]}"""

        val sessions = client(body).getSessions("https://h.example", allProfiles = true, profile = "john").getOrThrow().sessions

        assertEquals("approval", sessions[0].attention?.kind)
        assertNull(sessions[1].attention)
        assertEquals(RequestProfile("john"), seen.single().tag(RequestProfile::class.java))
    }

    @Test
    fun aWaitingApprovalCanBeReadAgain() = runBlocking {
        val found = client("""{"pending":{"command":"rm -rf build","description":"d","approval_id":"gwlocal:4"},"pending_count":1}""")
            .getPendingApproval("https://h.example", "s1").getOrThrow()
        assertEquals("https://h.example/api/approval/pending?session_id=s1", seen.single().url.toString())
        assertEquals("gwlocal:4", found?.id)
        assertNull(client("""{"pending":null,"pending_count":0}""").getPendingApproval("https://h.example", "s1").getOrThrow())
    }

    @Test
    fun aWaitingQuestionCanBeReadAgain() = runBlocking {
        val found = client("""{"pending":{"question":"Quel jour ?","choices_offered":["Lundi"],"clarify_id":"c"}}""")
            .getPendingClarify("https://h.example", "s1").getOrThrow()
        assertEquals("https://h.example/api/clarify/pending?session_id=s1", seen.single().url.toString())
        assertEquals(listOf("Lundi"), found?.options)
    }

    @Test
    fun aJobResultIsReadFromItsOwner() = runBlocking {
        val outputs = client("""{"job_id":"j1","outputs":[{"filename":"2026-12-22_09-04-37.md","content":"x"}]}""")
            .getCronOutput("https://h.example", "j1", "archiviste").getOrThrow().outputs
        assertEquals("https://h.example/api/crons/output?job_id=j1&limit=1", seen.single().url.toString())
        assertEquals(RequestProfile("archiviste"), seen.single().tag(RequestProfile::class.java))
        assertEquals("x", outputs.single().content)
    }
}
