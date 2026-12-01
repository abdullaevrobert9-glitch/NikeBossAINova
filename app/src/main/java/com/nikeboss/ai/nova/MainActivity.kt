package com.nikeboss.ai.nova

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

private val Bg = Color(0xFF070812)
private val Panel = Color(0xFF111326)
private val Purple = Color(0xFFAD5CFF)
private val Cyan = Color(0xFF22D3EE)
private val Muted = Color(0xFF858BA8)

data class ChatMessage(val role: String, val content: String)

class MainActivity : ComponentActivity() , TextToSpeech.OnInitListener {

    private var tts: android.speech.tts.TextToSpeech? = null
    private val io = Executors.newSingleThreadExecutor()

    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null

    var isRecording by mutableStateOf(false)
        private set

    var isIslandRunning by mutableStateOf(false)
    private set

    private var pendingMessages: List<ChatMessage> = emptyList()
    private var pendingVoiceDone: ((Result<CoreReply>) -> Unit)? = null

    private val askMic =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startRecording()
            } else {
                finishVoice(Result.failure(Exception("Нет разрешения на микрофон")))
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        tts = android.speech.tts.TextToSpeech(this, this)

        setContent {
            NovaScreen(
                isRecording = isRecording,
                isIslandRunning = NovaIslandService.running,
                onToggleIsland = ::toggleIsland,
                micLevel = { runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0) },
                onSend = ::sendToCore,
                onSpeak = ::speak,
                onVoice = ::handleVoiceTap
            )
        }
    }

    override fun onInit(status: Int) {
        if (status == android.speech.tts.TextToSpeech.SUCCESS) {
            tts?.language = Locale("ru", "RU")
        }
    }

    private val askIsland: androidx.activity.result.ActivityResultLauncher<Array<String>> =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result[Manifest.permission.RECORD_AUDIO] == true) {
                toggleIsland()
            }
        }

    private fun toggleIsland() {
        val service = Intent(this, NovaIslandService::class.java)

        if (NovaIslandService.running) {
            stopService(service)
            return
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            val wanted = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) {
                wanted.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            askIsland.launch(wanted.toTypedArray())
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            android.widget.Toast.makeText(
                this,
                "Разреши показ поверх окон и нажми кнопку ещё раз",
                android.widget.Toast.LENGTH_LONG
            ).show()
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
            return
        }

        ContextCompat.startForegroundService(this, service)
    }

    private fun speak(text: String) {
        tts?.speak(
            text,
            android.speech.tts.TextToSpeech.QUEUE_FLUSH,
            null,
            "nova_reply"
        )
    }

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

        if (
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            startRecording()
        } else {
            askMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startRecording() {
        NovaEar.appRecording = true
        try {
            val file = File(cacheDir, "nova_voice.m4a")
            if (file.exists()) file.delete()

            val mediaRecorder = MediaRecorder()

            mediaRecorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(96000)
                setAudioSamplingRate(44100)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }

            recorder = mediaRecorder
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
            finishVoice(Result.failure(Exception("Не удалось завершить запись: ${e.message}")))
        }
    }

    private fun releaseRecorder() {
        NovaEar.appRecording = false
        try {
            recorder?.reset()
            recorder?.release()
        } catch (_: Exception) {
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
            var conn: HttpURLConnection? = null

            try {
                val boundary = "NovaBoundary${System.currentTimeMillis()}"

                val history = JSONArray()
                messages.takeLast(16).forEach {
                    history.put(
                        JSONObject()
                            .put("role", it.role)
                            .put("content", it.content)
                    )
                }

                val output = ByteArrayOutputStream()
                val data = DataOutputStream(output)

                fun writeText(value: String) {
                    data.write(value.toByteArray(Charsets.UTF_8))
                }

                writeText("--$boundary\r\n")
                writeText("Content-Disposition: form-data; name=\"messages\"\r\n\r\n")
                writeText(history.toString())
                writeText("\r\n")

                writeText("--$boundary\r\n")
                writeText("Content-Disposition: form-data; name=\"audio\"; filename=\"nova.m4a\"\r\n")
                writeText("Content-Type: audio/mp4\r\n\r\n")
                data.write(file.readBytes())
                writeText("\r\n--$boundary--\r\n")
                data.flush()

                val body = output.toByteArray()

                conn = URL(
                    "https://nikeboss-ai.duckdns.org/api/voice"
                ).openConnection() as HttpURLConnection

                conn.apply {
                    requestMethod = "POST"
                    connectTimeout = 15000
                    readTimeout = 90000
                    doOutput = true

                    setRequestProperty(
                        "Content-Type",
                        "multipart/form-data; boundary=$boundary"
                    )

                    setRequestProperty(
                        "Authorization",
                        "Bearer ${BuildConfig.NOVA_API_TOKEN}"
                    )

                    setFixedLengthStreamingMode(body.size)
                }

                conn.outputStream.use {
                    it.write(body)
                }

                val code = conn.responseCode
                val stream = if (code in 200..299) {
                    conn.inputStream
                } else {
                    conn.errorStream
                }

                val response = stream.bufferedReader().use {
                    it.readText()
                }

                val json = JSONObject(response)

                if (code !in 200..299) {
                    error(
                        json.optString(
                            "detail",
                            json.optString("error", "HTTP $code")
                        )
                    )
                }

                val reply = parseCoreReply(json)

                runOnUiThread {
                    finishVoice(Result.success(NovaApps.run(this@MainActivity, reply)))
                }

            } catch (e: Exception) {
                finishVoice(Result.failure(e))
            } finally {
                conn?.disconnect()
                file.delete()
            }
        }
    }

    private fun sendToCore(
        messages: List<ChatMessage>,
        done: (Result<CoreReply>) -> Unit
    ) {
        io.execute {
            var conn: HttpURLConnection? = null

            try {
                val arr = JSONArray()

                messages.takeLast(16).forEach {
                    arr.put(
                        JSONObject()
                            .put("role", it.role)
                            .put("content", it.content)
                    )
                }

                val body = JSONObject()
                    .put("messages", arr)
                    .toString()
                    .toByteArray(Charsets.UTF_8)

                conn = URL(
                    "https://nikeboss-ai.duckdns.org/api/chat"
                ).openConnection() as HttpURLConnection

                conn.apply {
                    requestMethod = "POST"
                    connectTimeout = 10000
                    readTimeout = 65000
                    doOutput = true

                    setRequestProperty(
                        "Content-Type",
                        "application/json; charset=utf-8"
                    )

                    setRequestProperty(
                        "Authorization",
                        "Bearer ${BuildConfig.NOVA_API_TOKEN}"
                    )
                }

                conn.outputStream.use {
                    it.write(body)
                }

                val code = conn.responseCode
                val stream = if (code in 200..299) {
                    conn.inputStream
                } else {
                    conn.errorStream
                }

                val response = stream.bufferedReader().use {
                    it.readText()
                }

                val json = JSONObject(response)

                if (code !in 200..299) {
                    error(json.optString("detail", "HTTP $code"))
                }

                val reply = parseCoreReply(json)

                runOnUiThread {
                    done(Result.success(NovaApps.run(this@MainActivity, reply)))
                }

            } catch (e: Exception) {
                runOnUiThread {
                    done(Result.failure(e))
                }
            } finally {
                conn?.disconnect()
            }
        }
    }

    override fun onDestroy() {
        try {
            recorder?.stop()
        } catch (_: Exception) {
        }

        releaseRecorder()
        tts?.stop()
        tts?.shutdown()
        io.shutdown()
        super.onDestroy()
    }
}
