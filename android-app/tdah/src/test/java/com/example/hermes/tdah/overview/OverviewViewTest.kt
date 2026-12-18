package com.example.hermes.tdah.overview

import org.junit.Assert.assertEquals
import org.junit.Test

/** Spec §12.6: the list the first time, then the last view chosen, as kept on the phone. */
class OverviewViewTest {
    @Test
    fun theListOpensTheFirstTime() {
        assertEquals(OverviewView.LIST, OverviewView.decode(null))
    }

    @Test
    fun theLastViewChosenOpensAgain() {
        OverviewView.entries.forEach { assertEquals(it, OverviewView.decode(it.encode())) }
        assertEquals(OverviewView.MAP, OverviewView.decode("map"))
    }

    @Test
    fun anUnknownStoredValueOpensTheList() {
        assertEquals(OverviewView.LIST, OverviewView.decode("grid"))
    }

    @Test
    fun eachViewHasItsWordOnTheSwitch() {
        assertEquals(listOf("Liste", "Carte"), OverviewView.entries.map { it.label })
    }
}

/** Spec §12.6: only the switch is the person's choice; a zone shows the list for now; a late load never overrides. */
class OverviewViewsTest {
    @Test
    fun theStoredChoiceShowsOnceLoaded() {
        val views = OverviewViews().loaded(OverviewView.MAP)
        assertEquals(OverviewView.MAP, views.chosen)
        assertEquals(OverviewView.MAP, views.shown)
    }

    @Test
    fun aZoneShowsTheListWithoutChangingTheChoice() {
        val views = OverviewViews().loaded(OverviewView.MAP).showList()
        assertEquals(OverviewView.LIST, views.shown)
        assertEquals(OverviewView.MAP, views.chosen)
        assertEquals(OverviewView.MAP, views.visit().shown)
    }

    @Test
    fun aViewPickedBeforeTheStoredOneLoadedWins() {
        val views = OverviewViews().choose(OverviewView.MAP).loaded(OverviewView.LIST)
        assertEquals(OverviewView.MAP, views.chosen)
        assertEquals(OverviewView.MAP, views.shown)
    }

    @Test
    fun theSwitchIsTheChoiceAndShowsIt() {
        val views = OverviewViews().loaded(OverviewView.LIST).choose(OverviewView.MAP)
        assertEquals(OverviewView.MAP, views.chosen)
        assertEquals(OverviewView.MAP, views.shown)
    }
}
