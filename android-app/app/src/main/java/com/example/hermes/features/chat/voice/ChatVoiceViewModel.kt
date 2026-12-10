package com.example.hermes.features.chat.voice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.hermes.core.audio.AudioPlayerState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Plays local audio files; implemented by [com.example.hermes.core.audio.AudioPlayerManager]. */
interface VoicePlayer {
    val state: StateFlow<AudioPlayerState>
    /** Plays [localPath], or pauses it when it is the one playing. */
    fun play(localPath: String)
    fun stop()
}

/** Downloads an audio file the agent wrote on the server; returns its local path. */
fun interface AudioFetcher {
    suspend fun fetch(remotePath: String): Result<String>
}

data class ChatVoiceState(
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
) : ViewModel() {

    private val _state = MutableStateFlow(ChatVoiceState())
    val state: StateFlow<ChatVoiceState> = _state.asStateFlow()

    private val localByRemote = mutableMapOf<String, String>()

    init {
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

    override fun onCleared() {
        player.stop()
    }
}
