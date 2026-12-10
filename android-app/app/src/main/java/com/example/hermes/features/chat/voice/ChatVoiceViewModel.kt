package com.example.hermes.features.chat.voice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.hermes.core.audio.VoicePlayer
import com.example.hermes.core.model.ChatMessage
import kotlinx.coroutines.flow.Flow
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

    init {
        modeStore?.let { store ->
            viewModelScope.launch { store.enabled.collect { on -> _state.update { it.copy(voiceMode = on) } } }
        }
        viewModelScope.launch {
            var wasStreaming = false
            chatTurns.collect { turn ->
                val finished = wasStreaming && !turn.isStreaming
                wasStreaming = turn.isStreaming
                if (finished && turn.error == null && _state.value.voiceMode) {
                    turn.messages.lastOrNull()?.takeIf { it.role == "assistant" }?.let(::readAloud)
                }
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
        if (!on) player.stop()
        viewModelScope.launch { modeStore?.set(on) }
    }

    private fun readAloud(reply: ChatMessage) {
        val split = splitAudioMedia(reply.content)
        // The agent already spoke this reply with its TTS tool: play that file, do not pay twice.
        split.audioPaths.firstOrNull()?.let { play(it); return }
        val text = speechText(split.text)
        if (text.isBlank()) return
        viewModelScope.launch {
            _state.update { it.copy(speakFailed = false) }
            synthesizer.speak(text)
                .onSuccess { play(it) }
                .onFailure { _state.update { it.copy(speakFailed = true) } }
        }
    }

    override fun onCleared() {
        player.stop()
    }
}
