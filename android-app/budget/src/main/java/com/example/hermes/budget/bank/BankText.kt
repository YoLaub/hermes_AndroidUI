package com.example.hermes.budget.bank

import com.example.hermes.budget.overview.BankLink
import com.example.hermes.budget.ui.Money
import java.text.Normalizer
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** What the Banques screen and the expiry notice say about a bank link (SPEC-bank-sync §3). Times in Paris time. */
object BankText {
    private val paris = ZoneId.of("Europe/Paris")
    private val day = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    private val shortDay = DateTimeFormatter.ofPattern("dd/MM")
    private val hour = DateTimeFormatter.ofPattern("HH:mm")
    const val NOTICE_DAYS = 14L

    fun status(link: BankLink): String {
        if (link.expired) return "Accord expiré : relie à nouveau la banque"
        val until = "Relié jusqu'au ${local(link.validUntil).format(day)}"
        val fetched = link.lastFetchAt?.let { local(it) }
            ?.let { "mis à jour le ${it.format(shortDay)} à ${it.format(hour)}" } ?: "pas encore mis à jour"
        return "$until · $fetched"
    }

    /** A line to show under the status, or null when all is well. */
    fun problem(link: BankLink): String? = when {
        link.expired -> null
        link.lastError == "BANK_UNAVAILABLE" -> "La banque n'a pas répondu à la dernière mise à jour"
        (link.balanceGap ?: 0L) != 0L -> "Écart avec le solde de la banque : ${Money.format(link.balanceGap!!)}"
        else -> null
    }

    /** The consent ends within [NOTICE_DAYS] days: time to link again. */
    fun endsSoon(link: BankLink, today: LocalDate): Boolean =
        !link.expired && ChronoUnit.DAYS.between(today, local(link.validUntil).toLocalDate()) <= NOTICE_DAYS

    /** The banks whose name holds every typed word, ignoring case and accents; nothing before a word is typed. */
    fun matching(banks: List<String>, typed: String): List<String> {
        val words = plain(typed).split(" ").filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        return banks.filter { name -> plain(name).let { n -> words.all { it in n } } }
    }

    private fun local(time: String) = OffsetDateTime.parse(time).atZoneSameInstant(paris)

    private fun plain(text: String) = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
}
