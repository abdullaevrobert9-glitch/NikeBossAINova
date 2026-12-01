package com.nikeboss.ai.nova

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

object NovaNet {

    // Отправляет голосовую команду из островка. Вызывать не из главного потока.
    fun voice(wav: ByteArray, messages: List<ChatMessage>): CoreReply {
        val boundary = "NovaBoundary${System.currentTimeMillis()}"

        val history = JSONArray()
        messages.takeLast(8).forEach {
            history.put(JSONObject().put("role", it.role).put("content", it.content))
        }

        val output = ByteArrayOutputStream()
        fun write(text: String) = output.write(text.toByteArray(Charsets.UTF_8))

        write("--$boundary\r\n")
        write("Content-Disposition: form-data; name=\"messages\"\r\n\r\n")
        write("$history\r\n")
        write("--$boundary\r\n")
        write("Content-Disposition: form-data; name=\"audio\"; filename=\"nova.wav\"\r\n")
        write("Content-Type: audio/wav\r\n\r\n")
        output.write(wav)
        write("\r\n--$boundary--\r\n")

        val body = output.toByteArray()
        val connection = URL("https://nikeboss-ai.duckdns.org/api/voice")
            .openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15000
            connection.readTimeout = 90000
            connection.doOutput = true
            connection.setRequestProperty(
                "Content-Type", "multipart/form-data; boundary=$boundary"
            )
            connection.setRequestProperty(
                "Authorization", "Bearer ${BuildConfig.NOVA_API_TOKEN}"
            )
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }

            val code = connection.responseCode
            if (code == 422) error("Не расслышала")
            if (code !in 200..299) error("Ошибка сервера $code")

            val text = connection.inputStream.bufferedReader().use { it.readText() }
            return parseCoreReply(JSONObject(text))
        } finally {
            connection.disconnect()
        }
    }
}
