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



@Composable
private fun NovaScreen(
    isRecording: Boolean,
    onSend: (List<ChatMessage>, (Result<CoreReply>) -> Unit) -> Unit,
    onSpeak: (String) -> Unit,
    onVoice: (List<ChatMessage>, (Result<CoreReply>) -> Unit) -> Unit
) {
    val messages = remember {
        mutableStateListOf(
            ChatMessage("assistant", "Привет! Я Nova — AI-ассистент NikeBoss. Чем займёмся?")
        )
    }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }

    val accent = Color(0xFFB65CFF)
    val cyan = Color(0xFF20DDF5)
    val muted = Color(0xFF9296B5)

    val transition = rememberInfiniteTransition(label = "nova_wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 6.28f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = LinearEasing)
        ),
        label = "phase"
    )

    fun sendMessage() {
        val text = input.trim()
        if (text.isEmpty() || busy || isRecording) return

        messages.add(ChatMessage("user", text))
        input = ""
        busy = true

        onSend(messages.toList()) { result ->
            result.fold(
                onSuccess = {
                    it.heard?.let { heard -> messages.add(ChatMessage("user", heard)) }
                    messages.add(ChatMessage("assistant", it.text))
                    onSpeak(it.text)
                },
                onFailure = {
                    messages.add(ChatMessage("assistant", "Не удалось получить ответ: ${it.message}"))
                }
            )
            busy = false
        }
    }

    fun voiceAction() {
        if (busy) return
        if (isRecording) busy = true

        onVoice(messages.toList()) { result ->
            result.fold(
                onSuccess = {
                    it.heard?.let { heard -> messages.add(ChatMessage("user", heard)) }
                    messages.add(ChatMessage("assistant", it.text))
                    onSpeak(it.text)
                },
                onFailure = {
                    messages.add(ChatMessage("assistant", "Ошибка голосового запроса: ${it.message}"))
                }
            )
            busy = false
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Color(0xFF070812),
            surface = Color(0xFF151629),
            primary = accent,
            secondary = cyan
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF171027), Color(0xFF0B0D1A), Color(0xFF070812))
                    )
                )
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 17.dp)
        ) {
            // ШАПКА
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("NIKEBOSS", color = cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                    Text("AI / NOVA", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Black)
                }
                TextButton(onClick = { historyOpen = true }) {
                    Text("История", color = muted)
                }
                TextButton(onClick = { settingsOpen = true }) {
                    Text("⚙", color = accent, fontSize = 22.sp)
                }
            }

            // СТАТУС
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 5.dp)
            ) {
                Box(
                    Modifier.size(7.dp).background(
                        when {
                            isRecording -> Color(0xFFFF4E9A)
                            busy -> cyan
                            else -> Color(0xFF45E6B0)
                        },
                        CircleShape
                    )
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        isRecording -> "NOVA СЛУШАЕТ"
                        busy -> "NOVA ОБРАБАТЫВАЕТ"
                        else -> "NOVA ГОТОВА"
                    },
                    color = cyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
            }

            // АУДИОВОЛНА
            Canvas(
                Modifier.fillMaxWidth().height(170.dp).padding(vertical = 8.dp)
            ) {
                val count = 60
                val centerY = size.height / 2f
                val step = size.width / (count + 1)

                for (i in 0 until count) {
                    val position = i.toFloat() / count
                    val envelope = kotlin.math.sin(position * Math.PI).toFloat()
                    val movement = kotlin.math.sin(phase + i * 0.32f).toFloat()
                    val intensity = when {
                        isRecording -> 1f
                        busy -> 0.72f
                        else -> 0.35f
                    }
                    val h = 5f + (24f + 32f * kotlin.math.abs(movement)) * envelope * intensity

                    drawLine(
                        color = (if (i % 2 == 0) accent else cyan).copy(alpha = 0.55f + envelope * 0.4f),
                        start = androidx.compose.ui.geometry.Offset(step * (i + 1), centerY - h),
                        end = androidx.compose.ui.geometry.Offset(step * (i + 1), centerY + h),
                        strokeWidth = 3.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }

            Text(
                "N O V A",
                modifier = Modifier.align(Alignment.CenterHorizontally),
                color = Color.White,
                fontSize = 25.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 6.sp
            )
            Text(
                when {
                    isRecording -> "Говори. Я слушаю."
                    busy -> "Обрабатываю запрос..."
                    else -> "Твоя система. Твои правила."
                },
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 5.dp, bottom = 14.dp),
                color = muted,
                fontSize = 11.sp
            )

            // ПОДСКАЗКИ
            Text(
                "БЫСТРЫЙ ДОСТУП",
                color = accent,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
                modifier = Modifier.padding(bottom = 9.dp)
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 13.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                listOf("Найти в интернете", "Перевести текст", "Объяснить тему").forEach { prompt ->
                    Surface(
                        modifier = Modifier.weight(1f).clickable {
                            input = when (prompt) {
                                "Найти в интернете" -> "Найди в интернете "
                                "Перевести текст" -> "Переведи текст: "
                                else -> "Объясни мне "
                            }
                        },
                        shape = RoundedCornerShape(13.dp),
                        color = Color(0xFF17172D),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.22f))
                    ) {
                        Text(
                            prompt,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 11.dp),
                            color = Color(0xFFDCD5F5),
                            fontSize = 9.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }

            // СООБЩЕНИЯ
            Row(
                modifier = Modifier.padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("ДИАЛОГ", color = cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Spacer(Modifier.weight(1f))
                Text("Сообщений: ${messages.size}", color = muted, fontSize = 10.sp)
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                items(messages) { message ->
                    val user = message.role == "user"
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = if (user) Alignment.End else Alignment.Start
                    ) {
                        Text(
                            if (user) "ТЫ" else "NOVA",
                            color = if (user) cyan else accent,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 3.dp)
                        )
                        Surface(
                            shape = RoundedCornerShape(17.dp),
                            color = if (user) Color(0xFF292044) else Color(0xFF15182A),
                            border = BorderStroke(
                                1.dp,
                                if (user) accent.copy(alpha = 0.35f) else cyan.copy(alpha = 0.12f)
                            )
                        ) {
                            Text(
                                message.content,
                                modifier = Modifier.padding(13.dp),
                                color = Color(0xFFEDEBFA),
                                fontSize = 14.sp,
                                lineHeight = 21.sp
                            )
                        }
                    }
                }
                if (busy) {
                    item {
                        Text("NOVA ОБРАБАТЫВАЕТ ЗАПРОС...", color = cyan, fontSize = 10.sp)
                    }
                }
            }

            // ПОЛЕ ВВОДА ВСЕГДА СНИЗУ
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Напиши Nova...", color = muted, fontSize = 13.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(22.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = accent,
                        unfocusedBorderColor = Color(0xFF30334D),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = cyan
                    )
                )
                Spacer(Modifier.width(7.dp))
                Surface(
                    modifier = Modifier.size(46.dp),
                    shape = CircleShape,
                    color = if (isRecording) Color(0xFF762C72) else Color(0xFF19223A),
                    border = BorderStroke(1.dp, cyan.copy(alpha = 0.45f)),
                    onClick = { voiceAction() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Mic, contentDescription = "Голос", tint = Color.White)
                    }
                }
                Spacer(Modifier.width(7.dp))
                Surface(
                    modifier = Modifier.size(46.dp),
                    shape = CircleShape,
                    color = accent,
                    onClick = { sendMessage() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Send, contentDescription = "Отправить", tint = Color.White)
                    }
                }
            }
        }

        if (settingsOpen) {
            AlertDialog(
                onDismissRequest = { settingsOpen = false },
                containerColor = Color(0xFF17172B),
                title = { Text("Настройки Nova", color = Color.White) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Голос и речь\nПрофиль голоса, скорость и громкость", color = Color.White)
                        Text("Активация\nКнопка и голосовое пробуждение", color = Color.White)
                        Text("Внешний вид\nЦвета и анимация аудиоволны", color = Color.White)
                        Text("Память\nСохранённые предпочтения", color = Color.White)
                        Text("Приложения и команды\nMax, музыка и контакты", color = Color.White)
                        Text("Безопасность\nРазрешения и конфиденциальность", color = Color.White)
                    }
                },
                confirmButton = {
                    TextButton(onClick = { settingsOpen = false }) {
                        Text("Закрыть", color = cyan)
                    }
                }
            )
        }

        if (historyOpen) {
            AlertDialog(
                onDismissRequest = { historyOpen = false },
                containerColor = Color(0xFF17172B),
                title = { Text("История диалога", color = Color.White) },
                text = {
                    Text(
                        "Сообщений в текущем диалоге: ${messages.size}.\nИстория пока хранится до закрытия приложения.",
                        color = Color(0xFFDCD5F5)
                    )
                },
                confirmButton = {
                    TextButton(onClick = { historyOpen = false }) {
                        Text("Закрыть", color = cyan)
                    }
                }
            )
        }
    }
}
