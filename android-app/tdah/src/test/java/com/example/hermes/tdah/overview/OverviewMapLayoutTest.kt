package com.example.hermes.tdah.overview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §12.6: the map's shapes laid out automatically, never overlapping, in the width of the mock-up. */
class OverviewMapLayoutTest {
    private fun zone(section: String, count: Int) = MapShape.Zone(section, section, "$count", count)
    private fun project(id: String, chip: Boolean = false) =
        MapShape.ProjectShape(id, id, null, if (chip) "Attend ma décision" else null, if (chip) "needs_decision" else null,
            lastKnown = false)

    private val many = listOf(zone("deadlines", 3), zone("open", 12), zone("delegated", 1), zone("postponed", 2)) +
        (1..9).map { project("p$it", chip = it % 2 == 0) } + listOf(zone("done", 30), zone("abandoned", 2))

    @Test
    fun everyShapeHasItsSpotInOrder() {
        val layout = OverviewMapLayout.of(many)
        assertEquals(many, layout.spots.map { it.shape })
    }

    @Test
    fun noTwoShapesOverlapChipsIncluded() {
        val spots = OverviewMapLayout.of(many).spots
        spots.forEachIndexed { i, a ->
            spots.drop(i + 1).forEach { b -> assertFalse("${a.shape.key} / ${b.shape.key}", a.box.overlaps(b.box)) }
        }
    }

    @Test
    fun everyShapeFitsInTheMap() {
        val layout = OverviewMapLayout.of(many)
        assertEquals(OverviewMapLayout.WIDTH, layout.width)
        layout.spots.forEach {
            assertTrue(it.box.x >= 0f && it.box.right <= layout.width)
            assertTrue(it.box.y >= 0f && it.box.bottom <= layout.height)
        }
    }

    @Test
    fun aFullerZoneIsABiggerShapeUpToALimit() {
        val sizes = OverviewMapLayout.of(listOf(zone("a", 1), zone("b", 2), zone("c", 5), zone("d", 40))).spots
            .map { it.diameter }
        assertTrue(sizes[0] < sizes[1] && sizes[1] < sizes[2])
        assertEquals(OverviewMapLayout.LARGEST, sizes[3])
        assertTrue(sizes.all { it >= OverviewMapLayout.SMALLEST })
    }

    @Test
    fun aProjectWithAChipKeepsRoomBelowItsShapeForIt() {
        val spot = OverviewMapLayout.of(listOf(project("p", chip = true))).spots.single()
        assertEquals(spot.diameter + OverviewMapLayout.CHIP_BELOW, spot.box.h)
        assertTrue(spot.hasChip)
    }

    @Test
    fun eachShapeIsLinkedToTheOneBefore() {
        val layout = OverviewMapLayout.of(many)
        assertEquals(many.size - 1, layout.links.size)
        val first = layout.links.first()
        assertEquals(layout.spots[0].centre, first.first)
        assertEquals(layout.spots[1].centre, first.second)
    }

    @Test
    fun anEmptyMapHasNoSize() {
        val layout = OverviewMapLayout.of(emptyList())
        assertTrue(layout.spots.isEmpty())
        assertEquals(0f, layout.height)
    }

    @Test
    fun atAnyFontScaleARoundHoldsALineOfItsNameAndItsWholeCount() {
        listOf(1f, 1.3f, 2f).forEach { scale ->
            val layout = OverviewMapLayout.of(many, scale)
            val needed = OverviewMapLayout.content(scale)
            layout.spots.forEach { assertTrue("$scale ${it.shape.key}", it.diameter >= needed) }
            layout.spots.forEachIndexed { i, a ->
                layout.spots.drop(i + 1).forEach { b -> assertFalse("$scale", a.box.overlaps(b.box)) }
            }
            layout.spots.forEach { assertTrue(it.box.x >= 0f && it.box.right <= layout.width) }
        }
    }

    @Test
    fun atFontScaleOneTheSizesStayTheMockUps() {
        val sizes = OverviewMapLayout.of(listOf(zone("a", 2), zone("b", 5), project("p")), 1f).spots.map { it.diameter }
        assertEquals(listOf(112f, 136f, OverviewMapLayout.PROJECT), sizes)
    }

    @Test
    fun aLargerFontMakesBiggerRounds() {
        val small = OverviewMapLayout.of(listOf(zone("a", 2)), 1f).spots.single().diameter
        val large = OverviewMapLayout.of(listOf(zone("a", 2)), 2f).spots.single().diameter
        assertTrue(large > small)
    }
}
