package store.johnworld.famille.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.hermes.core.security.SecretCodec
import com.example.hermes.core.security.keystoreSecretCipher
import kotlinx.coroutines.flow.first

interface TokenStore {
    suspend fun read(): String?

    /** False when the phone could not seal it: nothing is written then. */
    suspend fun save(token: String): Boolean

    suspend fun forget()
}

internal val Context.gastonStore: DataStore<Preferences> by preferencesDataStore(name = "gaston_settings")

/** The parent's token, sealed with the Android Keystore through :hermes-core; never written in plain text. */
class KeystoreTokenStore(private val context: Context) : TokenStore {
    private val codec = SecretCodec(keystoreSecretCipher())

    override suspend fun read(): String? = context.gastonStore.data.first()[TOKEN]?.let { codec.open(it).value }

    override suspend fun save(token: String): Boolean {
        val sealed = codec.sealOrNull(token) ?: return false
        context.gastonStore.edit { it[TOKEN] = sealed }
        return true
    }

    override suspend fun forget() {
        context.gastonStore.edit { it.remove(TOKEN) }
    }

    private companion object {
        val TOKEN = stringPreferencesKey("parent_token")
    }
}
