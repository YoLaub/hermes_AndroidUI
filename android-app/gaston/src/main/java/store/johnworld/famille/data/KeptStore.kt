package store.johnworld.famille.data

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import store.johnworld.famille.Kept

/** The last reading and the gestures that wait, for when there is no network. Null once signed out. */
interface KeptStore {
    suspend fun readKept(): Kept?

    suspend fun keep(kept: Kept?)
}

class PhoneKeptStore(private val context: Context) : KeptStore {
    // The book and its pictures make a long text: read and written off the main thread.
    override suspend fun readKept(): Kept? = withContext(Dispatchers.Default) {
        context.gastonStore.data.first()[KEPT]?.let { runCatching { json.decodeFromString<Kept>(it) }.getOrNull() }
    }

    override suspend fun keep(kept: Kept?) {
        try {
            val text = kept?.let { withContext(Dispatchers.Default) { json.encodeToString(it) } }
            context.gastonStore.edit { if (text == null) it.remove(KEPT) else it[KEPT] = text }
        } catch (error: IOException) { // a full phone: the app goes on without its copy
            Log.w("Gaston", "nothing kept for offline: ${error.javaClass.simpleName}")
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        val KEPT = stringPreferencesKey("kept")
    }
}
