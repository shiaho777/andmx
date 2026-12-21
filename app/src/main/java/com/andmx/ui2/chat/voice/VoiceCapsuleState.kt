package com.andmx.ui2.chat.voice

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.andmx.ui2.settings.tr
import java.io.File

enum class VoicePhase { IDLE, RECORDING, TRANSCRIBING }

enum class WhisperDownloadPhase { IDLE, DOWNLOADING, DONE, FAILED }

class VoiceCapsuleState(
    private val manager: VoiceInputManager,
    private val onInsertText: (String) -> Unit,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val modelManager: WhisperModelManager? = null,
) {
    var phase by mutableStateOf(VoicePhase.IDLE)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var messageIsError by mutableStateOf(false)
        private set
    var elapsedMs by mutableStateOf(0L)
        private set
    var level by mutableStateOf(0f)
        private set
    var downloadPhase by mutableStateOf(WhisperDownloadPhase.IDLE)
        private set
    var downloadProgress by mutableStateOf(0f)
        private set

    private var engine = VoiceEngine.NONE
    private var startedAtMs = 0L
    private var recordingFile: File? = null
    var preview by mutableStateOf("")
        private set
    var firstPreviewMs by mutableStateOf<Long?>(null)
        private set
    private var session = 0
    private var downloadRunning = false

    fun offlineRecording() = engine == VoiceEngine.WHISPER_OFFLINE

    private fun displayPartial(text: String) {
        if (text.isBlank()) return
        if (firstPreviewMs == null) firstPreviewMs = (nowMs() - startedAtMs).coerceAtLeast(0)
        preview = text.takeLast(400)
    }

    suspend fun previewOffline() {
        if (engine != VoiceEngine.WHISPER_OFFLINE || phase != VoicePhase.RECORDING) return
        val file = recordingFile ?: return
        val token = session
        var previous = 0L
        while (session == token && phase == VoicePhase.RECORDING) {
            kotlinx.coroutines.delay(2200)
            if (session != token || phase != VoicePhase.RECORDING) return
            val length = file.length()
            if (length - previous < 16000) continue
            previous = length
            val partial = manager.transcribeWhisper(file, preview = true)
            if (session == token && phase == VoicePhase.RECORDING && partial != null) displayPartial(partial)
        }
    }

    private fun systemListener(token: Int) = object : VoiceInputManager.SystemListener {
        override fun onPartial(text: String) {
            if (session == token && phase == VoicePhase.RECORDING && engine == VoiceEngine.SYSTEM) displayPartial(text)
        }
        override fun onRms(level: Float) {
            if (session == token && phase == VoicePhase.RECORDING && engine == VoiceEngine.SYSTEM) {
                this@VoiceCapsuleState.level = level
            }
        }

        override fun onFinal(text: String) {
            if (session != token || phase != VoicePhase.RECORDING || engine != VoiceEngine.SYSTEM) return
            finishIdle()
            onInsertText(text)
        }

        override fun onError(message: String) {
            if (session != token || phase != VoicePhase.RECORDING || engine != VoiceEngine.SYSTEM) return
            finishIdle()
            showError(message)
        }
    }

    fun engine(): VoiceEngine = manager.currentEngine()

    fun begin(): Boolean {
        if (phase != VoicePhase.IDLE) return false
        message = null
        val available = manager.currentEngine()
        if (available == VoiceEngine.NONE) return false
        session++
        preview = ""
        firstPreviewMs = null
        if (available == VoiceEngine.SYSTEM && manager.startSystem(systemListener(session))) {
            engine = VoiceEngine.SYSTEM
            recordingFile = null
        } else {
            val fallback = if (available == VoiceEngine.SYSTEM) manager.fallbackEngine() else available
            val file = manager.startRecording(useWhisper = fallback == VoiceEngine.WHISPER_OFFLINE)
            if (file == null) {
                showError(tr("录音启动失败，请检查麦克风权限"))
                return false
            }
            engine = fallback
            recordingFile = file
        }
        startedAtMs = nowMs()
        elapsedMs = 0L
        level = 0f
        phase = VoicePhase.RECORDING
        return true
    }

    fun tick(now: Long = nowMs()) {
        if (phase != VoicePhase.RECORDING) return
        elapsedMs = (now - startedAtMs).coerceAtLeast(0L)
        if (recordingFile != null) level = manager.maxAmplitudeLevel()
    }

    fun stop() {
        if (phase != VoicePhase.RECORDING) return
        when (engine) {
            VoiceEngine.SYSTEM -> manager.stopSystem()
            VoiceEngine.PROVIDER, VoiceEngine.WHISPER_OFFLINE -> {
                val file = manager.stopRecording()
                if (file == null) {
                    finishIdle()
                    showError(tr("录音失败，请重试"))
                } else {
                    recordingFile = file
                    phase = VoicePhase.TRANSCRIBING
                }
            }
            VoiceEngine.SAVE_ONLY -> {
                val file = manager.stopRecording()
                finishIdle()
                if (file == null) {
                    showError(tr("录音失败，请重试"))
                } else {
                    messageIsError = false
                    message = manager.savedRecordingNotice()
                }
            }
            VoiceEngine.NONE -> finishIdle()
        }
    }

    suspend fun runTranscription() {
        val file = recordingFile ?: return
        val mySession = session
        val whisper = engine == VoiceEngine.WHISPER_OFFLINE
        val text = if (whisper) manager.transcribeWhisper(file) else manager.transcribeFile(file)
        if (mySession != session || phase != VoicePhase.TRANSCRIBING) return
        finishIdle()
        when {
            !text.isNullOrBlank() -> onInsertText(text)
            whisper -> showError(tr("离线转写失败，录音已保存"))
            else -> {
                messageIsError = false
                message = manager.savedRecordingNotice()
            }
        }
    }

    fun canOfferModelDownload(): Boolean =
        modelManager != null && phase == VoicePhase.IDLE &&
            downloadPhase != WhisperDownloadPhase.DOWNLOADING &&
            manager.canOfferWhisperDownload()

    fun startModelDownload() {
        if (modelManager == null || downloadPhase == WhisperDownloadPhase.DOWNLOADING) return
        if (phase != VoicePhase.IDLE) return
        downloadProgress = 0f
        message = null
        downloadPhase = WhisperDownloadPhase.DOWNLOADING
    }

    suspend fun downloadModel() {
        val models = modelManager ?: return
        if (downloadRunning) return
        downloadRunning = true
        downloadPhase = WhisperDownloadPhase.DOWNLOADING
        try {
            val ok = models.download { progress ->
                downloadProgress = if (progress.totalBytes > 0) {
                    (progress.downloadedBytes.toFloat() / progress.totalBytes).coerceIn(0f, 1f)
                } else {
                    0f
                }
            }
            downloadPhase = if (ok) WhisperDownloadPhase.DONE else WhisperDownloadPhase.FAILED
            if (ok) {
                downloadProgress = 1f
                messageIsError = false
                message = tr("离线模型已就绪，可直接语音输入")
            } else {
                showError(tr("离线模型下载失败，请检查网络后重试"))
            }
        } finally {
            downloadRunning = false
        }
    }

    fun cancel() {
        session++
        manager.release()
        finishIdle()
    }

    fun permissionDenied() {
        showError(tr("麦克风权限被拒绝，无法录音"))
    }

    fun dismissMessage() {
        message = null
    }

    private fun finishIdle() {
        preview = ""
        phase = VoicePhase.IDLE
        recordingFile = null
        elapsedMs = 0L
        level = 0f
    }

    private fun showError(text: String) {
        messageIsError = true
        message = text
    }
}
