package com.nikeboss.ai.nova

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.Executors

data class ChatMessage(val role: String, val content: String)

/** То, что экран настроек просит сделать у приложения. */
interface NovaHost {
    fun systemVoices(): List<String>
    fun previewVoice()
    fun enrollVoice(progress: (String) -> Unit, done: (Boolean, String) -> Unit)
    fun openPermission(kind: String)
}

class MainActivity : ComponentActivity(), NovaHost {

    private val io = Executors.newSingleThreadExecutor()
    private var voice: NovaVoice? = null

    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null

    private var isRecording by mutableStateOf(false)

    private var pendingMessages: List<ChatMessage> = emptyList()
    private var pendingVoiceDone: ((Result<CoreReply>) -> Unit)? = null

    private var afterMic: ((Boolean) -> Unit)? = null

    private val askPermissions: ActivityResultLauncher<Array<String>> =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            val callback = afterMic
            afterMic = null
            callback?.invoke(hasMic())
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        voice = NovaVoice(this)

        setContent {
            NovaScreen(
                isRecording = isRecording,
                micLevel = { runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0) },
                isIslandRunning = NovaIslandService.running,
                onToggleIsland = ::toggleIsland,
                onSend = ::sendToCore,
                onSpeak = { voice?.speak(it) },
                onVoice = ::handleVoiceTap,
                host = this
            )
        }
    }

    private fun hasMic(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun withMic(action: (Boolean) -> Unit) {
        if (hasMic()) {
            action(true)
            return
        }
        afterMic = action
        val wanted = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        askPermissions.launch(wanted.toTypedArray())
    }

    private fun toggleIsland() {
        val service = Intent(this, NovaIslandService::class.java)

        if (NovaIslandService.running) {
            stopService(service)
            return
        }

        withMic { granted ->
            if (!granted) {
                Toast.makeText(this, "Нужен доступ к микрофону", Toast.LENGTH_LONG).show()
            } else if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(
                    this, "Разреши показ поверх окон и нажми кнопку ещё раз", Toast.LENGTH_LONG
                ).show()
                openPermission("overlay")
            } else {
                ContextCompat.startForegroundService(this, service)
            }
        }
    }

    // ---------- Настройки ----------

    override fun systemVoices(): List<String> = voice?.systemVoices().orEmpty()

    override fun previewVoice() {
        voice?.speak("Привет! Я Нова. Так будет звучать мой голос.")
    }

    override fun enrollVoice(progress: (String) -> Unit, done: (Boolean, String) -> Unit) {
        withMic { granted ->
            if (granted) {
                voice?.stop()
                NovaVoiceId.enroll(this, progress, done)
            } else {
                done(false, "Нужен доступ к микрофону")
            }
        }
    }

    override fun openPermission(kind: String) {
        val own = Uri.parse("package:$packageName")
        val intent = when (kind) {
            "overlay" -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, own)
            "battery" -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own)
        }
        runCatching { startActivity(intent) }
    }

    // ---------- Голос в приложении ----------

    private fun handleVoiceTap(
        messages: List<ChatMessage>,
        done: (Result<CoreReply>) -> Unit
    ) {
        if (isRecording) {
            stopRecording()
            return
        }

        pendingMessages = messages
        pendingVoiceDone = done
        voice?.stop()

        withMic { granted ->
            if (granted) {
                startRecording()
            } else {
                finishVoice(Result.failure(Exception("Нет разрешения на микрофон")))
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun startRecording() {
        NovaEar.appRecording = true
        try {
            val file = File(cacheDir, "nova_voice.m4a")
            if (file.exists()) file.delete()

            val mediaRecorder = MediaRecorder()
            recorder = mediaRecorder
            mediaRecorder.apply {
                setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(64000)
                setAudioSamplingRate(16000)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }

            recordingFile = file
            isRecording = true
        } catch (e: Exception) {
            releaseRecorder()
            finishVoice(Result.failure(e))
        }
    }

    private fun stopRecording() {
        try {
            recorder?.stop()
            releaseRecorder()
            isRecording = false

            val file = recordingFile
            if (file == null || !file.exists() || file.length() < 500) {
                finishVoice(Result.failure(Exception("Запись слишком короткая")))
                return
            }
            uploadVoice(file, pendingMessages)
        } catch (e: Exception) {
            releaseRecorder()
            isRecording = false
            finishVoice(Result.failure(Exception("Не удалось завершить запись")))
        }
    }

    private fun releaseRecorder() {
        NovaEar.appRecording = false
        runCatching {
            recorder?.reset()
            recorder?.release()
        }
        recorder = null
    }

    private fun finishVoice(result: Result<CoreReply>) {
        runOnUiThread {
            pendingVoiceDone?.invoke(result)
            pendingVoiceDone = null
        }
    }

    private fun uploadVoice(file: File, messages: List<ChatMessage>) {
        io.execute {
            val result = runCatching {
                NovaNet.voice(this, file.readBytes(), "audio/mp4", "nova.m4a", messages, false)
            }
            file.delete()
            runOnUiThread { finishVoice(result.map { NovaApps.run(this, it) }) }
        }
    }

    private fun sendToCore(
        messages: List<ChatMessage>,
        done: (Result<CoreReply>) -> Unit
    ) {
        io.execute {
            val result = runCatching { NovaNet.chat(this, messages) }
            runOnUiThread { done(result.map { NovaApps.run(this, it) }) }
        }
    }

    override fun onDestroy() {
        runCatching { recorder?.stop() }
        releaseRecorder()
        voice?.release()
        io.shutdown()
        super.onDestroy()
    }
}
