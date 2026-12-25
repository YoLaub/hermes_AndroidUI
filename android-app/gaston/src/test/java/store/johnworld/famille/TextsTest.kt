package store.johnworld.famille

import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import store.johnworld.famille.drawing.parseDrawing
import store.johnworld.famille.relay.Proposal
import store.johnworld.famille.relay.ShoppingSuggestion
import store.johnworld.famille.relay.WeekMeal

class TextsTest {
    private fun meal(date: String, type: String) = WeekMeal(date, type, "Plat $type")
    private fun proposal(details: String) = Json { ignoreUnknownKeys = true }
        .decodeFromString<Proposal>("""{"proposal_id":"1","status":"pending_confirmation","effect":"E","details":$details}""")

    @Test fun `the card shows lunch until two, then dinner`() {
        val meals = listOf(meal("2026-12-24", "dîner"), meal("2026-12-24", "déjeuner"), meal("2026-12-25", "déjeuner"))
        assertEquals("déjeuner", nextMeal(meals, LocalDateTime.parse("2026-12-24T13:59"))!!.mealType)
        assertEquals("dîner", nextMeal(meals, LocalDateTime.parse("2026-12-24T14:00"))!!.mealType)
        assertEquals("dîner", nextMeal(meals.take(1), LocalDateTime.parse("2026-12-24T09:00"))!!.mealType)
        assertNull(nextMeal(meals, LocalDateTime.parse("2026-12-25T20:00")))
    }

    @Test fun `dates are written in French`() =
        assertEquals("Jeudi 24 décembre", dayText(LocalDate.parse("2026-12-24")))

    @Test fun `a proposal says what it holds`() {
        assertEquals("Lait, beurre", proposalText(proposal("""{"type":"shopping_list","items":[{"label":"Lait"},{"label":"beurre"}]}""")))
        assertEquals("Vendredi 25 décembre, dîner · 35 min", proposalText(proposal(
            """{"recipe":{"name":"Curry","planning":{"duration_total":"35 min"}},"menu_slot":{"date":"2026-12-25","meal_type":"dîner"}}""")))
        assertNull(proposalText(proposal("""{"type":"report_stock","label":"Lait"}""")))
        assertNull("odd details never break the page", proposalText(proposal("""{"items":"x","recipe":3,"menu_slot":{"date":"?"}}""")))
    }

    @Test fun `only what can be decided in one tap is decided from the day`() {
        assertEquals(true, decidableHere(proposal("""{"type":"shopping_list","items":[]}""")))
        assertEquals(false, decidableHere(proposal("""{"recipe":{"name":"Curry"}}""")))
        assertEquals(false, decidableHere(proposal("""{"type":"receipt_purchase_batch","items":[]}""")))
        assertEquals(false, decidableHere(proposal(
            """{"type":"shopping_list","items":[{"label":"lait"}],"meal_plan":[{"date":"2026-12-28"}]}""")))
    }

    @Test fun `typing finds known articles without accents or case`() {
        val known = listOf("Œufs", "Lait demi-écrémé", "Crème", "Écrémé").map { ShoppingSuggestion(it, null, "Autres") }
        assertEquals(listOf("Écrémé", "Lait demi-écrémé"), suggestionsFor("ECR", known).map { it.label })
        assertEquals(listOf("Œufs"), suggestionsFor("oeu", known).map { it.label })
        assertEquals(emptyList<Any>(), suggestionsFor(" ", known))
    }

    @Test fun `a drawing becomes shapes, with inherited paint and moves`() {
        val shapes = parseDrawing("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100">
            <g transform="translate(50 40)" fill="#fff" opacity="0.5"><circle cx="0" cy="0" r="10"/>
            <path d="M0 0L5 5" fill="none" stroke="#3E6B52" stroke-width="2"/></g></svg>""")!!
        assertEquals("M-10,0a10,10 0 1,0 20,0a10,10 0 1,0 -20,0Z", shapes[0].path)
        assertEquals(0xFFFFFFFF, shapes[0].fill)
        assertEquals(0.5f, shapes[0].alpha)
        assertEquals("translate", shapes[0].moves.single().kind)
        assertEquals(listOf(50f, 40f), shapes[0].moves.single().values)
        assertNull(shapes[1].fill)
        assertEquals(0xFF3E6B52, shapes[1].stroke)
        assertNull(parseDrawing("<svg"))
        assertNull(parseDrawing("<!DOCTYPE svg><svg/>"))
    }

    @Test
    fun `a duration written without a unit is in minutes`() {
        assertEquals("35 min", durationText("35"))
        assertEquals("4 min", durationText(" 4 "))
        assertEquals("1 heure 30 minutes", durationText("1 heure 30 minutes"))
        assertEquals("2 h 15 min", durationText("2 h 15 min"))
        assertEquals("", durationText(" "))
    }
}
