package store.johnworld.famille

import store.johnworld.famille.data.DraftStore
import store.johnworld.famille.data.KeptStore
import store.johnworld.famille.data.TokenStore

class MemoryTokens(var token: String? = null, val storable: Boolean = true) : TokenStore {
    override suspend fun read() = token
    override suspend fun save(token: String): Boolean = storable.also { if (it) this.token = token }
    override suspend fun forget() { token = null }
}

class MemoryDrafts(var kept: RecipeForm? = null) : DraftStore {
    override suspend fun readDraft() = kept
    override suspend fun keepDraft(form: RecipeForm?) { kept = form }
}

class MemoryKept(var kept: Kept? = null) : KeptStore {
    override suspend fun readKept() = kept
    override suspend fun keep(kept: Kept?) { this.kept = kept }
}
