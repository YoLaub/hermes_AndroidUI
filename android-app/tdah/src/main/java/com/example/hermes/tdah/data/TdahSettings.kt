package com.example.hermes.tdah.data

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.hermes.core.security.SecretCipher
import com.example.hermes.core.security.SecretCodec
import com.example.hermes.core.security.keystoreSecretCipher
import com.example.hermes.tdah.remind.ReminderHours
import com.example.hermes.tdah.remind.ReminderMemory
import com.example.hermes.tdah.remind.ReminderSettings
import kotlinx.coroutines.flow.first

private val Context.tdahStore: DataStore<Preferences> by preferencesDataStore(name = "tdah_settings")

/**
 * The app's settings. Secrets (password, TDAH token, WebUI session cookie) are sealed with the Android Keystore
 * through :hermes-core; if sealing is impossible nothing is written in plaintext.
 */
class TdahSettings(private val context: Context, cipher: SecretCipher = keystoreSecretCipher()) {
    private val codec = SecretCodec(cipher)

    suspend fun connection(): Connection? {
        val prefs = context.tdahStore.data.first()
        val webui = prefs[WEBUI_URL] ?: return null
        val relay = prefs[RELAY_URL] ?: return null
        val password = prefs.secret(PASSWORD) ?: return null
        return Connection(webui, relay, password, prefs.secret(TDAH_TOKEN))
    }

    /** False when a secret could not be sealed: the caller asks the user to try again. */
    suspend fun save(connection: Connection): Boolean {
        var sealed = true
        context.tdahStore.edit { prefs ->
            prefs[WEBUI_URL] = connection.webuiUrl
            prefs[RELAY_URL] = connection.relayUrl
            sealed = prefs.putSecret(PASSWORD, connection.password) and
                prefs.putSecret(TDAH_TOKEN, connection.tdahToken)
            prefs.remove(SESSION_COOKIE)
            prefs.remove(SESSION_ID)
        }
        return sealed
    }

    suspend fun sessionCookie(): String? = context.tdahStore.data.first().secret(SESSION_COOKIE)

    suspend fun saveSessionCookie(cookie: String?) {
        context.tdahStore.edit { it.putSecret(SESSION_COOKIE, cookie) }
    }

    /** The WebUI session of the conversation with the agent, so it survives a restart. */
    suspend fun sessionId(): String? = context.tdahStore.data.first()[SESSION_ID]

    suspend fun saveSessionId(id: String?) {
        context.tdahStore.edit { if (id == null) it.remove(SESSION_ID) else it[SESSION_ID] = id }
    }

    /** Per mission, what the background check already announced (MissionNotice.key), so it survives a restart. */
    suspend fun notifiedMissions(): String? = context.tdahStore.data.first()[NOTIFIED_MISSIONS]

    suspend fun saveNotifiedMissions(encoded: String) {
        context.tdahStore.edit { it[NOTIFIED_MISSIONS] = encoded }
    }

    /** The phone's appointment records (AppointmentRecords' JSON, #73): the event ids stay on this phone. */
    suspend fun appointments(): String? = context.tdahStore.data.first()[APPOINTMENTS]

    /** One atomic change of the appointment records: [change] gets the current text and gives the new one. */
    suspend fun editAppointments(change: (String?) -> String) {
        context.tdahStore.edit { it[APPOINTMENTS] = change(it[APPOINTMENTS]) }
    }

    /** What the person said to the overload card (Overload.encode, spec §12.4): kept on this phone only. */
    suspend fun triageHold(): String? = context.tdahStore.data.first()[TRIAGE_HOLD]

    suspend fun saveTriageHold(encoded: String?) {
        context.tdahStore.edit { if (encoded == null) it.remove(TRIAGE_HOLD) else it[TRIAGE_HOLD] = encoded }
    }

