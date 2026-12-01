package com.nikeboss.ai.nova

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Все запросы к серверу. Вызывать не из главного потока. */
object NovaNet {

    private const val SERVER = "https://nikeboss-ai.duckdns.org"
    private const val NO_INTERNET = "Нет интернета. Проверь подключение."

    fun online(context: Context): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork ?: return false
        val abilities = manager.getNetworkCapabilities(network) ?: return false
        return abilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            abilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun now(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm, EEEE, 'UTC'Z", Locale("ru", "RU")).format(Date())

    private fun history(messages: List<ChatMessage>): JSONArray {
        val array = JSONArray()
        messages.takeLast(15).forEach {
            array.put(JSONObject().put("role", it.role).put("content", it.content.take(11000)))
        }
        return array
    }

    fun chat(context: Context, messages: List<ChatMessage>): CoreReply {
        val settings = NovaSettings(context)
        val body = JSONObject()
            .put("messages", history(messages))
            .put("deep", settings.deep)
            .put("web", settings.web)
            .put("now", now())

        return parseCoreReply(
            post(context, "/api/chat", "application/json; charset=utf-8",
                body.toString().toByteArray(Charsets.UTF_8))
        )
    }

    fun voice(
        context: Context,
        audio: ByteArray,
        mime: String,
        fileName: String,
        messages: List<ChatMessage>,
        wake: Boolean
    ): CoreReply {
        val settings = NovaSettings(context)
        val boundary = "NovaBoundary${System.currentTimeMillis()}"
        val output = ByteArrayOutputStream()

        fun write(text: String) {
            output.write(text.toByteArray(Charsets.UTF_8))
        }

        fun field(name: String, value: String) {
            write("--$boundary\r\n")
            write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
            write("$value\r\n")
        }

        field("messages", history(messages).toString())
        field("deep", settings.deep.toString())
        field("web", settings.web.toString())
        field("wake", wake.toString())
        field("strict", settings.noiseFilter.toString())
        field("now", now())

        write("--$boundary\r\n")
        write("Content-Disposition: form-data; name=\"audio\"; filename=\"$fileName\"\r\n")
        write("Content-Type: $mime\r\n\r\n")
        output.write(audio)
        write("\r\n--$boundary--\r\n")

        return parseCoreReply(
            post(context, "/api/voice", "multipart/form-data; boundary=$boundary",
                output.toByteArray())
        )
    }

    // Нейросетевой голос с сервера
    fun speech(context: Context, text: String, voice: String): ByteArray {
        val body = JSONObject().put("tts", text.take(700)).put("voice", voice)
        val json = post(context, "/api/chat", "application/json; charset=utf-8",
            body.toString().toByteArray(Charsets.UTF_8))
        return Base64.decode(json.getString("audio"), Base64.DEFAULT)
    }

    private fun post(context: Context, path: String, type: String, body: ByteArray): JSONObject {
        if (!online(context)) error(NO_INTERNET)

        var connection: HttpURLConnection? = null
        try {
            val open = URL(SERVER + path).openConnection() as HttpURLConnection
            connection = open
            open.requestMethod = "POST"
            open.connectTimeout = 12000
            open.readTimeout = 130000
            open.doOutput = true
            open.setRequestProperty("Content-Type", type)
            open.setRequestProperty("Authorization", "Bearer ${BuildConfig.NOVA_API_TOKEN}")
            open.setFixedLengthStreamingMode(body.size)
            open.outputStream.use { it.write(body) }

            val code = open.responseCode
            if (code == 422) error("Не расслышала. Повтори, пожалуйста.")
            if (code == 502 || code == 504) error("Нейросеть сейчас не отвечает. Попробуй чуть позже.")
            if (code !in 200..299) error("Ошибка сервера $code")

            return JSONObject(open.inputStream.bufferedReader().use { it.readText() })
        } catch (e: IOException) {
            error(if (online(context)) "Нет связи с сервером Nova." else NO_INTERNET)
        } finally {
            connection?.disconnect()
        }
    }
}
