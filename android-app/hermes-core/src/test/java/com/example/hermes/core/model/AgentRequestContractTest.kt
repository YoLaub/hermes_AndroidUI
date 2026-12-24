package com.example.hermes.core.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What the deployed WebUI (v0.52) sends and reads when an agent waits for the user. It reads only `choice`, and an
 * answer without it counts as a refusal. Field names come from its source: route_approvals.py and clarify.py.
 */
class AgentRequestContractTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun approvingAllowsThisSingleAction() {
        assertEquals("""{"session_id":"s1","approval_id":"gwlocal:42","choice":"once"}""",
            json.encodeToString(ApprovalRespondRequest("s1", "gwlocal:42", approved = true)))
    }

    @Test
    fun refusingSaysSo() {
        assertEquals("""{"session_id":"s1","approval_id":"gwlocal:42","choice":"deny"}""",
            json.encodeToString(ApprovalRespondRequest("s1", "gwlocal:42", approved = false)))
    }

    @Test
    fun theApprovalKeepsTheIdTheServerGave() {
        val payload = json.decodeFromString<ApprovalPayload>(
            """{"command":"rm -rf build","pattern_key":"rm","pattern_keys":["rm"],"description":"recursive delete",
                "approval_id":"gwlocal:42","pending_count":1}""")
        assertEquals("gwlocal:42", payload.id)
        assertEquals("rm -rf build", payload.command)
    }

    @Test
    fun theQuestionShowsTheChoicesOffered() {
        val payload = json.decodeFromString<ClarifyPayload>(
            """{"question":"Quel jour ?","choices_offered":["Lundi","Mardi"],"clarify_id":"c1","session_id":"s1"}""")
        assertEquals(listOf("Lundi", "Mardi"), payload.options)
    }

    @Test
    fun theFormerNamesAreStillRead() {
        assertEquals("ap1", json.decodeFromString<ApprovalPayload>("""{"id":"ap1"}""").id)
        assertEquals(listOf("A"), json.decodeFromString<ClarifyPayload>("""{"question":"?","options":["A"]}""").options)
    }
}
