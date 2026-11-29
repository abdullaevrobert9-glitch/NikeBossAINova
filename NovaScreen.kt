
cd ~/NikeBossAINova

cat > NovaScreen.kt <<'EOF'
@Composable
private fun NovaScreen(
    isRecording: Boolean,
    onSend: (List<ChatMessage>, (Result<String>) -> Unit) -> Unit,
    onSpeak: (String) -> Unit,
    onVoice: (List<ChatMessage>, (Result<String>) -> Unit) -> Unit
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
                    messages.add(ChatMessage("assistant", it))
                    onSpeak(it)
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
                    messages.add(ChatMessage("assistant", it))
                    onSpeak(it)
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
                Text("${messages.size} сообщений", color = muted, fontSize = 10.sp)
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
