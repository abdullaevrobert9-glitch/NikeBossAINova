package com.nikeboss.ai.nova

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.StorageService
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
        fun onCommand(wav: ByteArray)
        fun onNothing()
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
    @Volatile private var running = true

    fun start() {
        StorageService.unpack(
            context, "model-ru", "model",
            { model: Model ->
                if (running) {
                    thread(name = "nova-ear") { loop(model) }
                } else {
                    model.close()
                }
            },
            { error -> listener.onError("Модель не загрузилась: ${error.message}") }
        )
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
        record.startRecording()
        return record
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

            while (running) {
                if (appRecording) {
                    record?.release()
                    record = null
                    capturing = false
                    recent.clear()
                    Thread.sleep(100)
                    continue
                }

                val mic = record ?: openMic().also { record = it }
                if (mic == null) {
                    Thread.sleep(500)
                    continue
                }

                val count = mic.read(chunk, 0, chunk.size)
                if (count <= 0) {
                    mic.release()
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
                if (muted && !listenNow) {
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

                    val json = if (wake.acceptWaveForm(data, count)) {
                        JSONObject(wake.result).optString("text")
                    } else {
                        JSONObject(wake.partialResult).optString("partial")
                    }

                    if (json.split(" ").contains("нова")) {
                        capturing = true
                        manual = false
                        command.clear()
                        command.addAll(recent)
                        recent.clear()
                        voiced = 0
                        silent = 0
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
                        } else {
                            muted = true
                            listener.onCommand(toWav(command))
                        }
                        command.clear()
                    }
                }
            }
        } catch (e: Exception) {
            if (running) listener.onError("Микрофон: ${e.message}")
        } finally {
            ready = false
            record?.release()
            recognizer?.close()
            model.close()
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
