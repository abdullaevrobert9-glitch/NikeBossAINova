package com.nikeboss.ai.nova

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.SpeakerModel
import org.vosk.android.StorageService
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.sqrt

/** Модели распознавания загружаются один раз на всё приложение. */
object NovaModels {
    private var speech: Model? = null
    private var speaker: SpeakerModel? = null

    // Вызывать не из главного потока
    @Synchronized
    fun speech(context: Context): Model =
        speech ?: Model(StorageService.sync(context, "model-ru", "model")).also { speech = it }

    @Synchronized
    fun speaker(context: Context): SpeakerModel =
        speaker ?: SpeakerModel(StorageService.sync(context, "model-spk", "model-spk"))
            .also { speaker = it }
}

/** Узнаёт хозяина по голосу. Это фильтр от посторонних, а не защита. */
object NovaVoiceId {

    private const val RATE = 16000

    // «Отпечаток» голоса; null, если речи слишком мало
    fun vector(context: Context, chunks: List<ShortArray>): FloatArray? {
        val recognizer = Recognizer(NovaModels.speech(context), RATE.toFloat())
        recognizer.setSpeakerModel(NovaModels.speaker(context))
        val total = mutableListOf<Pair<FloatArray, Int>>()

        fun collect(text: String) {
            val json = JSONObject(text)
            val values = json.optJSONArray("spk") ?: return
            val frames = json.optInt("spk_frames", 0)
            if (frames < 50) return
            total.add(FloatArray(values.length()) { values.getDouble(it).toFloat() } to frames)
        }

        try {
            for (chunk in chunks) {
                if (recognizer.acceptWaveForm(chunk, chunk.size)) collect(recognizer.result)
            }
            collect(recognizer.finalResult)
        } finally {
            recognizer.close()
        }

        if (total.isEmpty()) return null
        val sum = FloatArray(total[0].first.size)
        val weight = total.sumOf { it.second }
        total.forEach { (values, frames) ->
            for (i in sum.indices) sum[i] += values[i] * frames / weight
        }
        return sum
    }

    // Косинусное расстояние: 0 означает «тот же голос»
    fun distance(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 2f
        var dot = 0.0
        var first = 0.0
        var second = 0.0
        for (i in a.indices) {
            dot += (a[i] * b[i]).toDouble()
            first += (a[i] * a[i]).toDouble()
            second += (b[i] * b[i]).toDouble()
        }
        if (first == 0.0 || second == 0.0) return 2f
        return (1.0 - dot / (sqrt(first) * sqrt(second))).toFloat()
    }

    /** Запись образца: три фразы по 5 секунд. Нужно разрешение на микрофон. */
    @SuppressLint("MissingPermission")
    fun enroll(context: Context, progress: (String) -> Unit, done: (Boolean, String) -> Unit) {
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        val phrases = listOf(
            "Нова, открой мне настройки и скажи, который сейчас час",
            "Нова, включи следующую песню и сделай звук погромче",
            "Нова, поставь будильник на семь тридцать утра"
        )

        thread {
            var record: AudioRecord? = null
            NovaEar.appRecording = true
            try {
                main.post { progress("Загружаю модель...") }
                NovaModels.speaker(app)
                val vectors = mutableListOf<FloatArray>()

                phrases.forEachIndexed { index, phrase ->
                    main.post { progress("${index + 1} из 3. Прочитай вслух:\n«$phrase»") }
                    Thread.sleep(1500)

                    val minimum = AudioRecord.getMinBufferSize(
                        RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                    )
                    val mic = AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                        max(minimum, 16000)
                    )
                    record = mic
                    mic.startRecording()
                    val chunks = mutableListOf<ShortArray>()
                    val buffer = ShortArray(1600)
                    while (chunks.size < 55) {
                        val count = mic.read(buffer, 0, buffer.size)
                        if (count <= 0) error("микрофон не отвечает")
                        chunks.add(buffer.copyOf(count))
                    }
                    mic.release()
                    record = null
                    vector(app, chunks)?.let { vectors.add(it) }
                }

                if (vectors.size < 2) error("мало речи, попробуй в тихом месте")

                val average = FloatArray(vectors[0].size) { i ->
                    vectors.map { it[i] }.average().toFloat()
                }
                NovaSettings(app).ownerVector = average
                main.post { done(true, "Голос запомнен") }
            } catch (e: Exception) {
                main.post { done(false, "Не получилось: ${e.message}") }
            } finally {
                record?.release()
                NovaEar.appRecording = false
            }
        }
    }
}
