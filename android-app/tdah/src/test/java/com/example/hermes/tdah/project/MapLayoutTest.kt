package com.example.hermes.tdah.project

import com.example.hermes.tdah.data.IdeaMap
import com.example.hermes.tdah.data.MapBranch
import com.example.hermes.tdah.data.MapNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §12.5: the map is laid out on its own, legible on a phone, up to 30 nodes on 3 levels, nothing overlapping. */
class MapLayoutTest {
    private val keys = listOf("interest", "benefits", "constraints", "unknowns", "first_action")
    private val labels = listOf("Intérêt", "Bénéfices", "Contraintes", "Inconnues", "Première action")

    private fun map(vararg nodes: List<MapNode>): IdeaMap = IdeaMap("p1", "App de jardinage",
        count = nodes.sumOf { list -> list.sumOf { 1 + it.children.size } },
        branches = keys.indices.map { MapBranch(keys[it], labels[it], nodes.getOrElse(it) { emptyList() }) })

    private fun node(id: String, vararg children: String) =
        MapNode(id, "Nœud $id", children.map { MapNode(it, "Sous-nœud $it") })

    /** 30 nodes: some branches deep, some flat. */
    private val full = map(
        listOf(node("a", "a1", "a2", "a3"), node("b"), node("c", "c1")),
        listOf(node("d", "d1", "d2", "d3", "d4", "d5"), node("e")),
        listOf(node("l", "l1")),
        listOf(node("f", "f1"), node("g", "g1", "g2"), node("h"), node("i", "i1", "i2")),
        listOf(node("j", "j1", "j2", "j3"), node("k")),
    )

    @Test
    fun theFullExampleHoldsThirtyNodes() {
        assertEquals(30, full.count)
    }

    @Test
    fun anEmptyMapShowsTheIdeaAndItsFiveBranchesInOrderEachLinkedToTheIdea() {
        val layout = MapLayout.of(map(), available = 360f)
        val idea = layout.pieces.single { it.target is MapTarget.Idea }
        assertEquals("App de jardinage", idea.label)
        val branches = layout.pieces.filter { it.target is MapTarget.Branch }
        assertEquals(labels, branches.map { it.label })
        assertEquals(branches.sortedBy { it.box.y }, branches)
        assertTrue(branches.all { it.box.y > idea.box.bottom })
        assertEquals(5, layout.edges.size)
        layout.edges.zip(branches).forEach { (edge, branch) ->
            assertTrue(idea.box.touches(edge.points.first()))
            assertTrue(branch.box.touches(edge.points.last()))
        }
    }

    @Test
    fun thirtyNodesOnThreeLevelsNeverOverlap() {
        val boxes = MapLayout.of(full, available = 360f).pieces.map { it.box }
        assertEquals(1 + 5 + 30, boxes.size)
        for (i in boxes.indices) for (j in i + 1 until boxes.size)
            assertFalse("${boxes[i]} overlaps ${boxes[j]}", boxes[i].overlaps(boxes[j]))
    }

    @Test
    fun eachLevelHasItsOwnColumnFromLeftToRight() {
        val pieces = MapLayout.of(full, available = 360f).pieces
        val branchX = pieces.filter { it.target is MapTarget.Branch }.map { it.box.x }.toSet()
        val nodeX = pieces.filter { (it.target as? MapTarget.Node)?.parentId == null && it.target is MapTarget.Node }
            .map { it.box.x }.toSet()
        val subX = pieces.filter { (it.target as? MapTarget.Node)?.parentId != null }.map { it.box.x }.toSet()
        assertEquals(1, branchX.size)
        assertEquals(1, nodeX.size)
        assertEquals(1, subX.size)
        assertTrue(branchX.single() < nodeX.single() && nodeX.single() < subX.single())
    }

    @Test
    fun everyNodeIsLinkedToItsParent() {
        val layout = MapLayout.of(full, available = 360f)
        val byKey = layout.pieces.associateBy { it.target.key }
        val nodes = layout.pieces.filter { it.target is MapTarget.Node }
        assertEquals(5 + 30, layout.edges.size)
        nodes.forEach { piece ->
            val target = piece.target as MapTarget.Node
            val parent = byKey.getValue(target.parentId ?: "branch:${target.branch}")
            val edge = layout.edges.single { piece.box.touches(it.points.last()) }
            assertTrue("${target.id} not linked to its parent", parent.box.touches(edge.points.first()))
        }
    }

