package com.example.hermes.tdah.overview

import kotlin.math.roundToInt

/**
 * The Overview map's zoom (spec §12.6, mock-up `Vue-ensemble-carte`): « − » and « + » step through the mock-up's
 * levels, each button off at its limit; no pinch. The map opens at 100 % (the mock-up opens at 85 %, where it hides
 * the counts: decided "name and count", so the counts show from the start).
 */
data class MapZoom private constructor(val step: Int) {
    /** The map's size against its 100 % layout. */
    val scale: Float get() = LEVELS[step]

    /** As the mock-up: the text grows at 60 % of the map's pace when zoomed in, and never shrinks. */
    val textScale: Float get() = if (scale > 1f) 1f + (scale - 1f) * 0.6f else 1f

    /** Below 100 % the shapes are too small for a second line: only the names show (mock-up). */
    val showsCounts: Boolean get() = scale >= 1f

    /** « 85 % », a no-break space before the sign as French writes it. */
    val percent: String get() = "${(scale * 100).roundToInt()} %"

    val canZoomIn: Boolean get() = step < LEVELS.lastIndex
    val canZoomOut: Boolean get() = step > 0

    fun zoomIn(): MapZoom = if (canZoomIn) MapZoom(step + 1) else this
    fun zoomOut(): MapZoom = if (canZoomOut) MapZoom(step - 1) else this

    companion object {
        private val LEVELS = listOf(0.85f, 1f, 1.3f, 1.6f)
        val LOWEST = MapZoom(0)
        val START = MapZoom(1)
        val HIGHEST = MapZoom(LEVELS.lastIndex)

        /** The zoom at a kept [step] (ex. after a rotation); one out of range is the start. */
        fun at(step: Int): MapZoom = if (step in LEVELS.indices) MapZoom(step) else START
    }
}
