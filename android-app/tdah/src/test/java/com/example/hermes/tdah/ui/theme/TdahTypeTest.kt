package com.example.hermes.tdah.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.ResourceFont
import androidx.compose.ui.unit.sp
import com.example.hermes.tdah.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The type scale of spec §7: Fraunces for the current action, Atkinson Hyperlegible elsewhere, never under 14 sp. */
class TdahTypeTest {
    /** Every public TextStyle of TdahType, found by reflection so a new style cannot escape the rules. */
    private val styles: Map<String, TextStyle> = TdahType::class.java.methods
        .filter { it.returnType == TextStyle::class.java && it.parameterCount == 0 && it.name.startsWith("get") }
        .associate { it.name.removePrefix("get") to it.invoke(TdahType) as TextStyle }

    private fun resources(style: TextStyle): Set<Int> =
        (style.fontFamily as? FontListFontFamily)?.fonts.orEmpty().map { (it as ResourceFont).resId }.toSet()

    @Test
    fun theScaleIsFound() {
        assertTrue(styles.keys.containsAll(listOf("Action", "Heading", "PageTitle", "Body", "BodyStrong", "Secondary", "Label")))
    }

    @Test
    fun neverUnder14() {
        styles.forEach { (name, style) -> assertTrue("$name is ${style.fontSize}", style.fontSize.value >= 14.sp.value) }
    }

    @Test
    fun theCurrentActionIsInFraunces() {
        assertEquals(setOf(R.font.fraunces), resources(TdahType.Action))
        assertEquals(setOf(R.font.fraunces), resources(TdahType.Heading))
    }

    @Test
    fun everythingElseIsInAtkinsonHyperlegible() {
        val atkinson = setOf(R.font.atkinson_regular, R.font.atkinson_bold)
        styles.filterKeys { it != "Action" && it != "Heading" }
            .forEach { (name, style) -> assertEquals(name, atkinson, resources(style)) }
    }
}
