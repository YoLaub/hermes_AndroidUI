package com.example.hermes.budget.data

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.hermes.core.security.SecretCipher
import com.example.hermes.core.security.SecretCodec
import com.example.hermes.core.security.keystoreSecretCipher
import kotlinx.coroutines.flow.first

private val Context.budgetStore: DataStore<Preferences> by preferencesDataStore(name = "budget_settings")

/**
 * The app's settings. Secrets (password, budget token, WebUI session cookie) are sealed with the Android Keystore
 * through :hermes-core; if sealing is impossible nothing is written in plaintext.
 */
class BudgetSettings(private val context: Context, cipher: SecretCipher = keystoreSecretCipher()) {
    private val codec = SecretCodec(cipher)

    suspend fun connection(): Connection? {
        val prefs = context.budgetStore.data.first()
        val webui = prefs[WEBUI_URL] ?: return null
        val relay = prefs[RELAY_URL] ?: return null
        val password = prefs.secret(PASSWORD) ?: return null
        return Connection(webui, relay, password, prefs.secret(BUDGET_TOKEN))
    }

    /** False when a secret could not be sealed: the caller asks the user to try again. */
    suspend fun save(connection: Connection): Boolean {
        var sealed = true
        context.budgetStore.edit { prefs ->
            prefs[WEBUI_URL] = connection.webuiUrl
            prefs[RELAY_URL] = connection.relayUrl
            sealed = prefs.putSecret(PASSWORD, connection.password) and
                prefs.putSecret(BUDGET_TOKEN, connection.budgetToken)
            prefs.remove(SESSION_COOKIE)
            prefs.remove(SESSION_ID)
        }
        return sealed
    }

    suspend fun sessionCookie(): String? = context.budgetStore.data.first().secret(SESSION_COOKIE)

    suspend fun saveSessionCookie(cookie: String?) {
        context.budgetStore.edit { it.putSecret(SESSION_COOKIE, cookie) }
    }

    /** The WebUI session of the conversation with Mario, so it survives a restart. */
    suspend fun sessionId(): String? = context.budgetStore.data.first()[SESSION_ID]

    suspend fun saveSessionId(id: String?) {
        context.budgetStore.edit { if (id == null) it.remove(SESSION_ID) else it[SESSION_ID] = id }
    }

    /** The latest review opened in the Bilan tab, and the latest one the background check announced. */
    suspend fun seenReviewId(): String? = context.budgetStore.data.first()[SEEN_REVIEW]

    suspend fun saveSeenReviewId(id: String) {
        context.budgetStore.edit { it[SEEN_REVIEW] = id }
    }

    suspend fun notifiedReviewId(): String? = context.budgetStore.data.first()[NOTIFIED_REVIEW]

    /** Bank notices already shown, as "<link id>:soon" or "<link id>:expired" (BankNotice). */
    suspend fun announcedBankNotices(): Set<String> = context.budgetStore.data.first()[BANK_NOTICES] ?: emptySet()

    suspend fun saveAnnouncedBankNotices(keys: Set<String>) {
        context.budgetStore.edit { it[BANK_NOTICES] = keys }
    }

    suspend fun saveNotifiedReviewId(id: String) {
        context.budgetStore.edit { it[NOTIFIED_REVIEW] = id }
    }

    private fun Preferences.secret(key: Preferences.Key<String>): String? = this[key]?.let { codec.open(it).value }

    private fun MutablePreferences.putSecret(key: Preferences.Key<String>, value: String?): Boolean {
        if (value == null) {
            remove(key)
            return true
        }
        val sealed = codec.sealOrNull(value)
        if (sealed == null) {
            Log.w("BudgetSettings", "event=secret_not_stored key=${key.name}")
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
        private val BUDGET_TOKEN = stringPreferencesKey("budget_token")
        private val SESSION_COOKIE = stringPreferencesKey("session_cookie")
        private val SESSION_ID = stringPreferencesKey("session_id")
        private val SEEN_REVIEW = stringPreferencesKey("seen_review_id")
        private val NOTIFIED_REVIEW = stringPreferencesKey("notified_review_id")
        private val BANK_NOTICES = stringSetPreferencesKey("announced_bank_notices")
    }
}
