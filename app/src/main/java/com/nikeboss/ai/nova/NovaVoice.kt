package com.nikeboss.ai.nova

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/** Озвучка: нейросетевой голос с сервера, а если он недоступен, системный. */
class NovaVoice(context: Context) : TextToSpeech.OnInitListener {

    companion object {
        // До какого момента Nova говорит: в это время она не слушает своё имя
        @Volatile
        var speakingUntil = 0L

        val speaking: Boolean
            get() = SystemClock.elapsedRealtime() < speakingUntil
    }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var player: MediaPlayer? = null
    private var ready = false
    private var ticket = 0
    private var finished: (() -> Unit)? = null
    private val tts = TextToSpeech(app, this)

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        ready = true
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}

            override fun onDone(utteranceId: String?) {
                main.post { complete(utteranceId) }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                main.post { complete(utteranceId) }
            }
        })
    }

    // Русские голоса, установленные на телефоне
    fun systemVoices(): List<String> =
        runCatching {
            tts.voices.orEmpty()
                .filter { it.locale.language == "ru" }
                .map { it.name }
                .sorted()
        }.getOrDefault(emptyList())

    fun speak(text: String, done: () -> Unit = {}) {
        stop()
        if (text.isBlank()) {
            done()
            return
        }
        finished = done
        speakingUntil = SystemClock.elapsedRealtime() +
            8000L + text.length.coerceAtMost(900) * 110L
        val current = ticket
        val choice = NovaSettings(app).voice

        if (choice.startsWith("server:") && NovaNet.online(app)) {
            io.execute {
                val audio = runCatching {
                    NovaNet.speech(app, text, choice.removePrefix("server:"))
                }.getOrNull()
                main.post {
                    if (current == ticket) {
                        if (audio == null || !play(audio, current)) system(text, current)
                    }
                }
            }
        } else {
            system(text, current)
        }
    }

    private fun play(audio: ByteArray, current: Int): Boolean =
        runCatching {
            val file = File(app.cacheDir, "nova_reply.wav")
            file.writeBytes(audio)
            val media = MediaPlayer()
            player = media
            media.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            media.setDataSource(file.absolutePath)
            media.setOnCompletionListener { complete(current.toString()) }
            media.prepare()
            media.playbackParams = media.playbackParams.setSpeed(NovaSettings(app).speed)
            media.start()
        }.isSuccess

    private fun system(text: String, current: Int) {
        if (!ready) {
            complete(current.toString())
            return
        }
        val settings = NovaSettings(app)
        tts.language = Locale("ru", "RU")
        if (settings.voice.startsWith("system:")) {
            val name = settings.voice.removePrefix("system:")
            runCatching { tts.voices }.getOrNull()
                ?.firstOrNull { it.name == name }
                ?.let { tts.voice = it }
        }
        tts.setSpeechRate(settings.speed)
        val result = tts.speak(text.take(900), TextToSpeech.QUEUE_FLUSH, null, current.toString())
        if (result != TextToSpeech.SUCCESS) complete(current.toString())
    }

    private fun complete(id: String?) {
        if (id != ticket.toString()) return
        speakingUntil = 0L
        val callback = finished
        finished = null
        callback?.invoke()
    }

    fun stop() {
        ticket++
        finished = null
        speakingUntil = 0L
        runCatching { player?.release() }
        player = null
        if (ready) tts.stop()
    }

    fun release() {
        stop()
        tts.shutdown()
        io.shutdownNow()
    }
}