    /** The « Rappels » switch (on by default) and the quiet hours (21 h → 9 h by default), spec §8.1. */
    suspend fun reminderSettings(): ReminderSettings {
        val prefs = context.tdahStore.data.first()
        return ReminderSettings(prefs[REMINDERS_ON] ?: true, ReminderHours.quiet(prefs[QUIET_START], prefs[QUIET_END]))
    }

    suspend fun saveReminderSettings(enabled: Boolean, quietStart: Int, quietEnd: Int) {
        context.tdahStore.edit {
            val wasOn = it[REMINDERS_ON] ?: true
            it[REMINDER_MEMORY] = ReminderMemory.encode(ReminderMemory.decode(it[REMINDER_MEMORY]).afterSwitch(wasOn, enabled))
            it[REMINDERS_ON] = enabled
            it[QUIET_START] = quietStart
            it[QUIET_END] = quietEnd
        }
    }

    /** What the reminders already did today and the « Pas aujourd’hui » day (ReminderMemory's text). */
    suspend fun reminderMemory(): ReminderMemory = ReminderMemory.decode(context.tdahStore.data.first()[REMINDER_MEMORY])

    /** One atomic change of the reminder memory, so the check and a notification action never undo each other. */
    suspend fun editReminderMemory(change: (ReminderMemory) -> ReminderMemory) {
        context.tdahStore.edit { it[REMINDER_MEMORY] = ReminderMemory.encode(change(ReminderMemory.decode(it[REMINDER_MEMORY]))) }
    }

    /** When the app was last brought to the front (epoch millis), for the forgotten next action; null: never. */
    suspend fun appOpenedAt(): Long? = context.tdahStore.data.first()[APP_OPENED_AT]

    suspend fun saveAppOpenedAt(millis: Long) {
        context.tdahStore.edit { it[APP_OPENED_AT] = millis }
    }

    /** The Overview's last view chosen (OverviewView's text, spec §12.6); null: never chosen. */
    suspend fun overviewView(): String? = context.tdahStore.data.first()[OVERVIEW_VIEW]

    suspend fun saveOverviewView(encoded: String) {
        context.tdahStore.edit { it[OVERVIEW_VIEW] = encoded }
    }

    private fun Preferences.secret(key: Preferences.Key<String>): String? = this[key]?.let { codec.open(it).value }

    private fun MutablePreferences.putSecret(key: Preferences.Key<String>, value: String?): Boolean {
        if (value == null) {
            remove(key)
            return true
        }
        val sealed = codec.sealOrNull(value)
        if (sealed == null) {
            Log.w("TdahSettings", "event=secret_not_stored key=${key.name}")
            remove(key)
            return false
        }
        this[key] = sealed
        return true
    }

    companion object {
        const val DEFAULT_WEBUI_URL = "https://hermes.john-world.men"
        const val DEFAULT_RELAY_URL = "https://mobile-relay-hermes.john-world.men"
        private val WEBUI_URL = stringPreferencesKey("webui_url")
        private val RELAY_URL = stringPreferencesKey("relay_url")
        private val PASSWORD = stringPreferencesKey("password")
        private val TDAH_TOKEN = stringPreferencesKey("tdah_token")
        private val SESSION_COOKIE = stringPreferencesKey("session_cookie")
        private val SESSION_ID = stringPreferencesKey("session_id")
        private val NOTIFIED_MISSIONS = stringPreferencesKey("notified_missions")
        private val APPOINTMENTS = stringPreferencesKey("calendar_appointments")
        private val TRIAGE_HOLD = stringPreferencesKey("triage_hold")
        private val REMINDERS_ON = booleanPreferencesKey("reminders_on")
        private val QUIET_START = intPreferencesKey("reminders_quiet_start")
        private val QUIET_END = intPreferencesKey("reminders_quiet_end")
        private val REMINDER_MEMORY = stringPreferencesKey("reminder_memory")
        private val APP_OPENED_AT = longPreferencesKey("app_opened_at")
        private val OVERVIEW_VIEW = stringPreferencesKey("overview_view")
    }
}
