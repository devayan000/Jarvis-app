package com.jarvis.assistant.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.audio.AudioFrequencyData
import com.jarvis.assistant.audio.AudioRecorder
import com.jarvis.assistant.data.model.ConversationState
import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.data.repository.ChatRepository
import com.jarvis.assistant.network.EndpointConfig
import com.jarvis.assistant.util.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Owns the live conversation so it survives the UI: the mic, the chat pipeline
 * and the speech output all live here, and the app only observes the flows.
 */
class JarvisConversationService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var preferences: AppPreferences
    private lateinit var chatRepository: ChatRepository
    private var session: HttpChatSession? = null
    private var recorder: AudioRecorder? = null
    private var foregroundStarted = false

    override fun onCreate() {
        super.onCreate()
        val app = application as JarvisApp
        preferences = app.preferences
        chatRepository = app.chatRepository
        instance = this
        createChannel()
        _connectionStatus.value = "Idle"
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNow()
        when (intent?.action) {
            ACTION_START_CONVERSATION -> startSession()
            ACTION_STOP_ALL -> {
                stopSession()
                stopForegroundNow()
                stopSelf()
            }
            ACTION_RESTART_SESSION -> {
                stopSession()
                startSession()
            }
            else -> Unit
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopSession()
        stopForegroundNow()
        if (instance === this) instance = null
        scope.cancel()
        super.onDestroy()
    }

    private fun startSession() {
        if (session != null) return
        val apiKey = preferences.apiKey.trim()
        val endpoint = EndpointConfig.httpEndpoint(apiKey, preferences.customEndpoint)
        if (endpoint.isNullOrBlank()) {
            _connectionStatus.value = "Not configured"
            reportError("Configure your own Gemini key or HTTPS endpoint in Settings first.")
            return
        }
        val allowVoice = PermissionHelper.hasRecordAudioPermission(this)
        val created = HttpChatSession(
            context = applicationContext,
            parentScope = scope,
            endpoint = endpoint,
            apiKey = apiKey,
            model = preferences.customChatModel.ifBlank { preferences.aiModel },
            language = Locale.getDefault().language,
            allowVoice = allowVoice,
            onStandby = { text -> handleStandby(text) },
            onState = { state -> _conversationState.value = state },
            onUser = { text -> onUserSpoke(text) },
            onReply = { userText, reply -> onReplyReady(userText, reply) },
            onLevel = { level -> _audioLevel.value = level },
            onError = { message -> reportError(message) }
        )
        session = created
        created.start(preferences.isMicMuted)
        startRecorder(allowVoice)
        _isSessionOn.value = true
        _isStandby.value = false
        _connectionStatus.value = "Online"
        flushPendingPrompts()
    }

    private fun stopSession() {
        recorder?.stop()
        recorder = null
        session?.close()
        session = null
        _isSessionOn.value = false
        _conversationState.value = ConversationState.IDLE
        _audioLevel.value = 0f
        _audioFrequency.value = AudioFrequencyData()
        _isStandby.value = false
        _connectionStatus.value = "Idle"
    }

    private fun restart() {
        stopSession()
        startSession()
    }

    private fun startRecorder(allowVoice: Boolean) {
        if (!allowVoice || recorder != null) return
        val created = AudioRecorder { _chunk, amplitude, frequency -> onAudioFrame(amplitude, frequency) }
        val started = runCatching { created.start(scope) }.getOrElse { false }
        if (started) {
            created.setMuted(preferences.isMicMuted)
            recorder = created
        } else {
            reportError("Microphone could not be opened.")
        }
    }

    private fun applyMute(muted: Boolean) {
        session?.setMuted(muted)
        recorder?.setMuted(muted)
    }

    private fun deliverText(text: String) {
        val active = session
        if (active == null) {
            synchronized(pendingPrompts) { pendingPrompts.add(text) }
            startSession()
            return
        }
        active.sendText(text)
    }

    private fun onUserSpoke(text: String) {
        _liveUserTranscript.value = text
        _isStandby.value = false
        val wake = preferences.customWakeWord.ifBlank { DEFAULT_WAKE_WORD }.lowercase(Locale.ROOT)
        if (wake.isNotBlank() && text.lowercase(Locale.ROOT).contains(wake)) {
            _wakeEvents.tryEmit("Wake word detected")
        }
    }

    private fun onReplyReady(userText: String, reply: String) {
        _liveUserTranscript.value = userText
        _liveAssistantResponse.value = reply
        chatRepository.addTurn(userText, reply)
    }

    private fun onAudioFrame(amplitude: Float, frequency: AudioFrequencyData) {
        _audioFrequency.value = frequency
        if (amplitude > _audioLevel.value) _audioLevel.value = amplitude
    }

    private fun handleStandby(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        val standby = STANDBY_PHRASES.any { lower.contains(it) }
        _isStandby.value = standby
        return standby
    }

    private fun reportError(message: String) {
        _liveError.value = JarvisLiveError(message)
        _events.tryEmit(message)
        Log.w(TAG, message)
    }

    private fun flushPendingPrompts() {
        if (pendingPrompts.isEmpty()) return
        val queued = synchronized(pendingPrompts) {
            val copy = pendingPrompts.toList()
            pendingPrompts.clear()
            copy
        }
        for (text in queued) session?.sendText(text)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, "Jarvis conversation", NotificationManager.IMPORTANCE_LOW)
        channel.description = "Keeps the live Jarvis conversation running"
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Jarvis")
            .setContentText("Listening and ready")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    private fun startForegroundNow() {
        if (foregroundStarted) return
        val notification = buildNotification()
        val started = runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        }.isSuccess
        if (started) {
            foregroundStarted = true
        } else {
            val fallback = runCatching { startForeground(NOTIFICATION_ID, notification) }.isSuccess
            foregroundStarted = fallback
            if (!fallback) Log.w(TAG, "Foreground notification could not be shown")
        }
    }

    private fun stopForegroundNow() {
        if (!foregroundStarted) return
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        foregroundStarted = false
    }

    companion object {
        private const val TAG = "JarvisConversation"
        private const val CHANNEL_ID = "jarvis_conversation"
        private const val NOTIFICATION_ID = 4210
        private const val DEFAULT_WAKE_WORD = "jarvis"
        private const val ACTION_RESTART_SESSION = "com.jarvis.assistant.action.RESTART_SESSION"

        const val ACTION_START_CONVERSATION = "com.jarvis.assistant.action.START_CONVERSATION"
        const val ACTION_STOP_ALL = "com.jarvis.assistant.action.STOP_ALL"

        private val STANDBY_PHRASES = listOf("standby", "stand by", "quiet mode", "chup thako", "chup thak")

        @Volatile
        private var instance: JarvisConversationService? = null

        private val pendingPrompts = mutableListOf<String>()

        private val _isSessionOn = MutableStateFlow(false)
        val isSessionOn: StateFlow<Boolean> = _isSessionOn.asStateFlow()

        private val _conversationState = MutableStateFlow(ConversationState.IDLE)
        val conversationState: StateFlow<ConversationState> = _conversationState.asStateFlow()

        private val _audioLevel = MutableStateFlow(0f)
        val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

        private val _audioFrequency = MutableStateFlow(AudioFrequencyData())
        val audioFrequency: StateFlow<AudioFrequencyData> = _audioFrequency.asStateFlow()

        private val _liveUserTranscript = MutableStateFlow("")
        val liveUserTranscript: StateFlow<String> = _liveUserTranscript.asStateFlow()

        private val _liveAssistantResponse = MutableStateFlow("")
        val liveAssistantResponse: StateFlow<String> = _liveAssistantResponse.asStateFlow()

        private val _liveError = MutableStateFlow<JarvisLiveError?>(null)
        val liveError: StateFlow<JarvisLiveError?> = _liveError.asStateFlow()

        private val _isStandby = MutableStateFlow(false)
        val isStandby: StateFlow<Boolean> = _isStandby.asStateFlow()

        private val _connectionStatus = MutableStateFlow("Idle")
        val connectionStatus: StateFlow<String> = _connectionStatus.asStateFlow()

        private val _events = MutableSharedFlow<String>(extraBufferCapacity = 16)
        val events: SharedFlow<String> = _events.asSharedFlow()

        private val _wakeEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
        val wakeEvents: SharedFlow<String> = _wakeEvents.asSharedFlow()

        fun isServiceRunning(): Boolean = instance != null

        fun isSpeechPaused(): Boolean = instance?.session?.isSpeechPaused ?: false

        fun pausePlayback() {
            instance?.session?.pauseSpeech()
        }

        fun resumePlayback() {
            instance?.session?.resumeSpeech()
        }

        fun clearLiveError() {
            _liveError.value = null
        }

        fun restartSession() {
            instance?.restart()
        }

        fun setMicMuted(muted: Boolean) {
            instance?.applyMute(muted)
        }

        fun sendTextMessage(text: String) {
            if (text.isBlank()) return
            val active = instance
            if (active != null) {
                active.deliverText(text)
                return
            }
            synchronized(pendingPrompts) { pendingPrompts.add(text) }
            val app = runCatching { JarvisApp.instance }.getOrNull() ?: return
            val intent = Intent(app, JarvisConversationService::class.java).setAction(ACTION_START_CONVERSATION)
            runCatching { ContextCompat.startForegroundService(app, intent) }
                .onFailure { Log.w(TAG, "Conversation service could not be started") }
        }

        fun sendImageMessage(base64: String, caption: String?) {
            val note = caption?.trim().orEmpty()
            sendTextMessage(if (note.isBlank()) "I have sent you a photo." else note)
        }
    }
}
