package com.example.hermes.tdah.overview

/** One line of the Overview's list view; [key] is unique in the list. */
sealed interface ListEntry {
    val key: String

    /** The unavailable banner (offline). */
    data object Banner : ListEntry {
        override val key = "banner"
    }

    /** Loading, a problem, or nothing yet: the screen says which. */
    data object Status : ListEntry {
        override val key = "status"
    }

    /** [open]: its rows show; [toggles]: it can be folded (« Fait »). */
    data class Header(val section: Section, val open: Boolean, val toggles: Boolean) : ListEntry {
        override val key get() = "h-${section.state}"
    }

    data class Line(val state: String, val row: Row) : ListEntry {
        override val key get() = "$state-${row.id}"
    }

    data object ProjectsHeader : ListEntry {
        override val key = "h-projects"
    }

    data class ProjectsNote(val text: String) : ListEntry {
        override val key = "projects-note"
    }

    data class ProjectCard(val project: ProjectRow) : ListEntry {
        override val key get() = "p-${project.id}"
    }
}

/**
 * The Overview's list view, line by line (spec §7, mock-up `Vue-ensemble`): the waiting drops and the near deadlines,
 * then the projects once read, then the items by state; a collapsed section shows its rows only once [opened]. Known
 * in advance, so a zone of the map opens the list at its section (spec §12.6).
 */
object OverviewList {
    fun of(sections: List<Section>, projects: List<ProjectRow>, projectsNote: String?, read: Boolean, banner: Boolean,
           status: Boolean, opened: Boolean): List<ListEntry> {
        val (head, rest) = sections.partition { it.state == Sections.WAITING || it.state == Sections.DEADLINES }
        return buildList {
            if (banner) add(ListEntry.Banner)
            if (status) add(ListEntry.Status)
            addSections(head, opened)
            if (read) {
                add(ListEntry.ProjectsHeader)
                projectsNote?.let { add(ListEntry.ProjectsNote(it)) }
                projects.forEach { add(ListEntry.ProjectCard(it)) }
            }
            addSections(rest, opened)
        }
    }

    /** Where the list shows this section's header ([Section.state]); null when the list has no such section. */
    fun indexOf(entries: List<ListEntry>, state: String): Int? =
        entries.indexOfFirst { it is ListEntry.Header && it.section.state == state }.takeIf { it >= 0 }

    private fun MutableList<ListEntry>.addSections(sections: List<Section>, opened: Boolean) = sections.forEach {
        val open = !it.collapsed || opened
        add(ListEntry.Header(it, open, toggles = it.collapsed))
        if (open) it.rows.forEach { row -> add(ListEntry.Line(it.state, row)) }
    }
}
