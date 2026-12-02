package com.example.hermes.core.network

import com.example.hermes.core.model.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SseEventParsingTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Test
    fun testParseTokenEvent() {
        val data = """{"text": "Hello, world!"}"""
        val payload = json.decodeFromString<TokenPayload>(data)
        assertEquals("Hello, world!", payload.text)
    }

    @Test
    fun testParseReasoningEvent() {
        val data = """{"text": "Agent thinking step 1"}"""
        val payload = json.decodeFromString<ReasoningPayload>(data)
        assertEquals("Agent thinking step 1", payload.text)
    }

    @Test
    fun testParseToolEvents() {
        val startedData = """{"event_type": "tool.started", "name": "read_file", "preview": "read_file path=main.py"}"""
        val started = json.decodeFromString<ToolEventPayload>(startedData)
        assertEquals("tool.started", started.eventType)
        assertEquals("read_file", started.name)

        val completedData = """{"event_type": "tool.completed", "name": "read_file", "duration": 0.32, "is_error": false}"""
        val completed = json.decodeFromString<ToolCompletePayload>(completedData)
        assertEquals("tool.completed", completed.eventType)
        assertEquals("read_file", completed.name)
        assertEquals(0.32, completed.duration ?: 0.0, 0.001)
        assertFalse(completed.isError)
    }

    @Test
    fun testParseApprovalEvent() {
        val data = """{"id": "appr_123", "tool": "execute_command", "command": "rm -rf cache", "description": "Delete build cache"}"""
        val payload = json.decodeFromString<ApprovalPayload>(data)
        assertEquals("appr_123", payload.id)
        assertEquals("execute_command", payload.tool)
        assertEquals("rm -rf cache", payload.command)
        assertEquals("Delete build cache", payload.description)
    }

    @Test
    fun testParseClarifyEvent() {
        val data = """{"question": "Confirm target?", "options": ["Release", "Debug"]}"""
        val payload = json.decodeFromString<ClarifyPayload>(data)
        assertEquals("Confirm target?", payload.question)
        assertEquals(2, payload.options.size)
        assertEquals("Release", payload.options[0])
    }

    @Test
    fun testParseDoneEvent() {
        val data = """
            {
              "session": {
                "session_id": "sid_done",
                "title": "Turn Completed",
                "messages": [
                  {"role": "user", "content": "Hello"},
                  {"role": "assistant", "content": "Hi there!"}
                ]
              }
            }
        """.trimIndent()
        val payload = json.decodeFromString<SessionDetailResponse>(data)
        assertEquals("sid_done", payload.session.sessionId)
        assertEquals(2, payload.session.messages.size)
    }

    @Test
    fun testParseGoalStatusEvent() {
        val data = """{"session_id": "sid_1", "state": "continuing", "message": "↻ Continuing toward goal (1/20): 3 files remain", "message_key": "goal_continuing", "decision": {"should_continue": true}}"""
        val payload = json.decodeFromString<GoalPayload>(data)
        assertEquals("continuing", payload.state)
        assertEquals("↻ Continuing toward goal (1/20): 3 files remain", payload.message)
    }

    @Test
    fun testParseGoalContinueEvent() {
        val data = """{"session_id": "sid_1", "continuation_prompt": "[Continuing toward your standing goal] ...", "text": "[Continuing toward your standing goal] ...", "message": "↻ Continuing"}"""
        val payload = json.decodeFromString<GoalContinuePayload>(data)
        assertEquals("[Continuing toward your standing goal] ...", payload.prompt)
    }

    @Test
    fun testGoalContinueFallsBackToText() {
        val payload = json.decodeFromString<GoalContinuePayload>("""{"text": "keep going"}""")
        assertEquals("keep going", payload.prompt)
    }

    @Test
    fun testGoalRequestCarriesSessionArgsAndProfile() {
        val body = json.encodeToString(GoalRequest.serializer(), GoalRequest(sessionId = "sid_1", args = "list files", profile = "john"))
        assertTrue(body.contains("\"session_id\":\"sid_1\""))
        assertTrue(body.contains("\"args\":\"list files\""))
        assertTrue(body.contains("\"profile\":\"john\""))
    }

    @Test
    fun testParseGoalResponseWithKickoffStream() {
        val data = """{"ok": true, "action": "set", "message": "⊙ Goal set (20-turn budget): list files", "kickoff_prompt": "list files", "stream_id": "st_9", "session_id": "sid_1"}"""
        val payload = json.decodeFromString<GoalResponse>(data)
        assertTrue(payload.ok)
        assertEquals("st_9", payload.streamId)
        assertEquals("⊙ Goal set (20-turn budget): list files", payload.message)
    }

    @Test
    fun testParseGoalStatusResponseWithoutStream() {
        val payload = json.decodeFromString<GoalResponse>("""{"ok": false, "error": "no_goal", "message": "No goal set."}""")
        assertFalse(payload.ok)
        assertNull(payload.streamId)
        assertEquals("No goal set.", payload.message)
    }

    @Test
    fun testGoalResponseCarriesTheGoalState() {
        val data = """{"ok": true, "action": "status", "message": "⊙ Goal (active, 3/20 turns): list", "goal": {"goal": "list", "status": "active", "turns_used": 3, "max_turns": 20, "last_verdict": null, "paused_reason": null}}"""
        val goal = json.decodeFromString<GoalResponse>(data).goal!!
        assertEquals("active", goal.status)
        assertEquals(3, goal.turnsUsed)
        assertEquals(20, goal.maxTurns)
        assertEquals("list", goal.goal)
    }

    @Test
    fun testGoalEventCarriesTheJudgeDecision() {
        val data = """{"state": "continuing", "message": "↻ Continuing toward goal (4/20): more", "decision": {"status": "active", "should_continue": true, "message_key": "goal_continuing", "message_args": [4, 20, "more"]}}"""
        val decision = json.decodeFromString<GoalPayload>(data).decision!!
        assertEquals("active", decision.status)
        assertTrue(decision.shouldContinue)
        assertEquals(4 to 20, decision.turns)
    }

    @Test
    fun testGoalDecisionWithoutCountersHasNoTurns() {
        val decision = json.decodeFromString<GoalPayload>("""{"decision": {"status": "done", "message_args": ["all towns covered"]}}""").decision!!
        assertEquals("done", decision.status)
        assertNull(decision.turns)
    }
}
