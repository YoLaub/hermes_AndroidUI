package com.example.hermes.tdah.mission

import com.example.hermes.tdah.Problem
import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.data.Mission
import com.example.hermes.tdah.data.PendingAction
import com.example.hermes.tdah.data.Project
import com.example.hermes.tdah.offline.OfflineText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The detail screen's data: what the relay gave, or offline what the phone already had (spec §9). */
class DetailStateTest {
    private val mission = Mission(id = "m1", projectId = "p1", goal = "Rédiger", status = "running")
    private val project = Project(id = "p1", title = "Lettre", kind = "digital", missions = listOf(mission))
    private val open = listOf(PendingAction(id = "c1", missionId = "m1", tool = "tdah_create_item"))

    @Test
    fun aLoadedMissionIsWritable() {
        val state = DetailState(Opened.Mission("m1")).loaded(project, mission, open, at = 5)
        assertEquals(mission, state.mission)
        assertEquals(project, state.project)
        assertEquals(open, state.open)
        assertFalse(state.offline)
        assertFalse(state.loading)
        assertEquals(5L, state.syncedAt)
        assertTrue(state.canWrite)
        assertFalse(state.copy(busy = true).canWrite)
    }

    @Test
    fun offlineTheLastLoadedDataStaysReadOnly() {
        val shown = DetailState(Opened.Mission("m1")).loaded(project, mission, open, at = 5)
            .failed(Problem.Network, known = emptyList())
        assertEquals(mission, shown.mission)
        assertTrue(shown.offline)
        assertFalse(shown.canWrite)
        assertNull(shown.problem)
        assertEquals(5L, shown.syncedAt)
    }

    @Test
    fun offlineWithoutAnyReadTheOverviewCopyIsShown() {
        val shown = DetailState(Opened.Mission("m1")).failed(Problem.Network, known = listOf(project), keptAt = 3)
        assertEquals("Rédiger", shown.mission!!.goal)
        assertEquals("p1", shown.project!!.id)
        assertTrue(shown.offline)
        assertEquals(3L, shown.syncedAt)
        val projectShown = DetailState(Opened.Project("p1")).failed(Problem.Network, known = listOf(project), keptAt = 3)
        assertEquals("Lettre", projectShown.project!!.title)
        assertTrue(projectShown.offline)
    }

    @Test
    fun offlineWithNothingKnownTheProblemIsTold() {
        val shown = DetailState(Opened.Mission("m9")).failed(Problem.Network, known = listOf(project))
        assertEquals(Problem.Network, shown.problem)
        assertNull(shown.mission)
        assertFalse(shown.loading)
    }

    @Test
    fun aRejectedTokenOrARefusalIsNeverShownAsOffline() {
        val shown = DetailState(Opened.Mission("m1")).loaded(project, mission, open, at = 5)
            .failed(Problem.TokenRejected, known = listOf(project))
        assertEquals(Problem.TokenRejected, shown.problem)
        assertFalse(shown.offline)
        assertFalse(shown.canWrite)
    }

    private val ready = DetailState(Opened.Mission("m1")).loaded(project, mission, open, at = 5)

    @Test
    fun aWriteStaysLockedUntilTheMissionIsReadAgain() {
        val sent = ready.writing()
        assertFalse(sent.canWrite)
        val answered = sent.written(Opened.Mission("m1"), Toast("Autorisation accordée : Lire ton calendrier", "g1"))
        assertFalse("still locked: the reload is not done", answered.canWrite)
        assertEquals("g1", answered.toast!!.changeGroupId)
        val reread = answered.loaded(project, mission, open, at = 6)
        assertTrue(reread.canWrite)
        assertEquals("the answer stays after the reload", "g1", reread.toast!!.changeGroupId)
    }

    @Test
    fun aFailedReloadUnlocksToo() {
        val answered = ready.writing().written(Opened.Mission("m1"), Toast("x", "g1"))
        assertFalse(answered.failed(Problem.Network, known = null).busy)
        assertFalse(answered.refused("Lecture impossible").busy)
    }

    @Test
    fun anAnswerOnlyShowsOnTheScreenItBelongsTo() {
        val elsewhere = DetailState(Opened.Mission("m2")).loaded(project, mission, open, at = 5)
        assertEquals(elsewhere, elsewhere.written(Opened.Mission("m1"), Toast("Résultat vérifié", "g1")))
    }

    @Test
    fun anUndoLeavesOnceAndLocksUntilTheReload() {
        val shown = ready.copy(toast = Toast("Résultat vérifié", "g1"))
        val (sending, group) = shown.startUndo()
        assertEquals("g1", group)
        assertTrue(sending.busy)
        val (again, second) = sending.startUndo()
        assertNull("no double send", second)
        assertEquals(sending, again)
        val done = sending.undone(Opened.Mission("m1"), failure = null)
        assertEquals(DetailState.UNDONE, done.toast!!.text)
        assertNull(done.toast!!.changeGroupId)
        assertFalse(done.canWrite)
        assertTrue(done.loaded(project, mission, open, at = 7).canWrite)
    }

    @Test
    fun aFailedUndoSaysWhy() {
        val (sending, _) = ready.copy(toast = Toast("x", "g1")).startUndo()
        val failed = sending.undone(Opened.Mission("m1"), failure = Toast("Annulation impossible : le relais ne répond pas."))
        assertEquals("Annulation impossible : le relais ne répond pas.", failed.toast!!.text)
        assertEquals(sending, sending.undone(Opened.Mission("m2"), failure = null))
    }

    @Test
    fun offlineAnUndoIsNotSent() {
        val offline = ready.copy(toast = Toast("Résultat vérifié", "g1")).failed(Problem.Network, known = null)
        val (state, group) = offline.startUndo()
        assertNull(group)
        assertEquals(OfflineText.GESTURES_OFF, state.toast!!.text)
        assertNull(state.toast!!.changeGroupId)
    }

    @Test
    fun aToastWithoutChangeIsJustDismissed() {
        val (state, group) = ready.copy(toast = Toast("Action refusée : rien n’a été fait")).startUndo()
        assertNull(group)
        assertNull(state.toast)
    }

    // ── Appointments: Android's permission asked in the middle of a tap (#73) ──

    @Test
    fun askingAndroidsPermissionUnlocksTheScreenAndRemembersTheTap() {
        val opened = Opened.Mission("m1")
        val busy = DetailState(opened).loaded(project, mission, open, at = 5).writing()
        val asking = busy.askCalendar(opened, CalendarAsk("c1", cancelling = false))
        assertEquals(CalendarAsk("c1", cancelling = false), asking.calendarAsk)
        assertTrue(asking.canWrite)
        assertNull(asking.calendarAnswered().calendarAsk)
        // The person left that mission meanwhile: another screen never asks for it.
        assertEquals(busy, busy.askCalendar(Opened.Mission("m2"), CalendarAsk("c1", cancelling = false)))
    }

    @Test
    fun whatThePhoneKnowsSurvivesAReload() {
        val state = DetailState(Opened.Mission("m1")).withPhone("Perso", emptyMap())
            .loaded(project, mission, open, at = 5)
        assertEquals("Perso", state.calendarName)
    }
}
