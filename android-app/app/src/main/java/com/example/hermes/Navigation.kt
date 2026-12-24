package com.example.hermes

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.hermes.core.audio.AudioPlayerManager
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.example.hermes.features.chat.voice.ChatTurn
import com.example.hermes.features.chat.voice.VoiceModeStore
import java.io.File
import com.example.hermes.core.network.MediaApi
import com.example.hermes.features.chat.voice.ChatVoiceViewModel
import com.example.hermes.core.audio.SpeechRecognitionManager
import com.example.hermes.features.auth.AuthScreen
import com.example.hermes.features.auth.AuthViewModel
import com.example.hermes.features.chat.ChatViewModel
import com.example.hermes.features.kanban.KanbanViewModel
import com.example.hermes.features.mobilecontrol.MobileControlViewModel
import com.example.hermes.core.data.FileForumStore
import com.example.hermes.core.data.FileNoteAudioIndex
import com.example.hermes.core.data.HermesForumServer
import com.example.hermes.ui.components.personasOf
import com.example.hermes.core.data.NotesRepository
import com.example.hermes.core.data.SessionWorkspaceFiles
import com.example.hermes.features.workspace.calendar.CalendarViewModel
import com.example.hermes.features.workspace.calendar.DevicePhoneCalendar
import com.example.hermes.features.workspace.forum.ForumViewModel
import com.example.hermes.features.workspace.notes.NotesViewModel
import com.example.hermes.features.workspace.files.FilesViewModel
import com.example.hermes.features.workspace.files.RemoteDocumentsRepository
import com.example.hermes.core.network.DocumentsApi
import com.example.hermes.core.notice.AgentCheckWorker
import com.example.hermes.core.notice.AgentNotifier
import com.example.hermes.core.notice.jobResultText
import kotlinx.coroutines.flow.first
import com.example.hermes.nav.AppScaffold
import com.example.hermes.nav.AppViewModels

@Composable
fun MainNavigation() {
    val appContext = LocalContext.current.applicationContext
    val container = (appContext as HermesApp).container

    // ViewModels are owned by the activity's ViewModelStore: they survive rotation and other
    // recreations. Nothing here is built with remember{}, which would be lost on recreation.
    val authViewModel: AuthViewModel = viewModel(factory = viewModelFactory {
        initializer { AuthViewModel(container.repository) }
    })
    val chatViewModel: ChatViewModel = viewModel(factory = viewModelFactory {
        initializer { ChatViewModel(container.repository) }
    })
    val kanbanViewModel: KanbanViewModel = viewModel(factory = viewModelFactory {
        initializer { KanbanViewModel(container.repository) }
    })
    val notesViewModel: NotesViewModel = viewModel(factory = viewModelFactory {
        initializer {
            // The ViewModel destroys these in onCleared(), so they are created with it.
            // Notes are files of the open session's workspace, or of the profile's latest session.
            val files = SessionWorkspaceFiles(container.repository) {
                chatViewModel.uiState.value.let { it.sessionId ?: it.sessions.firstOrNull()?.sessionId }
            }
            NotesViewModel(
                NotesRepository(files, FileNoteAudioIndex(appContext)),
                SpeechRecognitionManager(appContext),
                AudioPlayerManager(appContext),
            )
        }
    })
    val calendarViewModel: CalendarViewModel = viewModel(factory = viewModelFactory {
        initializer { CalendarViewModel(DevicePhoneCalendar(appContext), loadRuns = { container.repository.getCrons().map { it.jobs } }) }
    })
    val forumViewModel: ForumViewModel = viewModel(factory = viewModelFactory {
        initializer {
            ForumViewModel(
                HermesForumServer(container.repository),
                FileForumStore(appContext),
                displayName = { id -> personasOf(chatViewModel.uiState.value.profiles).firstOrNull { it.id == id }?.name ?: id },
            )
        }
    })
    val mobileControlViewModel: MobileControlViewModel = viewModel(factory = viewModelFactory {
        initializer {
            MobileControlViewModel(appContext, container.mobileControlManager, container.repository, container.preferences)
        }
    })

    val chatVoiceViewModel: ChatVoiceViewModel = viewModel(factory = viewModelFactory {
        initializer {
            val media = MediaApi(container.repository.apiClient.okHttpClient)
            val dir = File(appContext.cacheDir, "voice").apply { mkdirs() }
            ChatVoiceViewModel(
                fetcher = { remote ->
                    runCatching {
                        val ext = remote.substringAfterLast('.', "mp3").lowercase()
                        val file = File(dir, "${remote.hashCode().toUInt().toString(16)}.$ext")
                        if (file.length() == 0L) {
                            val part = File(dir, file.name + ".part")
                            part.outputStream().use { media.download(container.repository.getBaseUrl(), remote, it) }
                            part.renameTo(file)
                        }
                        file.absolutePath
                    }
                },
                player = AudioPlayerManager(appContext),
                synthesizer = { text -> runCatching { media.speak(container.repository.getBaseUrl(), text) } },
                modeStore = object : VoiceModeStore {
                    override val enabled = container.preferences.voiceReplies
                    override suspend fun set(on: Boolean) = container.preferences.setVoiceReplies(on)
                },
                chatTurns = chatViewModel.uiState.map { ChatTurn(it.isStreaming, it.messages, it.error, it.streamingTokens) }.distinctUntilChanged(),
            )
        }
    })

    val filesViewModel: FilesViewModel = viewModel(factory = viewModelFactory {
        initializer {
            FilesViewModel(RemoteDocumentsRepository(DocumentsApi(container.repository.apiClient.okHttpClient)) {
                container.preferences.serverUrl.first()
            })
        }
    })

    // Connexion stays outside the tabs until an instance is validated.
    var connected by rememberSaveable { mutableStateOf(false) }

    val noticeTarget by container.noticeTarget.collectAsState()

    // A still valid saved session skips the sign-in screen.
    val auth by authViewModel.uiState.collectAsState()
    LaunchedEffect(auth.isConnected) {
        if (auth.isConnected && !connected) {
            connected = true
            chatViewModel.loadInitialData()
        }
    }

        if (!connected) {
        AuthScreen(
            viewModel = authViewModel,
            onNavigateToChat = {
                connected = true
                chatViewModel.loadInitialData()
            }
        )
    } else {
        KeepAgentChecks()
        AppScaffold(
            vm = AppViewModels(chatViewModel, kanbanViewModel, notesViewModel, calendarViewModel, forumViewModel, mobileControlViewModel, filesViewModel, chatVoiceViewModel),
            avatarStore = container.avatarStore,
            onDisconnect = { connected = false },
            noticeTarget = noticeTarget,
            onNoticeOpened = { container.noticeTarget.value = null },
            loadJobResult = { job, owner ->
                container.repository.getCronOutput(job, owner).map { jobResultText(it.outputs.firstOrNull()?.content.orEmpty()) }
            },
        )
    }
}

/** Once signed in: the background check is scheduled, and Android asks once whether notices may show. */
@Composable
private fun KeepAgentChecks() {
    val context = LocalContext.current.applicationContext
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        AgentCheckWorker.schedule(context)
        if (Build.VERSION.SDK_INT >= 33 && !AgentNotifier(context).canPost()) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
