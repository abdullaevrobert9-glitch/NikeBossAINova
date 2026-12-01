package com.nikeboss.ai.nova

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private val Night = Color(0xFF05060F)
private val Violet = Color(0xFFB65CFF)
private val Aqua = Color(0xFF20DDF5)
private val Pink = Color(0xFFFF4E9A)
private val Mint = Color(0xFF45E6B0)
private val Soft = Color(0xFF9DA2C4)
private val Ink = Color(0xFFEDEBFA)
private val Glass = Color(0x14FFFFFF)

private enum class NovaState { IDLE, LISTENING, THINKING }

@Composable
fun NovaScreen(
    isRecording: Boolean,
    micLevel: () -> Int,
    isIslandRunning: Boolean,
    onToggleIsland: () -> Unit,
    onSend: (List<ChatMessage>, (Result<CoreReply>) -> Unit) -> Unit,
    onSpeak: (String) -> Unit,
    onVoice: (List<ChatMessage>, (Result<CoreReply>) -> Unit) -> Unit
) {
    val greeting = "Привет! Я Nova — AI-ассистент NikeBoss. Чем займёмся?"
    val messages = remember { mutableStateListOf(ChatMessage("assistant", greeting)) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }

    fun receive(result: Result<CoreReply>, errorTitle: String) {
        result.fold(
            onSuccess = {
                it.heard?.let { heard -> messages.add(ChatMessage("user", heard)) }
                messages.add(ChatMessage("assistant", it.text))
                onSpeak(it.text)
            },
            onFailure = {
                messages.add(ChatMessage("assistant", "$errorTitle: ${it.message}"))
            }
        )
        busy = false
    }

    fun sendMessage() {
        val text = input.trim()
        if (text.isEmpty() || busy || isRecording) return

        messages.add(ChatMessage("user", text))
        input = ""
        busy = true

        onSend(messages.toList()) { receive(it, "Не удалось получить ответ") }
    }

    fun voiceAction() {
        if (busy) return
        if (isRecording) busy = true

        onVoice(messages.toList()) { receive(it, "Ошибка голосового запроса") }
    }

    val state = when {
        isRecording -> NovaState.LISTENING
        busy -> NovaState.THINKING
        else -> NovaState.IDLE
    }

    // Громкость микрофона для анимации сферы
    var rawLevel by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isRecording) {
        while (isRecording) {
            rawLevel = (micLevel() / 14000f).coerceIn(0f, 1f)
            delay(60)
        }
        rawLevel = 0f
    }
    val level = animateFloatAsState(rawLevel, tween(90), label = "level")

    // Время анимации читается только при рисовании
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { time.floatValue = (it - start) / 1_000_000_000f }
        }
    }

    val chatMode = messages.size > 1
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val orbSize by animateDpAsState(
        targetValue = when {
            keyboard -> 96.dp
            chatMode -> 150.dp
            else -> 280.dp
        },
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 220f),
        label = "orb"
    )

    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Night,
            surface = Color(0xFF151629),
            primary = Violet,
            secondary = Aqua
        )
    ) {
        Box(Modifier.fillMaxSize().background(Night)) {
            SpaceBackground(time)

            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 18.dp)
            ) {
                Header(
                    state, isIslandRunning, onToggleIsland,
                    { historyOpen = true }, { settingsOpen = true }
                )

                if (chatMode) {
                    NovaOrb(
                        state, time, level,
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .size(orbSize)
                            .orbClick { voiceAction() }
                    )
                    Chat(messages, busy, Modifier.weight(1f).fillMaxWidth())
                } else {
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        NovaOrb(
                            state, time, level,
                            Modifier.size(orbSize).orbClick { voiceAction() }
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "N O V A",
                            style = TextStyle(
                                brush = Brush.horizontalGradient(listOf(Aqua, Color.White, Violet)),
                                fontSize = 40.sp,
                                fontWeight = FontWeight.Black
                            )
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            when (state) {
                                NovaState.LISTENING -> "Говори. Я слушаю."
                                NovaState.THINKING -> "Думаю..."
                                NovaState.IDLE -> "Твоя система. Твои правила."
                            },
                            color = Ink,
                            fontSize = 16.sp
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Включи кнопку с волной и скажи «Нова»",
                            color = Soft,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                if (!keyboard || !chatMode) {
                    Suggestions { input = it }
                }

                InputBar(
                    input = input,
                    onInput = { input = it },
                    isRecording = isRecording,
                    busy = busy,
                    onSend = { sendMessage() },
                    onVoice = { voiceAction() }
                )
            }
        }

        if (settingsOpen) {
            NovaDialog("Настройки Nova", { settingsOpen = false }) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf(
                        "Голос и речь",
                        
                        "Внешний вид",
                        "Память",
                        "Приложения и команды",
                        "Безопасность"
                    ).forEach {
                        Row(Modifier.fillMaxWidth()) {
                            Text(it, color = Ink, modifier = Modifier.weight(1f))
                            Text("скоро", color = Violet, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        if (historyOpen) {
            NovaDialog("История диалога", { historyOpen = false }) {
                Column {
                    Text(
                        "Сообщений: ${messages.size}.\nИстория пока хранится до закрытия приложения.",
                        color = Ink
                    )
                    TextButton(
                        enabled = !busy && !isRecording,
                        onClick = {
                            messages.clear()
                            messages.add(ChatMessage("assistant", greeting))
                            historyOpen = false
                        }
                    ) {
                        Text("Новый диалог")
                    }
                }
            }
        }
    }
}

private fun Modifier.orbClick(action: () -> Unit): Modifier =
    clip(CircleShape).clickable(onClick = action)

@Composable
private fun SpaceBackground(time: State<Float>) {
    val stars = remember {
        val random = Random(7)
        List(90) { Triple(random.nextFloat(), random.nextFloat(), random.nextFloat()) }
    }

    Canvas(Modifier.fillMaxSize()) {
        val t = time.value

        fun nebula(color: Color, x: Float, y: Float, radius: Float) {
            val center = Offset(size.width * x, size.height * y)
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(color, Color.Transparent), center = center, radius = radius
                ),
                radius = radius,
                center = center
            )
        }

        nebula(Violet.copy(alpha = 0.22f), 0.1f + 0.08f * sin(t * 0.21f), 0.14f, size.width * 0.95f)
        nebula(Aqua.copy(alpha = 0.13f), 0.95f, 0.5f + 0.07f * cos(t * 0.17f), size.width * 0.85f)
        nebula(Pink.copy(alpha = 0.09f), 0.2f, 0.92f, size.width * 0.7f)

        stars.forEach { (x, y, seed) ->
            val twinkle = 0.5f + 0.5f * sin(t * (0.6f + seed * 1.8f) + seed * 30f)
            val drift = (y + t * 0.004f * (0.3f + seed)) % 1f
            drawCircle(
                color = Color.White.copy(alpha = 0.12f + 0.55f * twinkle * seed),
                radius = (0.5f + 1.3f * seed) * density,
                center = Offset(x * size.width, drift * size.height)
            )
        }
    }
}

@Composable
private fun NovaOrb(
    state: NovaState,
    time: State<Float>,
    level: State<Float>,
    modifier: Modifier
) {
    val first = when (state) {
        NovaState.LISTENING -> Pink
        NovaState.THINKING -> Aqua
        NovaState.IDLE -> Violet
    }
    val second = when (state) {
        NovaState.LISTENING -> Violet
        NovaState.THINKING -> Mint
        NovaState.IDLE -> Aqua
    }

    Canvas(modifier) {
        val t = time.value
        val loud = level.value
        val speed = if (state == NovaState.THINKING) 2.8f else 1f
        val base = size.minDimension * 0.27f * (1f + 0.025f * sin(t * 1.8f) + 0.16f * loud)

        // Свечение
        val glow = base * 1.85f
        drawCircle(
            brush = Brush.radialGradient(
                listOf(first.copy(alpha = 0.5f + 0.3f * loud), Color.Transparent),
                center = center,
                radius = glow
            ),
            radius = glow
        )

        // Живые слои плазмы
        for (layer in 0..2) {
            val path = Path()
            val power = 0.05f + 0.025f * layer + 0.2f * loud
            for (step in 0..120) {
                val a = (step / 120f) * 2f * PI.toFloat()
                val wave = 0.6f * sin(3 * a + t * speed * (1.1f + layer * 0.4f) + layer * 2f) +
                    0.4f * sin(5 * a - t * speed * (1.6f - layer * 0.3f))
                val r = base * (1f + power * wave)
                val x = center.x + r * cos(a)
                val y = center.y + r * sin(a)
                if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(
                path = path,
                brush = Brush.linearGradient(
                    listOf(first, second),
                    start = Offset(center.x - base, center.y - base * (1 - layer)),
                    end = Offset(center.x + base, center.y + base)
                ),
                alpha = 0.42f,
                blendMode = BlendMode.Plus
            )
        }

        // Ядро
        val core = base * 0.8f
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Color.White.copy(alpha = 0.95f), second.copy(alpha = 0.35f), Color.Transparent),
                center = Offset(center.x - base * 0.18f, center.y - base * 0.22f),
                radius = core
            ),
            radius = core
        )

        // Вращающиеся кольца
        for (ring in 0..1) {
            val r = base * (1.36f + ring * 0.24f)
            val turn = t * speed * (if (ring == 0) 38f else -24f)
            rotate(turn) {
                drawArc(
                    brush = Brush.sweepGradient(
                        listOf(Color.Transparent, first, second, Color.Transparent),
                        center = center
                    ),
                    startAngle = 10f,
                    sweepAngle = 300f,
                    useCenter = false,
                    topLeft = Offset(center.x - r, center.y - r),
                    size = Size(r * 2, r * 2),
                    style = Stroke(width = (2.2f - ring) * density, cap = StrokeCap.Round)
                )
            }
        }

        // Частицы на орбите
        for (i in 0 until 26) {
            val a = i * 2.399f + t * speed * (0.18f + (i % 5) * 0.06f)
            val r = base * (1.2f + (i % 7) * 0.09f + 0.35f * loud)
            drawCircle(
                color = (if (i % 2 == 0) first else second)
                    .copy(alpha = 0.35f + 0.5f * (0.5f + 0.5f * sin(t * 2f + i))),
                radius = (1f + (i % 3) * 0.7f) * density,
                center = Offset(center.x + r * cos(a), center.y + r * sin(a))
            )
        }
    }
}

