package com.nikeboss.ai.nova

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Слушает имя «Нова» прямо на телефоне. Звук уходит на сервер
 * только после того, как имя услышано (или нажат островок).
 */
class NovaEar(private val context: Context, private val listener: Listener) {

    interface Listener {
        fun onReady()
        fun onWake()
        fun onCommand(wav: ByteArray, wake: Boolean)
        fun onNothing()
        fun onStranger()
        fun onError(message: String)
    }

    companion object {
        // Приложение само пишет звук: островок временно отпускает микрофон
        @Volatile
        var appRecording = false

        private const val RATE = 16000
        private const val CHUNK = 1600 // 0.1 секунды
        private const val GRAMMAR =
            "[\"нова\", \"новая\", \"новый\", \"новое\", \"снова\", \"[unk]\"]"
    }

    @Volatile var level = 0f
    @Volatile var muted = false
    @Volatile var listenNow = false
    @Volatile var ready = false
    // Сон: экран выключен или энергосбережение
    @Volatile var sleeping = false
    private var suppressor: NoiseSuppressor? = null
    @Volatile private var running = true

    fun start() {
        thread(name = "nova-ear") {
            try {
                loop(NovaModels.speech(context))
            } catch (e: Exception) {
                if (running) listener.onError("Модель не загрузилась: ${e.message}")
            }
        }
    }

    fun stop() {
        running = false
    }

    @SuppressLint("MissingPermission")
    private fun openMic(): AudioRecord? {
        val minimum = AudioRecord.getMinBufferSize(
            RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            max(minimum, CHUNK * 8)
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return null
        }
        if (NoiseSuppressor.isAvailable()) {
            suppressor = runCatching {
                NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true }
            }.getOrNull()
        }
        record.startRecording()
        return record
    }

    private fun closeMic(record: AudioRecord?) {
        suppressor?.release()
        suppressor = null
        record?.release()
    }

    // Голос не совпал с хозяином (если проверка включена)
    private fun stranger(chunks: List<ShortArray>): Boolean {
        val settings = NovaSettings(context)
        if (!settings.ownerOnly) return false
        val owner = settings.ownerVector ?: return false
        return runCatching {
            val voice = NovaVoiceId.vector(context, chunks) ?: return false
            NovaVoiceId.distance(owner, voice) > settings.tolerance
        }.getOrDefault(false)
    }

    private fun loop(model: Model) {
        var record: AudioRecord? = null
        var recognizer: Recognizer? = null

        try {
            val wake = Recognizer(model, RATE.toFloat(), GRAMMAR)
            recognizer = wake
            ready = true
            listener.onReady()

            val chunk = ShortArray(CHUNK)
            val recent = ArrayDeque<ShortArray>()
            val command = mutableListOf<ShortArray>()
            var capturing = false
            var manual = false
            var noise = 200.0
            var voiced = 0
            var silent = 0
            var gate = 0 // сколько ещё кусков отдавать распознавателю

            while (running) {
                if (appRecording || (sleeping && !listenNow && !capturing)) {
                    closeMic(record)
                    record = null
                    capturing = false
                    recent.clear()
                    gate = 0
                    Thread.sleep(if (appRecording) 100 else 300)
                    continue
                }

                val mic = record ?: openMic().also { record = it }
                if (mic == null) {
                    Thread.sleep(500)
                    continue
                }

                val count = mic.read(chunk, 0, chunk.size)
                if (count <= 0) {
                    closeMic(mic)
                    record = null
                    Thread.sleep(300)
                    continue
                }

                val data = chunk.copyOf(count)
                var sum = 0.0
                for (sample in data) sum += sample.toDouble() * sample
                val rms = sqrt(sum / count)
                level = (rms / 5000.0).coerceIn(0.0, 1.0).toFloat()

                // Пока Nova отвечает, она не слушает саму себя
                if ((muted || (NovaVoice.speaking && !capturing)) && !listenNow) {
                    capturing = false
                    recent.clear()
                    wake.reset()
                    continue
                }

                if (listenNow) {
                    listenNow = false
                    muted = false
                    capturing = true
                    manual = true
                    command.clear()
                    recent.clear()
                    voiced = 0
                    silent = 0
                    listener.onWake()
                }

                if (!capturing) {
                    recent.addLast(data)
                    while (recent.size > 25) recent.removeFirst()

                    // Подстраиваемся под фоновый шум
                    noise += (rms - noise) * if (rms < noise * 2) 0.05 else 0.003

                    // Экономия батареи: в тишине распознавание не работает
                    val opening = gate == 0
                    if (rms > max(noise * 1.5, 220.0)) gate = 15
                    if (gate == 0) continue
                    gate--

                    var found = false
                    // Когда звук появился, добавляем и то, что было прямо перед ним
                    val feed = if (opening) recent.takeLast(5) else listOf(data)
                    for (part in feed) {
                        val words = if (wake.acceptWaveForm(part, part.size)) {
                            JSONObject(wake.result).optString("text")
                        } else {
                            JSONObject(wake.partialResult).optString("partial")
                        }
                        if (words.split(" ").contains("нова")) found = true
                    }
                    if (gate == 0) wake.reset()

                    if (found) {
                        capturing = true
                        manual = false
                        command.clear()
                        command.addAll(recent)
                        recent.clear()
                        voiced = 0
                        silent = 0
                        gate = 0
                        wake.reset()
                        listener.onWake()
                    }
                } else {
                    command.add(data)

                    if (rms > max(noise * 2.5, 500.0)) {
                        voiced++
                        silent = 0
                    } else {
                        silent++
                    }

                    val spoke = voiced >= 3
                    val total = command.size
                    val finished = (spoke && silent >= 13) ||
                        (!spoke && silent >= 40) ||
                        total >= 120

                    if (finished) {
                        capturing = false
                        if (manual && !spoke) {
                            listener.onNothing()
                        } else if (!manual && stranger(command)) {
                            listener.onStranger()
                        } else {
                            muted = true
                            listener.onCommand(toWav(command), !manual)
                        }
                        command.clear()
                    }
                }
            }
        } catch (e: Exception) {
            if (running) listener.onError("Микрофон: ${e.message}")
        } finally {
            ready = false
            closeMic(record)
            recognizer?.close()
        }
    }

    private fun toWav(chunks: List<ShortArray>): ByteArray {
        val bytes = chunks.sumOf { it.size } * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)

        header.put("RIFF".toByteArray())
        header.putInt(36 + bytes)
        header.put("WAVEfmt ".toByteArray())
        header.putInt(16)
        header.putShort(1.toShort())
        header.putShort(1.toShort())
        header.putInt(RATE)
        header.putInt(RATE * 2)
        header.putShort(2.toShort())
        header.putShort(16.toShort())
        header.put("data".toByteArray())
        header.putInt(bytes)

        val output = ByteArrayOutputStream(44 + bytes)
        output.write(header.array())
        chunks.forEach { chunk ->
            val buffer = ByteBuffer.allocate(chunk.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            chunk.forEach { buffer.putShort(it) }
            output.write(buffer.array())
        }
        return output.toByteArray()
    }
}
