package com.example.hermes.tdah.notice

import com.example.hermes.tdah.data.Mission
import com.example.hermes.tdah.data.Project
import com.example.hermes.tdah.data.TdahApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MissionNoticeTest {
    private fun MissionNotice.Check.rememberedAll() = remembered(posted = notices.map { it.missionId }.toSet())

    private fun mission(id: String, status: String, reason: String? = null) =
        Mission(id = id, projectId = "p1", goal = "Mettre la page en ligne", status = status, statusReason = reason)

    private fun projects(vararg missions: Mission) =
        listOf(Project(id = "p1", title = "Site du club de lecture", kind = "digital", missions = missions.toList()))

    @Test
    fun onlyAMissionWaitingOnThePersonIsAnnounced() {
        val check = MissionNotice.check(projects(
            mission("m1", "needs_decision", "L’agent demande ton accord."),
            mission("m2", "blocked", "Autorisation manquante : calendar.read"),
            mission("m3", "todo"), mission("m4", "running"), mission("m5", "done"), mission("m6", "failed"),
        ), notified = emptyMap())
        assertEquals(listOf("m1", "m2"), check.notices.map { it.missionId })
    }

    @Test
    fun nothingElseIsAnnounced() {
        // An idea, a real-world project, and a mission still running: no deadline, no item, no step is a notice.
        val list = listOf(
            Project(id = "i", title = "Jardinage", kind = "idea"),
            Project(id = "r", title = "Bureau", kind = "real_world", stepsTotal = 3),
        ) + projects(mission("m1", "running"))
        assertTrue(MissionNotice.check(list, emptyMap()).notices.isEmpty())
    }

    @Test
    fun theSameStatusAndReasonAreNotAnnouncedTwice() {
        val list = projects(mission("m1", "needs_decision", "Accord ?"))
        val first = MissionNotice.check(list, emptyMap())
        val second = MissionNotice.check(list, first.rememberedAll())
        assertEquals(1, first.notices.size)
        assertTrue(second.notices.isEmpty())
    }

    @Test
    fun aNewReasonOrANewMissionIsAnnounced() {
        val before = MissionNotice.check(projects(mission("m1", "needs_decision", "Accord ?")), emptyMap())
            .rememberedAll()
        val newReason = MissionNotice.check(projects(mission("m1", "needs_decision", "Autre question ?")), before)
        val nowBlocked = MissionNotice.check(projects(mission("m1", "blocked", "Accord ?")), before)
        val another = MissionNotice.check(projects(mission("m1", "needs_decision", "Accord ?"),
            mission("m2", "blocked")), before)
        assertEquals(listOf("m1"), newReason.notices.map { it.missionId })
        assertEquals(listOf("m1"), nowBlocked.notices.map { it.missionId })
        assertEquals(listOf("m2"), another.notices.map { it.missionId })
    }

    @Test
    fun aMissionThatLeavesIsForgottenSoItsReturnIsAnnounced() {
        val waiting = projects(mission("m1", "needs_decision", "Accord ?"))
        val notified = MissionNotice.check(waiting, emptyMap()).rememberedAll()
        val running = MissionNotice.check(projects(mission("m1", "running")), notified)
        assertEquals(emptyMap<String, String>(), running.rememberedAll())
        assertEquals(1, MissionNotice.check(waiting, running.rememberedAll()).notices.size)
    }

    @Test
    fun aMissionNoLongerListedIsForgotten() {
        val notified = MissionNotice.check(projects(mission("m1", "blocked")), emptyMap()).rememberedAll()
        assertEquals(emptyMap<String, String>(), MissionNotice.check(emptyList(), notified).rememberedAll())
    }

    @Test
    fun aNoticeNotPostedIsNotRemembered() {
        // Notifications refused: the mission is announced at a later check, once they are allowed.
        val check = MissionNotice.check(projects(mission("m1", "blocked")), emptyMap())
        assertEquals(emptyMap<String, String>(), check.remembered(posted = emptySet()))
    }

    @Test
    fun anErrorAnnouncesNothingAndForgetsNothing() {
        val notified = mapOf("m1" to "blocked")
        val check = MissionNotice.check(null, notified)
        assertTrue(check.notices.isEmpty())
        assertEquals(notified, check.rememberedAll())
    }

    @Test
    fun theRememberedStateSurvivesAsText() {
        val remembered = mapOf("m1" to MissionNotice.key("needs_decision", "Accord : oui ?"), "m2" to
            MissionNotice.key("blocked", null))
        assertEquals(remembered, MissionNotice.decode(MissionNotice.encode(remembered)))
        assertEquals(emptyMap<String, String>(), MissionNotice.decode(null))
        assertEquals(emptyMap<String, String>(), MissionNotice.decode("pas du json"))
    }

    @Test
    fun aDecisionReadsAsTheMockUp() {
        val notice = MissionNotice.check(projects(mission("m1", "needs_decision",
            "L’agent demande ton accord pour mettre la page de test en ligne.")), emptyMap()).notices.single()
        assertEquals("Une mission attend ta décision", notice.title)
        assertEquals("Site du club de lecture : l’agent demande ton accord pour mettre la page de test en ligne.",
            notice.text)
    }

    @Test
    fun aBlockedMissionNamesTheCapabilityInFrench() {
        val notice = MissionNotice.check(projects(mission("m1", "blocked", "Autorisation manquante : calendar.read")),
            emptyMap()).notices.single()
        assertEquals("Une mission est en pause", notice.title)
        assertEquals("Site du club de lecture : il manque l’autorisation « Lire ton calendrier ».", notice.text)
    }

    @Test
    fun aMissionWithoutReasonStillSaysWhatWaits() {
        val notices = MissionNotice.check(projects(mission("m1", "needs_decision"), mission("m2", "blocked", " ")),
            emptyMap()).notices
        assertEquals("Site du club de lecture : l’agent attend ta réponse.", notices[0].text)
        assertEquals("Site du club de lecture : l’agent ne peut pas avancer seul pour l’instant.", notices[1].text)
    }

    @Test
    fun anAcronymAtTheStartOfAReasonKeepsItsCapitals() {
        val notice = MissionNotice.check(projects(mission("m1", "needs_decision", "PDF prêt, je l’envoie ?")),
            emptyMap()).notices.single()
        assertEquals("Site du club de lecture : PDF prêt, je l’envoie ?", notice.text)
    }

    @Test
    fun anUnknownMissingCapabilityIsNeverShownByItsKeyAlone() {
        val notice = MissionNotice.check(projects(mission("m1", "blocked", "Autorisation manquante : web.post")),
            emptyMap()).notices.single()
        assertEquals("Site du club de lecture : il manque une autorisation inconnue (web.post).", notice.text)
    }

    @Test
    fun eachPostedNoticeIsRememberedOnItsOwn() {
        // The second post failed: only the first mission is kept, the second is announced at a later check.
        val check = MissionNotice.check(projects(mission("m1", "needs_decision"), mission("m2", "blocked")), emptyMap())
        assertEquals(setOf("m1"), check.remembered(posted = setOf("m1")).keys)
    }

    @Test
    fun aMissionThatLeavesOrDisappearsHasItsNoticeWithdrawn() {
        val notified = MissionNotice.check(projects(mission("m1", "needs_decision"), mission("m2", "blocked"),
            mission("m3", "blocked")), emptyMap()).rememberedAll()
        val check = MissionNotice.check(projects(mission("m1", "running"), mission("m3", "blocked", "Autre")), notified)
        // m1 runs again, m2 is gone; m3 has a new reason, whose notice replaces the old one.
        assertEquals(setOf("m1", "m2"), check.withdrawn.toSet())
        assertEquals(listOf("m3"), check.notices.map { it.missionId })
    }

    @Test
    fun anErrorWithdrawsNothing() {
        assertTrue(MissionNotice.check(null, mapOf("m1" to "blocked")).withdrawn.isEmpty())
    }

    @Test
    fun aRejectedTokenEndsTheCheckQuietlyAndAnythingElseIsTriedAgain() {
        assertEquals(MissionNotice.AfterFailure.Stop, MissionNotice.afterFailure(TdahApi.TokenRejected()))
        assertEquals(MissionNotice.AfterFailure.Retry, MissionNotice.afterFailure(java.io.IOException("offline")))
        assertEquals(MissionNotice.AfterFailure.Retry,
            MissionNotice.afterFailure(TdahApi.Refused("TDAH_NOT_FOUND", "absent")))
    }

    @Test
    fun notificationsAreAskedOnlyOnceTheRelayIsSetUp() {
        assertTrue(MissionNotice.askPermission(sdk = 33, granted = false, relaySetUp = true))
        // The connection screen, or a connection without a TDAH token: the check could announce nothing yet.
        assertEquals(false, MissionNotice.askPermission(sdk = 33, granted = false, relaySetUp = false))
        assertEquals(false, MissionNotice.askPermission(sdk = 33, granted = true, relaySetUp = true))
        // Before Android 13 notifications need no runtime permission.
        assertEquals(false, MissionNotice.askPermission(sdk = 32, granted = false, relaySetUp = true))
    }
}
