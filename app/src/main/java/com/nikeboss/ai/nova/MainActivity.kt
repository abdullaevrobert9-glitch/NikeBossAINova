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
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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

private val Bg = Color(0xFF080912)
private val Panel = Color(0xFF121426)
private val Purple = Color(0xFFAD5CFF)
private val Cyan = Color(0xFF22D3EE)
private val Muted = Color(0xFF969CB7)

data class ChatMessage(val role: String, val content: String)

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    private val io = Executors.newSingleThreadExecutor()
    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startSpeechInput()
    }
    private var speechCallback by mutableStateOf<((String) -> Unit)?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        setContent { NovaScreen(onSend = ::sendToCore, onSpeak = ::speak, onMic = { callback ->
            speechCallback = callback
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startSpeechInput()
            } else askMic.launch(Manifest.permission.RECORD_AUDIO)
        }) }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) tts?.language = Locale("ru", "RU")
    }

    private fun speak(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nova_reply")
    }

    private fun startSpeechInput() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Говори, Nova слушает")
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, 741)
        } catch (_: Exception) { }
    }

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 741 && resultCode == RESULT_OK) {
            val text = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!text.isNullOrBlank()) speechCallback?.invoke(text)
        }
    }

    private fun sendToCore(messages: List<ChatMessage>, done: (Result<String>) -> Unit) {
        io.execute {
            try {
                val arr = JSONArray()
                messages.takeLast(16).forEach {
                    arr.put(JSONObject().put("role", it.role).put("content", it.content))
                }
                val body = JSONObject().put("messages", arr).toString().toByteArray(Charsets.UTF_8)
                val conn = (URL("https://nikeboss-ai.duckdns.org/api/chat").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10000
                    readTimeout = 65000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Authorization", "Bearer ${BuildConfig.NOVA_API_TOKEN}")
                }
                conn.outputStream.use { it.write(body) }
                val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
                val response = stream.bufferedReader().use { it.readText() }
                val json = JSONObject(response)
                if (conn.responseCode !in 200..299) error(json.optString("error", "HTTP ${conn.responseCode}"))
                done(Result.success(json.getString("reply")))
                conn.disconnect()
            } catch (e: Exception) {
                done(Result.failure(e))
            }
        }
    }

    override fun onDestroy() {
        tts?.stop(); tts?.shutdown(); io.shutdown()
        super.onDestroy()
    }
}

@Composable
private fun NovaScreen(
    onSend: (List<ChatMessage>, (Result<String>) -> Unit) -> Unit,
    onSpeak: (String) -> Unit,
    onMic: (((String) -> Unit) -> Unit)
) {
    val messages = remember { mutableStateListOf(ChatMessage("assistant", "Nova на связи. Запусти Nova Core в Termux, затем напиши мне или нажми микрофон.")) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var coreStatus by remember { mutableStateOf("NOVA CORE · LOCAL") }
    val history = messages.toList()

    MaterialTheme(colorScheme = darkColorScheme(
        background = Bg, surface = Panel, primary = Purple, secondary = Cyan,
        onBackground = Color.White, onSurface = Color.White
    )) {
        Column(
            Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF17112C), Bg, Bg)))
                .statusBarsPadding().navigationBarsPadding().padding(horizontal = 18.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("NIKEBOSS AI", fontSize = 14.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp, color = Color.White)
                    Text("NOVA ASSISTANT", fontSize = 10.sp, letterSpacing = 3.sp, color = Cyan)
                }
                Text("●  $coreStatus", fontSize = 10.sp, color = Color(0xFF7BE7C4))
            }
            Box(Modifier.fillMaxWidth().height(210.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(172.dp).background(Purple.copy(alpha = .08f), CircleShape))
                Surface(
                    onClick = { onMic { spoken -> input = spoken } },
                    modifier = Modifier.size(132.dp),
                    shape = RoundedCornerShape(42.dp),
                    color = Color(0xFF17172B),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Purple.copy(alpha = .8f)),
                    shadowElevation = 18.dp
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("N", fontSize = 66.sp, fontWeight = FontWeight.Black,
                            color = Color.White)
                    }
                }
            }
            Text("NOVA", Modifier.align(Alignment.CenterHorizontally), fontSize = 25.sp, fontWeight = FontWeight.Black, letterSpacing = 4.sp)
            Text("ТВОЯ СИСТЕМА. ТВОИ ПРАВИЛА.", Modifier.align(Alignment.CenterHorizontally).padding(top = 3.dp, bottom = 12.dp), color = Muted, fontSize = 10.sp, letterSpacing = 1.4.sp)
            HorizontalDivider(color = Color(0xFF292D49))
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                items(messages) { msg ->
                    val user = msg.role == "user"
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
                        Text(if (user) "YOU" else "NOVA", color = Muted, fontSize = 9.sp, letterSpacing = 1.5.sp)
                        Surface(color = if (user) Color(0xFF34214F) else Panel, shape = RoundedCornerShape(16.dp)) {
                            Text(msg.content, Modifier.padding(12.dp), fontSize = 14.sp, lineHeight = 20.sp)
                        }
                    }
                }
                if (busy) item { Text("NOVA THINKING…", color = Cyan, fontSize = 10.sp) }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = input, onValueChange = { input = it }, modifier = Modifier.weight(1f),
                    placeholder = { Text("Напиши Nova…", color = Muted) }, singleLine = true,
                    shape = RoundedCornerShape(18.dp), colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Purple, unfocusedBorderColor = Color(0xFF343750),
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White
                    )
                )
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = { onMic { spoken -> input = spoken } }) {
                    Icon(Icons.Default.Mic, contentDescription = "Голосовой ввод", tint = Cyan)
                }
                IconButton(enabled = input.isNotBlank() && !busy, onClick = {
                    val text = input.trim()
                    input = ""
                    messages.add(ChatMessage("user", text))
                    busy = true
                    onSend(messages.toList()) { result ->
                        result.fold(
                            onSuccess = { answer -> messages.add(ChatMessage("assistant", answer)); onSpeak(answer); coreStatus = "GROQ CONNECTED" },
                            onFailure = { err -> messages.add(ChatMessage("assistant", "Не удалось связаться с Nova Core: ${err.message ?: "ошибка сети"}. Убедись, что сервер запущен в Termux.")); coreStatus = "CORE OFFLINE" }
                        )
                        busy = false
                    }
                }) { Icon(Icons.Default.Send, contentDescription = "Отправить", tint = Purple) }
            }
        }
    }
}
