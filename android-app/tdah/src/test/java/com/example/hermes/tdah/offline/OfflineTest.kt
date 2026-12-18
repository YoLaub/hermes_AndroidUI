package com.example.hermes.tdah.offline

import com.example.hermes.tdah.NowState
import com.example.hermes.tdah.OverviewState
import com.example.hermes.tdah.Problem
import com.example.hermes.tdah.data.Home
import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.data.Project
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §9: when the relay is down, say so, keep what was synced readable, and disable (never fake) the gestures
 * that need the relay or the agent.
 */
class OfflineTest {
    private val office = Project(id = "p1", title = "Bureau", kind = "real_world", stepsTotal = 5, stepsDone = 2)
    private val fresh = NowData(Home(toTriage = 1), stillToDo = true)
    private val older = Snapshot(NowData(Home(toTriage = 5), stillToDo = false), savedAt = 100)
    private val item = Item(id = "i", kind = "task", title = "Appeler le garage")

    @Test
    fun aSuccessfulReadIsShownWithItsTimeAndEveryGestureWorks() {
        val state = NowState(problem = Problem.Network, offline = true).loaded(fresh, at = 500)
        assertEquals(fresh.home, state.home)
        assertTrue(state.stillToDo)
        assertEquals(500L, state.syncedAt)
        assertFalse(state.loading)
        assertNull(state.problem)
        assertFalse(state.offline)
        assertTrue(state.canTriage)
        assertTrue(state.canAskAgent)
    }

    @Test
    fun relayDownAfterARead_keepsWhatIsOnScreenReadOnly() {
        val state = NowState().loaded(fresh, at = 500).failed(Problem.Network, cached = older)
        assertEquals(fresh.home, state.home)
        assertEquals(500L, state.syncedAt)
        assertTrue(state.offline)
        assertNull(state.problem)
        assertFalse(state.canTriage)
        assertFalse(state.canAskAgent)
    }

    @Test
    fun relayDownAtStart_showsWhatWasKeptOnThePhone() {
        val state = NowState().failed(Problem.Network, cached = older)
        assertEquals(older.value.home, state.home)
        assertFalse(state.stillToDo)
        assertEquals(100L, state.syncedAt)
        assertTrue(state.offline)
        assertFalse(state.loading)
        assertNull(state.problem)
    }

    @Test
    fun relayDownWithNothingKept_saysItIsUnavailable() {
        val state = NowState().failed(Problem.Network, cached = null)
        assertEquals(Problem.Network, state.problem)
        assertNull(state.home)
        assertFalse(state.offline)
        assertFalse(state.loading)
    }

    @Test
    fun aRejectedTokenIsNotOffline_itAsksToFixTheConnection() {
        val state = NowState().failed(Problem.TokenRejected, cached = older)
        assertEquals(Problem.TokenRejected, state.problem)
        assertFalse(state.offline)
    }

    @Test
    fun whileATriageIsSent_triageWaitsButTheAgentStaysReachable() {
        val state = NowState().loaded(fresh, at = 1).copy(busy = true)
        assertFalse(state.canTriage)
        assertTrue(state.canAskAgent)
    }

    @Test
    fun theOverviewFollowsTheSameRules() {
        val kept = Snapshot(OverviewData(listOf(item), listOf(office)), savedAt = 100)
        val atStart = OverviewState().failed(Problem.Network, kept)
        assertEquals(listOf(item), atStart.items)
        assertEquals(listOf(office), atStart.projects)
        assertTrue(atStart.offline)
        assertEquals(100L, atStart.syncedAt)

        val afterRead = OverviewState().loaded(OverviewData(emptyList(), listOf(office)), at = 500)
            .failed(Problem.Network, kept)
        assertEquals(emptyList<Item>(), afterRead.items)
        assertEquals(listOf(office), afterRead.projects)
        assertEquals(500L, afterRead.syncedAt)
        assertTrue(afterRead.offline)

        val nothing = OverviewState().failed(Problem.Network, null)
        assertEquals(Problem.Network, nothing.problem)
        assertFalse(nothing.offline)

        val back = atStart.loaded(OverviewData(listOf(item)), at = 900)
        assertFalse(back.offline)
        assertEquals(900L, back.syncedAt)
        assertEquals(emptyList<Project>(), back.projects)
    }

    @Test
    fun projectsThatCouldNotBeReadLeaveTheItemsShownAndSaySo() {
        val data = OverviewData.of(listOf(item), Result.failure(java.io.IOException("HTTP 500")))
        assertEquals(listOf(item), data.items)
        assertNull(data.projects)
        val state = OverviewState().loaded(data, at = 700)
        assertEquals(listOf(item), state.items)
        assertNull(state.problem)
        assertFalse(state.offline)
        assertNull(state.projects)

        val read = OverviewData.of(listOf(item), Result.success(listOf(office)))
        assertEquals(listOf(office), OverviewState().loaded(read, at = 800).projects)
    }

    @Test
    fun aFailedProjectsReadKeepsTheLastKnownProjects() {
        val known = OverviewState().loaded(OverviewData(listOf(item), listOf(office)), at = 100)
        val data = OverviewData.of(listOf(item), Result.failure(java.io.IOException("HTTP 500")), known.projects)
        assertEquals(listOf(office), data.projects)
        val refreshed = known.loaded(data, at = 200)
        assertEquals(listOf(office), refreshed.projects)

        // What is saved is that data: once offline, the projects are still there.
        val saved = Snapshot.decodeOverview(Snapshot.encodeOverview(Snapshot(data, savedAt = 200)))
        assertEquals(listOf(office), OverviewState().failed(Problem.Network, saved).projects)

        // Nothing known yet (first read): unknown, never "no project".
        assertNull(OverviewState().projects)
        assertNull(OverviewData.of(listOf(item), Result.failure(java.io.IOException()), OverviewState().projects).projects)
    }

