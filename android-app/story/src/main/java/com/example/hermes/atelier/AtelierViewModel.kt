package com.example.hermes.atelier

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.hermes.atelier.data.Connection
import com.example.hermes.atelier.data.Done
import com.example.hermes.atelier.data.Idea
import com.example.hermes.atelier.data.Left
import com.example.hermes.atelier.data.Notebook
import com.example.hermes.atelier.data.PendingIdea
import com.example.hermes.atelier.data.Scene
import com.example.hermes.atelier.data.Settings
import com.example.hermes.atelier.data.Sheet
import com.example.hermes.atelier.data.Story
import com.example.hermes.atelier.data.StoryApi
import com.example.hermes.atelier.data.connectionFrom
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

sealed interface Screen {
    data object Loading : Screen
    data object Welcome : Screen
    data object Setup : Screen
    data object Stories : Screen
    data object Ideas : Screen
    data object DropIdea : Screen
    data class FileIdea(val idea: Idea) : Screen
    data class OpenStory(val id: String, val tab: Tab = Tab.Discussion) : Screen
    data class EditEntry(val id: String?, val kind: String, val text: String) : Screen
    data class EditScene(val scene: Scene) : Screen
    data class Sheets(val kind: SheetKind) : Screen
    data class EditSheet(val sheet: Sheet) : Screen
    data object ChooseFormat : Screen
    data object History : Screen
    data object Progress : Screen
    data object Export : Screen
    /** A change through the whole story; [draft] is what the field starts with. */
    data class Revise(val draft: String = "") : Screen
    /** Paths of a game lead to [to], a scene that does not exist. */
    data class MissingScene(val left: Left) : Screen
}

enum class Tab(val label: String) { Discussion("Discussion"), Notebook("Carnet"), Plan("Plan") }

/** A line at the bottom of the screen, with « Annuler » when [undo] is set. */
data class Notice(val text: String, val undo: (() -> Unit)? = null)

class AtelierViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = Settings(app)
    private var api: StoryApi? = null
    private var polling: Job? = null
    private val proposalsAtFirst = mutableMapOf<String, Int>()

    private var stack by mutableStateOf(listOf<Screen>(Screen.Loading))
    val screen: Screen get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1
    var connection by mutableStateOf<Connection?>(null); private set
    var stories by mutableStateOf(listOf<Story>()); private set
    var ideas by mutableStateOf(listOf<Idea>()); private set
    var waitingIdeas by mutableStateOf(listOf<PendingIdea>()); private set
    var book by mutableStateOf<Notebook?>(null); private set
    var seen by mutableStateOf(setOf<String>()); private set
    var offline by mutableStateOf(false); private set
    var busy by mutableStateOf(false); private set
    var notice by mutableStateOf<Notice?>(null); private set
    var setupTrouble by mutableStateOf<String?>(null); private set

    /** The message being sent: kept until the relay has it, with one id, so trying again never asks twice. */
    private var outgoing: Pair<String, String>? = null

    init {
        viewModelScope.launch {
            seen = settings.seenNotes()
            waitingIdeas = runCatching { settings.outbox.all() }.getOrDefault(emptyList())
            connection = settings.connection()
            stories = settings.cachedStories()
            api = connection?.let { StoryApi(it) }
            stack = listOf(if (!settings.welcomed()) Screen.Welcome else if (api == null) Screen.Setup else Screen.Stories)
            refresh()
        }
    }

    /** The app is in front again. */
    fun comeBack() {
        val open = screen as? Screen.OpenStory
        if (open == null) refresh() else viewModelScope.launch { load(open.id) }
    }

    // ── Moving around ──

    fun go(to: Screen) { stack = stack + to }

    fun goHome(to: Screen) { stack = listOf(to); refresh() }

    fun back() {
        if (stack.size <= 1) return
        val left = screen
        stack = stack.dropLast(1)
        if (left is Screen.OpenStory) { polling?.cancel(); book = null; refresh() }
    }

    fun showTab(tab: Tab) { (screen as? Screen.OpenStory)?.let { stack = stack.dropLast(1) + it.copy(tab = tab) } }

    fun dismissNotice() { notice = null }

    fun welcomeDone() = viewModelScope.launch {
        settings.saveWelcomed()
        stack = listOf(if (api == null) Screen.Setup else Screen.Stories)
    }

    // ── Connection ──

    fun connect(url: String, token: String) {
        val wanted = connectionFrom(url, token)
        if (wanted == null) { setupTrouble = "Vérifie l'adresse (elle commence par https://) et le code."; return }
        viewModelScope.launch {
            busy = true
            setupTrouble = null
            try {
                val tried = StoryApi(wanted)
                val found = tried.stories()
                if (settings.save(wanted)) {
                    api = tried; connection = wanted; stories = found
                    goHome(Screen.Stories)
                } else setupTrouble = "Le téléphone n'a pas pu protéger le code. Réessaie."
            } catch (_: StoryApi.TokenRejected) {
                setupTrouble = "Le service refuse ce code."
            } catch (error: IOException) {
                setupTrouble = troubleText(error)
            } finally {
                busy = false
            }
        }
    }

    // ── Ideas and stories ──

    fun refresh() = viewModelScope.launch {
        val api = api ?: return@launch
        try {
            settings.outbox.flush { api.drop(it) }
            stories = api.stories()
            ideas = api.ideas()
            offline = false
            settings.cacheStories(stories)
        } catch (error: IOException) {
            offline = error !is StoryApi.Refused && error !is StoryApi.TokenRejected
            if (!offline) notice = Notice(troubleText(error))
        } finally {
            waitingIdeas = runCatching { settings.outbox.all() }.getOrDefault(waitingIdeas)
        }
    }

    /** The idea is on the phone before anything goes over the network. */
    fun dropIdea(text: String, voice: Boolean, done: () -> Unit) = viewModelScope.launch {
        val idea = PendingIdea(UUID.randomUUID().toString(), text, if (voice) "voice" else "text")
        try {
            settings.outbox.add(idea)
        } catch (_: Exception) {
            notice = Notice("L'idée n'a pas pu être gardée. Réessaie.")
            return@launch
        }
        done()
        stack = listOf(Screen.Ideas)
        refresh().join()
        val here = waitingIdeas.none { it.clientId == idea.clientId }
        notice = Notice(if (here) "Idée déposée." else "Gardée sur le téléphone. Elle partira au retour du réseau.")
    }

    fun fileIdea(idea: Idea, storyId: String?) = act { api ->
        val filed = api.file(idea.id, storyId)
        ideas = ideas - idea
        stack = listOf(Screen.Stories)
        openStory(filed.storyId!!)
        if (storyId == null) send(filed.storyId, "") else notice = Notice("Idée rangée ici.") { undo(filed) }
    }

    /** Called while the pause is still being written: files the idea once it is done. */
    fun fileAfterPause(idea: Idea) { viewModelScope.launch { while (busy) delay(20); fileIdea(idea, null) } }

    fun openStory(id: String, tab: Tab = Tab.Discussion) {
        go(Screen.OpenStory(id, tab))
        viewModelScope.launch {
            book = settings.cachedNotebook(id)
            load(id)
        }
    }

    fun setState(id: String, state: String, then: () -> Unit = {}) = act { api ->
        api.updateStory(id, state = state)
        stories = stories.map { if (it.id == id) it.copy(state = state) else it }
        if (book?.story?.id == id) load(id)
        then()
    }

    fun rename(title: String) = change("Titre changé.") { api, id -> api.updateStory(id, title = title) }

    fun deleteStory() = act { api ->
        val id = book?.story?.id ?: return@act
        api.deleteStory(id)
        polling?.cancel()
        book = null
        goHome(Screen.Stories)
        notice = Notice("Histoire supprimée.")
    }

    // ── The discussion ──

    fun step(): Step? = book?.let { stepOf(it, seen, proposalsAtFirst[it.turns.lastOrNull()?.id] ?: it.proposals.size) }

    /** [sent] runs once the relay has the message: until then the text stays in the field. */
    fun say(text: String, sent: () -> Unit) = act { api ->
        val id = book?.story?.id ?: return@act
        send(id, text)
        sent()
    }

    private suspend fun send(storyId: String, text: String) {
        val clientId = outgoing?.takeIf { it.first == "$storyId/$text" }?.second ?: UUID.randomUUID().toString()
        outgoing = "$storyId/$text" to clientId
        api!!.say(storyId, text, clientId)
        outgoing = null
        load(storyId)
    }

    fun retry(turnId: String) = act { api -> book?.story?.id?.let { api.retry(it, turnId); load(it) } }

    fun noteSeen(turnId: String) {
        seen = seen + turnId
        viewModelScope.launch { settings.saveSeenNotes(seen) }
    }

    fun undoNote(turnId: String, group: String) = act { api ->
        val id = book?.story?.id ?: return@act
        api.undo(id, group)
        noteSeen(turnId)
        load(id)
    }

    /** The description of a scene or a sheet, as the person changed it box by box. */
    fun decideBoxes(proposalId: String, boxes: Map<String, String>) = change("Gardé.") { api, id ->
        api.decide(id, proposalId, true, buildJsonObject { boxes.forEach { (key, text) -> put(key, JsonPrimitive(text)) } })
    }

    /** [title] and [text] replace the agent's when the person changed them. */
    fun decide(proposalId: String, accepted: Boolean, title: String? = null, text: String? = null) {
        val proposal = book?.proposals?.firstOrNull { it.id == proposalId } ?: return
        val edits = if (text == null) null else buildJsonObject {
            title?.let { put("title", JsonPrimitive(it)) }
            put(if (proposal.kind == "scene") "summary" else "content", JsonPrimitive(text))
        }
        change(if (accepted) "Gardé." else "Jeté.") { api, id -> api.decide(id, proposalId, accepted, edits) }
    }

    fun chooseFormat(format: String, size: Int) = change("${formatName(format)}. Le plan est ouvert.") { api, id ->
        api.updateStory(id, format = format, target = size).also { if (screen == Screen.ChooseFormat) back() }
    }

    // ── What is left ──

    /** The next exchange is about this point. */
    fun discuss(left: Left) = talkAbout("Travaillons ce point : ${left.text}")

    /** The next exchange is about how this scene looks and sounds. */
    fun describe(title: String) = talkAbout("Décrivons la scène « $title ».")

    /** The next exchange is about how this place or character looks. */
    fun describe(kind: SheetKind, name: String) = talkAbout(kind.talk(name))

    private fun talkAbout(message: String) = act {
        val id = book?.story?.id ?: return@act
        send(id, message)
        val open = stack.indexOfLast { it is Screen.OpenStory }
        if (open >= 0) stack = stack.take(open) + Screen.OpenStory(id)
    }

    fun link(to: String, sceneId: String) = change("Chemins reliés.") { api, story -> api.link(story, to, sceneId).also { back() } }

    fun chooseSize(size: Int) = change("Taille changée.") { api, story -> api.updateStory(story, target = size) }

    // ── A change through the whole story ──

    private var asked: Pair<String, String>? = null

    fun revise(text: String) = act { api ->
        val id = book?.story?.id ?: return@act
        val clientId = asked?.takeIf { it.first == "$id/$text" }?.second ?: UUID.randomUUID().toString()
        asked = "$id/$text" to clientId
        api.revise(id, text, clientId)
        asked = null
        load(id)
    }

    fun retryRevision(revisionId: String) = act { api -> book?.story?.id?.let { api.retryRevision(it, revisionId); load(it) } }

    /** Nothing [chosen] gives the change up. */
    fun applyRevision(revisionId: String, chosen: List<String>) = act { api ->
        val id = book?.story?.id ?: return@act
        val done = api.applyRevision(id, revisionId, chosen)
        back()
        notice = Notice(appliedText(chosen.size, done.skipped), done.changeGroup?.let { { undo(done) } })
        load(id)
    }

    // ── Out of the app ──

    /** Writes the export where another app can be allowed to read it; the previous one is erased. */
    fun export(support: String, ready: (Uri, String) -> Unit) = act { api ->
        val id = book?.story?.id ?: return@act
        val made = api.export(id, support)
        val file = withContext(Dispatchers.IO) {
            val folder = File(getApplication<Application>().cacheDir, "exports").apply { mkdirs() }
            folder.listFiles()?.forEach { it.delete() }
            File(folder, made.name).apply { writeBytes(made.bytes) }
        }
        ready(FileProvider.getUriForFile(getApplication(), "${getApplication<Application>().packageName}.files", file), made.name)
    }

    fun copyTo(from: Uri, to: Uri) = act {
        withContext(Dispatchers.IO) {
            val resolver = getApplication<Application>().contentResolver
            resolver.openInputStream(from)!!.use { source -> (resolver.openOutputStream(to) ?: throw IOException("no file")).use(source::copyTo) }
        }
        notice = Notice("Enregistré sur le téléphone.")
    }

    // ── The notebook, by hand ──

    fun saveEntry(id: String?, kind: String, text: String) = change("Enregistré.") { api, story ->
        api.saveEntry(story, id, kind, text).also { back() }
    }

    fun removeEntry(id: String) = change("Retiré du carnet.") { api, story -> api.removeEntry(story, id).also { back() } }

    fun saveScene(scene: Scene) = change("Scène enregistrée.") { api, story -> api.saveScene(story, scene).also { back() } }

    fun removeScene(id: String) = change("Scène retirée.") { api, story -> api.removeScene(story, id).also { back() } }

    fun saveSheet(sheet: Sheet) = change("Fiche enregistrée.") { api, story -> api.saveSheet(story, sheet).also { back() } }

    fun turnSheet(id: String, kind: SheetKind) = change("Fiche changée : ${kind.one}.") { api, story -> api.turnSheet(story, id, kind.key).also { back() } }

    fun removeSheet(id: String) = change("Fiche retirée.") { api, story -> api.removeSheet(story, id).also { back() } }

    fun moveScene(index: Int, by: Int) {
        val ids = book?.scenes?.map { it.id }?.toMutableList() ?: return
        if (index + by !in ids.indices) return
        ids.add(index + by, ids.removeAt(index))
        change("Scène déplacée.") { api, story -> api.reorder(story, ids) }
    }

    // ── Plumbing ──

    private fun undo(done: Done) = act { api ->
        val id = book?.story?.id ?: return@act
        api.undo(id, done.changeGroup!!)
        load(id)
        notice = Notice("Annulé.")
    }

    private fun change(said: String, write: suspend (StoryApi, String) -> Done) = act { api ->
        val id = book?.story?.id ?: return@act
        val done = write(api, id)
        notice = Notice(said, done.changeGroup?.let { { undo(done) } })
        load(id)
    }

    /** One write at a time; success is said only once the relay has answered. */
    private fun act(block: suspend (StoryApi) -> Unit) {
        val api = api ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                block(api)
                offline = false
            } catch (error: IOException) {
                offline = error !is StoryApi.Refused && error !is StoryApi.TokenRejected
                notice = Notice(troubleText(error))
            } finally {
                busy = false
            }
        }
    }

    private suspend fun load(id: String) {
        val api = api ?: return
        try {
            val fresh = api.notebook(id)
            if (stack.none { it is Screen.OpenStory && it.id == id }) return
            fresh.turns.lastOrNull()?.let { proposalsAtFirst.getOrPut(it.id) { fresh.proposals.size } }
            book = fresh
            offline = false
            settings.cacheNotebook(fresh)
            if (waiting(fresh)) poll(id)
        } catch (error: IOException) {
            offline = error !is StoryApi.Refused && error !is StoryApi.TokenRejected
            if (!offline || book == null) notice = Notice(troubleText(error))
            if (book?.let(::waiting) == true) poll(id)
        }
    }

    /** The agent is still at work on this story. */
    private fun waiting(book: Notebook) = book.turns.lastOrNull()?.status == "pending" || book.revision?.status == "pending"

    /** Reads the story again until the agent has answered; the answer takes about twenty seconds. */
    private fun poll(id: String) {
        polling?.cancel()
        polling = viewModelScope.launch { delay(2_000); load(id) }
    }
}
