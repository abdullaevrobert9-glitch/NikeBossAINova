package com.nikeboss.ai.nova

import android.speech.tts.TextToSpeech

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Bundle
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

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener, TextToSpeech.OnInitListener {

    private var tts: android.speech.tts.TextToSpeech? = null
    private val io = Executors.newSingleThreadExecutor()

    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null

    var isRecording by mutableStateOf(false)
        private set

    private var pendingMessages: List<ChatMessage> = emptyList()
    private var pendingVoiceDone: ((Result<String>) -> Unit)? = null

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
        done: (Result<String>) -> Unit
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

    private fun finishVoice(result: Result<String>) {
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

                val reply = json.getString("reply")

                runOnUiThread {
                    finishVoice(Result.success(reply))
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
        done: (Result<String>) -> Unit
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

                val reply = json.getString("reply")

                runOnUiThread {
                    done(Result.success(reply))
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
    onSend: (List<ChatMessage>, (Result<String>) -> Unit) -> Unit,
    onSpeak: (String) -> Unit,
    onVoice: (List<ChatMessage>, (Result<String>) -> Unit) -> Unit
) {
    val messages = remember {
        mutableStateListOf(
            ChatMessage(
                "assistant",
                "Привет! Я Nova — AI-ассистент экосистемы NikeBoss. Чем займёмся?"
            )
        )
    }

    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var coreStatus by remember { mutableStateOf("CLOUD CONNECTED") }

    val transition = rememberInfiniteTransition(label = "nova_orb")

    val pulse by transition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_pulse"
    )

    val buttonScale by animateFloatAsState(
        targetValue = if (busy) 0.96f else 1f,
        animationSpec = tween(250),
        label = "button_scale"
    )

    fun voiceAction() {
        if (busy) return

        if (isRecording) {
            busy = true
        }

        onVoice(messages.toList()) { result ->
            result.fold(
                onSuccess = { answer ->
                    messages.add(ChatMessage("assistant", answer))
                    onSpeak(answer)
                    coreStatus = "CLOUD CONNECTED"
                },
                onFailure = { err ->
                    messages.add(
                        ChatMessage(
                            "assistant",
                            "Голосовой запрос не выполнен: ${err.message ?: "ошибка"}"
                        )
                    )
                    coreStatus = "VOICE ERROR"
                }
            )
            busy = false
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Bg,
            surface = Panel,
            primary = Purple,
            secondary = Cyan,
            onBackground = Color.White,
            onSurface = Color.White
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF19112D),
                            Color(0xFF0B0D1A),
                            Bg
                        )
                    )
                )
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 18.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        "NIKEBOSS",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 3.sp,
                        color = Cyan
                    )

                    Text(
                        "AI  /  NOVA",
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.sp,
                        color = Color.White
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = if (isRecording) Color(0xFF40202C) else Color(0xFF102C2B),
                    border = BorderStroke(
                        1.dp,
                        if (isRecording) Purple.copy(alpha = 0.6f)
                        else Color(0xFF39D6AE).copy(alpha = 0.4f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(
                            horizontal = 11.dp,
                            vertical = 8.dp
                        ),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .background(
                                    if (isRecording) Purple else Color(0xFF39E6B2),
                                    CircleShape
                                )
                        )

                        Spacer(Modifier.width(7.dp))

                        Text(
                            if (isRecording) "LISTENING" else coreStatus,
                            fontSize = 9.sp,
                            color = if (isRecording) Color(0xFFE0B5FF)
                            else Color(0xFF8BF0D0),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(230.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.size(210.dp)) {
                    val radius = size.minDimension / 2f

                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Purple.copy(alpha = 0.22f),
                                Cyan.copy(alpha = 0.08f),
                                Color.Transparent
                            )
                        ),
                        radius = radius
                    )

                    drawCircle(
                        color = Purple.copy(alpha = 0.35f),
                        radius = radius * 0.82f,
                        style = Stroke(width = 1.5.dp.toPx())
                    )

                    drawCircle(
                        color = Cyan.copy(alpha = 0.3f),
                        radius = radius * 0.68f,
                        style = Stroke(width = 1.dp.toPx())
                    )
                }

                Box(
                    modifier = Modifier
                        .size(148.dp * pulse)
                        .shadow(
                            28.dp,
                            CircleShape,
                            ambientColor = Purple,
                            spotColor = Cyan
                        )
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Color(0xFF54238D),
                                    Color(0xFF171B3B),
                                    Color(0xFF07516B)
                                )
                            )
                        )
                        .clickable {
                            voiceAction()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawCircle(
                            color = Purple.copy(alpha = 0.45f),
                            style = Stroke(width = 2.dp.toPx())
                        )

                        drawCircle(
                            color = Cyan.copy(alpha = 0.13f),
                            radius = size.minDimension * 0.34f
                        )
                    }

                    Text(
                        "N",
                        fontSize = 76.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White,
                        letterSpacing = (-4).sp
                    )
                }
            }

            Text(
                "NOVA",
                modifier = Modifier.align(Alignment.CenterHorizontally),
                fontSize = 27.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 7.sp,
                color = Color.White
            )

            Text(
                if (isRecording) "TAP TO SEND YOUR VOICE"
                else "YOUR AI. YOUR ECOSYSTEM.",
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 5.dp, bottom = 14.dp),
                fontSize = 9.sp,
                letterSpacing = 2.sp,
                color = if (isRecording) Purple else Muted
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "DIALOGUE",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    color = Cyan
                )

                Spacer(Modifier.width(9.dp))

                Box(
                    Modifier
                        .weight(1f)
                        .height(1.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Cyan.copy(alpha = 0.5f),
                                    Purple.copy(alpha = 0.05f)
                                )
                            )
                        )
                )

                Text(
                    "${messages.size} MSG",
                    fontSize = 9.sp,
                    color = Muted
                )
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(messages) { msg ->
                    val user = msg.role == "user"

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = if (user) Alignment.End else Alignment.Start
                    ) {
                        Text(
                            if (user) "YOU" else "NOVA AI",
                            modifier = Modifier.padding(
                                horizontal = 5.dp,
                                vertical = 4.dp
                            ),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp,
                            color = if (user) Cyan else Purple
                        )

                        Surface(
                            shape = RoundedCornerShape(
                                topStart = 18.dp,
                                topEnd = 18.dp,
                                bottomStart = if (user) 18.dp else 5.dp,
                                bottomEnd = if (user) 5.dp else 18.dp
                            ),
                            color = if (user) Color(0xFF292047) else Color(0xFF14182A),
                            border = BorderStroke(
                                1.dp,
                                if (user) Purple.copy(alpha = 0.3f)
                                else Cyan.copy(alpha = 0.12f)
                            )
                        ) {
                            Text(
                                msg.content,
                                modifier = Modifier.padding(
                                    horizontal = 14.dp,
                                    vertical = 11.dp
                                ),
                                fontSize = 14.sp,
                                lineHeight = 21.sp,
                                color = Color(0xFFE9EAF5)
                            )
                        }
                    }
                }

                if (busy) {
                    item {
                        Text(
                            "NOVA IS THINKING...",
                            fontSize = 10.sp,
                            letterSpacing = 1.5.sp,
                            color = Cyan,
                            modifier = Modifier.padding(5.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text(
                            "Message Nova...",
                            color = Muted,
                            fontSize = 13.sp
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(22.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Purple,
                        unfocusedBorderColor = Color(0xFF30334D),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = Cyan
                    )
                )

                Spacer(Modifier.width(7.dp))

                Surface(
                    modifier = Modifier.size(47.dp),
                    shape = CircleShape,
                    color = if (isRecording) Color(0xFF54238D) else Color(0xFF17233A),
                    border = BorderStroke(
                        1.dp,
                        Cyan.copy(alpha = 0.4f)
                    ),
                    onClick = {
                        voiceAction()
                    }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.Mic,
                            contentDescription = "Начать или завершить запись",
                            tint = Color.White
                        )
                    }
                }

                Spacer(Modifier.width(7.dp))

                Surface(
                    modifier = Modifier
                        .size(47.dp * buttonScale),
                    shape = CircleShape,
                    color = Purple,
                    shadowElevation = 9.dp,
                    onClick = {
                        if (input.isNotBlank() && !busy && !isRecording) {
                            val text = input.trim()
                            input = ""

                            messages.add(ChatMessage("user", text))
                            busy = true

                            onSend(messages.toList()) { result ->
                                result.fold(
                                    onSuccess = { answer ->
                                        messages.add(ChatMessage("assistant", answer))
                                        onSpeak(answer)
                                        coreStatus = "CLOUD CONNECTED"
                                    },
                                    onFailure = { err ->
                                        messages.add(
                                            ChatMessage(
                                                "assistant",
                                                "Не удалось связаться с Nova Core: ${err.message ?: "ошибка сети"}"
                                            )
                                        )
                                        coreStatus = "CORE OFFLINE"
                                    }
                                )
                                busy = false
                            }
                        }
                    }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.Send,
                            contentDescription = "Отправить",
                            tint = Color.White
                        )
                    }
                }
            }
        }
    }
}
