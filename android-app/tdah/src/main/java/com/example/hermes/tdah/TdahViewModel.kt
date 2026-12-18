package com.example.hermes.tdah

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.hermes.core.calendar.CalendarWriter
import com.example.hermes.core.model.HermesSseEvent
import com.example.hermes.core.network.AuthInterceptor
import com.example.hermes.core.model.ChatAttachment
import com.example.hermes.features.chat.toChatAttachment
import com.example.hermes.tdah.overview.OverviewView
import com.example.hermes.tdah.overview.OverviewViews
import com.example.hermes.tdah.agent.ChatState
import com.example.hermes.tdah.calendar.AppointmentFlow
import com.example.hermes.tdah.calendar.RelayAppointments
import com.example.hermes.tdah.calendar.StoredAppointments
import com.example.hermes.tdah.calendar.WriterCalendar
import com.example.hermes.tdah.capture.PhotoDrop
import com.example.hermes.tdah.agent.TdahClient
import com.example.hermes.tdah.data.Connection
import com.example.hermes.tdah.data.ConnectionForm
import com.example.hermes.tdah.data.Home
import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.data.Project
import com.example.hermes.tdah.data.TdahApi
import com.example.hermes.tdah.data.TdahSettings
import com.example.hermes.tdah.mission.AuthorisationRow
import com.example.hermes.tdah.mission.CalendarAsk
import com.example.hermes.tdah.mission.DetailState
import com.example.hermes.tdah.mission.MissionToasts
import com.example.hermes.tdah.mission.Opened
import com.example.hermes.tdah.now.DueDays
import com.example.hermes.tdah.project.MapEdit
import com.example.hermes.tdah.project.MapState
import com.example.hermes.tdah.project.MapTarget
import com.example.hermes.tdah.now.NextActionAsk
import com.example.hermes.tdah.now.OtherChoice
import com.example.hermes.tdah.now.Overload
import com.example.hermes.tdah.now.TriageHold
import com.example.hermes.tdah.now.NowText
import com.example.hermes.tdah.now.NowToasts
import com.example.hermes.tdah.now.Postpone
import com.example.hermes.tdah.notice.ReminderWorker
import com.example.hermes.tdah.offline.AfterTurn
import com.example.hermes.tdah.remind.ReminderChoice
import com.example.hermes.tdah.offline.CaptureOutbox
import com.example.hermes.tdah.offline.CaptureTurn
import com.example.hermes.tdah.offline.GestureOutbox
import com.example.hermes.tdah.offline.GestureSend
import com.example.hermes.tdah.offline.GestureStore
import com.example.hermes.tdah.offline.QueuedGesture
import com.example.hermes.tdah.offline.NetworkBack
import com.example.hermes.tdah.offline.NowData
import com.example.hermes.tdah.offline.OutboxStore
import com.example.hermes.tdah.offline.OutboxTriggers
import com.example.hermes.tdah.offline.PendingCapture
import com.example.hermes.tdah.offline.OverviewData
import com.example.hermes.tdah.offline.Snapshot
import com.example.hermes.tdah.offline.SnapshotStore
import com.example.hermes.tdah.offline.Unreachable
import com.example.hermes.tdah.offline.agentOffReason
import com.example.hermes.tdah.offline.failed
import com.example.hermes.tdah.offline.loaded
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface AppState {
    data object Loading : AppState
    data class Setup(val form: ConnectionForm, val saving: Boolean = false, val failure: String? = null) : AppState
    data class Ready(val connection: Connection) : AppState
}

enum class Problem { NoToken, TokenRejected, Network }

/** A short message after the person's own action, with the receipt to undo it. */
data class Toast(val text: String, val changeGroupId: String? = null)

/**
 * [syncedAt]: when [home] was read from the relay (epoch millis); [offline]: the relay is unreachable, shown read-only;
 * [agentDown]: the WebUI (the agent) is unreachable while the relay may be up.
 */
data class NowState(val loading: Boolean = true, val home: Home? = null, val problem: Problem? = null,
                    val toast: Toast? = null, val busy: Boolean = false, val stillToDo: Boolean = false,
                    val syncedAt: Long? = null, val offline: Boolean = false, val agentDown: Boolean = false,
                    val triageHeld: Overload.Held? = null, val changed: List<String> = emptyList())

/**
 * [groups]: group id -> name, to show each grouped item's group; kept in memory only, not in the offline snapshot.
 * [projects]: every project with its missions, kept in the offline snapshot with the items; null when they could
 * not be read while the items could, and none were known before (unknown).
 */
data class OverviewState(val loading: Boolean = true, val items: List<Item> = emptyList(), val problem: Problem? = null,
                         val syncedAt: Long? = null, val offline: Boolean = false,
                         val groups: Map<String, String> = emptyMap(), val projects: List<Project>? = null)

