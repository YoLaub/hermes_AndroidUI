package com.example.hermes.tdah.ui.mission

import com.example.hermes.tdah.ui.theme.TdahType
import org.junit.Assert.assertEquals
import org.junit.Test

/** The document's headings use the theme's type scale, largest first (#118). */
class DocumentHeadingStyleTest {
    @Test
    fun levelsFollowTheTypeScale() {
        assertEquals(TdahType.Heading, documentHeadingStyle(1))
        assertEquals(TdahType.PageTitle, documentHeadingStyle(2))
        assertEquals(TdahType.BodyStrong, documentHeadingStyle(3))
    }
}