@Composable
private fun Header(
    state: NovaState,
    island: Boolean,
    onIsland: () -> Unit,
    onHistory: () -> Unit,
    onSettings: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "NIKEBOSS AI",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 2.sp
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(7.dp).background(
                        when (state) {
                            NovaState.LISTENING -> Pink
                            NovaState.THINKING -> Aqua
                            NovaState.IDLE -> Mint
                        },
                        CircleShape
                    )
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    when (state) {
                        NovaState.LISTENING -> "Nova слушает"
                        NovaState.THINKING -> "Nova думает"
                        NovaState.IDLE -> "Nova готова"
                    },
                    color = Soft,
                    fontSize = 12.sp
                )
            }
        }
        RoundButton(Icons.Default.GraphicEq, "Островок", onIsland, active = island)
        Spacer(Modifier.width(8.dp))
        RoundButton(Icons.Default.History, "История", onHistory)
        Spacer(Modifier.width(8.dp))
        RoundButton(Icons.Default.Settings, "Настройки", onSettings)
    }
}

@Composable
private fun RoundButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    active: Boolean = false
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.size(42.dp),
        shape = CircleShape,
        color = if (active) Violet.copy(alpha = 0.6f) else Glass,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.1f))
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = Ink, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun Chat(messages: List<ChatMessage>, busy: Boolean, modifier: Modifier) {
    val list = rememberLazyListState()

    LaunchedEffect(messages.size, busy) {
        val count = messages.size + if (busy) 1 else 0
        if (count > 0) list.animateScrollToItem(count - 1)
    }

    LazyColumn(
        state = list,
        modifier = modifier,
        contentPadding = PaddingValues(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        itemsIndexed(messages) { _, message ->
            val user = message.role == "user"
            val shape = RoundedCornerShape(
                topStart = 22.dp,
                topEnd = 22.dp,
                bottomStart = if (user) 22.dp else 6.dp,
                bottomEnd = if (user) 6.dp else 22.dp
            )
            val fill = if (user) {
                Brush.linearGradient(listOf(Color(0xFF7B3FE4), Color(0xFF3E5BD9)))
            } else {
                Brush.linearGradient(listOf(Color(0x22FFFFFF), Color(0x10FFFFFF)))
            }

            Box(
                Modifier.fillMaxWidth().animateItem(),
                contentAlignment = if (user) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Text(
                    message.content,
                    color = Color.White,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                    modifier = Modifier
                        .widthIn(max = 310.dp)
                        .clip(shape)
                        .background(fill)
                        .border(1.dp, Color.White.copy(alpha = 0.1f), shape)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }
        if (busy) {
            item { TypingDots() }
        }
    }
}

@Composable
private fun TypingDots() {
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(260)
            step = (step + 1) % 3
        }
    }

    Row(
        Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Glass)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        repeat(3) { index ->
            val alpha by animateFloatAsState(if (index == step) 1f else 0.25f, label = "dot")
            Box(
                Modifier
                    .size(8.dp)
                    .graphicsLayer { this.alpha = alpha }
                    .background(Aqua, CircleShape)
            )
        }
    }
}