/** Holds the connection, the Now and Overview data from the relay, and the conversation with the agent. */
class TdahViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = TdahSettings(app)
    /** The last Now and Overview read, kept on the phone for when the relay is down (spec §9). */
    private val snapshots = SnapshotStore(app.filesDir)
    /** Captures not yet accepted by the agent, kept on the phone until sent (spec §9). */
    private val outbox = CaptureOutbox(OutboxStore(app.filesDir))
    /** Faire, Reporter, Abandonner made while the relay was down, kept on the phone until sent (spec §12.4). */
    private val gestureOutbox = GestureOutbox(GestureStore(app.filesDir))
    private val captureTurn = CaptureTurn(outbox) { Log.w(TAG, "event=outbox_not_saved reason=${it.javaClass.simpleName}") }
    private val auth = AuthInterceptor()
    private var client: TdahClient? = null
    private var api: TdahApi? = null
    /** The phone's calendar and its appointment records (spec §5.4, #73). */
    private val calendarWriter = CalendarWriter(app)
    private val appointmentMemory = StoredAppointments(settings)
    /** Writes a validated appointment and reports it; null without a TDAH token. */
    private var appointments: AppointmentFlow? = null
    private var sessionId: String? = null
    private var streamId: String? = null
    private var streamJob: Job? = null
    /** Regrouper requests whose turn's receipt shows as the Now toast (decision D3); each belongs to its own turn. */
    private val receiptAsked = mutableSetOf<String>()
    /** The launch reads (history, earlier changes set aside) are done: until then, no capture leaves. */
    private var startedUp = false

    private val _app = MutableStateFlow<AppState>(AppState.Loading)
    val app: StateFlow<AppState> = _app
    private val _chat = MutableStateFlow(ChatState())
    val chat: StateFlow<ChatState> = _chat
    private val _now = MutableStateFlow(NowState())
    val now: StateFlow<NowState> = _now
    private val _overview = MutableStateFlow(OverviewState())
    val overview: StateFlow<OverviewState> = _overview
    private val _detail = MutableStateFlow<DetailState?>(null)
    /** The project or mission opened from the Overview (screen 4 of spec §7); null: the Overview itself. */
    val detail: StateFlow<DetailState?> = _detail
    private val _ideaMap = MutableStateFlow<MapState?>(null)
    /** The « Carte mentale » of the idea opened from the Overview (spec §12.5); null: not shown. */
    val ideaMap: StateFlow<MapState?> = _ideaMap
    /** The screens opened before the current detail, so Back goes to the one before, then to the Overview. */
    private val detailBack = ArrayDeque<Opened>()
    private val _relayDown = MutableStateFlow(false)
    /** The last relay read failed on the network: the gestures that need the relay or the agent are off. */
    val relayDown: StateFlow<Boolean> = _relayDown
    private val _agentDown = MutableStateFlow(false)
    /** The last WebUI call failed on the network: the gestures that need the agent are off (relay ones stay). */
    val agentDown: StateFlow<Boolean> = _agentDown
    /** Captures kept on the phone, shown "En attente d’envoi" until the agent takes them. */
    val waitingCaptures: StateFlow<List<PendingCapture>> = outbox.waiting
    /** Gestures kept on the phone, shown as waiting on their card until the relay answers. */
    val waitingGestures: StateFlow<List<QueuedGesture>> = gestureOutbox.waiting
    /** The network back while the app is open: retries, so the waiting captures leave on their own (spec §9). */
    private val networkBack = NetworkBack(app) { viewModelScope.launch { onNetworkBack() } }

    private val _reminders = MutableStateFlow(ReminderChoice())
    /** The « Rappels » switch and quiet hours (spec §8.1), as stored. */
    val reminders: StateFlow<ReminderChoice> = _reminders

    private val _overviewViews = MutableStateFlow(OverviewViews())
    /** The Overview's views (spec §12.6): the list until the last one chosen is read from the phone. */
    val overviewViews: StateFlow<OverviewViews> = _overviewViews

    init {
        viewModelScope.launch {
            val stored = OverviewView.decode(settings.overviewView())
            _overviewViews.update { it.loaded(stored) }
        }
        viewModelScope.launch {
            val stored = settings.reminderSettings()
            _reminders.value = ReminderChoice(stored.enabled, stored.quiet.start.hour, stored.quiet.end.hour)
        }
        auth.onSessionCookieUpdated = { cookie -> viewModelScope.launch { settings.saveSessionCookie(cookie) } }
        viewModelScope.launch {
            val connection = settings.connection()
            if (connection == null) {
                _app.value = AppState.Setup(ConnectionForm(TdahSettings.DEFAULT_WEBUI_URL, TdahSettings.DEFAULT_RELAY_URL, "", ""))
            } else {
                auth.sessionCookie = settings.sessionCookie()
                open(connection)
                sessionId = settings.sessionId()
                loadHistory()
                setAsideRecentChanges()
                startedUp = true
                flushOutbox()
            }
        }
        runCatching { networkBack.start() }
            .onFailure { Log.w(TAG, "event=network_watch_failed reason=${it.javaClass.simpleName}") }
    }

    override fun onCleared() {
        networkBack.stop()
    }

    // ── Connection ───────────────────────────────────────────────────────────

    fun save(connection: Connection) {
        val setup = _app.value as? AppState.Setup ?: AppState.Setup(ConnectionForm("", "", "", ""))
        _app.value = setup.copy(saving = true, failure = null)
        viewModelScope.launch {
            auth.sessionCookie = null
            val candidate = TdahClient(connection.webuiUrl, { connection.password }, auth)
            if (candidate.login().isFailure) {
                _app.value = setup.copy(saving = false, failure = "Connexion refusée : vérifie l’adresse et le mot de passe.")
                return@launch
            }
            if (!settings.save(connection)) {
                _app.value = setup.copy(saving = false, failure = "Impossible de chiffrer les secrets sur ce téléphone.")
                return@launch
            }
            settings.saveSessionCookie(auth.sessionCookie)
            withContext(Dispatchers.IO) { snapshots.clear() }
            _now.value = NowState()
            _overview.value = OverviewState()
            _relayDown.value = false
            _agentDown.value = false
            sessionId = null
            _chat.value = ChatState()
            startedUp = true
            open(connection, candidate)
        }
    }

    /** Saved at once (no « Se connecter » needed), then one check, so the change and its alarm apply now. */
    fun setReminders(choice: ReminderChoice) {
        _reminders.value = choice
        viewModelScope.launch {
            settings.saveReminderSettings(choice.enabled, choice.quietStart, choice.quietEnd)
            ReminderWorker.runNow(getApplication())
        }
    }

    fun editConnection() {
        val c = (_app.value as? AppState.Ready)?.connection ?: return
        _app.value = AppState.Setup(ConnectionForm(c.webuiUrl, c.relayUrl, c.password, c.tdahToken.orEmpty()))
    }

    private fun open(connection: Connection, existing: TdahClient? = null) {
        client = existing ?: TdahClient(connection.webuiUrl, { connection.password }, auth)
        api = connection.tdahToken?.let { TdahApi(connection.relayUrl, it) }
        appointments = api?.let {
            AppointmentFlow(RelayAppointments(it), WriterCalendar(calendarWriter), appointmentMemory,
                zone = { TimeZone.getDefault() }, clock = System::currentTimeMillis)
        }
        _app.value = AppState.Ready(connection)
        recoverAppointments()
        refreshNow()
    }

    // ── Now ──────────────────────────────────────────────────────────────────

    fun refreshNow() {
        val relay = api ?: run { _now.update { it.copy(loading = false, home = null, problem = Problem.NoToken) }; return }
        _now.update { it.copy(loading = it.home == null, problem = null) }
        viewModelScope.launch {
            runCatching {
                val home = relay.home()
                home to (home.nextAction == null && NowText.stillToDo(relay.items(state = "open")))
            }
                .onSuccess { (home, stillToDo) ->
                    val snapshot = Snapshot(NowData(home, stillToDo), System.currentTimeMillis())
                    _relayDown.value = false
                    val held = heldTriage(relay)
                    _now.update { it.loaded(snapshot.value, snapshot.savedAt).copy(triageHeld = held) }
                    keep { snapshots.saveNow(snapshot) }
                    if (gestureOutbox.waiting.value.isNotEmpty()) flushGestures()
                }
                .onFailure { e ->
                    val problem = problemOf(e)
                    _relayDown.value = problem == Problem.Network
                    val cached = if (problem == Problem.Network) kept { snapshots.now() } else null
                    val held = heldTriage(relay = null)
                    _now.update { it.failed(problem, cached).copy(triageHeld = held) }
                }
        }
    }

    fun done(item: Item) = triage(item, "done", null, null, "Marquée comme faite")

    fun postpone(item: Item, choice: Postpone, reason: String?) =
        triage(item, "postponed", reason, choice.date(LocalDate.now()), "Reportée : ${choice.label.lowercase()}",
            postpone = choice)

    fun abandon(item: Item, reason: String?) =
        triage(item, "abandoned", reason, null, "Abandonnée, visible dans l’historique")

    fun delegate(item: Item, to: String, reason: String?) =
        triage(item, "delegated", reason, null, NowText.delegated(to), delegatedTo = to)

    private fun triage(item: Item, state: String, reason: String?, until: String?, message: String,
                       delegatedTo: String? = null, postpone: Postpone? = null) {
        val relay = api ?: return
        _now.update { it.copy(busy = true) }
        viewModelScope.launch {
            // Spec §12.4: offline, Faire, Reporter and Abandonner are kept on the phone, never shown as done.
            if (_now.value.offline) {
                if (!keepGesture(item, state, reason, until, message, postpone)) {
                    _now.update { it.copy(toast = Toast("Pas enregistré : le relais ne répond pas.")) }
                }
                _now.update { it.copy(busy = false) }
                return@launch
            }
            runCatching { relay.setState(item.id, state, reason, until, delegatedTo) }
                .onSuccess { receipt ->
                    _now.update { it.copy(busy = false, toast = Toast(message, receipt.changeGroupId)) }
                    askNextAfter(state)
                }
                .onFailure { e ->
                    val kept = GestureSend.keepOnFailure(state, e) && keepGesture(item, state, reason, until, message, postpone)
                    _now.update { it.copy(busy = false, toast = if (kept) it.toast else Toast(refusal(e, "Pas enregistré"))) }
                }
            refreshNow()
        }
    }

    /** Issue #56: the stored reason must stay true, so the agent chooses again (the person stays on Now). */
    private fun askNextAfter(state: String) {
        if (NextActionAsk.afterGesture(state, _now.value.agentOffReason != null, _chat.value)) send(NextActionAsk.REQUEST)
    }

    private suspend fun keepGesture(item: Item, state: String, reason: String?, until: String?, message: String,
                                    postpone: Postpone?): Boolean =
        withContext(Dispatchers.IO) {
            runCatching { gestureOutbox.add(item, state, reason, until, message, postpone) }
                .onFailure { Log.w(TAG, "event=gesture_not_saved reason=${it.javaClass.simpleName}") }.getOrNull() != null
        }

    /**
     * Sends the kept gestures, oldest first, each with the item as read (spec §12.4). Written: its toast with Annuler.
     * Changed since: dropped, and Now says « Pas fait ». Refused: dropped, said as any refusal. Not reached: it waits.
     */
    private fun flushGestures() {
        val relay = api ?: return
        viewModelScope.launch {
            var answered = false
            while (true) {
                val gesture = gestureOutbox.claim() ?: break
                // A postpone is dated on the day it leaves; a fixed day already past is not sent.
                val until = GestureSend.until(gesture, LocalDate.now())
                if (until is GestureSend.Until.Passed) {
                    _now.update { it.copy(toast = Toast(GestureSend.PASSED)) }
                    answered = true
                    withContext(Dispatchers.IO) { runCatching { gestureOutbox.answered(gesture.id) } }
                    continue
                }
                val result = runCatching {
                    relay.setState(gesture.itemId, gesture.state, gesture.reason, (until as GestureSend.Until.On).day,
                        expectedUpdatedAt = gesture.expectedUpdatedAt)
                }
                val error = result.exceptionOrNull()
                when (GestureSend.outcome(error)) {
                    GestureSend.Outcome.Keep -> { gestureOutbox.failed(gesture.id); break }
                    GestureSend.Outcome.Sent -> {
                        _now.update { it.copy(toast = Toast(gesture.message, result.getOrNull()?.changeGroupId)) }
                        askNextAfter(gesture.state)
                    }
                    GestureSend.Outcome.Changed -> {
                        val inState = runCatching { relay.items(state = gesture.state) }.getOrDefault(emptyList())
                        // Its reply was lost: done, but its change group is unknown here, so no Annuler.
                        if (GestureSend.alreadyApplied(gesture, inState)) _now.update { it.copy(toast = Toast(gesture.message)) }
                        else _now.update { it.copy(changed = it.changed + gesture.title) }
                    }
                    GestureSend.Outcome.Refused ->
                        _now.update { it.copy(toast = Toast(refusal(error!!, "Pas enregistré"))) }
                }
                answered = true
                withContext(Dispatchers.IO) {
                    runCatching { gestureOutbox.answered(gesture.id) }
                        .onFailure { Log.w(TAG, "event=gesture_not_saved reason=${it.javaClass.simpleName}") }
                }
            }
            if (answered) refreshNow()
        }
    }

    /** OK on « Pas fait : cette action a changé entre-temps. » */
    fun dismissChanged() = _now.update { it.copy(changed = emptyList()) }

    /**
     * Whether the overload card is held by the person (spec §12.4). A refusal reads the captures still to triage when
     * the relay answers; a refusal made without them gets its mark from this read. Unread, it stands. A hold that is
     * over is forgotten.
     */
    private suspend fun heldTriage(relay: TdahApi?): Overload.Held? {
        val stored = Overload.decode(settings.triageHold()) ?: return null
        val read = if (stored.refused && relay != null) {
            runCatching { Overload.newest(relay.captures(status = "new")) }
        } else null
        val hold = read?.getOrNull().let { newest ->
            if (read?.isSuccess == true) Overload.settle(stored, newest) else stored
        }
        if (hold != stored) settings.saveTriageHold(Overload.encode(hold))
        val newest = if (read?.isSuccess == true) read.getOrNull() else hold.newestAtRefusal
        return Overload.held(hold, LocalDate.now(), newest).also { if (it == null) settings.saveTriageHold(null) }
    }

    /** « Reporter » on the overload card: hidden until tomorrow, on this phone only. */
    fun postponeTriage() = holdTriage(Overload.Held.Postponed) { Overload.postpone(LocalDate.now()) }

    /** « Refuser » on the overload card: hidden until a new capture arrives to triage, on this phone only. */
    fun refuseTriage() = holdTriage(Overload.Held.Refused) {
        val read = api?.let { relay -> runCatching { Overload.newest(relay.captures(status = "new")) } }
        if (read?.isSuccess == true) Overload.refuse(read.getOrNull()) else Overload.refuseUnread()
    }

    /** « Reprendre le tri »: the card shows again. */
    fun resumeTriage() {
        _now.update { it.copy(triageHeld = null) }
        viewModelScope.launch { settings.saveTriageHold(null) }
    }

    private fun holdTriage(held: Overload.Held, hold: suspend () -> TriageHold) {
        _now.update { it.copy(triageHeld = held, toast = Toast(Overload.toast(held))) }
        viewModelScope.launch { settings.saveTriageHold(Overload.encode(hold())) }
    }

    /** « Préciser la date »: the day chosen becomes the item's firm date, as the person, undoable (spec §12.4). */
    fun setDue(item: Item, day: LocalDate) {
        val relay = api ?: return
        _now.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching { relay.setDue(item.id, day.toString()) }
                .onSuccess { receipt ->
                    _now.update { it.copy(busy = false, toast = Toast(DueDays.chosen(day, LocalDate.now()), receipt.changeGroupId)) }
                }
                .onFailure { e -> _now.update { it.copy(busy = false, toast = Toast(refusal(e, "Pas enregistré"))) } }
            refreshNow()
        }
    }

    /** « En choisir une autre »: a stored alternative becomes the next action, as the person, undoable (spec §12.4). */
    fun chooseNext(item: Item) {
        val relay = api ?: return
        _now.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching { relay.chooseNext(item.id) }
                .onSuccess { receipt ->
                    _now.update { it.copy(busy = false, toast = Toast(OtherChoice.chosen(item), receipt.changeGroupId)) }
                }
                .onFailure { e -> _now.update { it.copy(busy = false, toast = Toast(refusal(e, "Pas enregistré"))) } }
            refreshNow()
        }
    }

    fun undoToast() {
        val toast = _now.value.toast ?: return
        val group = toast.changeGroupId ?: return dismissToast()
        val relay = api ?: return
        viewModelScope.launch {
            runCatching { relay.undo(group) }
                .onSuccess {
                    _now.update { it.copy(toast = NowToasts.afterUndo(failure = null)) }
                    _chat.update { it.undone(group) }
                }
                .onFailure { e -> _now.update { it.copy(toast = NowToasts.afterUndo(refusal(e, "Annulation impossible"))) } }
            refreshNow()
            refreshOverview()
        }
    }

    fun dismissToast() = _now.update { it.copy(toast = null) }

    /** Regrouper: the agent picks or creates the group; the person stays on Now and gets the receipt (decision D3). */
    fun group(item: Item) {
        if (client == null) return
        val request = NowText.groupRequest(item)
        receiptAsked += request
        _now.update { it.copy(toast = Toast(NowToasts.GROUPING)) }
        send(request)
    }

    /** Réessayer: reads the relay again and checks the WebUI answers (a login, its only cheap call). */
    fun retry() {
        refreshNow()
        val agent = client ?: return
        viewModelScope.launch {
            agent.login().onSuccess { agentReached(true); flushOutbox() }.onFailure { agentReached(!Unreachable.of(it)) }
        }
    }

    private fun onNetworkBack() {
        val ready = _app.value is AppState.Ready
        val waiting = outbox.waiting.value.size + gestureOutbox.waiting.value.size
        if (OutboxTriggers.onNetworkBack(ready, waiting, _relayDown.value, _agentDown.value)) retry()
    }

    // ── Overview ─────────────────────────────────────────────────────────────

    /** « Liste » or « Carte », remembered on the phone for the next time (spec §12.6). */
    fun chooseOverviewView(view: OverviewView) {
        _overviewViews.update { it.choose(view) }
        viewModelScope.launch { settings.saveOverviewView(view.encode()) }
    }

    /** A zone of the map: the list for now, the choice unchanged (spec §12.6). */
    fun showOverviewList() = _overviewViews.update { it.showList() }

    /** Each visit of the Overview shows the view last chosen on the switch. */
    fun overviewVisited() = _overviewViews.update { it.visit() }

    fun refreshOverview() {
        val relay = api ?: run { _overview.value = OverviewState(loading = false, problem = Problem.NoToken); return }
        _overview.update { it.copy(loading = it.items.isEmpty(), problem = null) }
        viewModelScope.launch {
            runCatching {
                // Groups only add a detail: without them (or on a relay without the route) the list still shows.
                val groups = runCatching { relay.groups().associate { it.id to it.name } }.getOrDefault(emptyMap())
                // Projects failing alone leave the items shown; the section says they could not be loaded.
                val items = relay.items()
                val projects = runCatching { relay.projects() }
                val previous = if (projects.isSuccess) null
                    else _overview.value.projects ?: kept { snapshots.overview() }?.value?.projects
                OverviewData.of(items, projects, previous) to groups
            }
                .onSuccess { (data, groups) ->
                    val snapshot = Snapshot(data, System.currentTimeMillis())
                    _relayDown.value = false
                    _overview.update { it.loaded(data, snapshot.savedAt).copy(groups = groups) }
                    keep { snapshots.saveOverview(snapshot) }
                }
                .onFailure { e ->
                    val problem = problemOf(e)
                    _relayDown.value = problem == Problem.Network
                    val cached = if (problem == Problem.Network) kept { snapshots.overview() } else null
                    _overview.update { it.failed(problem, cached) }
                }
        }
    }

    // ── Project / mission detail ─────────────────────────────────────────────

    fun openDetail(opened: Opened) {
        _detail.value?.let { detailBack.addLast(it.opened) }
        _detail.value = DetailState(opened)
        loadDetail()
    }

    /** Back: the screen before, else the Overview, read again since the person may have decided something. */
    fun closeDetail() {
        if (_detail.value == null) return
        val previous = detailBack.removeLastOrNull()
        _detail.value = previous?.let(::DetailState)
        if (previous != null) loadDetail() else refreshOverview()
    }

    private val _missionRequest = MutableStateFlow<String?>(null)
    /** A mission notice was tapped: the tabs switch to the Overview, then call [openRequestedMission]. */
    val missionRequest: StateFlow<String?> = _missionRequest

    fun requestMission(id: String) {
        _missionRequest.value = id
    }

    private val _nowRequest = MutableStateFlow(false)
    /** A reminder was tapped (spec §8.1): the tabs switch to Now, then call [nowShown]. */
    val nowRequest: StateFlow<Boolean> = _nowRequest

    fun requestNow() {
        _nowRequest.value = true
    }

    fun nowShown() {
        _nowRequest.value = false
        leaveDetail()
        refreshNow()
    }

    /** Opens the requested mission on its own, the screens opened before are left. */
    fun openRequestedMission() {
        val id = _missionRequest.value ?: return
        _missionRequest.value = null
        leaveDetail()
        openDetail(Opened.Mission(id))
    }

    /** Leaving the Overview tab leaves its detail screens too. */
    fun leaveDetail() {
        detailBack.clear()
        _detail.value = null
        closeMap()
    }

    fun loadDetail() {
        val opened = _detail.value?.opened ?: return
        val relay = api ?: run { _detail.update { it?.copy(loading = false, problem = Problem.NoToken) }; return }
        _detail.update { it?.copy(loading = it.mission == null && it.project == null, problem = null, refusal = null) }
        viewModelScope.launch {
            runCatching {
                when (opened) {
                    is Opened.Project -> Triple(relay.project(opened.id), null, null)
                    is Opened.Mission -> {
                        // An appointment the app stopped writing is told first, so the mission read shows it.
                        recoverAppointmentsNow()
                        val mission = relay.mission(opened.id)
                        // The open list only adds the item each proposal touches: without it the mission's own list says.
                        val open = runCatching { relay.pending() }.getOrNull()
                        Triple(_overview.value.projects?.firstOrNull { it.id == mission.projectId }, mission, open)
                    }
                }
            }
                .onSuccess { (project, mission, open) ->
                    _relayDown.value = false
                    val (calendarName, kept) = phoneCalendar()
                    _detail.update {
                        if (it?.opened == opened) it.withPhone(calendarName, kept)
                            .loaded(project, mission, open, System.currentTimeMillis()) else it
                    }
                }
                .onFailure { e ->
                    if (e is TdahApi.Refused) {
                        val text = MissionToasts.refusal(e, "Lecture impossible").text
                        _detail.update { if (it?.opened == opened) it.refused(text) else it }
                        return@onFailure
                    }
                    val problem = problemOf(e)
                    _relayDown.value = problem == Problem.Network
                    val overview = _overview.value
                    val kept = if (overview.projects == null) kept { snapshots.overview() } else null
                    val known = overview.projects ?: kept?.value?.projects
                    val keptAt = if (overview.projects != null) overview.syncedAt else kept?.savedAt
                    _detail.update { if (it?.opened == opened) it.failed(problem, known, keptAt) else it }
                }
        }
    }

    fun grant(capability: String) = decide("Pas accordée") { relay, missionId ->
        MissionToasts.granted(capability, relay.grant(missionId, capability))
    }

    fun revoke(row: AuthorisationRow) {
        val id = row.authorisationId ?: return
        decide("Pas retirée") { relay, missionId -> MissionToasts.revoked(row.key, relay.revoke(missionId, id)) }
    }

    fun verify(verified: Boolean) = decide("Pas enregistré") { relay, missionId ->
        MissionToasts.verified(verified, relay.verify(missionId, verified))
    }

    fun confirmPending(id: String) = decide("Pas confirmée") { relay, _ -> MissionToasts.confirmed(relay.confirm(id)) }

    fun rejectPending(id: String) {
        val appointment = _detail.value?.mission?.pendingActions?.any { it.id == id && it.tool == "calendar_create" } == true
        decide("Pas refusée") { relay, _ ->
            relay.reject(id)
            if (appointment) MissionToasts.appointmentRejected() else MissionToasts.rejected()
        }
    }

    // ── Appointments (spec §5.4, mock-ups 12a/12b) ───────────────────────────

    /** « Valider » on an appointment: written on this phone only from this tap (or its permission's answer). */
    fun validateAppointment(id: String) = appointmentTap(CalendarAsk(id, cancelling = false))

    /** « Annuler » on an appointment this phone created. */
    fun cancelAppointment(id: String) = appointmentTap(CalendarAsk(id, cancelling = true))

    /** Android answered the calendar permission asked for the waiting tap: granted, the tap goes on; refused, told. */
    fun calendarPermission(granted: Boolean) {
        val ask = _detail.value?.calendarAsk ?: return
        _detail.update { it?.calendarAnswered() }
        if (granted) appointmentTap(ask)
        else _detail.update { it?.copy(toast = MissionToasts.calendarDenied(ask.cancelling)) }
    }

    private fun appointmentTap(ask: CalendarAsk) {
        val flow = appointments ?: return
        val state = _detail.value ?: return
        if (!state.canWrite) return
        val from = state.opened
        val shown = state.mission?.pendingActions?.firstOrNull { it.id == ask.id }?.event
        _detail.update { it?.writing() }
        viewModelScope.launch {
            val answer = try {
                withContext(Dispatchers.IO) { if (ask.cancelling) flow.cancel(ask.id) else flow.validate(ask.id, shown) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "event=appointment_failed reason=${e.javaClass.simpleName}")
                AppointmentFlow.Answer.Told(MissionToasts.refusal(e, if (ask.cancelling) "Pas annulé" else "Pas validé").text)
            }
            when (answer) {
                AppointmentFlow.Answer.NeedsPermission -> _detail.update { it?.askCalendar(from, ask) }
                is AppointmentFlow.Answer.Told -> {
                    _detail.update { it?.written(from, Toast(answer.text)) }
                    loadDetail()
                }
            }
        }
    }

    private fun recoverAppointments() {
        viewModelScope.launch { recoverAppointmentsNow() }
    }

    /** Never fails the caller: what cannot be told now stays on the phone for the next try. */
    private suspend fun recoverAppointmentsNow() {
        val flow = appointments ?: return
        runCatching { withContext(Dispatchers.IO) { flow.recover() } }
            .onFailure { Log.w(TAG, "event=appointment_recovery_failed reason=${it.javaClass.simpleName}") }
    }

    /** The calendar's name, only if Android lets the app read it (never asked for here), and the phone's records. */
    private suspend fun phoneCalendar() = withContext(Dispatchers.IO) {
        val name = runCatching { if (calendarWriter.hasPermission()) calendarWriter.primaryWritableCalendar()?.name else null }
            .getOrNull()
        name to runCatching { appointmentMemory.all() }.getOrDefault(emptyMap())
    }

    /** One decision of the person on the opened mission: the relay's answer as the toast, then the mission read again. */
    private fun decide(prefix: String, write: suspend (TdahApi, String) -> Toast) {
        val relay = api ?: return
        val state = _detail.value ?: return
        val missionId = state.mission?.id ?: return
        if (!state.canWrite) return
        val from = state.opened
        _detail.update { it?.writing() }
        viewModelScope.launch {
            val toast = try {
                write(relay, missionId)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "event=mission_write_failed reason=${e.javaClass.simpleName}")
                MissionToasts.refusal(e, prefix)
            }
            // Still locked: a second tap before the reload would act on what the first one already changed.
            _detail.update { it?.written(from, toast) }
            loadDetail()
        }
    }

    fun undoDetailToast() {
        val relay = api ?: return
        val state = _detail.value ?: return
        val (next, group) = state.startUndo()
        _detail.value = next
        if (group == null) return
        viewModelScope.launch {
            val failure = runCatching { relay.undo(group) }.exceptionOrNull()
                ?.let { e -> if (e is kotlinx.coroutines.CancellationException) throw e else MissionToasts.refusal(e, "Annulation impossible") }
            _detail.update { it?.undone(state.opened, failure) }
            loadDetail()
        }
    }

    fun dismissDetailToast() = _detail.update { it?.copy(toast = null) }

    // ── Mind map of an idea (spec §12.5, #105) ───────────────────────────────

    /** « Carte mentale » on the idea [projectId]: its map read from the relay (what was shown stays while it loads). */
    fun openMap(projectId: String) {
        if (_ideaMap.value?.projectId != projectId) _ideaMap.value = MapState(projectId)
        loadMap()
    }

    fun closeMap() {
        _ideaMap.value = null
    }

    fun loadMap() {
        val projectId = _ideaMap.value?.projectId ?: return
        val relay = api ?: run { _ideaMap.update { it?.failed(Problem.NoToken, null) }; return }
        // Numbered, so a read that left before a write's answer never unlocks the edits (see MapState.lockedBefore).
        val next = _ideaMap.value?.startRead()?.let { it.copy(loading = it.map == null, problem = null, refusal = null) }
            ?: return
        _ideaMap.value = next
        val read = next.reads
        viewModelScope.launch {
            runCatching { relay.ideaMap(projectId) }
                .onSuccess { map ->
                    val snapshot = Snapshot(map, System.currentTimeMillis())
                    _relayDown.value = false
                    _ideaMap.update { if (it?.projectId == projectId) it.loaded(map, snapshot.savedAt, read) else it }
                    keep { snapshots.saveMap(projectId, snapshot) }
                }
                .onFailure { e ->
                    if (e is TdahApi.Refused) {
                        val text = MissionToasts.refusal(e, "Lecture impossible").text
                        _ideaMap.update { if (it?.projectId == projectId) it.refused(text, read) else it }
                        return@onFailure
                    }
                    val problem = problemOf(e)
                    _relayDown.value = problem == Problem.Network
                    val kept = if (problem == Problem.Network) kept { snapshots.map(projectId) } else null
                    _ideaMap.update { if (it?.projectId == projectId) it.failed(problem, kept, read) else it }
                }
        }
    }

    /** « Ajouter dessous » on a branch, or on a node ([parent]), with the label already checked by [MapEdit.label]. */
    fun addMapNode(branch: String, parent: String?, label: String) {
        val text = MapEdit.label(label) ?: return
        mapWrite("Pas ajouté") { relay, projectId ->
            MapEdit.added(text, relay.addIdeaNode(projectId, branch, parent, text).changeGroupId)
        }
    }

    fun renameMapNode(node: MapTarget.Node, label: String) {
        val text = MapEdit.label(label) ?: return
        mapWrite("Pas renommé") { relay, _ -> MapEdit.renamed(text, relay.renameIdeaNode(node.id, text).changeGroupId) }
    }

    fun removeMapNode(node: MapTarget.Node) =
        mapWrite("Pas retiré") { relay, _ -> MapEdit.removed(node, relay.removeIdeaNode(node.id).changeGroupId) }

    /** One edit of the person: the relay's answer as the toast (map_full, too_deep in plain words), then the map read again. */
    private fun mapWrite(prefix: String, write: suspend (TdahApi, String) -> Toast) {
        val relay = api ?: return
        val state = _ideaMap.value ?: return
        if (!state.canWrite) return
        val from = state.projectId
        _ideaMap.update { it?.writing() }
        viewModelScope.launch {
            val toast = try {
                write(relay, from)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "event=map_write_failed reason=${e.javaClass.simpleName}")
                MapEdit.refusal(e, prefix)
            }
            _ideaMap.update { it?.written(from, toast) }
            loadMap()
        }
    }

    fun undoMapToast() {
        val relay = api ?: return
        val state = _ideaMap.value ?: return
        val (next, group) = state.startUndo()
        _ideaMap.value = next
        if (group == null) return
        viewModelScope.launch {
            val failure = runCatching { relay.undo(group) }.exceptionOrNull()
                ?.let { e -> if (e is kotlinx.coroutines.CancellationException) throw e else MissionToasts.refusal(e, "Annulation impossible") }
            _ideaMap.update { it?.undone(state.projectId, failure) }
            loadMap()
        }
    }

    fun dismissMapToast() = _ideaMap.update { it?.copy(toast = null) }

    // ── Agent ────────────────────────────────────────────────────────────────

    private suspend fun session(agent: TdahClient): String = sessionId ?: agent.newSession().also {
        sessionId = it
        settings.saveSessionId(it)
    }

    /** Sends now, or queues the message while the agent answers: it leaves with the next turn. */
    fun send(text: String) {
        val trimmed = text.trim()
        if (client == null || trimmed.isEmpty()) return
        if (_chat.value.streaming) {
            _chat.update { it.enqueue(trimmed) }
            return
        }
        _chat.update { it.send(trimmed) }
        startTurn(trimmed)
    }

    fun unqueue(index: Int) = _chat.update { it.unqueue(index) }

    /**
     * A drop from the capture sheet: on disk first, then sent if the agent can take it now. Otherwise it waits, shown
     * as waiting, and leaves on the next trigger: app start, Réessayer, the network coming back,
     * or the end of a turn the agent accepted.
     */
    fun capture(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val kept = withContext(Dispatchers.IO) { runCatching { outbox.add(trimmed) } }
            if (kept.isFailure) {
                // The phone could not keep it: sending it at once is the only way not to lose it.
                Log.w(TAG, "event=capture_not_kept reason=${kept.exceptionOrNull()?.javaClass?.simpleName}")
                receiptAsked += trimmed
                send(trimmed)
                return@launch
            }
            // Out of reach, the waiting chip is the receipt; otherwise the agent's receipt replaces this toast.
            if (!_relayDown.value && !_agentDown.value) _now.update { it.copy(toast = Toast(NowToasts.DROPPED)) }
            flushOutbox()
        }
    }

    /**
     * A photo drop (issue #61): the relay stores the file and gives its file_ref, the same image goes with the turn
     * for the agent to look at, and the agent records the capture. Not kept on the phone when out of reach: the sheet
     * offers no photo then, and a failure says the photo did not leave.
     */
    fun capturePhoto(uri: Uri, note: String) {
        val relay = api ?: return
        val agent = client ?: return
        if (_chat.value.streaming) {
            _now.update { it.copy(toast = Toast(PhotoDrop.BUSY)) }
            return
        }
        _now.update { it.copy(toast = Toast(PhotoDrop.SENDING)) }
        // The photo's line takes the conversation now (streaming): while the file uploads, a message waits in the
        // queue, the outbox waits, and a second photo is told the agent is busy.
        val shown = PhotoDrop.shown(PhotoDrop.message(note, ""))
        _chat.update { it.send(shown) }
        viewModelScope.launch {
            var started = false
            try {
                val photo = withContext(Dispatchers.IO) { readPhoto(uri) }
                PhotoDrop.refusal(photo?.mime, photo?.size ?: 0)?.let { refusal ->
                    _now.update { it.copy(toast = Toast(refusal)) }
                    return@launch
                }
                val (name, mime, bytes) = photo!!
                val ref = relay.storePhoto(bytes, mime)
                val attachment = agent.upload(session(agent), name, bytes, mime).toChatAttachment()
                val message = PhotoDrop.message(note, ref)
                receiptAsked += message
                started = true
                startTurn(message, attachments = listOf(attachment))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "event=photo_failed reason=${e.javaClass.simpleName}")
                if (Unreachable.of(e)) agentReached(false)
                _now.update { it.copy(toast = Toast(PhotoDrop.NOT_SENT)) }
            } finally {
                withContext(Dispatchers.IO) { runCatching { photoDir().listFiles()?.forEach { it.delete() } } }
                if (!started) {
                    _chat.update { it.withdrawn(shown) }
                    _chat.value.flushQueue()?.let { (next, outgoing) -> _chat.value = next; startTurn(outgoing) } ?: flushOutbox()
                }
            }
        }
    }

    /** Where the camera writes a photo drop before it is sent (shared through the FileProvider); none is kept. */
    fun newPhotoUri(): Uri {
        val dir = photoDir().apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val photo = java.io.File(dir, "photo-${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(getApplication(), "${getApplication<Application>().packageName}.files", photo)
    }

    private fun photoDir() = java.io.File(getApplication<Application>().cacheDir, "photos")

    private data class Photo(val name: String, val mime: String, val bytes: ByteArray, val size: Long = bytes.size.toLong())

    private fun readPhoto(uri: Uri): Photo? {
        val resolver = getApplication<Application>().contentResolver
        var name = "photo.jpg"
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.let { name = it }
                if (!c.isNull(1)) size = c.getLong(1)
            }
        }
        val mime = resolver.getType(uri) ?: "image/jpeg"
        if (size > PhotoDrop.MAX_BYTES) return Photo(name, mime, ByteArray(0), size)
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        return Photo(name, mime, bytes)
    }

    /** Sends the oldest waiting capture as a turn of its own, if the agent is free; one at a time. */
    private fun flushOutbox() {
        if (!OutboxTriggers.canFlush(client != null, _chat.value.streaming, startedUp)) return
        val capture = outbox.claim() ?: return
        _chat.update { it.send(capture.text) }
        startTurn(capture.text, capture)
    }

    /**
     * [capture]: the turn carries a capture from the outbox. It leaves the outbox once the WebUI accepted the turn
     * (a stream id came back), even if the turn is cancelled then; if the turn could not start, it stays there and
     * its line leaves the conversation (see [CaptureTurn]).
     */
    private fun startTurn(text: String, capture: PendingCapture? = null, attachments: List<ChatAttachment> = emptyList()) {
        val agent = client ?: return
        // Changes the relay made from this time on belong to this turn (2 minutes of margin for clock skew). Both are
        // read now: « nouvelle conversation » cancels the turn, and its receipts must not go to the new one.
        val since = relayTime(ZonedDateTime.now(ZoneOffset.UTC).minusMinutes(2))
        val conversation = _chat.value.conversation
        // Only the turn that carries a drop or a Regrouper request gets its receipt as the Now toast.
        val carried = NowToasts.carried(text, receiptAsked)
        receiptAsked -= carried
        val receipt = capture != null || carried.isNotEmpty()
        streamJob = viewModelScope.launch {
            var reached = false
            try {
                val stream = if (capture == null) agent.start(session(agent), text, attachments)
                    else captureTurn.send(capture) { agent.start(session(agent), text) }
                reached = true
                agentReached(true)
                streamId = stream
                agent.stream(stream).collect { event -> _chat.update { it.on(event) } }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "event=turn_failed reason=${e.javaClass.simpleName}")
                val unreachable = Unreachable.of(e)
                if (unreachable) agentReached(false)
                if (capture != null && !reached) {
                    _chat.update { it.withdrawn(text) }
                    if (!unreachable) _chat.update { it.copy(error = "Dépôt pas encore envoyé : ${e.message ?: "erreur"}") }
                } else if (unreachable && !reached) {
                    // Seen on the Pixel: the message stayed shown as sent, and « Réessayer » never sent it.
                    _chat.update { it.notSent(text) }
                } else {
                    _chat.update { it.on(HermesSseEvent.Error(e.message ?: "Erreur réseau")) }
                }
            } finally {
                streamId = null
                if (_chat.value.streaming) _chat.update { it.on(HermesSseEvent.StreamEnd(null)) }
                when {
                    receipt && reached -> refreshReceipts(since, conversation, toastFailed = _chat.value.error != null)
                    receipt -> { clearPendingToast(); refreshReceipts(since, conversation) }
                    else -> refreshReceipts(since, conversation)
                }
                refreshNow()
                // The agent may have set a reminder's time (« rappelle-moi à 15 h »): check now, so its exact alarm is
                // set at once rather than at the next 15-minute check (spec §8.1).
                if (reached) ReminderWorker.runNow(getApplication())
            }
            val chat = _chat.value
            when (OutboxTriggers.afterTurn(reached, chat.error != null, chat.queued.isNotEmpty())) {
                AfterTurn.Queued -> chat.flushQueue()?.let { (next, outgoing) -> _chat.value = next; startTurn(outgoing) }
                AfterTurn.Capture -> flushOutbox()
                AfterTurn.Nothing -> Unit
            }
        }
    }

    /**
     * Attaches the turn's changes to its conversation. [toastFailed] not null: the turn was asked from Now (a drop,
     * Regrouper), so its receipt also becomes the Now toast, undoable there (decision D3). Only the turn's own
     * conversation's fresh changes count: never an earlier conversation's, never one already shown.
     */
    private fun refreshReceipts(since: String, conversation: Int, toastFailed: Boolean? = null) {
        val relay = api ?: return
        viewModelScope.launch {
            runCatching { relay.changes(since) }
                .onSuccess { changes ->
                    val fresh = _chat.value.fresh(changes, conversation)
                    _chat.update { it.withReceipts(changes, conversation) }
                    if (toastFailed != null && conversation == _chat.value.conversation) {
                        _now.update { it.copy(toast = NowToasts.afterTurn(fresh, toastFailed)) }
                        refreshOverview()
                    } else if (toastFailed != null) clearPendingToast()
                }
                .onFailure {
                    Log.w(TAG, "event=receipts_failed reason=${it.javaClass.simpleName}")
                    if (toastFailed != null) _now.update { it.copy(toast = Toast(NowToasts.NOT_FINISHED)) }
                }
        }
    }

    /** A turn asked from Now did not reach the agent: its toast must not say otherwise (see [NowToasts.afterUnsent]). */
    private fun clearPendingToast() = _now.update { it.copy(toast = NowToasts.afterUnsent(it.toast)) }

    /** The field took back a message that could not leave (see [ChatState.notSent]). */
    fun unsentTaken() = _chat.update { it.unsentTaken() }

    fun undoReceipt(changeGroupId: String) {
        val relay = api ?: return
        viewModelScope.launch {
            runCatching { relay.undo(changeGroupId) }
                .onSuccess {
                    _chat.update { it.undone(changeGroupId) }
                    _now.update { it.copy(toast = NowToasts.afterReceiptUndone(it.toast, changeGroupId)) }
                }
                .onFailure { e -> _chat.update { it.copy(error = refusal(e, "Annulation impossible")) } }
            refreshNow()
        }
    }

    fun answer(reply: String) {
        val session = sessionId ?: return
        _chat.update { it.answered(reply) }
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
        receiptAsked.clear()
        _chat.update { it.newConversation() }
        viewModelScope.launch { settings.saveSessionId(null) }
    }

    /**
     * At start, the agent's changes of the last 2 minutes belong to the conversation before this launch: the first
     * turn reads « since start − 2 min » and must not take them for its own (its toast would undo the wrong change).
     */
    private suspend fun setAsideRecentChanges() {
        val relay = api ?: return
        runCatching { relay.changes(relayTime(ZonedDateTime.now(ZoneOffset.UTC).minusMinutes(2))) }
            .onSuccess { changes -> _chat.update { it.setAside(changes) } }
            .onFailure { Log.w(TAG, "event=receipts_failed reason=${it.javaClass.simpleName}") }
    }

    private suspend fun loadHistory() {
        val session = sessionId ?: return
        runCatching { client?.history(session).orEmpty() }
            .onSuccess { _chat.value = ChatState.fromHistory(it); agentReached(true) }
            .onFailure {
                Log.w(TAG, "event=history_failed reason=${it.javaClass.simpleName}")
                if (Unreachable.of(it)) agentReached(false)
            }
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private fun agentReached(up: Boolean) {
        _agentDown.value = !up
        _now.update { it.copy(agentDown = !up) }
    }

    private fun problemOf(error: Throwable): Problem {
        Log.w(TAG, "event=relay_failed reason=${error.javaClass.simpleName}")
        return if (error is TdahApi.TokenRejected) Problem.TokenRejected else Problem.Network
    }

    /** Writing the offline copy must never break the screen: a failed write is logged and forgotten. */
    private suspend fun keep(write: () -> Unit) = withContext(Dispatchers.IO) {
        runCatching(write).onFailure { Log.w(TAG, "event=snapshot_not_saved reason=${it.javaClass.simpleName}") }
    }

    private suspend fun <T> kept(read: () -> T?): T? = withContext(Dispatchers.IO) { runCatching(read).getOrNull() }

    private fun refusal(error: Throwable, prefix: String): String = when (error) {
        is TdahApi.Refused -> when (error.code) {
            "TDAH_UNDO_REFUSED" -> "$prefix : une modification plus récente en dépend, ou c’est déjà annulé."
            "TDAH_NOT_FOUND" -> "$prefix : l’élément n’existe plus."
            else -> "$prefix (${error.code})."
        }
        is TdahApi.TokenRejected -> "$prefix : le relais refuse le jeton."
        else -> "$prefix : le relais ne répond pas."
    }

    private fun relayTime(time: ZonedDateTime): String =
        time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSS")) + "+00:00"

    private companion object {
        const val TAG = "TdahViewModel"
    }
}
