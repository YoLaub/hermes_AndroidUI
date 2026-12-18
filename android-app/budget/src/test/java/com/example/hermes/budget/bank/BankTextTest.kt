package com.example.hermes.budget.bank

import com.example.hermes.budget.overview.BankLink
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BankTextTest {
    private fun link(status: String = "active", error: String? = null, gap: Long? = 0, until: String = "2027-06-16T09:00:00+00:00",
                     fetched: String? = "2026-12-18T18:00:00+00:00") =
        BankLink("l1", "BoursoBank", "a1", until, status, fetched, error, gap)

    private val today = LocalDate.of(2026, 12, 18)

    @Test
    fun anActiveLinkSaysUntilWhenAndTheLastUpdate() {
        assertEquals("Relié jusqu'au 16/06/2027 · mis à jour le 18/12 à 19:00", BankText.status(link()))
    }

    @Test
    fun aLinkNeverFetchedSaysSo() {
        assertEquals("Relié jusqu'au 16/06/2027 · pas encore mis à jour", BankText.status(link(fetched = null)))
    }

    @Test
    fun anExpiredLinkAsksToLinkAgain() {
        assertEquals("Accord expiré : relie à nouveau la banque", BankText.status(link(status = "expired")))
    }

    @Test
    fun problemsAreSpelledOut() {
        assertEquals("La banque n'a pas répondu à la dernière mise à jour", BankText.problem(link(error = "BANK_UNAVAILABLE")))
        assertEquals("Écart avec le solde de la banque : \u22127,50 €", BankText.problem(link(gap = -750)))
        assertNull(BankText.problem(link()))
        assertNull(BankText.problem(link(gap = null)))
    }

    @Test
    fun theConsentEndsSoonWithinFourteenDays() {
        assertTrue(BankText.endsSoon(link(until = "2027-01-01T09:00:00+00:00"), today))
        assertFalse(BankText.endsSoon(link(until = "2027-01-02T09:00:00+00:00"), today))
        assertFalse(BankText.endsSoon(link(status = "expired", until = "2026-12-20T09:00:00+00:00"), today))
    }

    @Test
    fun banksAreFilteredByWhatIsTyped() {
        val all = listOf("BoursoBank", "Crédit Mutuel de Bretagne", "Crédit Agricole", "BNP Paribas")
        assertEquals(listOf("Crédit Mutuel de Bretagne"), BankText.matching(all, "mutuel bre"))
        assertEquals(listOf("BoursoBank"), BankText.matching(all, "bourso"))
        assertEquals(emptyList<String>(), BankText.matching(all, ""))
        assertEquals(listOf("Crédit Mutuel de Bretagne", "Crédit Agricole"), BankText.matching(all, "credit"))
    }
}
