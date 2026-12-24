package com.example.hermes.atelier.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.hermes.core.security.SecretCodec
import com.example.hermes.core.security.keystoreSecretCipher
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer

private val Context.atelierStore: DataStore<Preferences> by preferencesDataStore(name = "atelier_settings")

/** What the app keeps on the phone: the connection (its token sealed by the Keystore), waiting ideas, read copies. */
class Settings(private val context: Context) {
    private val codec = SecretCodec(keystoreSecretCipher())

    val outbox = Outbox(
        load = { context.atelierStore.data.first()[OUTBOX] },
        save = { text -> context.atelierStore.edit { it[OUTBOX] = text } },
    )

    suspend fun connection(): Connection? {
        val prefs = context.atelierStore.data.first()
        val token = prefs[TOKEN]?.let { codec.open(it).value } ?: return null
        return Connection(prefs[RELAY_URL] ?: return null, token)
    }

    /** False when the token could not be sealed: nothing is written in plain text. */
    suspend fun save(connection: Connection): Boolean {
        val sealed = codec.sealOrNull(connection.token) ?: return false
        context.atelierStore.edit { it[RELAY_URL] = connection.relayUrl; it[TOKEN] = sealed }
        return true
    }

    suspend fun welcomed(): Boolean = context.atelierStore.data.first()[WELCOMED] == true
    suspend fun saveWelcomed() { context.atelierStore.edit { it[WELCOMED] = true } }

    /** The answers whose note was already shown (the last two hundred). */
    suspend fun seenNotes(): Set<String> = context.atelierStore.data.first()[SEEN].orEmpty()
    suspend fun saveSeenNotes(ids: Set<String>) { context.atelierStore.edit { it[SEEN] = ids.toList().takeLast(200).toSet() } }

    suspend fun cachedStories(): List<Story> = read("stories", ListSerializer(Story.serializer())).orEmpty()
    suspend fun cacheStories(stories: List<Story>) {
        write("stories", ListSerializer(Story.serializer()), stories)
        withContext(Dispatchers.IO) { // a story deleted elsewhere leaves no copy here
            val kept = stories.map { "story-${it.id}.json" }.toSet() + "stories.json"
            folder().listFiles()?.filter { it.name !in kept }?.forEach { it.delete() }
        }
    }

    suspend fun cachedNotebook(id: String): Notebook? = read("story-$id", Notebook.serializer())
    suspend fun cacheNotebook(book: Notebook) = write("story-${book.story.id}", Notebook.serializer(), book)

    private fun folder() = File(context.noBackupFilesDir, "notebooks").apply { mkdirs() }

    private suspend fun <T> read(name: String, serializer: KSerializer<T>): T? = withContext(Dispatchers.IO) {
        runCatching { StoryApi.json.decodeFromString(serializer, File(folder(), "$name.json").readText()) }.getOrNull()
    }

    private suspend fun <T> write(name: String, serializer: KSerializer<T>, value: T) = withContext(Dispatchers.IO) {
        runCatching { File(folder(), "$name.json").writeText(StoryApi.json.encodeToString(serializer, value)) }
        Unit
    }

    private companion object {
        val RELAY_URL = stringPreferencesKey("relay_url")
        val TOKEN = stringPreferencesKey("story_token")
        val OUTBOX = stringPreferencesKey("outbox")
        val WELCOMED = booleanPreferencesKey("welcomed")
        val SEEN = stringSetPreferencesKey("seen_notes")
    }
}
