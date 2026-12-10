package com.example.hermes.features.chat.voice

import com.example.hermes.core.audio.AudioPlayerState
import com.example.hermes.core.audio.VoicePlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import com.example.hermes.core.model.ChatMessage
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ChatVoiceViewModelTest {
    private class FakePlayer : VoicePlayer {
        override val state = MutableStateFlow(AudioPlayerState())
        val played = mutableListOf<String>()
        override fun play(localPath: String) {
            played += localPath
            state.value = AudioPlayerState(isPlaying = true, currentPath = localPath)
        }
        override fun stop() {
            state.value = AudioPlayerState()
        }
        fun finishCurrent() {
            state.value = state.value.copy(isPlaying = false, finished = true)
        }
    }

    private val fetched = mutableListOf<String>()
    private var fetchFails = false
    private val fetcher = AudioFetcher { remote ->
        fetched += remote
        if (fetchFails) Result.failure(IOException("404")) else Result.success("/cache/" + remote.substringAfterLast('/'))
    }
    private val player = FakePlayer()

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private val spoken = mutableListOf<String>()
    private var speakFails = false
    private val synthesizer = SpeechSynthesizer { text ->
        spoken += text
        if (speakFails) Result.failure(IOException("502")) else Result.success("/h/audio_cache/webui_tts_${spoken.size}.mp3")
    }
    private val turns = MutableStateFlow(ChatTurn())
    private val mode = object : VoiceModeStore {
        override val enabled = MutableStateFlow(false)
        override suspend fun set(on: Boolean) { enabled.value = on }
    }

    private fun viewModel() = ChatVoiceViewModel(fetcher, player, synthesizer, mode, turns)

    private fun finish(vararg messages: ChatMessage, error: String? = null) {
        turns.value = ChatTurn(isStreaming = true, messages = turns.value.messages)
        turns.value = ChatTurn(isStreaming = false, messages = messages.toList(), error = error)
    }

    @Test
    fun `playing a reply's audio downloads it then plays it`() {
        val vm = viewModel()
        vm.play("/h/audio_cache/tts_1.mp3")
        assertEquals(listOf("/h/audio_cache/tts_1.mp3"), fetched)
        assertEquals(listOf("/cache/tts_1.mp3"), player.played)
        assertEquals("/h/audio_cache/tts_1.mp3", vm.state.value.playingRemote)
        assertTrue(vm.state.value.isPlaying)
    }

    @Test
    fun `an audio already downloaded is not fetched again`() {
        val vm = viewModel()
        vm.play("/h/tts_1.mp3")
        vm.play("/h/tts_1.mp3")
        assertEquals(1, fetched.size)
        assertEquals(listOf("/cache/tts_1.mp3", "/cache/tts_1.mp3"), player.played)
    }

    @Test
    fun `a failed download is shown and nothing plays`() {
        fetchFails = true
        val vm = viewModel()
        vm.play("/h/tts_1.mp3")
        assertTrue("/h/tts_1.mp3" in vm.state.value.failed)
        assertTrue(player.played.isEmpty())
        assertNull(vm.state.value.loading)
    }

    @Test
    fun `when playback ends no reply is shown as playing`() {
        val vm = viewModel()
        vm.play("/h/tts_1.mp3")
        player.stop()
        assertFalse(vm.state.value.isPlaying)
        assertNull(vm.state.value.playingRemote)
    }

    @Test
    fun `voice mode is off by default and nothing is spoken`() {
        val vm = viewModel()
        finish(ChatMessage(role = "assistant", content = "Bonjour"))
        assertFalse(vm.state.value.voiceMode)
        assertTrue(spoken.isEmpty())
    }

    @Test
    fun `voice mode is remembered`() {
        val vm = viewModel()
        vm.toggleVoiceMode()
        assertTrue(mode.enabled.value)
        assertTrue(vm.state.value.voiceMode)
    }

    @Test
    fun `with voice mode on a finished reply is spoken and played`() {
        mode.enabled.value = true
        viewModel()
        finish(ChatMessage(role = "user", content = "Salut"), ChatMessage(role = "assistant", content = "**Bonjour** Yoann"))
        assertEquals(listOf("Bonjour Yoann"), spoken)
        assertEquals(listOf("/h/audio_cache/webui_tts_1.mp3"), fetched)
        assertEquals(1, player.played.size)
    }

    @Test
    fun `a reply that already carries a voice file plays it instead of speaking again`() {
        mode.enabled.value = true
        viewModel()
        finish(ChatMessage(role = "assistant", content = "Voilà\nMEDIA:/h/audio_cache/tts_9.mp3"))
        assertTrue(spoken.isEmpty())
        assertEquals(listOf("/h/audio_cache/tts_9.mp3"), fetched)
    }

    @Test
    fun `a reply that ends in error is not spoken`() {
        mode.enabled.value = true
        viewModel()
        finish(ChatMessage(role = "assistant", content = "moiti"), error = "boom")
        assertTrue(spoken.isEmpty())
    }

    @Test
    fun `the history loaded when opening a chat is not spoken`() {
        mode.enabled.value = true
        viewModel()
        turns.value = ChatTurn(isStreaming = false, messages = listOf(ChatMessage(role = "assistant", content = "ancien")))
        assertTrue(spoken.isEmpty())
    }

    @Test
    fun `a failed synthesis is shown and nothing plays`() {
        mode.enabled.value = true
        speakFails = true
        val vm = viewModel()
        finish(ChatMessage(role = "assistant", content = "Bonjour"))
        assertTrue(vm.state.value.speakFailed)
        assertTrue(player.played.isEmpty())
    }

    @Test
    fun `turning voice mode off stops the voice`() {
        mode.enabled.value = true
        val vm = viewModel()
        finish(ChatMessage(role = "assistant", content = "Bonjour"))
        vm.toggleVoiceMode()
        assertFalse(vm.state.value.isPlaying)
        assertFalse(mode.enabled.value)
    }

    private val longReply = (1..12).joinToString(" ") { "Phrase numéro $it du compte rendu de John." }

    @Test
    fun `a long reply starts with its first sentence and prepares the rest meanwhile`() {
        mode.enabled.value = true
        viewModel()
        finish(ChatMessage(role = "assistant", content = longReply))
        assertEquals("Phrase numéro 1 du compte rendu de John.", spoken.first())
        assertTrue(spoken.size > 1)
        assertEquals(listOf("/cache/webui_tts_1.mp3"), player.played)
    }

    @Test
    fun `each piece plays when the previous one ends, in order`() {
        mode.enabled.value = true
        viewModel()
        finish(ChatMessage(role = "assistant", content = longReply))
        repeat(spoken.size - 1) { player.finishCurrent() }
        assertEquals(spoken.indices.map { "/cache/webui_tts_${it + 1}.mp3" }, player.played)
    }

    @Test
    fun `turning voice mode off drops the pieces still waiting`() {
        mode.enabled.value = true
        val vm = viewModel()
        finish(ChatMessage(role = "assistant", content = longReply))
        vm.toggleVoiceMode()
        player.finishCurrent()
        assertEquals(1, player.played.size)
    }

    @Test
    fun `a new reply replaces the one being read`() {
        mode.enabled.value = true
        viewModel()
        finish(ChatMessage(role = "assistant", content = longReply))
        val before = spoken.size
        finish(ChatMessage(role = "assistant", content = "Nouvelle réponse."))
        assertEquals("Nouvelle réponse.", spoken.last())
        assertEquals("/cache/webui_tts_${before + 1}.mp3", player.played.last())
        player.finishCurrent()
        assertEquals("/cache/webui_tts_${before + 1}.mp3", player.played.last())
    }

    @Test
    fun `tapping a reply's audio stops the reading in progress`() {
        mode.enabled.value = true
        val vm = viewModel()
        finish(ChatMessage(role = "assistant", content = longReply))
        vm.play("/h/audio_cache/tts_old.mp3")
        player.finishCurrent()
        assertEquals(listOf("/cache/webui_tts_1.mp3", "/cache/tts_old.mp3"), player.played)
    }

    private fun stream(vararg partials: String) {
        for (p in partials) turns.value = ChatTurn(isStreaming = true, messages = turns.value.messages, streamingText = p)
    }

    private fun end(content: String, error: String? = null) {
        turns.value = ChatTurn(isStreaming = false, messages = listOf(ChatMessage(role = "assistant", content = content)), error = error)
    }

    @Test
    fun `the first sentence is spoken while the agent is still writing`() {
        mode.enabled.value = true
        viewModel()
        stream("Bonjour", "Bonjour Yoann. Je", "Bonjour Yoann. Je regarde")
        assertEquals(listOf("Bonjour Yoann."), spoken)
        assertEquals(listOf("/cache/webui_tts_1.mp3"), player.played)
    }

    @Test
    fun `the end of the reply is spoken once it is written, each word once`() {
        mode.enabled.value = true
        viewModel()
        val full = "Bonjour Yoann. Je regarde ton agenda. Tu as deux rendez-vous demain"
        stream("Bonjour Yoann. Je", "Bonjour Yoann. Je regarde ton agenda. Tu")
        end(full)
        assertEquals(full, spoken.joinToString(" "))
    }

    @Test
    fun `nothing is read while writing when voice mode is off`() {
        viewModel()
        stream("Bonjour Yoann. Je regarde")
        end("Bonjour Yoann. Je regarde.")
        assertTrue(spoken.isEmpty())
    }

    @Test
    fun `the rest is dropped when the reply ends in error`() {
        mode.enabled.value = true
        viewModel()
        stream("Bonjour Yoann. Je regarde")
        end("Bonjour Yoann. Je regarde", error = "boom")
        assertEquals(listOf("Bonjour Yoann."), spoken)
    }

    @Test
    fun `a new question stops the reading of the previous reply`() {
        mode.enabled.value = true
        viewModel()
        stream("Bonjour Yoann. Je regarde ton agenda. Puis")
        end("Bonjour Yoann. Je regarde ton agenda. Puis la météo.")
        val before = player.played.size
        stream("Autre réponse. Et")
        player.finishCurrent()
        assertEquals("/cache/webui_tts_${spoken.size}.mp3", player.played.last())
        assertEquals("Autre réponse.", spoken.last())
        assertTrue(player.played.size == before + 1)
    }
}
