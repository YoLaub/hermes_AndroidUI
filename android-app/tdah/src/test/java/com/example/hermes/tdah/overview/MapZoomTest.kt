package com.example.hermes.tdah.overview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §12.6, mock-up `Vue-ensemble-carte`: « − » and « + » step through 85, 100, 130 and 160 %. */
class MapZoomTest {
    @Test
    fun theStepsAreTheMockUps() {
        var zoom = MapZoom.LOWEST
        val seen = mutableListOf(zoom.percent)
        while (zoom.canZoomIn) { zoom = zoom.zoomIn(); seen += zoom.percent }
        assertEquals(listOf("85 %", "100 %", "130 %", "160 %"), seen)
    }

    @Test
    fun theMapOpensAtFullSizeSoTheCountsShow() {
        assertEquals(1f, MapZoom.START.scale)
        assertTrue(MapZoom.START.showsCounts)
    }

    @Test
    fun eachButtonIsOffAtItsLimit() {
        assertFalse(MapZoom.LOWEST.canZoomOut)
        assertTrue(MapZoom.LOWEST.canZoomIn)
        assertFalse(MapZoom.HIGHEST.canZoomIn)
        assertTrue(MapZoom.HIGHEST.canZoomOut)
        assertEquals(MapZoom.LOWEST, MapZoom.LOWEST.zoomOut())
        assertEquals(MapZoom.HIGHEST, MapZoom.HIGHEST.zoomIn())
    }

    @Test
    fun theTextGrowsSlowerThanTheMapAndNeverShrinks() {
        assertEquals(1f, MapZoom.LOWEST.textScale)
        assertEquals(1f, MapZoom.START.textScale)
        assertEquals(1.18f, MapZoom.START.zoomIn().textScale, 0.001f)
        assertEquals(1.36f, MapZoom.HIGHEST.textScale, 0.001f)
    }

    @Test
    fun belowFullSizeOnlyTheNamesShow() {
        assertFalse(MapZoom.LOWEST.showsCounts)
        assertTrue(MapZoom.HIGHEST.showsCounts)
    }

    @Test
    fun aStoredStepOutOfRangeFallsBackToTheStart() {
        assertEquals(MapZoom.START, MapZoom.at(-1))
        assertEquals(MapZoom.START, MapZoom.at(9))
        assertEquals(MapZoom.HIGHEST, MapZoom.at(MapZoom.HIGHEST.step))
    }
}
