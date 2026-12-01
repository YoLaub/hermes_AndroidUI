package com.example.hermes.budget.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** SPEC-budget-hermes §8: explicit sign on every amount, two decimals in detail, whole euros for categories. */
class MoneyTest {

    /** Writes amounts readably: `_` is the thousands narrow no-break space, `~` the no-break space before €. */
    private fun expect(pattern: String) = pattern.replace('_', ' ').replace('~', ' ')

    @Test
    fun spendingCarriesAMinusSignAndTwoDecimals() {
        assertEquals(expect("−42,50~€"), Money.format(-4250))
    }

    @Test
    fun incomeCarriesAPlusSign() {
        assertEquals(expect("+2_500,00~€"), Money.format(250000))
    }

    @Test
    fun zeroHasNoSign() {
        assertEquals(expect("0,00~€"), Money.format(0))
    }

    @Test
    fun anAmountNeverWrapsBecauseItHasNoBreakableSpace() {
        assertEquals(expect("+1_234_567,89~€"), Money.format(123456789))
        assertFalse(Money.format(123456789).contains(' '))
    }

    @Test
    fun categoryAmountsAreRoundedToTheEuroHalfAwayFromZero() {
        assertEquals(expect("−43~€"), Money.formatWhole(-4250))
        assertEquals(expect("−42~€"), Money.formatWhole(-4249))
        assertEquals(expect("+1~€"), Money.formatWhole(50))
    }

    @Test
    fun balancesCanHideThePlusSign() {
        assertEquals(expect("1_200,00~€"), Money.format(120000, signed = false))
        assertEquals(expect("−5,00~€"), Money.format(-500, signed = false))
    }
}
