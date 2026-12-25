package store.johnworld.famille.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import store.johnworld.famille.RecipeForm

/** The one new recipe being written. It stays on this phone until the parent saves it to the book. */
interface DraftStore {
    suspend fun readDraft(): RecipeForm?

    suspend fun keepDraft(form: RecipeForm?)
}

class PhoneDraftStore(private val context: Context) : DraftStore {
    override suspend fun readDraft(): RecipeForm? = context.gastonStore.data.first()[DRAFT]
        ?.let { runCatching { json.decodeFromString<RecipeForm>(it) }.getOrNull() }

    override suspend fun keepDraft(form: RecipeForm?) {
        context.gastonStore.edit { if (form == null) it.remove(DRAFT) else it[DRAFT] = json.encodeToString(form) }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        val DRAFT = stringPreferencesKey("recipe_draft")
    }
}
