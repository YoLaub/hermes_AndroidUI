package com.example.hermes.tdah.project

import com.example.hermes.tdah.data.IdeaMap
import com.example.hermes.tdah.data.MapNode

/** What a box of the mind map stands for: the idea, one of its 5 fixed branches, or a free node. */
sealed interface MapTarget {
    /** Unique on one map: "idea", "branch:<branch>", or the node's id. */
    val key: String

    data object Idea : MapTarget {
        override val key = "idea"
    }

    data class Branch(val branch: String, val label: String) : MapTarget {
        override val key get() = "branch:$branch"
    }

    /** [parentId] null: right under its [branch]; otherwise a sub-node (the last level). [children]: its sub-nodes. */
    data class Node(val id: String, val label: String, val branch: String, val parentId: String?, val children: Int = 0) :
        MapTarget {
        override val key get() = id
        val subNode: Boolean get() = parentId != null
    }
}

/** A rectangle in dp, from its top-left corner. */
data class Box(val x: Float, val y: Float, val w: Float, val h: Float) {
    val right get() = x + w
    val bottom get() = y + h
    val midY get() = y + h / 2

    fun overlaps(other: Box): Boolean = x < other.right && other.x < right && y < other.bottom && other.y < bottom

    /** The point lies on this box's edge or inside it. */
    fun touches(point: Pair<Float, Float>): Boolean = point.first in x..right && point.second in y..bottom
}

data class MapPiece(val target: MapTarget, val label: String, val box: Box)

/** A line between a parent and a child: right-angled segments from the parent's edge to the child's. */
data class MapEdge(val points: List<Pair<Float, Float>>)

/**
 * Spec §12.5: the map's automatic layout, nothing placed by hand. The idea on top, centred; below it three columns,
 * left to right: the branches, their nodes, the sub-nodes. Every leaf takes its own row and a parent sits in the
 * middle of its children's rows, so boxes never overlap; a phone scrolls the map down, sideways only when narrower than
 * three legible columns. Up to 30 nodes on 3 levels below the idea (spec §12.5); a deeper level is not drawn.
 */
data class MapLayout(val pieces: List<MapPiece>, val edges: List<MapEdge>, val width: Float, val height: Float) {
    /** The box with this [MapTarget.key] as this map shows it now (ex. its sub-node count), null once it is gone. */
    fun target(key: String): MapTarget? = pieces.firstOrNull { it.target.key == key }?.target

    companion object {
        /** A column is never narrower: about 13 characters a line at 14 sp. */
        const val MIN_COLUMN = 104f
        const val SPINE = 12f
        const val GAP = 14f
        /** A box's least height; it grows so three lines of its label fit at the phone's font scale. */
        const val BOX = 64f
        /** One line of a label at font scale 1 (14 sp text, 18 sp line height), and the box's own padding. */
        const val LINE = 18f
        const val PADDING = 10f
        const val ROW_GAP = 10f
        const val BRANCH_GAP = 18f
        const val IDEA = 72f
        const val IDEA_GAP = 28f

        /** [fontScale]: the phone's text size setting, so a label's three lines always fit and end with an ellipsis. */
        fun of(map: IdeaMap, available: Float, fontScale: Float = 1f): MapLayout {
            val box = maxOf(BOX, 3 * LINE * fontScale + PADDING)
            val column = maxOf(MIN_COLUMN, (available - SPINE - 2 * GAP) / 3)
            val x = List(3) { SPINE + it * (column + GAP) }
            val width = SPINE + 3 * column + 2 * GAP
            val ideaW = minOf(width - SPINE, 2 * column + GAP)
            val idea = Box(SPINE + (width - SPINE - ideaW) / 2, 0f, ideaW, maxOf(IDEA, box))
            val pieces = mutableListOf(MapPiece(MapTarget.Idea, map.title, idea))
            val edges = mutableListOf<MapEdge>()
            val bus = idea.bottom + IDEA_GAP / 2
            var top = idea.bottom + IDEA_GAP
            val pitch = box + ROW_GAP

            fun link(parent: Box, child: Box) {
                val elbow = parent.right + GAP / 2
                edges += MapEdge(listOf(parent.right to parent.midY, elbow to parent.midY, elbow to child.midY, child.x to child.midY))
            }

            map.branches.forEach { branch ->
                var row = 0
                fun place(level: Int, rows: Int): Box {
                    val y = top + (row + (rows - 1) / 2f) * pitch
                    return Box(x[level], y, column, box)
                }
                val placedNodes = mutableListOf<Pair<MapPiece, List<MapPiece>>>()
                branch.nodes.forEach { node ->
                    val children = node.children
                    val nodeBox = place(1, maxOf(1, children.size))
                    val subs = children.mapIndexed { i, child ->
                        MapPiece(MapTarget.Node(child.id, child.label, branch.branch, node.id), child.label,
                            Box(x[2], top + (row + i) * pitch, column, box))
                    }
                    placedNodes += MapPiece(nodeTarget(node, branch.branch), node.label, nodeBox) to subs
                    row += maxOf(1, children.size)
                }
                val rows = maxOf(1, row)
                val branchBox = Box(x[0], top + (rows - 1) / 2f * pitch, column, box)
                pieces += MapPiece(MapTarget.Branch(branch.branch, branch.label), branch.label, branchBox)
                val ideaX = idea.x + idea.w / 2
                edges += MapEdge(listOf(ideaX to idea.bottom, ideaX to bus, SPINE / 2 to bus, SPINE / 2 to branchBox.midY,
                    branchBox.x to branchBox.midY))
                placedNodes.forEach { (node, subs) ->
                    pieces += node
                    link(branchBox, node.box)
                    subs.forEach { pieces += it; link(node.box, it.box) }
                }
                top += rows * pitch + BRANCH_GAP
            }
            return MapLayout(pieces, edges, width, top - BRANCH_GAP - ROW_GAP)
        }

        private fun nodeTarget(node: MapNode, branch: String) =
            MapTarget.Node(node.id, node.label, branch, parentId = null, children = node.children.size)
    }
}
