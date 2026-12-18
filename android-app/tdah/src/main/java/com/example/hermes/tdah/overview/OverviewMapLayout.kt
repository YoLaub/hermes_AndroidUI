package com.example.hermes.tdah.overview

import com.example.hermes.tdah.project.Box

/**
 * Where one shape sits at 100 %: its round shape of [diameter], centred at the top of its [box]; [hasChip]: a mission
 * chip hangs under it, inside the same box.
 */
data class MapSpot(val shape: MapShape, val box: Box, val diameter: Float, val hasChip: Boolean) {
    val centre: Pair<Float, Float> get() = (box.x + box.w / 2) to (box.y + diameter / 2)
}

/**
 * Spec §12.6: the Overview map's automatic layout at 100 %, in the mock-up's 372 dp. Shapes take turns in two lanes,
 * left then right, each one starting half-way down the one before, so the map reads as a calm zig-zag from top to
 * bottom; the lanes never share a point, and a shape starts below the last one of its lane, so nothing overlaps. A
 * fuller zone is a bigger round (as the mock-up), up to [LARGEST]; each shape is linked to the one before.
 */
data class OverviewMapLayout(val spots: List<MapSpot>, val links: List<Pair<Pair<Float, Float>, Pair<Float, Float>>>,
                             val width: Float, val height: Float) {
    companion object {
        const val WIDTH = 372f
        /** Each lane's width; a chip longer than it ends with an ellipsis (TalkBack reads it whole). */
        const val LANE = 184f
        const val SMALLEST = 104f
        const val LARGEST = 144f
        const val PROJECT = 120f
        /** The 36 dp chip overlaps its shape by 8 dp. */
        const val CHIP_BELOW = 28f
        private const val GAP = 16f
        private const val EDGE = 6f
        private const val LANES_APART = WIDTH - 2 * LANE

        fun of(shapes: List<MapShape>): OverviewMapLayout {
            val spots = mutableListOf<MapSpot>()
            shapes.forEachIndexed { i, shape ->
                val diameter = diameter(shape)
                val hasChip = shape is MapShape.ProjectShape && shape.chip != null
                val w = if (hasChip) LANE else diameter
                val h = diameter + if (hasChip) CHIP_BELOW else 0f
                val laneX = if (i % 2 == 0) 0f else LANE + LANES_APART
                val top = maxOf(
                    EDGE,
                    spots.getOrNull(i - 1)?.let { it.box.y + it.box.h / 2 } ?: EDGE,
                    spots.getOrNull(i - 2)?.let { it.box.bottom + GAP } ?: EDGE,
                )
                spots += MapSpot(shape, Box(laneX + (LANE - w) / 2, top, w, h), diameter, hasChip)
            }
            val links = spots.zipWithNext { a, b -> a.centre to b.centre }
            val height = spots.maxOfOrNull { it.box.bottom + EDGE } ?: 0f
            return OverviewMapLayout(spots, links, WIDTH, height)
        }

        private fun diameter(shape: MapShape): Float = when (shape) {
            is MapShape.Zone -> (96f + 8f * shape.count.coerceAtMost(6)).coerceIn(SMALLEST, LARGEST)
            is MapShape.ProjectShape -> PROJECT
        }
    }
}
