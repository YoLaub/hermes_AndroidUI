package com.example.hermes.tdah.overview

/**
 * The two views of the Overview (spec §12.6): « Liste » / « Carte ». The list opens the first time, then the last view
 * chosen, kept on the phone ([encode] / [decode]).
 */
enum class OverviewView(val label: String, private val stored: String) {
    LIST("Liste", "list"),
    MAP("Carte", "map");

    fun encode(): String = stored

    companion object {
        /** Nothing stored yet, or a value this app does not know: the list. */
        fun decode(stored: String?): OverviewView = entries.firstOrNull { it.stored == stored } ?: LIST
    }
}