    @Test
    fun aSubNodeKnowsItsBranchAndParentAndANodeItsBranch() {
        val pieces = MapLayout.of(full, available = 360f).pieces.map { it.target }
        assertTrue(MapTarget.Node("d3", "Sous-nœud d3", "benefits", parentId = "d") in pieces)
        assertTrue(MapTarget.Node("h", "Nœud h", "unknowns", parentId = null, children = 0) in pieces)
        assertTrue(MapTarget.Node("i", "Nœud i", "unknowns", parentId = null, children = 2) in pieces)
    }

    @Test
    fun everythingStaysInsideTheDrawingAndThreeColumnsFitA360dpWideArea() {
        // 360 dp available: a phone about 400 dp wide, once the page's 20 dp margins are off.
        val layout = MapLayout.of(full, available = 360f)
        assertTrue(layout.width <= 360f)
        layout.pieces.forEach { p ->
            assertTrue(p.box.x >= 0f && p.box.right <= layout.width)
            assertTrue(p.box.y >= 0f && p.box.bottom <= layout.height)
        }
    }

    @Test
    fun aPhone360dpWideHas320dpForTheMapAndPansSidewaysBy32dp() {
        assertEquals(352f, MapLayout.of(full, available = 320f).width, 0.01f)
    }

    @Test
    fun aVeryNarrowScreenKeepsLegibleBoxesAndScrollsSideways() {
        val layout = MapLayout.of(full, available = 240f)
        assertTrue(layout.width > 240f)
        assertTrue(layout.pieces.all { it.box.w >= MapLayout.MIN_COLUMN })
    }

    @Test
    fun everyBoxIsAtLeastATouchTargetHigh() {
        assertTrue(MapLayout.of(full, available = 360f).pieces.all { it.box.h >= 48f })
    }

    @Test
    fun aBoxHoldsThreeLinesOfItsLabelWhateverTheFontScale() {
        listOf(1f, 1.3f, 2f).forEach { scale ->
            val layout = MapLayout.of(full, available = 360f, fontScale = scale)
            val lines = 3 * MapLayout.LINE * scale + MapLayout.PADDING
            assertTrue("scale $scale", layout.pieces.filter { it.target !is MapTarget.Idea }.all { it.box.h >= lines })
            val boxes = layout.pieces.map { it.box }
            for (i in boxes.indices) for (j in i + 1 until boxes.size) assertFalse(boxes[i].overlaps(boxes[j]))
            assertTrue(layout.pieces.all { it.box.bottom <= layout.height })
        }
        assertEquals(64f, MapLayout.of(full, available = 360f).pieces.last().box.h, 0.01f)
    }

    @Test
    fun aTappedBoxIsFoundAgainInTheMapReadAfterAWrite() {
        val before = MapLayout.of(map(listOf(node("a", "a1"))), available = 360f)
        val tapped = before.target("a") as MapTarget.Node
        assertEquals(1, tapped.children)
        val after = MapLayout.of(map(listOf(node("a", "a1", "a2"))), available = 360f)
        assertEquals(2, (after.target(tapped.key) as MapTarget.Node).children)
        assertEquals(MapTarget.Branch("interest", "Intérêt"), after.target("branch:interest"))
        assertEquals(null, MapLayout.of(map(), available = 360f).target("a")) // removed meanwhile
    }

    @Test
    fun anEmptyBranchStillTakesItsOwnRow() {
        val pieces = MapLayout.of(map(listOf(node("a")), emptyList(), listOf(node("b"))), available = 360f).pieces
        val boxes = pieces.map { it.box }
        for (i in boxes.indices) for (j in i + 1 until boxes.size) assertFalse(boxes[i].overlaps(boxes[j]))
    }

    @Test
    fun aLevelDeeperThanTheContractAllowsIsNotDrawn() {
        val deep = MapNode("x", "x", listOf(MapNode("y", "y", listOf(MapNode("z", "z")))))
        val keys = MapLayout.of(map(listOf(deep)), available = 360f).pieces.map { it.target.key }
        assertTrue("y" in keys)
        assertFalse("z" in keys)
    }
}
