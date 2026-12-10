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

    private fun viewModel() = ChatVoiceViewModel(fetcher, player)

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
}
