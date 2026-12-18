package com.example.hermes.budget

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.hermes.features.chat.MAX_ATTACHMENT_BYTES
import com.example.hermes.features.chat.attachmentSizeError
import com.example.hermes.features.chat.resolveAttachmentMime
import com.example.hermes.features.chat.toChatAttachment
import java.time.LocalDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.hermes.budget.agent.ChatState
import com.example.hermes.budget.agent.MarioClient
import com.example.hermes.budget.data.BudgetSettings
import com.example.hermes.budget.data.Connection
import com.example.hermes.budget.data.ConnectionForm
import com.example.hermes.budget.overview.BudgetApi
import com.example.hermes.budget.overview.Month
import com.example.hermes.budget.overview.Scope
import com.example.hermes.budget.overview.Summary
import com.example.hermes.core.model.HermesSseEvent
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import com.example.hermes.core.network.AuthInterceptor
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The overview tab: which month and scope, and what the relay answered. */
data class OverviewState(
    val month: Month = Month.of(LocalDate.now()),
    val scope: Scope = Scope.All,
    val loading: Boolean = false,
    val summary: Summary? = null,
    val problem: Problem? = null,
) {
    enum class Problem { NoToken, TokenRejected, Network }
}

/** The À venir tab: the relay's forecast or the problem that prevented it. */
data class UpcomingState(
    val forecast: com.example.hermes.budget.overview.Forecast? = null,
    val loading: Boolean = false,
    val problem: OverviewState.Problem? = null,
)

/** The Bilan tab: Mario's reviews, newest first, and the one on screen. */
data class ReviewState(
    val reviews: List<com.example.hermes.budget.overview.Review> = emptyList(),
    val shownId: String? = null,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val problem: OverviewState.Problem? = null,
) {
    val shown: com.example.hermes.budget.overview.Review? get() = reviews.firstOrNull { it.id == shownId } ?: reviews.firstOrNull()
}

/** The list behind "Tout voir" or a category of Aperçu: the month's transactions of one filter. */
data class TransactionsState(
    val filter: com.example.hermes.budget.overview.TxnFilter,
    val title: String,
    val month: Month,
    val scope: Scope,
    val loading: Boolean = true,
    val items: List<com.example.hermes.budget.overview.Txn> = emptyList(),
    val problem: OverviewState.Problem? = null,
    val step: Step = Step.List,
    /** The categories offered at the Choose step: active ones, each group followed by its categories. */
    val categories: List<com.example.hermes.budget.overview.Category> = emptyList(),
    val busy: Boolean = false,
    val message: String? = null,
) {
    /** List -> Choose (a category for one transaction) -> Create (a new category for it). */
    sealed interface Step {
        data object List : Step
        data class Choose(val txn: com.example.hermes.budget.overview.Txn) : Step
        data class Create(val txn: com.example.hermes.budget.overview.Txn) : Step
    }

    fun choosing(txn: com.example.hermes.budget.overview.Txn) = copy(step = Step.Choose(txn), message = null)

    fun creating(): TransactionsState = when (val current = step) {
        is Step.Choose -> copy(step = Step.Create(current.txn), message = null)
        else -> this
    }

    /** One step back; null when the list itself closes. */
    fun back(): TransactionsState? = when (val current = step) {
        Step.List -> null
        is Step.Choose -> copy(step = Step.List, message = null)
        is Step.Create -> copy(step = Step.Choose(current.txn), message = null)
    }

    /**
     * Back on the list after filing a transaction under [categoryId]: it leaves a list it no longer belongs to
     * (Non classé, its old category) and is updated in place elsewhere (the whole month, its new category).
     */
    fun classified(txnId: String, categoryId: String): TransactionsState {
        val stays = when (filter) {
            com.example.hermes.budget.overview.TxnFilter.All -> true
            com.example.hermes.budget.overview.TxnFilter.Unclassified -> false
            is com.example.hermes.budget.overview.TxnFilter.Category -> filter.id == categoryId
        }
        val updated = if (stays) items.map { if (it.id == txnId) it.copy(categoryId = categoryId, status = "ok", reviewHint = null) else it }
        else items.filterNot { it.id == txnId }
        return copy(step = Step.List, items = updated, busy = false, message = null)
    }

    /** Back on the list after marking a transfer between own accounts: it leaves category lists, stays in the month. */
    fun transferred(txnId: String): TransactionsState {
        val updated = if (filter == com.example.hermes.budget.overview.TxnFilter.All) items.map {
            if (it.id == txnId) it.copy(kind = "internal_transfer", categoryId = null, status = "ok", reviewHint = null) else it
        } else items.filterNot { it.id == txnId }
        return copy(step = Step.List, items = updated, busy = false, message = null)
    }

    companion object {
        fun choices(all: kotlin.collections.List<com.example.hermes.budget.overview.Category>) =
            com.example.hermes.budget.categories.CategoryGroups.ordered(all.filterNot { it.archived })
    }
}

