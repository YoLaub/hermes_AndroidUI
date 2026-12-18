package com.example.hermes.budget.bank

import com.example.hermes.budget.overview.BankLink
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class BankNoticeTest {
    private val today = LocalDate.of(2026, 12, 18)
    private fun link(id: String, until: String, status: String = "active") =
        BankLink(id, "BoursoBank", "a", "${until}T09:00:00+00:00", status)

    @Test
    fun aLinkEndingSoonIsAnnouncedOnceThenAgainWhenExpired() {
        val soon = listOf(link("l1", "2026-12-30"))
        val first = BankNotice.toAnnounce(soon, today, emptySet())
        assertEquals(listOf("l1:soon"), first.map { it.key })
        assertEquals("BoursoBank : l'accord se termine le 30/12. Relie la banque à nouveau dans l'app.", first.single().text)
        assertEquals(emptyList<String>(), BankNotice.toAnnounce(soon, today, setOf("l1:soon")).map { it.key })

        val expired = listOf(link("l1", "2026-12-30", status = "expired"))
        val second = BankNotice.toAnnounce(expired, today, setOf("l1:soon"))
        assertEquals(listOf("l1:expired"), second.map { it.key })
        assertEquals("BoursoBank : l'accord a expiré, les opérations n'arrivent plus. Relie la banque à nouveau.",
            second.single().text)
    }

    @Test
    fun aLinkFarFromItsEndSaysNothing() {
        assertEquals(emptyList<String>(), BankNotice.toAnnounce(listOf(link("l1", "2027-06-16")), today, emptySet()).map { it.key })
    }

    @Test
    fun keysOfLinksThatAreGoneAreForgotten() {
        assertEquals(setOf("l1:soon"), BankNotice.kept(setOf("l1:soon", "old:expired"), listOf(link("l1", "2026-12-30")), today))
    }

    @Test
    fun aRelinkedBankIsAnnouncedAgainAtItsNextEnd() {
        val relinked = listOf(link("l1", "2027-06-16"))
        val kept = BankNotice.kept(setOf("l1:soon", "l1:expired"), relinked, today)
        assertEquals(emptySet<String>(), kept)
        val later = LocalDate.of(2027, 6, 5)
        assertEquals(listOf("l1:soon"), BankNotice.toAnnounce(relinked, later, kept).map { it.key })
    }
}
