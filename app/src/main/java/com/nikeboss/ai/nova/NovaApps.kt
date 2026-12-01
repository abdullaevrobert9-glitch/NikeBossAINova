package com.nikeboss.ai.nova

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.content.res.Configuration
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.Settings
import android.view.KeyEvent
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class CoreReply(
    val text: String,
    val heard: String? = null,
    val action: JSONObject? = null,
    // Позволяет повторить запуск нажатием, если система его не пустила
    val relaunch: Intent? = null
) {
    val type: String get() = action?.optString("type").orEmpty()
}

fun parseCoreReply(json: JSONObject): CoreReply =
    CoreReply(
        text = json.optString("reply"),
        heard = json.optString("heard").ifBlank { null },
        action = json.optJSONObject("action")
    )

/** Выполняет на телефоне то, что решил сервер. */
object NovaApps {

    private class Entry(val label: String, val packageName: String, val info: ResolveInfo)

    fun run(context: Context, reply: CoreReply): CoreReply {
        val action = reply.action ?: return reply

        return try {
            when (reply.type) {
                "open_app" -> openApp(context, reply, action.getString("app"))
                "media" -> media(context, reply, action.getString("command"))
                "volume" -> volume(context, reply, action.getString("direction"))
                "system" -> system(
                    context, reply, action.getString("target"), action.getString("state") == "on"
                )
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

    private fun locked(context: Context): Boolean =
        (context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked

    private fun start(context: Context, intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    // ---------- Приложения ----------

    // Слова в имени пакета, по которым приложение не узнать
    private val common = setOf(
        "android", "app", "apps", "mobile", "client", "messenger", "lite", "main", "release", "prod"
    )

    // Все названия: на экране, на английском, на русском и из имени пакета
    private fun allNames(context: Context, entry: Entry): List<String> {
        val localized = runCatching {
            val application = entry.info.activityInfo.applicationInfo
            val own = entry.info.activityInfo.labelRes
            val id = if (own != 0) own else application.labelRes
            if (id == 0) {
                emptyList()
            } else {
                val other = context.createPackageContext(application.packageName, 0)
                listOf(Locale.ENGLISH, Locale("ru", "RU")).map { locale ->
                    val config = Configuration(other.resources.configuration)
                    config.setLocale(locale)
                    other.createConfigurationContext(config).resources.getString(id)
                }
            }
        }.getOrDefault(emptyList())

        val fromPackage = entry.packageName.split('.')
            .lastOrNull { it.length >= 3 && it !in common }

        return (listOf(entry.label) + localized + listOfNotNull(fromPackage)).distinct()
    }

    private fun installed(context: Context): List<Entry> {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

        return pm.queryIntentActivities(launcher, 0).map {
            Entry(it.loadLabel(pm).toString(), it.activityInfo.packageName, it)
        }
    }

    private fun find(context: Context, name: String): Entry? {
        val apps = installed(context)
        // Сначала быстрый поиск по названиям на экране
        val quick = NovaMatch.best(name, apps) { listOf(it.label) }
        if (quick != null && NovaMatch.score(name, quick.label) >= 95) return quick
        return NovaMatch.best(name, apps) { allNames(context, it) }
    }

    private fun openApp(context: Context, reply: CoreReply, name: String): CoreReply {
        val app = find(context, name)
            ?: return reply.copy(text = "Не нашла приложение «$name»")

        val intent = context.packageManager.getLaunchIntentForPackage(app.packageName)
            ?: return reply.copy(text = "«${app.label}» нельзя запустить")

        if (locked(context)) {
            return reply.copy(text = "Разблокируй телефон и повтори")
        }

        start(context, intent)
        return reply.copy(text = "Открываю «${app.label}»", relaunch = intent)
    }

    // ---------- Музыка и звук ----------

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

        // Если плеер не послушался кнопки, забираем у него звук
        if (command == "pause") {
            val main = Handler(Looper.getMainLooper())
            main.postDelayed({
                if (audio.isMusicActive) {
                    val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .build()
                        )
                        .build()
                    audio.requestAudioFocus(request)
                    main.postDelayed({ audio.abandonAudioFocusRequest(request) }, 1500)
                }
            }, 900)
        }
        return reply
    }

    private fun volume(context: Context, reply: CoreReply, direction: String): CoreReply {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val stream = AudioManager.STREAM_MUSIC
        val show = AudioManager.FLAG_SHOW_UI

        when (direction) {
            "max" -> audio.setStreamVolume(stream, audio.getStreamMaxVolume(stream), show)
            "mute" -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, show)
            else -> {
                val step = if (direction == "up") {
                    AudioManager.ADJUST_RAISE
                } else {
                    AudioManager.ADJUST_LOWER
                }
                repeat(2) { audio.adjustStreamVolume(stream, step, show) }
            }
        }
        return reply.copy(text = "Готово")
    }

    // ---------- Фонарик и переключатели ----------

    private fun system(
        context: Context,
        reply: CoreReply,
        target: String,
        on: Boolean
    ): CoreReply {
        if (target == "flashlight") {
            val cameras = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cameras.cameraIdList.firstOrNull {
                cameras.getCameraCharacteristics(it)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return reply.copy(text = "Фонарик не найден")
            cameras.setTorchMode(id, on)
            return reply.copy(text = if (on) "Фонарик включён" else "Фонарик выключен")
        }

        if (locked(context)) {
            return reply.copy(text = "Разблокируй телефон и повтори")
        }

        // Android не разрешает приложениям самим переключать эти функции
        val modern = Build.VERSION.SDK_INT >= 29
        val (action, title) = when (target) {
            "nfc" -> (if (modern) Settings.Panel.ACTION_NFC else Settings.ACTION_NFC_SETTINGS) to "NFC"
            "wifi" -> (if (modern) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS) to "Wi-Fi"
            "internet" -> (if (modern) Settings.Panel.ACTION_INTERNET_CONNECTIVITY
                else Settings.ACTION_WIRELESS_SETTINGS) to "интернет"
            else -> Settings.ACTION_BLUETOOTH_SETTINGS to "Bluetooth"
        }
        val intent = Intent(action)
        start(context, intent)

        val verb = if (on) "включи" else "выключи"
        return reply.copy(text = "Открыла $title: $verb переключатель", relaunch = intent)
    }

    // ---------- Часы ----------

    private fun alarm(context: Context, reply: CoreReply, hour: Int, minute: Int): CoreReply {
        start(
            context,
            Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "Nova")
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        )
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
        start(
            context,
            Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "Nova")
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        )
        return reply
    }
}