/** The Banques screen (SPEC-bank-sync): linked accounts, the banks the relay can link, the last problem. */
data class BanksState(
    val links: List<com.example.hermes.budget.overview.BankLink> = emptyList(),
    val banks: List<String> = emptyList(),
    val loading: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
)

/** The categories screen: the list from the relay, a merge waiting for validation, the last problem. */
data class CategoriesState(
    val categories: List<com.example.hermes.budget.overview.Category> = emptyList(),
    val loading: Boolean = false,
    val busy: Boolean = false,
    val validation: com.example.hermes.budget.overview.PendingValidation? = null,
    val message: String? = null,
)

sealed interface AppState {
    data object Loading : AppState
    data class Setup(val form: ConnectionForm, val saving: Boolean = false, val failure: String? = null) : AppState
    data class Ready(val connection: Connection) : AppState
}

/** Holds the connection and the conversation with Mario. The WebUI session id is kept, so it survives restarts. */
class BudgetViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = BudgetSettings(app)
    private val auth = AuthInterceptor()
    private var client: MarioClient? = null
    private var sessionId: String? = null
    private var streamId: String? = null
    private var streamJob: Job? = null
    /** Changes the relay made from this time on belong to the current turn (2 minutes of margin for clock skew). */
    private var turnSince: String? = null

    private val _app = MutableStateFlow<AppState>(AppState.Loading)
    val app: StateFlow<AppState> = _app

    private val _chat = MutableStateFlow(ChatState())
    val chat: StateFlow<ChatState> = _chat

    private var api: BudgetApi? = null
    private var overviewJob: Job? = null
    private val _overview = MutableStateFlow(OverviewState())
    val overview: StateFlow<OverviewState> = _overview

    private val _upcoming = MutableStateFlow(UpcomingState())
    val upcoming: StateFlow<UpcomingState> = _upcoming

    fun refreshUpcoming() {
        val relay = api ?: run {
            _upcoming.value = UpcomingState(problem = OverviewState.Problem.NoToken)
            return
        }
        _upcoming.update { it.copy(loading = true, problem = null) }
        viewModelScope.launch {
            runCatching { relay.forecast(30) }
                .onSuccess { f -> _upcoming.value = UpcomingState(forecast = f) }
                .onFailure { error ->
                    Log.w(TAG, "event=forecast_failed reason=${error.javaClass.simpleName}")
                    _upcoming.value = UpcomingState(problem = if (error is BudgetApi.TokenRejected)
                        OverviewState.Problem.TokenRejected else OverviewState.Problem.Network)
                }
        }
    }

    private val _review = MutableStateFlow(ReviewState())
    val review: StateFlow<ReviewState> = _review

    fun refreshReview() {
        val relay = api ?: run {
            _review.value = ReviewState(problem = OverviewState.Problem.NoToken)
            return
        }
        _review.update { it.copy(loading = true, problem = null) }
        viewModelScope.launch {
            runCatching { relay.reviews() }
                .onSuccess { found -> _review.update { ReviewState(found, it.shownId, loaded = true) } }
                .onFailure { error ->
                    Log.w(TAG, "event=reviews_failed reason=${error.javaClass.simpleName}")
                    _review.update { it.copy(loading = false, problem = if (error is BudgetApi.TokenRejected)
                        OverviewState.Problem.TokenRejected else OverviewState.Problem.Network) }
                }
        }
    }

    private val _reviewTabRequested = MutableStateFlow(false)
    /** True when the review notice was tapped: the tabs switch to Bilan, then call [reviewTabOpened]. */
    val reviewTabRequested: StateFlow<Boolean> = _reviewTabRequested

    fun requestReviewTab() {
        _reviewTabRequested.value = true
    }

    fun reviewTabOpened() {
        _reviewTabRequested.value = false
    }

    /** The latest review is on screen: the background check will not announce it. */
    fun latestReviewSeen(id: String) {
        viewModelScope.launch { settings.saveSeenReviewId(id) }
    }

    fun showReview(id: String) {
        _review.update { it.copy(shownId = id) }
    }

    private var transactionsJob: Job? = null
    private val _transactions = MutableStateFlow<TransactionsState?>(null)
    val transactions: StateFlow<TransactionsState?> = _transactions

    /** Opens the list for the overview's current month and scope. */
    fun openTransactions(filter: com.example.hermes.budget.overview.TxnFilter, title: String) {
        val shown = _overview.value
        _transactions.value = TransactionsState(filter, title, shown.month, shown.scope)
        refreshTransactions()
    }

    fun closeTransactions() {
        transactionsJob?.cancel()
        _transactions.value = null
        refreshOverview() // amounts per category may have moved
    }

    /** The system back or the arrow: one step of the classify flow, or closes the list. */
    fun backFromTransactions() {
        val back = _transactions.value?.back()
        if (back == null) closeTransactions() else _transactions.value = back
    }

    /** A list -> an operation: offers the active categories. */
    fun chooseCategoryFor(txn: com.example.hermes.budget.overview.Txn) {
        val relay = api ?: return
        _transactions.update { it?.choosing(txn) }
        viewModelScope.launch {
            runCatching { relay.categories() }
                .onSuccess { all -> _transactions.update { it?.copy(categories = TransactionsState.choices(all)) } }
                .onFailure { e -> _transactions.update { it?.copy(message = refusal(e, "Chargement impossible")) } }
        }
    }

    fun newCategoryForChoice() = _transactions.update { it?.creating() }

    /** Files the transaction under an existing category, then back to the list with a toast. */
    fun classifyInto(category: com.example.hermes.budget.overview.Category) {
        val relay = api ?: return
        val txn = (_transactions.value?.step as? TransactionsState.Step.Choose)?.txn ?: return
        _transactions.update { it?.copy(busy = true, message = null) }
        viewModelScope.launch {
            runCatching { relay.classify(txn.id, category.id) }
                .onSuccess {
                    _transactions.update { it?.classified(txn.id, category.id) }
                    toast(getApplication<Application>().getString(R.string.classify_saved, category.name))
                }
                .onFailure { e -> _transactions.update { it?.copy(busy = false, message = refusal(e, "Classement impossible")) } }
        }
    }

    /** Marks the chosen transaction as a transfer between own accounts, then back to the list with a toast. */
    fun markInternalTransfer() {
        val relay = api ?: return
        val txn = (_transactions.value?.step as? TransactionsState.Step.Choose)?.txn ?: return
        _transactions.update { it?.copy(busy = true, message = null) }
        viewModelScope.launch {
            runCatching { relay.markInternalTransfer(txn.id) }
                .onSuccess {
                    _transactions.update { it?.transferred(txn.id) }
                    toast(getApplication<Application>().getString(R.string.classify_transfer_saved))
                }
                .onFailure { e -> _transactions.update { it?.copy(busy = false, message = refusal(e, "Enregistrement impossible")) } }
        }
    }

    /** Creates the category, files the transaction under it, then back to the list with a toast. */
    fun createAndClassify(fields: Map<String, Any?>) {
        val relay = api ?: return
        val txn = (_transactions.value?.step as? TransactionsState.Step.Create)?.txn ?: return
        val name = fields["name"] as? String ?: return
        _transactions.update { it?.copy(busy = true, message = null) }
        viewModelScope.launch {
            val created = runCatching { relay.createCategory(fields).id ?: error("no id") }
            val id = created.getOrElse { e ->
                _transactions.update { it?.copy(busy = false, message = refusal(e, "Création impossible")) }
                return@launch
            }
            runCatching { relay.classify(txn.id, id) }
                .onSuccess {
                    _transactions.update { it?.classified(txn.id, id) }
                    toast(getApplication<Application>().getString(R.string.classify_created_saved, name))
                }
                .onFailure { e -> // the category exists now: back to the choice, where it is listed
                    _transactions.update { it?.copy(busy = false, message = refusal(e, "Catégorie créée, classement impossible")) }
                    chooseCategoryFor(txn)
                }
        }
    }

    private fun toast(text: String) =
        android.widget.Toast.makeText(getApplication(), text, android.widget.Toast.LENGTH_SHORT).show()

    fun refreshTransactions() {
        val wanted = _transactions.value ?: return
        val relay = api ?: run {
            _transactions.value = wanted.copy(loading = false, problem = OverviewState.Problem.NoToken)
            return
        }
        transactionsJob?.cancel()
        _transactions.value = wanted.copy(loading = true, problem = null)
        transactionsJob = viewModelScope.launch {
            val result = runCatching { relay.transactions(wanted.month, wanted.scope, wanted.filter) }
            if (result.exceptionOrNull() is kotlinx.coroutines.CancellationException) return@launch
            _transactions.update { state ->
                state?.let {
                    result.fold(
                        onSuccess = { items -> it.copy(loading = false, items = items) },
                        onFailure = { error ->
                            Log.w(TAG, "event=transactions_failed reason=${error.javaClass.simpleName}")
                            it.copy(loading = false, problem = if (error is BudgetApi.TokenRejected)
                                OverviewState.Problem.TokenRejected else OverviewState.Problem.Network)
                        },
                    )
                }
            }
        }
    }

    private val _banks = MutableStateFlow(BanksState())
    val banks: StateFlow<BanksState> = _banks

    fun loadBanks() {
        val relay = api ?: run {
            _banks.update { it.copy(message = "Ajoute le jeton budget dans la connexion.") }
            return
        }
        _banks.update { it.copy(loading = true, message = null) }
        viewModelScope.launch {
            val links = runCatching { relay.bankLinks() }
            val names = runCatching { relay.banks() }
            _banks.update {
                it.copy(loading = false, links = links.getOrDefault(it.links), banks = names.getOrDefault(it.banks),
                    message = (links.exceptionOrNull() ?: names.exceptionOrNull())?.let { e -> refusal(e, "Chargement impossible") })
            }
        }
    }

    /** Asks the relay for the bank's page, then [open]s it in the browser; the bank sends the holder back to the relay. */
    fun linkBank(bank: String, open: (String) -> Unit) {
        val relay = api ?: return
        _banks.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val result = runCatching { relay.startBankLink(bank) }
            _banks.update { it.copy(busy = false, message = result.exceptionOrNull()?.let { e -> refusal(e, "Liaison impossible") }) }
            result.getOrNull()?.let(open)
        }
    }

    fun unlinkBank(id: String) {
        val relay = api ?: return
        _banks.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val result = runCatching { relay.unlinkBank(id) }
            _banks.update { it.copy(busy = false, message = result.exceptionOrNull()?.let { e -> refusal(e, "Impossible de délier") }) }
            loadBanks()
        }
    }

    private val _categories = MutableStateFlow(CategoriesState())
    val categories: StateFlow<CategoriesState> = _categories

    fun loadCategories() {
        val relay = api ?: run {
            _categories.update { it.copy(message = "Ajoute le jeton budget dans la connexion.") }
            return
        }
        _categories.update { it.copy(loading = true, message = null) }
        viewModelScope.launch {
            runCatching { relay.categories() }
                .onSuccess { list -> _categories.update { it.copy(loading = false, categories = list) } }
                .onFailure { error -> _categories.update { it.copy(loading = false, message = refusal(error, "Chargement impossible")) } }
        }
    }

    /** Creates (id null) or updates a category; true when the relay accepted it. */
    fun saveCategory(id: String?, fields: Map<String, Any?>, done: (Boolean) -> Unit) {
        val relay = api ?: return done(false)
        _categories.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val result = runCatching { if (id == null) relay.createCategory(fields) else relay.updateCategory(id, fields) }
            _categories.update { it.copy(busy = false, message = result.exceptionOrNull()?.let { e -> refusal(e, "Enregistrement impossible") }) }
            if (result.isSuccess) loadCategories()
            done(result.isSuccess)
        }
    }

    fun mergeCategories(sources: List<String>, target: String, done: (Boolean) -> Unit) {
        val relay = api ?: return done(false)
        _categories.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val result = runCatching { relay.mergeCategories(sources, target) }
            val error = result.exceptionOrNull()
            if (error is BudgetApi.Refused && error.code == "BUDGET_VALIDATION_REQUIRED" && error.confirmationId != null) {
                val now = relayTime(ZonedDateTime.now(ZoneOffset.UTC))
                val validation = com.example.hermes.budget.overview.PendingValidation(error.confirmationId,
                    "budget_merge_categories", "user", error.impact ?: com.example.hermes.budget.overview.Impact(0), "", now,
                    relayTime(ZonedDateTime.now(ZoneOffset.UTC).plusMinutes(30)))
                _categories.update { it.copy(busy = false, validation = validation) }
                done(false)
                return@launch
            }
            _categories.update { it.copy(busy = false, message = error?.let { refusal(it, "Fusion impossible") }) }
            if (result.isSuccess) loadCategories()
            done(result.isSuccess)
        }
    }

    fun answerMergeValidation(confirm: Boolean) {
        val relay = api ?: return
        val validation = _categories.value.validation ?: return
        _categories.update { it.copy(busy = true, validation = null) }
        viewModelScope.launch {
            val result = runCatching { if (confirm) relay.confirm(validation.id) else relay.reject(validation.id) }
            _categories.update { it.copy(busy = false, message = result.exceptionOrNull()?.let { e -> refusal(e, "Fusion impossible") }) }
            loadCategories()
        }
    }

    init {
        auth.onSessionCookieUpdated = { cookie -> viewModelScope.launch { settings.saveSessionCookie(cookie) } }
        viewModelScope.launch {
            val connection = settings.connection()
            if (connection == null) {
                _app.value = AppState.Setup(ConnectionForm(BudgetSettings.DEFAULT_WEBUI_URL,
                    BudgetSettings.DEFAULT_RELAY_URL, "", ""))
            } else {
                auth.sessionCookie = settings.sessionCookie()
                open(connection)
                sessionId = settings.sessionId()
                loadHistory()
                refreshLedger()
            }
        }
    }

    fun save(connection: Connection) {
        val setup = _app.value as? AppState.Setup ?: AppState.Setup(ConnectionForm("", "", "", ""))
        _app.value = setup.copy(saving = true, failure = null)
        viewModelScope.launch {
            auth.sessionCookie = null
            val candidate = MarioClient(connection.webuiUrl, { connection.password }, auth)
            val login = candidate.login()
            if (login.isFailure) {
                Log.w(TAG, "event=login_failed reason=${login.exceptionOrNull()?.javaClass?.simpleName}")
                _app.value = setup.copy(saving = false, failure = "Connexion refusée : vérifie l'adresse et le mot de passe.")
                return@launch
            }
            if (!settings.save(connection)) {
                _app.value = setup.copy(saving = false, failure = "Impossible de chiffrer les secrets sur ce téléphone.")
                return@launch
            }
            settings.saveSessionCookie(auth.sessionCookie)
            sessionId = null
            _chat.value = ChatState()
            open(connection, candidate)
        }
    }

    fun editConnection() {
        val ready = _app.value as? AppState.Ready ?: return
        val c = ready.connection
        _app.value = AppState.Setup(ConnectionForm(c.webuiUrl, c.relayUrl, c.password, c.budgetToken.orEmpty()))
    }

    /** Reads a picked file or photo, then uploads it to Mario's session; it waits in the composer until sent. */
    fun attach(uri: Uri) {
        val mario = client ?: return
        if (_chat.value.uploading || _chat.value.streaming) return
        _chat.update { it.uploadStarted() }
        viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) { readPicked(uri) }
                if (file == null) {
                    _chat.update { it.uploadFailed("Fichier illisible") }
                    return@launch
                }
                attachmentSizeError(file.size)?.let { reason ->
                    _chat.update { it.uploadFailed(reason) }
                    return@launch
                }
                val upload = inSession(mario) { mario.upload(it, file.name, file.bytes, file.mime) }
                _chat.update { it.attached(upload.toChatAttachment()) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "event=upload_failed reason=${e.javaClass.simpleName}")
                _chat.update { it.uploadFailed("Envoi du fichier impossible") }
            }
        }
    }

    fun detach(path: String) = _chat.update { it.detached(path) }

    /** Where the camera writes a receipt photo before it is attached (shared through the FileProvider). */
    fun newPhotoUri(): Uri {
        val context = getApplication<Application>()
        val dir = java.io.File(context.cacheDir, "photos").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // photos are uploaded right away; keep none on the phone
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        val photo = java.io.File(dir, "ticket-$stamp.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.files", photo)
    }

    /** [bytes] stay empty when the declared [size] is already over the limit: the file is not read at all. */
    private class Picked(val name: String, val mime: String, val bytes: ByteArray, val size: Long)

    private fun readPicked(uri: Uri): Picked? {
        val resolver = getApplication<Application>().contentResolver
        var name = "fichier"
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.let { name = it }
                if (!c.isNull(1)) size = c.getLong(1)
            }
        }
        val mime = resolveAttachmentMime(resolver.getType(uri))
        if (size > MAX_ATTACHMENT_BYTES) return Picked(name, mime, ByteArray(0), size)
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        if (bytes.isEmpty()) return null
        return Picked(name, mime, bytes, bytes.size.toLong())
    }

    private suspend fun session(mario: MarioClient): String = sessionId ?: mario.newSession().also {
        sessionId = it
        settings.saveSessionId(it)
    }

    /** Runs [block] in Mario's session; when the WebUI no longer serves it, runs it once more in a new one. */
    private suspend fun <T> inSession(mario: MarioClient, block: suspend (String) -> T): T = try {
        block(session(mario))
    } catch (gone: com.example.hermes.budget.agent.SessionGone) {
        Log.w(TAG, "event=session_gone action=new_session")
        forgetSession()
        block(session(mario))
    }

    private suspend fun forgetSession() {
        sessionId = null
        settings.saveSessionId(null)
    }

    /** Sends now, or queues the message while Mario answers: it leaves with the next turn. */
    fun send(text: String) {
        if (client == null) return
        val files = _chat.value.attachments
        if ((text.isBlank() && files.isEmpty()) || _chat.value.uploading) return
        if (_chat.value.streaming) {
            _chat.update { it.enqueue(text.trim()) }
            return
        }
        if (_chat.value.queued.isNotEmpty()) { // left waiting by an error: they leave now, with this one
            _chat.update { it.enqueue(text.trim()) }
            sendQueued(afterError = true)
            return
        }
        _chat.update { it.send(text.trim()) }
        startTurn(com.example.hermes.budget.agent.Outgoing(text.trim(), files))
    }

    fun unqueue(index: Int) = _chat.update { it.unqueue(index) }

    private fun startTurn(outgoing: com.example.hermes.budget.agent.Outgoing) {
        val mario = client ?: return
        turnSince = relayTime(ZonedDateTime.now(ZoneOffset.UTC).minusMinutes(2))
        streamJob = viewModelScope.launch {
            try {
                val stream = inSession(mario) { mario.start(it, outgoing.text, outgoing.attachments) }
                streamId = stream
                mario.stream(stream).collect { event -> _chat.update { it.on(event) } }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "event=turn_failed reason=${e.javaClass.simpleName}")
                _chat.update { it.on(HermesSseEvent.Error(e.message ?: "Erreur réseau")) }
            } finally {
                streamId = null
                if (_chat.value.streaming) _chat.update { it.on(HermesSseEvent.StreamEnd(null)) }
                refreshLedger()
            }
            sendQueued()
        }
    }

    /** After a turn, the queued messages leave together; after an error they wait for the next send. */
    private fun sendQueued(afterError: Boolean = false) {
        if (_chat.value.error != null && !afterError) return
        var outgoing: com.example.hermes.budget.agent.Outgoing? = null
        _chat.update { state -> state.flushQueue()?.let { (next, out) -> outgoing = out; next } ?: state }
        outgoing?.let(::startTurn)
    }

    fun refreshLedger() {
        val relay = api ?: return
        val since = turnSince
        viewModelScope.launch {
            runCatching {
                if (since != null) _chat.update { it.withReceipts(relay.changes(since)) }
                _chat.update { it.withValidations(relay.pending()) }
            }.onFailure { Log.w(TAG, "event=ledger_failed reason=${it.javaClass.simpleName}") }
        }
    }

    fun undo(changeGroupId: String) {
        val relay = api ?: return
        viewModelScope.launch {
            runCatching { relay.undo(changeGroupId) }
                .onSuccess { _chat.update { it.undone(changeGroupId) } }
                .onFailure { error -> _chat.update { it.copy(error = refusal(error, "Annulation impossible")) } }
        }
    }

    fun confirm(pendingId: String) {
        val relay = api ?: return
        val pending = _chat.value.validations.firstOrNull { it.id == pendingId } ?: return
        viewModelScope.launch {
            runCatching {
                val receipt = relay.confirm(pendingId)
                val group = receipt.changeGroupId?.let { id -> relay.changes(pending.createdAt).firstOrNull { it.changeGroupId == id } }
                if (group != null) _chat.update { it.confirmed(pendingId, group).copy(error = null) }
                else _chat.update { it.withValidations(it.validations.filterNot { v -> v.id == pendingId }) }
            }.onFailure { error ->
                _chat.update { it.copy(error = refusal(error, "Validation impossible")) }
                refreshLedger()
            }
        }
    }

    fun reject(pendingId: String) {
        val relay = api ?: return
        viewModelScope.launch {
            runCatching { relay.reject(pendingId) }
                .onSuccess { _chat.update { it.rejected(pendingId).copy(error = null) } }
            refreshLedger()
        }
    }

    private fun refusal(error: Throwable, prefix: String): String = when (error) {
        is BudgetApi.Refused -> when (error.code) {
            "BUDGET_UNDO_REFUSED" -> "$prefix : une modification plus récente en dépend, ou c'est déjà annulé."
            "BUDGET_NOT_FOUND" -> "$prefix : ce qu'elle visait n'existe plus, ou la demande a expiré ou déjà été traitée."
            "BANK_UNAVAILABLE" -> "$prefix : la banque ne répond pas, ou la liaison bancaire n'est pas encore active sur le relais."
            "BANK_LINK_EXPIRED" -> "$prefix : l'accord donné à la banque a expiré, relie-la à nouveau."
            else -> "$prefix (${error.code})."
        }
        is BudgetApi.TokenRejected -> "$prefix : le relais refuse le jeton budget."
        else -> "$prefix : le relais ne répond pas."
    }

    private fun relayTime(time: ZonedDateTime): String =
        time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSS")) + "+00:00"

    fun answer(reply: String) {
        val session = sessionId ?: return
        _chat.update { it.answered() }
        viewModelScope.launch { runCatching { client?.answer(session, reply) } }
    }

    fun approve(approvalId: String, approved: Boolean) {
        val session = sessionId ?: return
        _chat.update { it.answered() }
        viewModelScope.launch { runCatching { client?.approve(session, approvalId, approved) } }
    }

    fun stop() {
        val stream = streamId ?: return
        viewModelScope.launch { runCatching { client?.cancel(stream) } }
    }

    fun newConversation() {
        streamJob?.cancel()
        stop()
        sessionId = null
        _chat.value = ChatState()
        viewModelScope.launch { settings.saveSessionId(null) }
    }

    private fun open(connection: Connection, existing: MarioClient? = null) {
        client = existing ?: MarioClient(connection.webuiUrl, { connection.password }, auth)
        api = connection.budgetToken?.let { BudgetApi(connection.relayUrl, it) }
        _overview.value = OverviewState()
        _app.value = AppState.Ready(connection)
    }

    fun showMonth(month: Month) {
        _overview.update { it.copy(month = month) }
        refreshOverview()
    }

    fun showScope(scope: Scope) {
        _overview.update { it.copy(scope = scope) }
        refreshOverview()
    }

    /** Reloads the overview for the current month and scope; an older request in flight is dropped. */
    fun refreshOverview() {
        val relay = api ?: run {
            _overview.update { it.copy(loading = false, summary = null, problem = OverviewState.Problem.NoToken) }
            return
        }
        val wanted = _overview.value
        overviewJob?.cancel()
        _overview.update { it.copy(loading = true, problem = null) }
        overviewJob = viewModelScope.launch {
            val result = runCatching { relay.summary(wanted.month, wanted.scope) }
            _overview.update { state ->
                result.fold(
                    onSuccess = { state.copy(loading = false, summary = it, problem = null) },
                    onFailure = { error ->
                        if (error is kotlinx.coroutines.CancellationException) throw error
                        Log.w(TAG, "event=overview_failed reason=${error.javaClass.simpleName}")
                        val problem = if (error is BudgetApi.TokenRejected) OverviewState.Problem.TokenRejected
                        else OverviewState.Problem.Network
                        state.copy(loading = false, summary = null, problem = problem)
                    },
                )
            }
        }
    }

    private suspend fun loadHistory() {
        val session = sessionId ?: return
        runCatching { client?.history(session).orEmpty() }
            .onSuccess { _chat.value = ChatState.fromHistory(it) }
            .onFailure {
                Log.w(TAG, "event=history_failed reason=${it.javaClass.simpleName}")
                if (it is com.example.hermes.budget.agent.SessionGone) forgetSession()
            }
    }

    private companion object {
        const val TAG = "BudgetViewModel"
    }
}
