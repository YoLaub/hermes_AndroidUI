package store.johnworld.famille

import java.time.LocalDate
import kotlinx.coroutines.flow.update
import store.johnworld.famille.relay.GastonReply
import store.johnworld.famille.relay.WeekMeal

/** One question and what came of it. Neither a reply nor a failure: Gaston is thinking. */
data class Exchange(
    val id: Int,
    val question: String,
    val reply: GastonReply? = null,
    val failed: Boolean = false,
    /** What the parent decided about the reply's proposal, on this phone. */
    val accepted: Boolean? = null,
)

/** The conversation lives in memory only: closing the app forgets it, what was confirmed is in the menu or the list. */
data class ChatState(val exchanges: List<Exchange> = emptyList(), val draft: String = "") {
    val waiting: Boolean get() = exchanges.lastOrNull()?.let { it.reply == null && !it.failed } == true

    fun decided(proposalId: String, accepted: Boolean) =
        copy(exchanges = exchanges.map { if (it.reply?.proposal?.proposalId == proposalId) it.copy(accepted = accepted) else it })
}

private fun GastonStore.chat(change: ChatState.() -> ChatState) = current.update { it.copy(chat = it.chat.change()) }
private fun ChatState.with(id: Int, change: Exchange.() -> Exchange) = copy(exchanges = exchanges.map { if (it.id == id) it.change() else it })

/** The message being written, kept when the parent looks at another tab. */
fun GastonStore.write(text: String) = chat { copy(draft = text) }

/** Sends one message. Without an answer it stays in the thread, marked, and the parent decides whether to ask again. */
suspend fun GastonStore.ask(words: String) {
    val question = words.trim()
    if (question.isEmpty() || current.value.chat.waiting) return
    val id = (current.value.chat.exchanges.lastOrNull()?.id ?: 0) + 1
    chat { ChatState(exchanges + Exchange(id, question)) }

    weekAsked(question, clock().toLocalDate())?.let { asked ->
        val job = planWeek(asked.monday)
        return chat {
            with(id) {
                if (job == null) copy(failed = true)
                else copy(reply = GastonReply("Je prépare la semaine du ${dayAndMonth(LocalDate.parse(job.weekStart))}. Vous la relirez dans l’onglet Repas."))
            }
        }
    }

    var proposed = false
    val answered = attempt(onFailure = { chat { with(id) { copy(failed = true) } } }) { api ->
        val reply = api.ask(question)
        proposed = reply.proposal != null;
        { state: GastonState ->
            state.copy(chat = state.chat.with(id) { copy(reply = reply) },
                proposals = state.proposals.filter { it.proposalId != reply.proposal?.proposalId } + listOfNotNull(reply.proposal))
        }
    }
    if (answered && proposed) refresh()
}

suspend fun GastonStore.askAgain(exchange: Exchange) {
    if (current.value.chat.waiting) return
    chat { copy(exchanges = exchanges - exchange) }
    ask(exchange.question)
}

/** A request to plan a week; [monday] is null when the parent did not say which. */
data class WeekAsked(val monday: LocalDate?)

/** A whole week takes minutes: it goes to the planning job, not through a sentence. */
fun weekAsked(message: String, today: LocalDate): WeekAsked? {
    val words = message.lowercase()
    if ("planifi" !in words || "semaine" !in words) return null
    return WeekAsked(when {
        "semaine prochaine" in words -> mondayOf(today).plusWeeks(1)
        "cette semaine" in words -> mondayOf(today)
        else -> null
    })
}

/** The seven days a recipe can be placed on, each with the meal it would replace. */
fun freeChoice(state: GastonState, today: LocalDate): List<Pair<MealSlot, WeekMeal?>> = (0L..6L).flatMap { ahead ->
    listOf("déjeuner", "dîner").map { type ->
        val slot = MealSlot(today.plusDays(ahead).toString(), type)
        slot to state.today?.weekMeals?.firstOrNull { it.slot == slot }
    }
}
