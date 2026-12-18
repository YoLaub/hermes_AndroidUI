package com.example.hermes.budget.bank

import com.example.hermes.budget.overview.BankLink
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Which bank links to announce (SPEC-bank-sync §3.5): once when the consent ends within 14 days, once when expired. */
object BankNotice {
    data class Notice(val key: String, val text: String)

    private val shortDay = DateTimeFormatter.ofPattern("dd/MM")

    fun toAnnounce(links: List<BankLink>, today: LocalDate, announced: Set<String>): List<Notice> = links.mapNotNull { link ->
        when {
            link.expired -> Notice("${link.id}:expired",
                "${link.aspsp} : l'accord a expiré, les opérations n'arrivent plus. Relie la banque à nouveau.")
            BankText.endsSoon(link, today) -> {
                val end = OffsetDateTime.parse(link.validUntil).atZoneSameInstant(ZoneId.of("Europe/Paris"))
                Notice("${link.id}:soon",
                    "${link.aspsp} : l'accord se termine le ${end.format(shortDay)}. Relie la banque à nouveau dans l'app.")
            }
            else -> null
        }?.takeIf { it.key !in announced }
    }

    /**
     * The announced keys still true today. A relink keeps the link's id with a fresh consent, so its old keys go and
     * its next end is announced again; keys of removed links go too.
     */
    fun kept(announced: Set<String>, links: List<BankLink>, today: LocalDate): Set<String> {
        val current = links.flatMap { link ->
            listOfNotNull(if (link.expired) "${link.id}:expired" else null,
                if (link.expired || BankText.endsSoon(link, today)) "${link.id}:soon" else null)
        }.toSet()
        return announced.filterTo(mutableSetOf()) { it in current }
    }
}
