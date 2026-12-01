package com.nikeboss.ai.nova

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Accent = Color(0xFFB65CFF)
private val Hint = Color(0xFF9DA2C4)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NovaSettingsScreen(host: NovaHost, onClose: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { NovaSettings(context) }

    var deep by remember { mutableStateOf(settings.deep) }
    var web by remember { mutableStateOf(settings.web) }
    var noise by remember { mutableStateOf(settings.noiseFilter) }
    var owner by remember { mutableStateOf(settings.ownerOnly) }
    var hasVoice by remember { mutableStateOf(settings.ownerVector != null) }
    var tolerance by remember { mutableStateOf(settings.tolerance) }
    var enrollText by remember { mutableStateOf("") }
    var enrolling by remember { mutableStateOf(false) }
    var voice by remember { mutableStateOf(settings.voice) }
    var speed by remember { mutableStateOf(settings.speed) }
    var screenOff by remember { mutableStateOf(settings.screenOffListen) }
    var eco by remember { mutableStateOf(settings.eco) }
    var systemVoices by remember { mutableStateOf(host.systemVoices()) }

    BackHandler(onBack = onClose)

    Surface(Modifier.fillMaxSize(), color = Color(0xFF080914), contentColor = Color.White) {
        Column(
            Modifier
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Настройки", fontSize = 24.sp, fontWeight = FontWeight.Black,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onClose) { Text("Готово") }
            }

            Section("Ум") {
                Toggle("Больше усилий", "Умнее и подробнее, но отвечает дольше", deep) {
                    deep = it
                    settings.deep = it
                }
                Toggle("Поиск в интернете", "Для новостей, погоды, цен и свежих фактов", web) {
                    web = it
                    settings.web = it
                }
            }

            Section("Слух") {
                Toggle("Фильтр шума", "Игнорировать речь, если на сервере не расслышано «Нова»", noise) {
                    noise = it
                    settings.noiseFilter = it
                }
                Toggle(
                    "Только мой голос",
                    if (hasVoice) "Реагировать на хозяина. Это не защита телефона"
                    else "Сначала запиши свой голос",
                    owner && hasVoice,
                    enabled = hasVoice
                ) {
                    owner = it
                    settings.ownerOnly = it
                }
                OutlinedButton(
                    enabled = !enrolling,
                    onClick = {
                        enrolling = true
                        host.enrollVoice({ enrollText = it }) { ok, message ->
                            enrolling = false
                            enrollText = message
                            if (ok) hasVoice = true
                        }
                    }
                ) {
                    Text(if (hasVoice) "Перезаписать мой голос" else "Записать мой голос")
                }
                if (enrollText.isNotEmpty()) Text(enrollText, color = Accent)
                if (hasVoice) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Строго" to 0.48f, "Обычно" to 0.6f, "Мягко" to 0.74f)
                            .forEach { (label, value) ->
                                FilterChip(
                                    selected = tolerance == value,
                                    onClick = {
                                        tolerance = value
                                        settings.tolerance = value
                                    },
                                    label = { Text(label) }
                                )
                            }
                    }
                }
            }

            Section("Голос Nova") {
                val server = listOf(
                    NovaSettings.DEFAULT_VOICE to "Нова (женский, нейросетевой)",
                    "server:ru_RU-dmitri-medium" to "Дмитрий (нейросетевой)",
                    "server:ru_RU-denis-medium" to "Денис (нейросетевой)",
                    "system:" to "Голос телефона по умолчанию"
                )
                val phone = systemVoices.mapIndexed { index, name ->
                    "system:$name" to "Голос телефона ${index + 1}"
                }
                (server + phone).forEach { (id, label) ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            voice = id
                            settings.voice = id
                            host.previewVoice()
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = voice == id, onClick = null)
                        Spacer(Modifier.width(10.dp))
                        Text(label, modifier = Modifier.padding(vertical = 8.dp))
                    }
                }
                TextButton(onClick = { systemVoices = host.systemVoices() }) {
                    Text("Обновить список голосов телефона")
                }
                Text("Скорость речи", color = Hint)
                Slider(
                    value = speed,
                    onValueChange = { speed = it },
                    onValueChangeFinished = {
                        settings.speed = speed
                        host.previewVoice()
                    },
                    valueRange = 0.7f..1.5f
                )
            }

            Section("Батарея") {
                Toggle("Слушать при выключенном экране", "Выключено: батарея живёт дольше", screenOff) {
                    screenOff = it
                    settings.screenOffListen = it
                }
                Toggle("Экономия", "Без анимации в покое; не слушать в режиме энергосбережения", eco) {
                    eco = it
                    settings.eco = it
                }
            }

            Section("Если приложения не открываются") {
                Text(
                    "Разреши показ поверх окон. В настройках приложения включи запуск " +
                        "или всплывающие окна в фоне, если такой пункт есть.",
                    color = Hint, fontSize = 13.sp
                )
                OutlinedButton(onClick = { host.openPermission("overlay") }) {
                    Text("Поверх других окон")
                }
                OutlinedButton(onClick = { host.openPermission("app") }) {
                    Text("Разрешения приложения")
                }
                OutlinedButton(onClick = { host.openPermission("battery") }) {
                    Text("Ограничения батареи")
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0x12FFFFFF))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(title, color = Accent, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun Toggle(
    title: String,
    subtitle: String,
    value: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 16.sp)
            Text(subtitle, color = Hint, fontSize = 12.sp)
        }
        Switch(checked = value, onCheckedChange = onChange, enabled = enabled)
    }
}
