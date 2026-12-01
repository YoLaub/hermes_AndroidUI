package com.example.hermes.budget.ui

import kotlin.math.abs

/**
 * Euro amounts as the spec shows them (§8): an explicit sign (+ or the true minus sign −) so meaning never rests on
 * color alone, a decimal comma, thousands grouped by narrow no-break spaces and a no-break space before €, so an
 * amount never wraps. Amounts are integer cents everywhere; rounding happens only here, for display.
 */
object Money {
    private const val THOUSANDS = ' '
    private const val BEFORE_EURO = " €"
    private const val MINUS = "−"

    /** Two decimals. [signed] = false hides the + (for balances), never the −. */
    fun format(cents: Long, signed: Boolean = true): String {
        val units = abs(cents)
        val text = "${group(units / 100)},${(units % 100).toString().padStart(2, '0')}$BEFORE_EURO"
        return sign(cents, signed) + text
    }

    fun format(cents: Int, signed: Boolean = true): String = format(cents.toLong(), signed)

    /** Rounded to the whole euro, half away from zero (category totals). */
    fun formatWhole(cents: Long): String {
        val euros = (abs(cents) + 50) / 100
        return sign(if (euros == 0L) 0 else cents, signed = true) + group(euros) + BEFORE_EURO
    }

    fun formatWhole(cents: Int): String = formatWhole(cents.toLong())

    private fun sign(cents: Long, signed: Boolean): String = when {
        cents < 0 -> MINUS
        cents > 0 && signed -> "+"
        else -> ""
    }

    private fun group(value: Long): String =
        value.toString().reversed().chunked(3).joinToString(THOUSANDS.toString()).reversed()
}
