package com.nikeboss.ai.nova

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.AlarmClock
import android.view.KeyEvent
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class CoreReply(
    val text: String,
    val heard: String? = null,
    val action: JSONObject? = null
) {
    val type: String get() = action?.optString("type").orEmpty()
}

fun parseCoreReply(json: JSONObject): CoreReply =
    CoreReply(
        text = json.getString("reply"),
        heard = json.optString("heard").ifBlank { null },
        action = json.optJSONObject("action")
    )

object NovaApps {

    // Как называют голосом -> как приложение подписано на телефоне
    private val aliases = mapOf(
        "телеграм" to "telegram",
        "телеграмм" to "telegram",
        "телега" to "telegram",
        "телегу" to "telegram",
        "чатгпт" to "chatgpt",
        "чатжпт" to "chatgpt",
        "чатджипити" to "chatgpt",
        "ютуб" to "youtube",
        "ватсап" to "whatsapp",
        "вотсап" to "whatsapp",
        "вацап" to "whatsapp",
        "хром" to "chrome",
        "вк" to "vk",
        "вконтакте" to "vk",
        "макс" to "max",
        "клод" to "claude",
        "реддит" to "reddit",
        "термукс" to "termux",
        "дискорд" to "discord",
        "тикток" to "tiktok",
        "инстаграм" to "instagram",
        "спотифай" to "spotify"
    )

    // Выполняет то, что решил сервер, и возвращает ответ для пользователя
    fun run(context: Context, reply: CoreReply): CoreReply {
        val action = reply.action ?: return reply

        return try {
            when (reply.type) {
                "open_app" -> openApp(context, reply, action.getString("app"))
                "media" -> media(context, reply, action.getString("command"))
                "alarm" -> alarm(context, reply, action.getInt("hour"), action.getInt("minute"))
                "alarm_in" -> alarmIn(context, reply, action.getInt("minutes"))
                "timer" -> timer(context, reply, action.getInt("seconds"))
                "time" -> reply.copy(text = "Сейчас ${format("H:mm")}")
                "date" -> reply.copy(text = "Сегодня ${format("EEEE, d MMMM")}")
                else -> reply
            }
        } catch (e: Exception) {
            reply.copy(text = "Не получилось выполнить: ${e.message}")
        }
    }

    private fun format(pattern: String): String =
        SimpleDateFormat(pattern, Locale("ru", "RU")).format(Date())

    private fun media(context: Context, reply: CoreReply, command: String): CoreReply {
        val key = when (command) {
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            else -> KeyEvent.KEYCODE_MEDIA_PLAY
        }
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        return reply
    }

    private fun alarm(context: Context, reply: CoreReply, hour: Int, minute: Int): CoreReply {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "Nova")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)

        val time = String.format(Locale.US, "%02d:%02d", hour, minute)
        return reply.copy(text = "Ставлю будильник на $time")
    }

    private fun alarmIn(context: Context, reply: CoreReply, minutes: Int): CoreReply {
        val calendar = Calendar.getInstance()
        if (calendar.get(Calendar.SECOND) > 0) calendar.add(Calendar.MINUTE, 1)
        calendar.add(Calendar.MINUTE, minutes)
        return alarm(
            context, reply,
            calendar.get(Calendar.HOUR_OF_DAY),
            calendar.get(Calendar.MINUTE)
        )
    }

    private fun timer(context: Context, reply: CoreReply, seconds: Int): CoreReply {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "Nova")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return reply
    }

    private fun normalize(value: String): String =
        value.lowercase()
            .replace('ё', 'е')
            .filter { it.isLetterOrDigit() }

    // Возвращает варианты названия: «камеру» -> «камера»
    private fun variants(name: String): List<String> {
        val base = normalize(name)
        val list = mutableListOf(base)

        if (base.endsWith("у")) list.add(base.dropLast(1) + "а")
        if (base.endsWith("ю")) list.add(base.dropLast(1) + "я")

        return (list.mapNotNull { aliases[it] } + list)
            .filter { it.isNotEmpty() }
            .distinct()
    }

    private fun openApp(context: Context, reply: CoreReply, name: String): CoreReply {
        val label = open(context, name)

        return if (label != null) {
            reply.copy(text = "Открываю «$label»")
        } else {
            reply.copy(text = "Не нашла приложение «$name»")
        }
    }

    private fun open(context: Context, name: String): String? {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)

        val apps = pm.queryIntentActivities(launcher, 0).map {
            Triple(
                it.loadLabel(pm).toString(),
                normalize(it.loadLabel(pm).toString()),
                it.activityInfo.packageName
            )
        }.sortedBy { it.second.length }

        val wanted = variants(name)

        // Сначала точное совпадение, потом начало названия, потом часть
        val found =
            wanted.firstNotNullOfOrNull { w -> apps.firstOrNull { it.second == w } }
                ?: wanted.filter { it.length >= 3 }
                    .firstNotNullOfOrNull { w -> apps.firstOrNull { it.second.startsWith(w) } }
                ?: wanted.filter { it.length >= 4 }
                    .firstNotNullOfOrNull { w -> apps.firstOrNull { it.second.contains(w) } }
                ?: return null

        val intent = pm.getLaunchIntentForPackage(found.third) ?: return null
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)

        return found.first
    }
}
