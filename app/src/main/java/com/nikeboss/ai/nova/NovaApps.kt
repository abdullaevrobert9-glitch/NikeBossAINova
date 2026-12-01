package com.nikeboss.ai.nova

import android.content.Context
import android.content.Intent
import org.json.JSONObject

data class CoreReply(
    val text: String,
    val heard: String? = null,
    val appToOpen: String? = null
)

fun parseCoreReply(json: JSONObject): CoreReply {
    val action = json.optJSONObject("action")
    val app = if (action?.optString("type") == "open_app") {
        action.optString("app").ifBlank { null }
    } else {
        null
    }

    return CoreReply(
        text = json.getString("reply"),
        heard = json.optString("heard").ifBlank { null },
        appToOpen = app
    )
}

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

    fun run(context: Context, reply: CoreReply): CoreReply {
        val name = reply.appToOpen ?: return reply

        return try {
            val label = open(context, name)

            if (label != null) {
                reply.copy(text = "Открываю «$label»")
            } else {
                reply.copy(text = "Не нашла приложение «$name»")
            }
        } catch (e: Exception) {
            reply.copy(text = "Не удалось открыть «$name»: ${e.message}")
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
