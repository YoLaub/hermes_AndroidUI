package com.example.hermes.core.notice

import com.example.hermes.core.model.CronJob
import com.example.hermes.core.model.SessionAttention
import com.example.hermes.core.model.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AgentNoticeTest {
    private val job = CronJob(id = "j1", name = "Veille", ownerProfile = "gaston", lastRunAt = "t1", lastStatus = "ok")
    private fun waiting(id: String = "s1", kind: String = "approval") =
        SessionSummary(sessionId = id, title = "Mon projet", profile = "john", attention = SessionAttention(kind, 1))

    /** A phone whose first check found no job. */
    private val jobsReadOnce = AgentNotice.check(emptyList(), emptyList(), null, null).remembered(emptySet())

    private fun check(jobs: List<CronJob>? = emptyList(), sessions: List<SessionSummary>? = emptyList(),
                      memory: Map<String, String>? = jobsReadOnce, open: String? = null) =
        AgentNotice.check(jobs, sessions, memory, open)

    private fun AgentNotice.Check.allPosted() = remembered(notices.map { it.key }.toSet())

    @Test
    fun theVeryFirstCheckDoesNotAnnounceOldRuns() {
        val first = check(jobs = listOf(job), memory = null)
        assertTrue(first.notices.isEmpty())
        assertTrue(check(jobs = listOf(job), memory = first.allPosted()).notices.isEmpty())
    }

    @Test
    fun theVeryFirstCheckStillAnnouncesAnAgentThatWaits() =
        assertEquals(1, check(sessions = listOf(waiting()), memory = null).notices.size)

    @Test
    fun aNewRunIsAnnouncedOnce() {
        val before = check(jobs = listOf(job), memory = null).allPosted()
        val after = check(jobs = listOf(job.copy(lastRunAt = "t2")), memory = before)
        assertEquals(NoticeTarget.Job("j1", "gaston", "Veille"), after.notices.single().target)
        assertTrue(check(jobs = listOf(job.copy(lastRunAt = "t2")), memory = after.allPosted()).notices.isEmpty())
    }

    @Test
    fun aNoticeThatCouldNotBeShownIsTriedAgain() {
        val before = check(jobs = listOf(job), memory = null).allPosted()
        val newRun = listOf(job.copy(lastRunAt = "t2"))
        assertEquals(1, check(jobs = newRun, memory = check(jobs = newRun, memory = before).remembered(emptySet())).notices.size)
    }

    @Test
    fun aRunWithNothingToSayStaysQuiet() {
        assertTrue(check(jobs = listOf(job.copy(lastRunSilent = true))).notices.isEmpty())
        assertTrue(check(jobs = listOf(job.copy(toastNotifications = false))).notices.isEmpty())
        assertTrue(check(jobs = listOf(job.copy(lastRunAt = null))).notices.isEmpty())
    }

    @Test
    fun aFailedRunSaysSo() {
        val notice = check(jobs = listOf(job.copy(lastStatus = "error"))).notices.single()
        assertEquals("Une tâche a échoué", notice.title)
    }

    @Test
    fun twoAgentsMayOwnJobsWithTheSameId() =
        assertEquals(2, check(jobs = listOf(job, job.copy(ownerProfile = "mario"))).notices.map { it.key }.toSet().size)

    @Test
    fun anAgentThatWaitsIsAnnouncedOnceThenWithdrawnOnceAnswered() {
        val first = check(sessions = listOf(waiting()))
        assertEquals(NoticeTarget.Conversation("s1", "john"), first.notices.single().target)
        val second = check(sessions = listOf(waiting()), memory = first.allPosted())
        assertTrue(second.notices.isEmpty())
        assertTrue(second.withdrawn.isEmpty())
        val answered = check(sessions = listOf(waiting().copy(attention = null)), memory = first.allPosted())
        assertEquals(listOf(first.notices.single().key), answered.withdrawn)
        assertEquals(1, check(sessions = listOf(waiting()), memory = answered.allPosted()).notices.size)
    }

    @Test
    fun aQuestionIsNotCalledAnApproval() {
        assertEquals("Un agent attend ton accord", check(sessions = listOf(waiting())).notices.single().title)
        assertEquals("Un agent te pose une question", check(sessions = listOf(waiting(kind = "clarify"))).notices.single().title)
    }

    @Test
    fun theConversationOnScreenIsNotAnnounced() {
        val onScreen = check(sessions = listOf(waiting()), open = "s1")
        assertTrue(onScreen.notices.isEmpty())
        assertEquals(1, check(sessions = listOf(waiting()), memory = onScreen.allPosted()).notices.size)
    }

    @Test
    fun aFailedReadForgetsAndWithdrawsNothing() {
        val memory = check(jobs = listOf(job), sessions = listOf(waiting())).allPosted()
        val failed = check(jobs = null, sessions = null, memory = memory)
        assertEquals(memory, failed.allPosted())
        assertTrue(failed.withdrawn.isEmpty())
    }

    @Test
    fun jobsUnreadAtTheFirstCheckAreStillNotAnnouncedLater() {
        val memory = check(jobs = null, sessions = listOf(waiting()), memory = null).allPosted()
        assertTrue(check(jobs = listOf(job), sessions = listOf(waiting()), memory = memory).notices.isEmpty())
    }

    @Test
    fun theMemorySurvivesStorage() {
        val memory = check(jobs = listOf(job), sessions = listOf(waiting())).allPosted()
        assertEquals(memory, AgentNotice.decode(AgentNotice.encode(memory)))
        assertNull(AgentNotice.decode(null))
        assertNull(AgentNotice.decode("{broken"))
    }

    @Test
    fun onlyARejectedLoginStopsTheChecks() {
        assertTrue(AgentNotice.isLoginRejected(IOException("HTTP 401: {}")))
        assertEquals(false, AgentNotice.isLoginRejected(IOException("HTTP 502: 401")))
        assertEquals(false, AgentNotice.isLoginRejected(IOException("timeout")))
    }

    @Test
    fun aTargetFromOutsideMustLookLikeOne() {
        assertEquals(NoticeTarget.Conversation("20261213_175533_8cf4c654", "john"),
            NoticeTarget.conversation("20261213_175533_8cf4c654", "john"))
        assertNull(NoticeTarget.conversation("a&all_profiles=1", "john"))
        assertNull(NoticeTarget.conversation("s1", "john\"}"))
        assertNull(NoticeTarget.conversation(null, "john"))
        assertNull(NoticeTarget.job("j1", null, "x"))
        assertEquals(NoticeTarget.Conversation("s1", null), NoticeTarget.conversation("s1", null))
    }
}
