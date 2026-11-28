package com.nikeboss.ai.nova

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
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

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private val io = Executors.newSingleThreadExecutor()

    private val askMic =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startSpeechInput()
        }

    private var speechCallback by mutableStateOf<((String) -> Unit)?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        tts = TextToSpeech(this, this)

        setContent {
            NovaScreen(
                onSend = ::sendToCore,
                onSpeak = ::speak,
                onMic = { callback ->
                    speechCallback = callback

                    if (ContextCompat.checkSelfPermission(
                            this,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                    ) {
                        startSpeechInput()
                    } else {
                        askMic.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            )
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("ru", "RU")
        }
    }

    private fun speak(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nova_reply")
    }

    private fun startSpeechInput() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Говори, Nova слушает")
        }

        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, 741)
        } catch (_: Exception) {
        }
    }

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == 741 && resultCode == RESULT_OK) {
            val text = data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()

            if (!text.isNullOrBlank()) {
                speechCallback?.invoke(text)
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
                    error(json.optString("error", "HTTP $code"))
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
        tts?.stop()
        tts?.shutdown()
        io.shutdown()
        super.onDestroy()
    }
}

@Composable
private fun NovaScreen(
    onSend: (List<ChatMessage>, (Result<String>) -> Unit) -> Unit,
    onSpeak: (String) -> Unit,
    onMic: (((String) -> Unit) -> Unit)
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

            // HEADER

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
                    color = Color(0xFF102C2B),
                    border = BorderStroke(
                        1.dp,
                        Color(0xFF39D6AE).copy(alpha = 0.4f)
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
                                    Color(0xFF39E6B2),
                                    CircleShape
                                )
                        )

                        Spacer(Modifier.width(7.dp))

                        Text(
                            coreStatus,
                            fontSize = 9.sp,
                            color = Color(0xFF8BF0D0),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // NOVA ORB

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(230.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(
                    modifier = Modifier
                        .size(210.dp)
                ) {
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
                            onMic { spoken ->
                                input = spoken
                            }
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
                "YOUR AI. YOUR ECOSYSTEM.",
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 5.dp, bottom = 14.dp),
                fontSize = 9.sp,
                letterSpacing = 2.sp,
                color = Muted
            )

            // CHAT HEADER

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

            // CHAT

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
                        horizontalAlignment = if (user) {
                            Alignment.End
                        } else {
                            Alignment.Start
                        }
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
                            color = if (user) {
                                Color(0xFF292047)
                            } else {
                                Color(0xFF14182A)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (user) {
                                    Purple.copy(alpha = 0.3f)
                                } else {
                                    Cyan.copy(alpha = 0.12f)
                                }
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

            // INPUT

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
                    color = Color(0xFF17233A),
                    border = BorderStroke(
                        1.dp,
                        Cyan.copy(alpha = 0.4f)
                    ),
                    onClick = {
                        onMic { spoken ->
                            input = spoken
                        }
                    }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.Mic,
                            contentDescription = "Голосовой ввод",
                            tint = Cyan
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
                        if (input.isNotBlank() && !busy) {
                            val text = input.trim()
                            input = ""

                            messages.add(
                                ChatMessage("user", text)
                            )

                            busy = true

                            onSend(messages.toList()) { result ->
                                result.fold(
                                    onSuccess = { answer ->
                                        messages.add(
                                            ChatMessage("assistant", answer)
                                        )
                                        onSpeak(answer)
                                        coreStatus = "CLOUD CONNECTED"
                                    },
                                    onFailure = { err ->
                                        messages.add(
                                            ChatMessage(
                                                "assistant",
                                                "Не удалось связаться с Nova Core: ${
                                                    err.message ?: "ошибка сети"
                                                }"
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
