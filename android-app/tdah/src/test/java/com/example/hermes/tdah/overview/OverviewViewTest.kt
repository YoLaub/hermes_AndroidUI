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
