package com.nikeboss.ai.nova

import android.content.Context

class NovaSettings(context: Context) {

    companion object {
        const val DEFAULT_VOICE = "server:ru_RU-irina-medium"
    }

    private val prefs = context.applicationContext.getSharedPreferences("nova", Context.MODE_PRIVATE)

    private fun flag(key: String, default: Boolean) = prefs.getBoolean(key, default)
    private fun save(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()

    var deep: Boolean
        get() = flag("deep", false)
        set(value) = save("deep", value)

    var web: Boolean
        get() = flag("web", true)
        set(value) = save("web", value)

    var noiseFilter: Boolean
        get() = flag("noise", true)
        set(value) = save("noise", value)

    var ownerOnly: Boolean
        get() = flag("owner", false)
        set(value) = save("owner", value)

    var screenOffListen: Boolean
        get() = flag("screenOff", false)
        set(value) = save("screenOff", value)

    var eco: Boolean
        get() = flag("eco", false)
        set(value) = save("eco", value)

    var voice: String
        get() = prefs.getString("voice", DEFAULT_VOICE) ?: DEFAULT_VOICE
        set(value) = prefs.edit().putString("voice", value).apply()

    var speed: Float
        get() = prefs.getFloat("speed", 1f)
        set(value) = prefs.edit().putFloat("speed", value).apply()

    // Чем больше число, тем мягче проверка голоса
    var tolerance: Float
        get() = prefs.getFloat("tolerance", 0.6f)
        set(value) = prefs.edit().putFloat("tolerance", value).apply()

    var ownerVector: FloatArray?
        get() = prefs.getString("ownerVector", null)
            ?.split(",")?.mapNotNull { it.toFloatOrNull() }?.toFloatArray()
        set(value) = prefs.edit().putString("ownerVector", value?.joinToString(",")).apply()
}
