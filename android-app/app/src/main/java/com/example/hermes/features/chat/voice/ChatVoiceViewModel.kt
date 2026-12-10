package com.example.hermes.features.chat.voice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.hermes.core.audio.VoicePlayer
import com.example.hermes.core.model.ChatMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Downloads an audio file the agent wrote on the server; returns its local path. */
fun interface AudioFetcher {
    suspend fun fetch(remotePath: String): Result<String>
}

/** Has the server speak a text with the profile's voice; returns the audio file's server path. */
fun interface SpeechSynthesizer {
    suspend fun speak(text: String): Result<String>
}

/** Whether finished replies are read aloud; kept across app restarts. */
interface VoiceModeStore {
    val enabled: Flow<Boolean>
    suspend fun set(on: Boolean)
}

/** What the voice needs from the chat to notice a reply that just finished. */
data class ChatTurn(
    val isStreaming: Boolean = false,
    val messages: List<ChatMessage> = emptyList(),
    val error: String? = null,
    /** The reply text written so far, while [isStreaming]. */
    val streamingText: String = "",
)

data class ChatVoiceState(
    /** Finished replies are read aloud. */
    val voiceMode: Boolean = false,
    /** The last reply could not be spoken. */
    val speakFailed: Boolean = false,
    /** Server path of the reply audio loaded in the player, playing or paused. */
    val playingRemote: String? = null,
    val isPlaying: Boolean = false,
    /** Server path being downloaded. */
    val loading: String? = null,
    /** Server paths that could not be downloaded. */
    val failed: Set<String> = emptySet(),
)

class ChatVoiceViewModel(
    private val fetcher: AudioFetcher,
    private val player: VoicePlayer,
    private val synthesizer: SpeechSynthesizer = SpeechSynthesizer { Result.failure(UnsupportedOperationException()) },
    private val modeStore: VoiceModeStore? = null,
    chatTurns: Flow<ChatTurn> = emptyFlow(),
) : ViewModel() {

    private val _state = MutableStateFlow(ChatVoiceState())
    val state: StateFlow<ChatVoiceState> = _state.asStateFlow()

    private val localByRemote = mutableMapOf<String, String>()
    private var readingJobs: List<Job> = emptyList()

    init {
        modeStore?.let { store ->
            viewModelScope.launch { store.enabled.collect { on -> _state.update { it.copy(voiceMode = on) } } }
        }
        viewModelScope.launch {
            var wasStreaming = false
            chatTurns.collect { turn ->
                val starting = !wasStreaming && turn.isStreaming
                val finished = wasStreaming && !turn.isStreaming
                wasStreaming = turn.isStreaming
                if (starting) stopReading()
                if (turn.isStreaming) onWriting(turn.streamingText)
                if (finished) onReplyEnd(turn)
            }
        }
        viewModelScope.launch {
            player.state.collect { ps ->
                val remote = ps.currentPath?.let { local -> localByRemote.entries.firstOrNull { it.value == local }?.key }
                _state.update { it.copy(playingRemote = remote, isPlaying = ps.isPlaying && remote != null) }
            }
        }
    }

    /** Plays (or pauses) the audio at [remotePath], downloading it the first time. */
    fun play(remotePath: String) {
        // A tap on a reply's audio takes over from the reply being read aloud.
        readingJobs.forEach { it.cancel() }
        readingJobs = emptyList()
        localByRemote[remotePath]?.let { player.play(it); return }
        viewModelScope.launch {
            _state.update { it.copy(loading = remotePath, failed = it.failed - remotePath) }
            fetcher.fetch(remotePath)
                .onSuccess { local ->
                    localByRemote[remotePath] = local
                    _state.update { it.copy(loading = null) }
                    player.play(local)
                }
                .onFailure {
                    _state.update { it.copy(loading = null, failed = it.failed + remotePath) }
                }
        }
    }

    fun toggleVoiceMode() {
        val on = !_state.value.voiceMode
        _state.update { it.copy(voiceMode = on, speakFailed = false) }
        if (!on) stopReading()
        viewModelScope.launch { modeStore?.set(on) }
    }

    // Reading of the reply in progress: its texts go to synthesis, then to the player.
    private var speech: SpeechStream? = null
    private var texts: Channel<String>? = null
    private var written = ""

    private fun stopReading() {
        readingJobs.forEach { it.cancel() }
        readingJobs = emptyList()
        texts?.close()
        texts = null
        speech = null
        written = ""
        player.stop()
    }

    /** Starts a reading; returns the channel its texts go to, in order. */
    private fun startReading(): Channel<String> {
        stopReading()
        _state.update { it.copy(speakFailed = false) }
        val queue = Channel<String>(Channel.UNLIMITED)
        // Synthesis runs ahead of playback: each piece is ready before the previous one ends.
        val ready = Channel<String>(Channel.UNLIMITED)
        val producer = viewModelScope.launch {
            for (text in queue) {
                val local = synthesizer.speak(text).mapCatching { fetcher.fetch(it).getOrThrow() }.getOrNull()
                if (local == null) {
                    _state.update { it.copy(speakFailed = true) }
                    break
                }
                ready.send(local)
            }
            ready.close()
        }
        val consumer = viewModelScope.launch {
            for (local in ready) {
                player.play(local)
                player.state.first { it.currentPath != local || it.finished }
            }
        }
        readingJobs = listOf(producer, consumer)
        texts = queue
        return queue
    }

    /** Speaks each sentence as soon as the agent has written it. */
    private fun onWriting(text: String) {
        if (!_state.value.voiceMode || text.isEmpty()) return
        val stream = speech?.takeIf { text.length >= written.length } ?: run {
            // First words of the reply, or the text restarted: begin a new piece stream.
            speech?.finish(written)?.forEach { texts?.trySend(it) }
            val queue = texts ?: startReading()
            SpeechStream().also { speech = it; texts = queue }
        }
        written = text
        stream.feed(text).forEach { texts?.trySend(it) }
    }

    private fun onReplyEnd(turn: ChatTurn) {
        val stream = speech
        if (stream != null) {
            if (turn.error == null) {
                // The final reply holds the last words, which may not have reached the stream yet.
                val final = turn.messages.lastOrNull()?.takeIf { it.role == "assistant" }?.content
                val text = if (final != null && final.startsWith(written)) final else written
                stream.finish(text).forEach { texts?.trySend(it) }
            }
            texts?.close()
            speech = null
            return
        }
        // Nothing was read while writing (voice mode turned on late, or no streamed text).
        if (turn.error == null && _state.value.voiceMode) {
            turn.messages.lastOrNull()?.takeIf { it.role == "assistant" }?.let(::readAloud)
        }
    }

    private fun readAloud(reply: ChatMessage) {
        val split = splitAudioMedia(reply.content)
        // The agent already spoke this reply with its TTS tool: play that file, do not pay twice.
        split.audioPaths.firstOrNull()?.let { stopReading(); play(it); return }
        val chunks = speechChunks(speechText(split.text))
        if (chunks.isEmpty()) return
        val queue = startReading()
        chunks.forEach { queue.trySend(it) }
        queue.close()
    }

    override fun onCleared() {
        player.stop()
    }
}
