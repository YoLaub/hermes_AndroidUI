package store.johnworld.famille

import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import store.johnworld.famille.relay.Proposal

/** The relay refuses more. */
const val MAX_TICKET_BYTES = 5 * 1024 * 1024

/** The longest side of a photo that is sent: small print stays readable, and the photo stays light. */
const val PHOTO_SIDE = 3000

/** A receipt ready to leave. Nothing else goes with it: no file name, no place, no date. */
class Ticket(val bytes: ByteArray, val mime: String)

sealed interface TicketReading {
    /** One object per reading, so that a reading given up is recognized when its answer comes. */
    class Underway : TicketReading
    data class Read(val proposalId: String) : TicketReading
    data class Problem(val title: String, val text: String, val fromCamera: Boolean) : TicketReading
}

data class TicketLine(val label: String, val quantity: String?, val doubtful: Boolean)

/** The positions ticked at first: what Gaston read without hesitation. */
fun sureLines(lines: List<TicketLine>): Set<Int> = lines.indices.filterNot { lines[it].doubtful }.toSet()

/** By how much a picture is divided when opened, a power of two: never under [PHOTO_SIDE] when it was above. */
fun reduction(width: Int, height: Int): Int = generateSequence(1) { it * 2 }.first { maxOf(width, height) / (it * 2) < PHOTO_SIDE }

/** Sends one receipt to be read. Gaston only proposes: nothing enters the stock here. */
suspend fun GastonStore.readTicket(fromCamera: Boolean, load: () -> Ticket?) {
    if (current.value.ticket is TicketReading.Underway) return
    val reading = TicketReading.Underway()
    current.update { it.copy(ticket = reading) }
    fun end(result: TicketReading) = current.update { if (it.ticket === reading) it.copy(ticket = result) else it }
    fun fail(title: String, text: String) = end(TicketReading.Problem(title, text, fromCamera))
    fun tooHeavy() = fail("Fichier trop lourd.", "Choisissez un fichier de 5 Mo au plus. Aucun article n’a été ajouté.")
    fun unreadable() = fail("Ticket illisible.",
        if (fromCamera) "La photo est floue ou coupée. Aucun article n’a été ajouté." else "Gaston n’y a reconnu aucun article. Rien n’a été ajouté.")

    val ticket = withContext(io) { load() }
        ?: return fail("Fichier illisible.", "Ce fichier ne s’ouvre pas. Choisissez une photo ou un PDF.")
    if (ticket.bytes.size > MAX_TICKET_BYTES) return tooHeavy()

    var nothingRead = false
    attempt(
        onFailure = { fail("Pas de réponse.", "Si Gaston a quand même lu le ticket, vous le trouverez dans Aujourd’hui. Vérifiez avant de recommencer.") },
        onRefusal = {
            when (it) {
                413 -> tooHeavy()
                422 -> unreadable()
                else -> fail("Gaston ne peut pas lire de ticket pour l’instant.", "Aucun article n’a été ajouté. Réessayez plus tard.")
            }
        },
    ) { api ->
        val proposal = api.readReceipt(ticket.bytes, ticket.mime)
        nothingRead = proposal == null;
        { state: GastonState ->
            // Together: the page that opens on the reading needs the proposal to be there.
            if (proposal == null) state else state.copy(proposals = state.proposals.filter { it.proposalId != proposal.proposalId } + proposal,
                ticket = if (state.ticket === reading) TicketReading.Read(proposal.proposalId) else state.ticket)
        }
    }
    if (nothingRead) unreadable()
}

fun GastonStore.leaveTicket() = current.update {
    it.copy(ticket = null, notice = if (it.ticket is TicketReading.Underway) Notice("Si Gaston reconnaît des articles, ils vous attendront dans Aujourd’hui.") else it.notice)
}

private val barcodes = Regex("\\d{8,14}")

/** The name of a scanned product, for the parent to check; null when it is to be written by hand. */
suspend fun GastonStore.productNamed(barcode: String): String? {
    if (!barcodes.matches(barcode)) { say(UNKNOWN_PRODUCT); return null }
    var name: String? = null
    attempt(onFailure = { say("Pas de réponse : écrivez le nom de l’article.") }, onRefusal = {
        say(if (it == 404 || it == 422) UNKNOWN_PRODUCT else "Le catalogue des produits ne répond pas : écrivez le nom de l’article.")
    }) { api ->
        name = api.productName(barcode);
        { state: GastonState -> state }
    }
    return name
}

private const val UNKNOWN_PRODUCT = "Produit inconnu : écrivez son nom."

/** Asks Gaston what is missing for the meals to come. His list is a proposal. */
suspend fun GastonStore.askForList() {
    if (current.value.listAsked) return
    current.update { it.copy(listAsked = true) }
    attempt(onFailure = { say("Gaston n’a pas répondu. Rien n’a été changé.") }) { api ->
        val reply = api.ask("Gaston, fais la liste de courses.");
        { state: GastonState ->
            state.copy(proposals = state.proposals.filter { it.proposalId != reply.proposal?.proposalId } + listOfNotNull(reply.proposal),
                notice = if (reply.proposal == null) Notice(reply.message) else state.notice)
        }
    }
    current.update { it.copy(listAsked = false) }
}

/** Lists Gaston suggests, shown above the parents' own. A week carries its list with it, and is reviewed elsewhere. */
fun proposedLists(state: GastonState): List<Proposal> = state.proposals.filter { isShoppingList(it) }