    @Test
    fun theBannerSaysWhenTheDataWasLastUpdated() {
        val zone = ZoneId.of("Europe/Paris")
        fun at(day: Int, hour: Int, minute: Int) =
            ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()
        val now = at(14, 18, 0)
        assertEquals("Dernière mise à jour à 09:05", OfflineText.lastSync(at(14, 9, 5), now, zone))
        assertEquals("Dernière mise à jour hier à 23:40", OfflineText.lastSync(at(13, 23, 40), now, zone))
        assertEquals("Dernière mise à jour le 2 déc. à 08:00", OfflineText.lastSync(at(2, 8, 0), now, zone))
    }

    // The WebUI (the agent) can be down while the relay is up: separate flag, only agent gestures go off.

    @Test
    fun agentDownRelayUp_triageStaysAndAgentGesturesGoOff() {
        val state = NowState().loaded(fresh, at = 1).copy(agentDown = true)
        assertTrue(state.canTriage)
        assertFalse(state.canAskAgent)
        assertEquals(OfflineText.AGENT_OFF, state.agentOffReason)
        assertEquals(Banner(OfflineText.AGENT_TITLE, OfflineText.NOW_AGENT_BODY, null), state.banner)
    }

    @Test
    fun relayDownWinsOverAgentDown_onNow() {
        val state = NowState().failed(Problem.Network, cached = older).copy(agentDown = true)
        assertEquals(Banner(OfflineText.NOW_TITLE, OfflineText.NOW_BODY, 100L), state.banner)
        assertEquals(OfflineText.GESTURES_OFF, state.agentOffReason)
    }

    @Test
    fun allReachable_noBannerNoReason() {
        val state = NowState().loaded(fresh, at = 1)
        assertNull(state.banner)
        assertNull(state.agentOffReason)
    }

    @Test
    fun theChatSaysWhichSideCannotBeReached() {
        assertNull(OfflineText.chatBanner(relayDown = false, agentDown = false))
        assertEquals(OfflineText.AGENT_TITLE, OfflineText.chatBanner(relayDown = false, agentDown = true)?.title)
        assertEquals(OfflineText.NOW_TITLE, OfflineText.chatBanner(relayDown = true, agentDown = true)?.title)
        assertEquals(OfflineText.NOW_TITLE, OfflineText.chatBanner(relayDown = true, agentDown = false)?.title)
    }

    @Test
    fun onlyANetworkKindOfFailureMeansTheAgentCannotBeReached() {
        assertTrue(Unreachable.of(java.net.UnknownHostException("hermes")))
        assertTrue(Unreachable.of(java.net.ConnectException("refused")))
        assertTrue(Unreachable.of(java.net.SocketTimeoutException("slow")))
        assertTrue(Unreachable.of(com.example.hermes.tdah.agent.TdahClient.HttpFailure(502)))
        assertFalse(Unreachable.of(com.example.hermes.tdah.agent.TdahClient.HttpFailure(401)))
        assertFalse(Unreachable.of(com.example.hermes.tdah.agent.TdahClient.HttpFailure(404)))
        assertFalse(Unreachable.of(java.io.IOException("no stream id")))
        assertFalse(Unreachable.of(IllegalStateException("bug")))
    }

    @Test
    fun theCaptureSheetSaysTheDropWillLeaveLaterWhenTheAgentIsOutOfReach() {
        // #65 C1: the words of the mock-up « Vue d’ensemble, hors ligne », and what it waits for.
        assertNull(OfflineText.captureNote(relayDown = false, agentDown = false))
        assertEquals("Gardé sur ce téléphone, il part dès que le réseau revient.",
            OfflineText.captureNote(relayDown = true, agentDown = false))
        assertEquals("Gardé sur ce téléphone, il part dès que le réseau revient.",
            OfflineText.captureNote(relayDown = true, agentDown = true))
        assertEquals("Gardé sur ce téléphone, il part dès que l’agent répond.",
            OfflineText.captureNote(relayDown = false, agentDown = true))
    }

    @Test
    fun theChatBannerSaysDropsWaitOnThePhoneNotThatTheTextStaysHere() {
        // #65 C1 (defect 4): drops are kept and leave later; the composer is off, so no "ton texte reste ici".
        assertEquals(Banner("Pas de réseau", "Tes dépôts restent sur ce téléphone et partent dès que le réseau revient.", null),
            OfflineText.chatBanner(relayDown = true, agentDown = false))
        assertEquals(Banner("L’agent est injoignable", "Tes dépôts restent sur ce téléphone et partent dès qu’il répond.", null),
            OfflineText.chatBanner(relayDown = false, agentDown = true))
    }

    @Test
    fun theAgentDownBannerTitleIsTheBoardsSentence() {
        // #65 A12: mock-up « Main », bandeau d’indisponibilité.
        assertEquals("L’agent est injoignable", NowState().loaded(fresh, at = 1).copy(agentDown = true).banner?.title)
    }

    @Test
    fun theNowScreenCountsTheDropsWaitingToBeSent() {
        assertNull(OfflineText.waitingCount(0))
        assertEquals("1 dépôt en attente d’envoi", OfflineText.waitingCount(1))
        assertEquals("3 dépôts en attente d’envoi", OfflineText.waitingCount(3))
    }
}