@Composable
private fun Suggestions(onPick: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Chip(Icons.Default.RocketLaunch, "Открыть приложение") { onPick("Открой ") }
        Chip(Icons.Default.Translate, "Перевести") { onPick("Переведи текст: ") }
        Chip(Icons.Default.AutoAwesome, "Объяснить") { onPick("Объясни мне ") }
    }
}

@Composable
private fun Chip(icon: ImageVector, label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Glass,
        border = BorderStroke(1.dp, Violet.copy(alpha = 0.35f))
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = Aqua, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            Text(label, color = Ink, fontSize = 13.sp)
        }
    }
}

@Composable
private fun InputBar(
    input: String,
    onInput: (String) -> Unit,
    isRecording: Boolean,
    busy: Boolean,
    onSend: () -> Unit,
    onVoice: () -> Unit
) {
    val canSend = input.isNotBlank() && !isRecording
    val shape = RoundedCornerShape(32.dp)

    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 12.dp)
            .clip(shape)
            .background(Color(0xCC111326))
            .border(1.5.dp, Brush.horizontalGradient(listOf(Violet, Aqua)), shape)
            .padding(6.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        TextField(
            value = input,
            onValueChange = onInput,
            modifier = Modifier.weight(1f),
            placeholder = { Text("Напиши Nova...", color = Soft) },
            maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onSend() }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                cursorColor = Aqua
            )
        )
        Box(
            Modifier
                .padding(2.dp)
                .size(52.dp)
                .graphicsLayer { alpha = if (busy) 0.4f else 1f }
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        if (isRecording) listOf(Pink, Violet) else listOf(Violet, Aqua)
                    )
                )
                .clickable(enabled = !busy) { if (canSend) onSend() else onVoice() },
            contentAlignment = Alignment.Center
        ) {
            val icon = when {
                isRecording -> Icons.Default.Stop
                canSend -> Icons.AutoMirrored.Filled.Send
                else -> Icons.Default.Mic
            }
            Crossfade(icon, label = "action") {
                Icon(
                    it,
                    contentDescription = if (canSend) "Отправить" else "Голос",
                    tint = Color.White
                )
            }
        }
    }
}

@Composable
private fun NovaDialog(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Color(0xFF17172B),
        title = { Text(title, color = Color.White) },
        text = content,
        confirmButton = {
            TextButton(onClick = onClose) { Text("Закрыть", color = Aqua) }
        }
    )
}
