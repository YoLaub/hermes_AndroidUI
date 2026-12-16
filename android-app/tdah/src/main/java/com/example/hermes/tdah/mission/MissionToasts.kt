package com.example.hermes.tdah.mission

import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.data.TdahApi

/**
 * The toast after the person's decision on a mission: from the relay's own receipt, undoable when it wrote a change
 * group (the receipt pattern of Now); on a refusal, what the relay said, never a success it did not give.
 */
object MissionToasts {
    fun granted(capability: String, receipt: TdahApi.WriteReceipt): Toast = written(receipt,
        if (capability == "calendar.write") CALENDAR_GRANTED else "Autorisation accordée : ${Capabilities.name(capability)}",
        "Déjà accordée : ${Capabilities.name(capability)}")

    /** Mock-up 12b: the access granted, the person still confirms each appointment. */
    private const val CALENDAR_GRANTED = "Accès accordé — Je ne crée toujours rien sans ta confirmation."

    /** Mock-up 12a: an appointment refused; the relay gives no group back. */
    fun appointmentRejected(): Toast = Toast("Refusé — Rien n’a été créé.")

    /** Android did not give the calendar permission: nothing was sent to the relay, the proposal stays open. */
    fun calendarDenied(cancelling: Boolean): Toast = Toast("Android n’a pas donné l’accès au calendrier : " +
        "rien n’a été ${if (cancelling) "supprimé" else "créé"}. Tu peux l’accorder dans les réglages du téléphone.")

    fun revoked(capability: String, receipt: TdahApi.WriteReceipt): Toast = written(receipt,
        "Autorisation retirée : ${Capabilities.name(capability)}", "Déjà retirée : ${Capabilities.name(capability)}")

    fun verified(verified: Boolean, receipt: TdahApi.WriteReceipt): Toast =
        Toast(if (verified) "Résultat vérifié" else "Vérification retirée", receipt.changeGroupId)

    /** The relay ran the frozen action: its write is the agent's, undoable as one group with the mission's status. */
    fun confirmed(receipt: TdahApi.WriteReceipt): Toast = Toast("Action confirmée : l’agent l’a faite", receipt.changeGroupId)

    /** A rejection is logged as the person's change but the relay gives no group back: nothing to undo here. */
    fun rejected(): Toast = Toast("Action refusée : rien n’a été fait")

    private fun written(receipt: TdahApi.WriteReceipt, done: String, already: String): Toast =
        receipt.changeGroupId?.let { Toast(done, it) } ?: Toast(already)

    /** The write left but no answer came back in time: it may have been made. The screen is read again after. */
    const val UNKNOWN_ANSWER = "Le relais n’a pas répondu à temps : on ne sait pas si c’est fait. L’écran se recharge pour le montrer."

    fun refusal(error: Throwable, prefix: String): Toast = Toast(when (error) {
        is java.io.InterruptedIOException -> UNKNOWN_ANSWER
        is TdahApi.Refused -> "$prefix : ${explained(error.code)} Le relais dit : « ${error.reason} »"
        is TdahApi.TokenRejected -> "$prefix : le relais refuse le jeton."
        else -> "$prefix : le relais ne répond pas."
    })

    /** The codes of spec §5.5 and MOBILE_CONTROL_SPEC.md, in French; the relay's message follows. */
    private fun explained(code: String): String = when (code) {
        "TDAH_NOT_FOUND" -> "introuvable, déjà traité ou expiré."
        "TDAH_NOT_AUTHORISED" -> "autorisation manquante."
        "TDAH_UNDO_REFUSED" -> "une modification plus récente en dépend, ou c’est déjà annulé."
        "INVALID_ARGUMENTS" -> "le relais refuse cette demande."
        else -> "refusé par le relais."
    }
}
