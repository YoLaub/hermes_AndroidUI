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

/**
 * Spec §12.6: [chosen] is the person's choice on the switch, kept on the phone; [shown] is what shows now. A zone of
 * the map shows the list without changing the choice; each visit shows the choice again. [picked]: the person used the
 * switch, so the stored choice read late at start-up never overrides it.
 */
data class OverviewViews(val chosen: OverviewView = OverviewView.LIST, val shown: OverviewView = OverviewView.LIST,
                         val picked: Boolean = false) {
    fun loaded(stored: OverviewView): OverviewViews = if (picked) this else copy(chosen = stored, shown = stored)
    fun choose(view: OverviewView): OverviewViews = OverviewViews(view, view, picked = true)
    fun showList(): OverviewViews = copy(shown = OverviewView.LIST)
    fun visit(): OverviewViews = copy(shown = chosen)
}
