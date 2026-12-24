package com.example.hermes.core.mobilecontrol

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import android.util.Log
import com.example.hermes.core.accessibility.CaptureOutcome
import com.example.hermes.core.accessibility.HermesAccessibilityService
import com.example.hermes.HermesApp
import com.example.hermes.core.network.DocumentsApi
import com.example.hermes.core.calendar.CalendarInfo
import com.example.hermes.core.calendar.CalendarWritePure
import com.example.hermes.core.calendar.CalendarWriter
import com.example.hermes.core.calendar.ChangeText
import com.example.hermes.core.calendar.EventFacts
import kotlinx.coroutines.flow.first
import com.example.hermes.core.data.HermesPreferences
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.UUID

class MobileControlManager(
    private val context: Context,
    private val preferences: HermesPreferences,
    /** FULL unless this build is the agent-phone edition. */
    private val policy: ControlPolicy = ControlPolicy.FULL
) {
    companion object {
        private const val TAG = "MobileControlManager"
        private const val MAX_LOGS = 50
        private const val CONFIRMATION_TIMEOUT_MS = 10_000L
        private const val WAKE_HOLD_MS = 5_000L
        private const val WAKE_SETTLE_MS = 600L
    }

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val commandMutex = Mutex()
    private val calendarReader = CalendarReader(context)
    private val smsReader = SmsReader(context)
    private val callLogReader = CallLogReader(context)
    private val contactsReader = ContactsReader(context)
    private val smsSender = SmsSender(context)
    private val callPlacer = CallPlacer(context)
    private val calendarWriter = CalendarWriter(context)
    private val externalReads = ExternalReads()
    private val confirmationNotifier = ConfirmationNotifier(context)
    private val confirmer = ActionConfirmer(
        show = { confirmationNotifier.show(it) },
        dismiss = { confirmationNotifier.dismiss() },
        now = { System.currentTimeMillis() },
        canShow = { confirmationNotifier.canShow() }
    )
    private var sessionTimerJob: Job? = null
    private var confirmationTimeoutJob: Job? = null

    val wsClient = MobileControlWebSocketClient()
    private val notificationHelper = MobileControlNotificationHelper(context)

    /** A start was requested but the relay has not confirmed it: NOT an active session. */
    private val _pendingSession = MutableStateFlow<MobileControlSession?>(null)
    val pendingSession: StateFlow<MobileControlSession?> = _pendingSession.asStateFlow()

    /** Active only after the relay confirmed it (session_started_ack / session_state). */
    private val _activeSession = MutableStateFlow<MobileControlSession?>(null)
    val activeSession: StateFlow<MobileControlSession?> = _activeSession.asStateFlow()

    data class SessionNotice(val text: String, val isError: Boolean)

    private val _notices = MutableSharedFlow<SessionNotice>(extraBufferCapacity = 8)
    val notices: SharedFlow<SessionNotice> = _notices.asSharedFlow()

    private val _allowedApps = MutableStateFlow<List<AllowedApp>>(
        listOf(
            AllowedApp("com.linkedin.android", "LinkedIn", isEnabled = true),
            AllowedApp("org.mozilla.firefox", "Firefox", isEnabled = false),
            AllowedApp("com.instagram.android", "Instagram", isEnabled = false)
        )
    )
    val allowedApps: StateFlow<List<AllowedApp>> = _allowedApps.asStateFlow()

    private val _auditLogs = MutableStateFlow<List<AuditLogEntry>>(emptyList())
    val auditLogs: StateFlow<List<AuditLogEntry>> = _auditLogs.asStateFlow()

    private val processedCommandIds = mutableSetOf<String>()

    init {
        // Wire incoming WebSocket commands
        wsClient.onCommandReceived = { cmd, sendResult ->
            scope.launch {
                val result = executeCommand(cmd)
                sendResult(result)
            }
        }

        wsClient.onSessionEndReceived = { sid ->
            if (_activeSession.value?.id == sid) {
                stopSession("server_requested")
            }
        }

        // The relay decides: nothing becomes active without its confirmation.
        wsClient.onSessionAck = { ack ->
            scope.launch { apply(SessionConfirmation.onAck(currentView(), ack, System.currentTimeMillis())) }
        }
        wsClient.onSessionError = { err ->
            scope.launch { apply(SessionConfirmation.onError(currentView(), err), refused = true) }
        }
        wsClient.onSessionState = { state ->
            scope.launch { apply(SessionConfirmation.onServerState(currentView(), state, System.currentTimeMillis(), policy.trustRelaySession)) }
        }

        // Keep the process alive and visible while a session is pending or active.
        scope.launch {
            ForegroundSync(
                views = combine(_pendingSession, _activeSession) { pending, active -> SessionView(pending, active) },
                start = { MobileControlService.start(context) },
                stop = { MobileControlService.stop(context) },
                keepAlive = policy.keepAlive
            ).run()
        }

        // The relay drops a device's session when its socket closes: do not keep showing it.
        scope.launch {
            wsClient.isAuthenticated.collect { authenticated ->
                if (!authenticated && _activeSession.value != null) {
                    Log.w(TAG, "event=auth_lost_with_active_session session_id=${_activeSession.value?.id}")
                    apply(
                        SessionConfirmation.onServerState(currentView(), MobileSessionState(active = false), System.currentTimeMillis()),
                        lostConnection = true
                    )
                }
            }
        }
    }

    private fun currentView() = SessionView(pending = _pendingSession.value, active = _activeSession.value)

    /** Applies a pure transition and runs the side effects of what actually changed. */
    private fun apply(t: SessionTransition, refused: Boolean = false, lostConnection: Boolean = false) {
        val before = currentView()
        _pendingSession.value = t.view.pending
        _activeSession.value = t.view.active

        if (before.pending != null && t.view.pending == null) {
            confirmationTimeoutJob?.cancel()
            confirmationTimeoutJob = null
            if (t.view.active == null) {
                logAudit("SESSION_START", before.pending.targetPackage,
                    if (refused) "REFUSED" else "NOT_CONFIRMED", t.notice, before.pending.allowedProfile)
            }
        }

        val newlyActive = t.view.active
        if (newlyActive?.id != before.active?.id) {
            // A different session (or none): no tap may rely on the previous session's screenshot.
            HermesAccessibilityService.getInstance()?.clearScreenshotContext()
            externalReads.reset()
            confirmer.cancelAll()
        }
        if (newlyActive != null && newlyActive.id != before.active?.id) {
            Log.i(TAG, "event=session_confirmed session_id=${newlyActive.id} profile=${newlyActive.allowedProfile}")
            processedCommandIds.clear()
            notificationHelper.showActiveSessionNotification(newlyActive)
            logAudit("SESSION_START", newlyActive.targetPackage, "CONFIRMED",
                "Confirmée par le relais (profil ${newlyActive.allowedProfile})", newlyActive.allowedProfile)
            startExpiryMonitor()
            if (before.pending != null) {
                _notices.tryEmit(SessionNotice("Session active : confirmée par le relais.", isError = false))
            }
        }

        val gone = t.endedLocally ?: if (before.active != null && newlyActive == null) before.active else null
        if (gone != null) {
            sessionTimerJob?.cancel()
            sessionTimerJob = null
            notificationHelper.cancelSessionNotification()
            logAudit("SESSION_END", gone.targetPackage,
                if (lostConnection) "CONNECTION_LOST" else "SYNC_ENDED", t.notice, gone.allowedProfile)
        }

        t.notice?.let {
            _notices.tryEmit(SessionNotice(it, isError = newlyActive == null || lostConnection))
        }
    }

    private fun startExpiryMonitor() {
        sessionTimerJob?.cancel()
        sessionTimerJob = scope.launch {
            while (isActive) {
                delay(1000)
                val current = _activeSession.value ?: break
                if (current.isExpired) {
                    Log.i(TAG, "Session expired monotonically: ${current.id}")
                    stopSession("session_timeout")
                    break
                }
            }
        }
    }

    // ── Session Management ──────────────────────────────────────────────────

    fun startSession(
        targetPackage: String,
        targetAppName: String,
        allowedProfile: String,
        mode: MobileControlMode,
        durationSeconds: Int,
        consents: Set<String> = emptySet()
    ): Result<MobileControlSession> {
        val normalizedProfile = allowedProfile.trim().lowercase()
        if (normalizedProfile != "john") {
            return Result.failure(IllegalArgumentException("Seul le profil 'john' est autorisé pour le contrôle mobile (reçu: '$allowedProfile')."))
        }

        val app = _allowedApps.value.find { it.packageName == targetPackage && it.isEnabled }
        if (app == null) {
            return Result.failure(IllegalArgumentException("L'application $targetPackage n'est pas autorisée localement."))
        }

        if (!HermesAccessibilityService.isRunning()) {
            return Result.failure(IllegalStateException("Le service d'accessibilité Hermes n'est pas activé dans les paramètres Android."))
        }

        val now = System.currentTimeMillis()
        val duration = when (durationSeconds) {
            300, 900, 1800 -> durationSeconds
            else -> 900 // Default 15 minutes
        }
        val expiresAt = now + (duration * 1000L)

        val session = MobileControlSession(
            id = "ses_" + UUID.randomUUID().toString().take(12),
            targetPackage = targetPackage,
            targetAppName = targetAppName,
            allowedProfile = allowedProfile.lowercase(),
            mode = mode,
            startedAt = now,
            durationSeconds = duration,
            expiresAt = expiresAt,
            // Only known consents whose Android permissions are really granted: refused permission means off.
            consents = consents.filter { c ->
                c in Consent.KNOWN && Consent.requiredPermissions(c, android.os.Build.VERSION.SDK_INT).all {
                    ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
                }
            }.toSet()
        )

        // Not active yet: the relay must confirm. Ask it, and never claim more than that.
        if (!wsClient.sendSessionStart(session)) {
            val reason = if (wsClient.isConnected.value) {
                "Le relais n'a pas authentifié cet appareil : appairez le téléphone avec le relais. Aucune session n'est active."
            } else {
                "Relais injoignable : aucune session n'a pu être demandée."
            }
            Log.w(TAG, "event=session_start_blocked session_id=${session.id} socket_open=${wsClient.isConnected.value}")
            logAudit("SESSION_START", targetPackage, "NOT_SENT", reason, allowedProfile)
            return Result.failure(IllegalStateException(reason))
        }

        _pendingSession.value = session
        logAudit(
            operation = "SESSION_START",
            targetPackage = targetPackage,
            status = "REQUESTED",
            details = "Mode: ${mode.name}, Durée: ${duration / 60} min, en attente du relais",
            profile = allowedProfile
        )

        confirmationTimeoutJob?.cancel()
        confirmationTimeoutJob = scope.launch {
            delay(CONFIRMATION_TIMEOUT_MS)
            Log.w(TAG, "event=session_confirmation_timeout session_id=${session.id}")
            apply(SessionConfirmation.onTimeout(currentView(), session.id))
        }

        return Result.success(session)
    }

    fun stopSession(reason: String = "user_cancelled") {
        _pendingSession.value?.let { pending ->
            // Stopping before the relay answered: withdraw the request too.
            _pendingSession.value = null
            confirmationTimeoutJob?.cancel()
            confirmationTimeoutJob = null
            wsClient.sendSessionEnd(pending.id, reason)
        }
        val current = _activeSession.value
        if (current != null) {
            HermesAccessibilityService.getInstance()?.clearScreenshotContext()
            externalReads.reset()
            confirmer.cancelAll()
            _activeSession.value = null
            sessionTimerJob?.cancel()
            sessionTimerJob = null

            notificationHelper.cancelSessionNotification()
            wsClient.sendSessionEnd(current.id, reason)

            logAudit(
                operation = "SESSION_END",
                targetPackage = current.targetPackage,
                status = "STOPPED",
                details = "Raison: $reason",
                profile = current.allowedProfile
            )
        }
    }

    /** Applies [ScreenWake]'s plan: light the screen, then swipe a plain keyguard away. Nothing in the FULL app. */
    private suspend fun wakeScreenIfNeeded(service: HermesAccessibilityService) {
        if (!policy.wakesScreen) return
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return
        val plan = ScreenWake.plan(
            wakesScreen = true,
            interactive = power.isInteractive,
            keyguardLocked = keyguard.isKeyguardLocked,
            keyguardSecure = keyguard.isKeyguardSecure
        )
        if (plan.wake) {
            @Suppress("DEPRECATION")
            power.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "hermes:agent-wake"
            ).acquire(WAKE_HOLD_MS)
            delay(WAKE_SETTLE_MS)
        }
        if (plan.swipeToUnlock) {
            val swiped = service.swipeUp()
            Log.i(TAG, "event=keyguard_swipe swiped=$swiped")
            delay(WAKE_SETTLE_MS)
        }
    }

    // ── Command Execution & Validation Engine ───────────────────────────────

    suspend fun executeCommand(cmd: MobileCommand): MobileCommandResult = commandMutex.withLock {
        val now = System.currentTimeMillis()

        // 1. Deduplication check
        if (processedCommandIds.contains(cmd.commandId)) {
            return reject(cmd, "DUPLICATE_COMMAND", "Commande déjà exécutée.")
        }
        processedCommandIds.add(cmd.commandId)

        // 2. Command Expiration check
        if (cmd.expiresAt != null && now > cmd.expiresAt) {
            return reject(cmd, "COMMAND_EXPIRED", "Délai de validité de la commande dépassé.")
        }

        // 3. Accessibility Service active?
        val service = HermesAccessibilityService.getInstance()
        if (service == null || !HermesAccessibilityService.isRunning()) {
            return reject(cmd, "ACCESSIBILITY_DISABLED", "Le service d'accessibilité Hermes n'est pas activé sur le téléphone.")
        }

        // 3b. A phone dedicated to the agent sleeps between requests: wake it (and swipe a plain keyguard away)
        // before the lock check below. A PIN or pattern is never bypassed: it stays DEVICE_LOCKED.
        wakeScreenIfNeeded(service)

        // 4. Device Locked?
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (keyguard?.isKeyguardLocked == true) {
            return reject(cmd, "DEVICE_LOCKED", "Le téléphone est actuellement verrouillé.")
        }

        // 5-7. Session, package and mode checks (pure, see CommandSessionGuard).
        val session = _activeSession.value
        Log.i(
            TAG,
            "event=command_received command_id=${cmd.commandId} operation=${cmd.operation} " +
                "cmd_session=${cmd.sessionId} local_session=${session?.id ?: "-"} " +
                "pending=${_pendingSession.value?.id ?: "-"} ws_authenticated=${wsClient.isAuthenticated.value}"
        )
        val rejection = CommandSessionGuard.validate(session, _pendingSession.value?.id, cmd, now)
        if (rejection != null) {
            Log.w(TAG, "event=command_rejected command_id=${cmd.commandId} code=${rejection.code}")
            if (rejection.code == "SESSION_EXPIRED") stopSession("session_timeout")
            return reject(cmd, rejection.code, rejection.message)
        }
        session!!

        // 8. Foreground check (except for launch_app)
        val fgPackage = service.getForegroundPackage()
        if (CommandSessionGuard.needsTargetInForeground(cmd.operation, session.targetPackage) && fgPackage.isNotBlank() && fgPackage != session.targetPackage) {
            // Check if fgPackage is a system dialog or keyboard
            if (!fgPackage.startsWith("com.android.") && !fgPackage.contains("inputmethod")) {
                return reject(cmd, "APP_NOT_FOREGROUND", "L'application cible (${session.targetPackage}) n'est pas au premier plan (Actuel: $fgPackage).")
            }
        }

        // 9. Dispatch Operation
        externalReads.record(cmd.operation)
        return try {
            when (cmd.operation) {
                "observe" -> {
                    val screenData = service.observeScreen()
                    logAudit("OBSERVE", session.targetPackage, "SUCCESS", "${screenData.elements.size} éléments", session.allowedProfile)
                    MobileCommandResult(
                        commandId = cmd.commandId,
                        status = MobileCommandStatus.SUCCESS,
                        executedAt = System.currentTimeMillis(),
                        message = "Observation réussie (${screenData.elements.size} éléments).",
                        data = screenData
                    )
                }

                "screenshot" -> {
                    // The frame first, then the observation (inside captureScreenshot): a failed capture does not
                    // bump the revision, and the agent gets text and picture of the same moment.
                    when (val capture = service.captureScreenshot(session.targetPackage) { service.observeScreen() }) {
                        is CaptureOutcome.Failure -> {
                            Log.w(TAG, "event=screenshot_failed command_id=${cmd.commandId} code=${capture.code}")
                            reject(cmd, capture.code, capture.message)
                        }
                        is CaptureOutcome.Success -> {
                            // Sizes only: the image itself is never logged nor kept.
                            Log.i(TAG, "event=screenshot_taken command_id=${cmd.commandId} width=${capture.shot.width} height=${capture.shot.height}")
                            logAudit("SCREENSHOT", session.targetPackage, "SUCCESS",
                                "${capture.shot.width}x${capture.shot.height}, ${capture.screenData.elements.size} éléments", session.allowedProfile)
                            MobileCommandResult(
                                commandId = cmd.commandId,
                                status = MobileCommandStatus.SUCCESS,
                                executedAt = System.currentTimeMillis(),
                                message = "Capture réalisée (${capture.shot.width}x${capture.shot.height}).",
                                data = capture.screenData.copy(screenshot = capture.shot)
                            )
                        }
                    }
                }

                "calendar_read" -> {
                    if (!calendarReader.hasPermission()) {
                        return reject(cmd, "CALENDAR_PERMISSION_MISSING",
                            "Android n'a pas accordé l'accès au calendrier à l'application Hermes.")
                    }
                    val rows = try {
                        withContext(Dispatchers.IO) { calendarReader.read(System.currentTimeMillis(), cmd.arguments?.days) }
                    } catch (e: SecurityException) {
                        return reject(cmd, "CALENDAR_PERMISSION_MISSING", "Android a refusé l'accès au calendrier.")
                    }
                    val events = CalendarPure.toEvents(rows)
                    // Counts only: titles and places are never logged nor kept.
                    Log.i(TAG, "event=calendar_read command_id=${cmd.commandId} count=${events.size}")
                    logAudit("CALENDAR_READ", session.targetPackage, "SUCCESS", "${events.size} événements", session.allowedProfile)
                    MobileCommandResult(
                        commandId = cmd.commandId,
                        status = MobileCommandStatus.SUCCESS,
                        executedAt = System.currentTimeMillis(),
                        message = "${events.size} événement(s) à venir.",
                        calendarEvents = events
                    )
                }

                "sms_read" -> {
                    if (!smsReader.hasPermission()) {
                        return reject(cmd, "SMS_PERMISSION_MISSING", "Android n'a pas accordé l'accès aux SMS à l'application Hermes.")
                    }
                    val now = System.currentTimeMillis()
                    val rows = try {
                        withContext(Dispatchers.IO) { smsReader.read(now) }
                    } catch (e: SecurityException) {
                        return reject(cmd, "SMS_PERMISSION_MISSING", "Android a refusé l'accès aux SMS.")
                    }
                    val messages = MessagePure.toMessages(rows, now)
                    // Counts only: senders and texts are never logged nor kept.
                    Log.i(TAG, "event=sms_read command_id=${cmd.commandId} count=${messages.size}")
                    logAudit("SMS_READ", session.targetPackage, "SUCCESS", "${messages.size} messages", session.allowedProfile)
                    MobileCommandResult(
                        commandId = cmd.commandId,
                        status = MobileCommandStatus.SUCCESS,
                        executedAt = System.currentTimeMillis(),
                        message = "${messages.size} message(s) des dernières 24 h.",
                        sms = messages
                    )
                }

                "call_log_read" -> {
                    if (!callLogReader.hasPermission()) {
                        return reject(cmd, "CALL_LOG_PERMISSION_MISSING", "Android n'a pas accordé l'accès au journal d'appels à l'application Hermes.")
                    }
                    val now = System.currentTimeMillis()
                    val rows = try {
                        withContext(Dispatchers.IO) { callLogReader.read(now) }
                    } catch (e: SecurityException) {
                        return reject(cmd, "CALL_LOG_PERMISSION_MISSING", "Android a refusé l'accès au journal d'appels.")
                    }
                    val calls = MessagePure.toCalls(rows, now)
                    Log.i(TAG, "event=call_log_read command_id=${cmd.commandId} count=${calls.size}")
                    logAudit("CALL_LOG_READ", session.targetPackage, "SUCCESS", "${calls.size} appels", session.allowedProfile)
                    MobileCommandResult(
                        commandId = cmd.commandId,
                        status = MobileCommandStatus.SUCCESS,
                        executedAt = System.currentTimeMillis(),
                        message = "${calls.size} appel(s) des dernières 24 h.",
                        calls = calls
                    )
                }

                "sms_send", "call_place" -> confirmedAction(cmd, session)

                "calendar_create", "calendar_update", "calendar_delete" -> confirmedCalendarChange(cmd, session)

                "tap_xy" -> {
                    val x = cmd.arguments?.x
                    val y = cmd.arguments?.y
                    if (x == null || y == null || cmd.screenRevision.isNullOrBlank()) {
                        return reject(cmd, "UNSUPPORTED_UI", "x, y et screen_revision (de la dernière capture) sont requis.")
                    }
                    val outcome = service.tapAtScreenshotPoint(cmd.screenRevision, x, y, session.targetPackage)
                    Log.i(TAG, "event=tap_xy command_id=${cmd.commandId} outcome=${outcome.name}")
                    outcome.toCommandError("($x,$y)")?.let { return reject(cmd, it.code, it.message) }
                    delay(300) // Brief delay for UI to settle
                    val nextScreen = service.observeScreen()
                    logAudit("TAP_XY", session.targetPackage, "SUCCESS", "Coordonnées ($x,$y) de la capture (effet non vérifié)", session.allowedProfile)
                    MobileCommandResult(
                        commandId = cmd.commandId,
                        status = MobileCommandStatus.SUCCESS,
                        executedAt = System.currentTimeMillis(),
                        message = "Geste envoyé aux coordonnées ($x,$y) de la capture (effet non vérifié).",
                        data = nextScreen
                    )
                }

                "launch_app" -> {
                    val pm = context.packageManager
                    val toLaunch = when (val target = launchTarget(session.targetPackage, cmd.arguments?.packageName)) {
                        is LaunchTarget.Package -> target.name
                        is LaunchTarget.Rejected -> return reject(cmd, target.code, target.message)
                    }
                    val launchIntent = pm.getLaunchIntentForPackage(toLaunch)
                    if (launchIntent != null) {
                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(launchIntent)
                        delay(600) // Brief delay for window to attach
                        val screenData = service.observeScreen()
                        logAudit("LAUNCH_APP", toLaunch, "SUCCESS", null, session.allowedProfile)
                        MobileCommandResult(
                            commandId = cmd.commandId,
                            status = MobileCommandStatus.SUCCESS,
                            executedAt = System.currentTimeMillis(),
                            message = "Application ${if (session.targetPackage == ANY_APP) toLaunch else session.targetAppName} lancée.",
                            data = screenData
                        )
                    } else {
                        reject(cmd, "ACTION_FAILED", "Impossible de lancer le package $toLaunch.")
                    }
                }

                "click_element" -> {
                    val ref = cmd.arguments?.elementRef
                    if (ref.isNullOrBlank()) {
                        return reject(cmd, "UNSUPPORTED_UI", "element_ref manquant.")
                    }
                    if (!service.isScreenRevisionValid(cmd.screenRevision)) {
                        return reject(cmd, "STALE_SCREEN", "Interface modifiée : nouvelle observation requise.")
                    }
                    var clicked = service.clickElement(ref, cmd.screenRevision)
                    var viaBounds = false
                    if (!clicked) {
                        // The accessibility action failed (custom view, non-clickable node): tap its centre.
                        val outcome = service.tapElementCenter(ref, cmd.screenRevision, session.targetPackage)
                        Log.i(TAG, "event=click_fallback_bounds command_id=${cmd.commandId} outcome=${outcome.name}")
                        outcome.toCommandError(ref)?.let { return reject(cmd, it.code, it.message) }
                        viaBounds = true
                        clicked = true
                    }
                    if (clicked) {
                        delay(300) // Brief delay for UI to settle
                        val nextScreen = service.observeScreen()
                        logAudit(
                            "CLICK", session.targetPackage, "SUCCESS",
                            "Element: $ref" + if (viaBounds) " (par coordonnées, effet non vérifié)" else "", session.allowedProfile
                        )
                        MobileCommandResult(
                            commandId = cmd.commandId,
                            status = MobileCommandStatus.SUCCESS,
                            executedAt = System.currentTimeMillis(),
                            message = if (viaBounds) "Geste de clic envoyé sur $ref (par coordonnées, effet non vérifié)." else "Clic effectué sur $ref.",
                            data = nextScreen
                        )
                    } else {
                        reject(cmd, "ACTION_FAILED", "Échec du clic sur l'élément $ref.")
                    }
                }

                "set_text" -> {
                    val ref = cmd.arguments?.elementRef
                    val textToSet = cmd.arguments?.text
                    if (ref.isNullOrBlank() || textToSet == null) {
                        return reject(cmd, "UNSUPPORTED_UI", "element_ref ou texte manquant.")
                    }
                    if (!service.isScreenRevisionValid(cmd.screenRevision)) {
                        return reject(cmd, "STALE_SCREEN", "Interface modifiée : nouvelle observation requise.")
                    }
                    val textSet = service.setText(ref, textToSet, cmd.screenRevision)
                    if (textSet) {
                        delay(200)
                        val nextScreen = service.observeScreen()
                        logAudit("SET_TEXT", session.targetPackage, "SUCCESS", "Element: $ref (longueur: ${textToSet.length})", session.allowedProfile)
                        MobileCommandResult(
                            commandId = cmd.commandId,
                            status = MobileCommandStatus.SUCCESS,
                            executedAt = System.currentTimeMillis(),
                            message = "Texte saisi avec succès.",
                            data = nextScreen
                        )
                    } else {
                        reject(cmd, "ACTION_FAILED", "Échec de la saisie de texte sur $ref.")
                    }
                }

                "scroll" -> {
                    val dir = cmd.arguments?.direction ?: "down"
                    val scrolled = service.scroll(dir)
                    if (scrolled) {
                        delay(400)
                        val nextScreen = service.observeScreen()
                        logAudit("SCROLL", session.targetPackage, "SUCCESS", "Direction: $dir", session.allowedProfile)
                        MobileCommandResult(
                            commandId = cmd.commandId,
                            status = MobileCommandStatus.SUCCESS,
                            executedAt = System.currentTimeMillis(),
                            message = "Défilement $dir effectué.",
                            data = nextScreen
                        )
                    } else {
                        reject(cmd, "ACTION_FAILED", "Échec du défilement $dir.")
                    }
                }

                "back" -> {
                    val backDone = service.performBack()
                    delay(300)
                    val nextScreen = service.observeScreen()
                    logAudit("BACK", session.targetPackage, "SUCCESS", null, session.allowedProfile)
                    MobileCommandResult(
                        commandId = cmd.commandId,
                        status = MobileCommandStatus.SUCCESS,
                        executedAt = System.currentTimeMillis(),
                        message = "Retour arrière effectué.",
                        data = nextScreen
                    )
                }

                "linkedin_draft" -> {
                    val caption = cmd.arguments?.text.orEmpty()
                    val path = cmd.arguments?.imagePath
                    val problem = LinkedInDraftRules.rejection(session.allowedProfile, session.targetPackage, path, caption)
                    if (problem != null) return reject(cmd, problem, "Brouillon LinkedIn non autorisé ou arguments invalides.")
                    val app = context.applicationContext as HermesApp
                    val sender = LinkedInDraft(context, DocumentsApi(app.container.repository.apiClient.okHttpClient))
                    try {
                        handoffDraft(
                            prepare = { sender.prepare(preferences.serverUrl.first(), path!!) },
                            authorized = {
                                _activeSession.value?.id == session.id && System.currentTimeMillis() < session.expiresAt &&
                                    (cmd.expiresAt == null || System.currentTimeMillis() <= cmd.expiresAt)
                            },
                            endControl = { stopSession("linkedin_manual_publication") },
                            open = { sender.open(it, caption) },
                            discard = { it.file.delete() },
                        )
                    } catch (_: DraftSessionExpired) {
                        return reject(cmd, "SESSION_EXPIRED", "Session terminée avant le partage de l’image.")
                    }
                    MobileCommandResult(commandId = cmd.commandId, status = MobileCommandStatus.SUCCESS,
                        executedAt = System.currentTimeMillis(), message = "Brouillon LinkedIn ouvert. Vérifiez et publiez manuellement sur le téléphone.")
                }

                "image_save" -> {
                    val imageId = cmd.arguments?.imageId
                    val problem = AgentImageRules.rejection(policy, session.allowedProfile, imageId)
                    if (problem != null) return reject(cmd, problem, "Enregistrement d'image non autorisé ou arguments invalides.")
                    val relayUrl = preferences.mobileRelayUrl.first()?.takeIf { it.isNotBlank() } ?: DEFAULT_RELAY_URL
                    val deviceId = preferences.mobileDeviceId.first().orEmpty()
                    val deviceToken = preferences.mobileDeviceToken.first().orEmpty()
                    try {
                        AgentImageSaver(context).save { AgentImageDownloader().download(relayUrl, imageId!!, deviceId, deviceToken, it) }
                    } catch (e: IOException) {
                        Log.w(TAG, "event=image_save_failed command_id=${cmd.commandId} error=${e.javaClass.simpleName}")
                        return reject(cmd, "ACTION_FAILED", "Image non enregistrée : ${e.message}")
                    }
                    logAudit("IMAGE_SAVE", session.targetPackage, "SUCCESS", null, session.allowedProfile)
                    MobileCommandResult(commandId = cmd.commandId, status = MobileCommandStatus.SUCCESS,
                        executedAt = System.currentTimeMillis(), message = "Image enregistrée dans la galerie (dossier Hermes).")
                }

                "end_session" -> {
                    stopSession("agent_requested")
                    MobileCommandResult(
                        commandId = cmd.commandId,
                        status = MobileCommandStatus.SUCCESS,
                        executedAt = System.currentTimeMillis(),
                        message = "Session terminée à la demande de l'agent."
                    )
                }

                else -> {
                    reject(cmd, "UNSUPPORTED_UI", "Opération inconnue : ${cmd.operation}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error executing command ${cmd.operation}", e)
            reject(cmd, "ACTION_FAILED", "Erreur inattendue : ${e.localizedMessage}")
        }
    }

    private fun reject(cmd: MobileCommand, errorCode: String, message: String): MobileCommandResult {
        logAudit(
            operation = cmd.operation,
            targetPackage = cmd.targetPackage,
            status = "REJECTED ($errorCode)",
            details = message,
            profile = _activeSession.value?.allowedProfile
        )
        return MobileCommandResult(
            commandId = cmd.commandId,
            status = MobileCommandStatus.REJECTED,
            errorCode = errorCode,
            executedAt = System.currentTimeMillis(),
            message = message
        )
    }

    /**
     * Shows the request and waits for the user. Null means "accepted, and the session is still the same": only then may
     * the action run. Anything else is the rejection to return.
     */
    private suspend fun confirmOrReject(cmd: MobileCommand, session: MobileControlSession, request: ConfirmationRequest): MobileCommandResult? {
        // An agent phone has no one to ask: the edition that sets this policy is dedicated to the agent.
        if (!policy.requireConfirmation) return null
        when (confirmer.confirm(request)) {
            null -> return reject(cmd, "CONFIRMATION_BUSY", "Une autre confirmation est déjà en attente sur le téléphone.")
            Decision.REFUSED -> return reject(cmd, "USER_REFUSED", "L'utilisateur a refusé sur son téléphone.")
            Decision.EXPIRED -> return reject(cmd, "CONFIRMATION_TIMEOUT", "Pas de confirmation dans le délai : refusé.")
            Decision.UNAVAILABLE -> return reject(cmd, "CONFIRMATION_UNAVAILABLE",
                "Les notifications de l'application Hermes sont désactivées sur le téléphone : la confirmation ne peut pas s'afficher. Rien n'a été fait.")
            Decision.ACCEPTED -> Unit
        }
        // The session may have ended while the user was deciding.
        val still = _activeSession.value
        if (still == null || still.id != session.id || still.isExpired) {
            return reject(cmd, "SESSION_EXPIRED", "La session s'est terminée pendant la confirmation : rien n'a été fait.")
        }
        return null
    }

    /**
     * Creates, modifies or deletes a calendar event. The rules about what may be touched are in CalendarWritePure; here
     * the event is read from the calendar, shown to the user exactly as it will change, and — after the user's tap — read
     * again: if it changed in the meantime nothing is done. No answer ever carries the title, the place or the id.
     */
    private suspend fun confirmedCalendarChange(cmd: MobileCommand, session: MobileControlSession): MobileCommandResult {
        if (!calendarWriter.hasPermission()) {
            return reject(cmd, "CALENDAR_PERMISSION_MISSING", "Android n'a pas accordé l'accès en lecture et en écriture au calendrier à l'application Hermes.")
        }
        val args = cmd.arguments
        val zone = java.util.TimeZone.getDefault()
        val now = System.currentTimeMillis()
        val op = cmd.operation

        fun parse(text: String?): Long? = text?.let { CalendarWritePure.parseLocal(it, zone) }
        val startMs = parse(args?.start)
        val endMs = parse(args?.end)
        if (args?.start != null && startMs == null) return reject(cmd, "INVALID_ARGUMENTS", "Le début n'est pas une date valide (format 2026-10-07T15:00).")
        if (args?.end != null && endMs == null) return reject(cmd, "INVALID_ARGUMENTS", "La fin n'est pas une date valide (format 2026-10-07T15:00).")

        var calendar: CalendarInfo? = null
        var facts: EventFacts? = null
        var eventId = 0L
        val shown: ChangeText
        if (op == "calendar_create") {
            CalendarWritePure.validateCreate(args?.title, startMs, endMs, args?.location, now)?.let { return reject(cmd, it.code, it.message) }
            calendar = withContext(Dispatchers.IO) { calendarWriter.primaryWritableCalendar() }
                ?: return reject(cmd, "NO_WRITABLE_CALENDAR", "Aucun calendrier visible et modifiable pour créer l'événement.")
            shown = CalendarWritePure.createText(args!!.title!!, startMs!!, endMs!!, args.location, calendar.name, zone)
        } else {
            eventId = args?.eventId?.toLongOrNull() ?: return reject(cmd, "INVALID_ARGUMENTS", "event_id est requis.")
            facts = withContext(Dispatchers.IO) { calendarWriter.readEvent(eventId) }
                ?: return reject(cmd, "EVENT_NOT_FOUND", "Aucun événement avec cet identifiant.")
            CalendarWritePure.editability(facts)?.let { return reject(cmd, it.code, it.message) }
            shown = if (op == "calendar_update") {
                CalendarWritePure.validateUpdate(args?.title, startMs, endMs, args?.location, facts, now)?.let { return reject(cmd, it.code, it.message) }
                CalendarWritePure.updateText(facts, args?.title, startMs, endMs, args?.location, zone)
            } else {
                CalendarWritePure.deleteText(facts, zone)
            }
        }

        val request = ConfirmationRequest(
            id = UUID.randomUUID().toString(), kind = op, recipientName = "", recipientNumber = "", text = null,
            readKinds = externalReads.kinds, headline = shown.headline, details = shown.details
        )
        confirmOrReject(cmd, session, request)?.let { return it }

        try {
            withContext(Dispatchers.IO) {
                if (op == "calendar_create") {
                    calendarWriter.insert(calendar!!.id, args!!.title!!, startMs!!, endMs!!, args.location, zone.id)
                        ?: throw IllegalStateException("insert refused")
                } else {
                    // What the user approved is what is about to change: re-read it, and do nothing if it moved.
                    val again = calendarWriter.readEvent(eventId)
                    if (again != facts) throw EventChangedException()
                    val rows = if (op == "calendar_update") {
                        calendarWriter.update(eventId, args?.title, startMs, endMs, args?.location)
                    } else {
                        calendarWriter.delete(eventId)
                    }
                    if (rows < 1) throw IllegalStateException("no row changed")
                }
            }
        } catch (e: EventChangedException) {
            return reject(cmd, "EVENT_CHANGED", "L'événement a changé pendant la confirmation : rien n'a été fait.")
        } catch (e: Exception) {
            Log.w(TAG, "event=calendar_change_failed command_id=${cmd.commandId} operation=$op type=${e.javaClass.simpleName}")
            return reject(cmd, "ACTION_FAILED", "Android n'a pas pu modifier le calendrier.")
        }
        Log.i(TAG, "event=calendar_change_done command_id=${cmd.commandId} operation=$op")
        logAudit(op.uppercase(), session.targetPackage, "SUCCESS", "confirmé par l'utilisateur", session.allowedProfile)
        return MobileCommandResult(
            commandId = cmd.commandId,
            status = MobileCommandStatus.SUCCESS,
            executedAt = System.currentTimeMillis(),
            message = when (op) {
                "calendar_create" -> "Événement créé après confirmation."
                "calendar_update" -> "Événement modifié après confirmation."
                else -> "Événement supprimé après confirmation."
            }
        )
    }

    private class EventChangedException : RuntimeException()

    /** The user's tap on the confirmation notification (see ConfirmationReceiver). */
    fun onConfirmationDecision(id: String, accept: Boolean) = confirmer.onUserDecision(id, accept)

    /**
     * Sends an SMS or places a call. Nothing happens before the user taps "yes" on the exact recipient and text, the
     * recipient must be one of the user's contacts, and what is used is the contact's own number. No answer here
     * ever contains the recipient or the text.
     */
    private suspend fun confirmedAction(cmd: MobileCommand, session: MobileControlSession): MobileCommandResult {
        val isSms = cmd.operation == "sms_send"
        val to = cmd.arguments?.to
        val text = if (isSms) cmd.arguments?.text else null
        if (to.isNullOrBlank()) return reject(cmd, "INVALID_ARGUMENTS", "Le destinataire est requis.")
        if (isSms) RecipientPure.textProblem(text)?.let { return reject(cmd, "INVALID_ARGUMENTS", it) }

        val missing = Consent.PERMISSIONS.getValue(if (isSms) Consent.SMS_SEND else Consent.CALL_PLACE).any {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing) {
            return reject(cmd, "ACTION_PERMISSION_MISSING", "Android n'a pas accordé toutes les permissions nécessaires (envoi ou appel, et contacts).")
        }

        val contacts = withContext(Dispatchers.IO) { contactsReader.all() }
        val contact = when (val r = RecipientPure.resolve(to, contacts)) {
            is RecipientPure.Resolution.Found -> r.contact
            RecipientPure.Resolution.NotFound ->
                return reject(cmd, "RECIPIENT_NOT_IN_CONTACTS", "Le destinataire n'est pas un contact de l'utilisateur.")
            RecipientPure.Resolution.Ambiguous -> {
                // Counts only: never the names or the numbers.
                val lines = RecipientPure.distinctLines(to, contacts)
                Log.w(TAG, "event=recipient_ambiguous command_id=${cmd.commandId} lines=$lines contacts=${contacts.size}")
                return reject(cmd, "RECIPIENT_AMBIGUOUS",
                    "$lines numéros différents correspondent à ce nom : l'action est refusée. " +
                        "Demande à l'utilisateur le numéro complet à utiliser, puis réessaie avec ce numéro.")
            }
        }

        val request = ConfirmationRequest(
            id = UUID.randomUUID().toString(),
            kind = cmd.operation,
            recipientName = contact.name,
            recipientNumber = contact.number,
            text = text,
            readKinds = externalReads.kinds
        )
        confirmOrReject(cmd, session, request)?.let { return it }

        try {
            withContext(Dispatchers.IO) {
                if (isSms) smsSender.send(contact.number, text!!) else callPlacer.place(contact.number)
            }
        } catch (e: Exception) {
            Log.w(TAG, "event=action_failed command_id=${cmd.commandId} operation=${cmd.operation} type=${e.javaClass.simpleName}")
            return reject(cmd, "ACTION_FAILED", "Android n'a pas pu exécuter l'action.")
        }
        Log.i(TAG, "event=action_done command_id=${cmd.commandId} operation=${cmd.operation}")
        logAudit(cmd.operation.uppercase(), session.targetPackage, "SUCCESS", "confirmé par l'utilisateur", session.allowedProfile)
        return MobileCommandResult(
            commandId = cmd.commandId,
            status = MobileCommandStatus.SUCCESS,
            executedAt = System.currentTimeMillis(),
            message = if (isSms) "SMS transmis après confirmation." else "Appel lancé après confirmation."
        )
    }

    private fun logAudit(
        operation: String,
        targetPackage: String,
        status: String,
        details: String?,
        profile: String?
    ) {
        val entry = AuditLogEntry(
            id = UUID.randomUUID().toString(),
            timestamp = System.currentTimeMillis(),
            operation = operation,
            targetPackage = targetPackage,
            status = status,
            details = details,
            profile = profile
        )
        val updated = listOf(entry) + _auditLogs.value.take(MAX_LOGS - 1)
        _auditLogs.value = updated
    }

    fun addAllowedApp(packageName: String, appName: String) {
        val current = _allowedApps.value.toMutableList()
        if (current.none { it.packageName == packageName }) {
            current.add(AllowedApp(packageName, appName, isEnabled = true))
            _allowedApps.value = current
        }
    }

    fun toggleAllowedApp(packageName: String) {
        _allowedApps.value = _allowedApps.value.map {
            if (it.packageName == packageName) it.copy(isEnabled = !it.isEnabled) else it
        }
    }

    fun clearAuditLogs() {
        _auditLogs.value = emptyList()
    }
}
