package com.nikeboss.ai.nova

import android.Manifest
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter

import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings

import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat

import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.sin

/** Островок у камеры: слушает «Нова», показывает анимацию и выполняет команды. */
class NovaIslandService : Service(), NovaEar.Listener {

    companion object {
        const val ACTION_STOP = "com.nikeboss.ai.nova.STOP_ISLAND"

        var running by mutableStateOf(false)
            private set

        private const val CHANNEL_ID = "nova_island_channel"
        private const val NOTIFICATION_ID = 7101
    }

    private enum class Mode { IDLE, LISTENING, THINKING, REPLY }

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val history = mutableListOf<ChatMessage>()

    private lateinit var windowManager: WindowManager
    private var island: IslandView? = null
    private var params: WindowManager.LayoutParams? = null
    private var resize: ValueAnimator? = null
    private var ear: NovaEar? = null
    private var voice: NovaVoice? = null
    private var relaunch: Intent? = null
    private var watching = false
    private var panel: NovaPanel? = null
    private var lastText = ""

    // Если ответ идёт слишком долго, островок говорит об этом, а не молчит
    private val slow = Runnable { show(Mode.THINKING, "Долго думаю…") }
    private var focus: AudioFocusRequest? = null

    private val collapse = Runnable {
        ear?.muted = false
        show(Mode.IDLE)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // Засыпаем, когда экран выключен, чтобы беречь батарею
    private val power = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateSleep()
        }
    }

    private fun updateSleep() {
        val manager = getSystemService(Context.POWER_SERVICE) as PowerManager
        val settings = NovaSettings(this)
        ear?.sleeping = (!manager.isInteractive && !settings.screenOffListen) ||
            (manager.isPowerSaveMode && settings.eco)
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val allowed = Settings.canDrawOverlays(this) &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

        try {
            startAsForeground()
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!allowed) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (island == null) {
            showIsland()
            panel = NovaPanel(
                this, windowManager,
                onSend = ::typed,
                onMedia = ::panelMedia,
                onMic = {
                    panel?.close()
                    if (ear?.ready == true) ear?.listenNow = true
                }
            )
            voice = NovaVoice(this)
            show(Mode.THINKING, "Загружаюсь")
            ear = NovaEar(applicationContext, this).also { it.start() }
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            ContextCompat.registerReceiver(
                this, power, filter, ContextCompat.RECEIVER_NOT_EXPORTED
            )
            watching = true
            updateSleep()
            running = true
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        main.removeCallbacksAndMessages(null)
        resize?.cancel()
        ear?.stop()
        ear = null
        releaseFocus()
        panel?.close()
        voice?.release()
        if (watching) unregisterReceiver(power)
        watching = false
        io.shutdownNow()
        island?.let { runCatching { windowManager.removeView(it) } }
        island = null
        super.onDestroy()
    }

    // ---------- События слуха (приходят из другого потока) ----------

    override fun onReady() {
        main.post { showFor(Mode.REPLY, "Скажи «Нова»", 2500) }
    }

    override fun onWake() {
        main.post {
            main.removeCallbacks(collapse)
            voice?.stop()
            relaunch = null
            requestFocus()
            show(Mode.LISTENING)
        }
    }

    override fun onNothing() {
        main.post {
            releaseFocus()
            collapse.run()
        }
    }

    override fun onStranger() {
        main.post {
            releaseFocus()
            showFor(Mode.REPLY, "Это не твой голос", 1800)
        }
    }

    override fun onError(message: String) {
        main.post { showFor(Mode.REPLY, message, 5000) }
    }

    override fun onCommand(wav: ByteArray, wake: Boolean) {
        main.post {
            releaseFocus()
            show(Mode.THINKING, "Думаю")
            main.postDelayed(slow, 15000)
            val snapshot = history.toList()

            io.execute {
                val result = runCatching {
                    NovaNet.voice(this, wav, "audio/wav", "nova.wav", snapshot, wake)
                }
                main.post {
                    main.removeCallbacks(slow)
                    if (running) {
                        result.fold(
                            onSuccess = { guarded(it) },
                            onFailure = { say(it.message ?: "Нет связи") }
                        )
                    }
                }
            }
        }
    }

    // Любая ошибка при выполнении команды видна, а не глотается молча
    private fun guarded(reply: CoreReply) {
        try {
            handle(reply)
        } catch (e: Exception) {
            say("Ошибка: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    // Запрос, набранный в панели
    private fun typed(text: String) {
        history.add(ChatMessage("user", text))
        while (history.size > 8) history.removeAt(0)
        val snapshot = history.toList()
        show(Mode.THINKING, "Думаю")
        main.postDelayed(slow, 15000)

        io.execute {
            val result = runCatching { NovaNet.chat(this, snapshot) }
            main.post {
                main.removeCallbacks(slow)
                if (!running) return@post
                result.fold(
                    onSuccess = { guarded(it) },
                    onFailure = { say(it.message ?: "Нет связи") }
                )
            }
        }
    }

    private fun panelMedia(command: String) {
        NovaApps.run(
            this,
            CoreReply("", null, org.json.JSONObject().put("type", "media").put("command", command))
        )
    }

    private fun handle(reply: CoreReply) {
        if (reply.type == "ignore") {
            collapse.run()
            return
        }
        if (reply.type == "listen") {
            ear?.listenNow = true
            return
        }

        val done = NovaApps.run(this, reply)

        done.heard?.let { history.add(ChatMessage("user", it)) }
        lastText = done.text
        history.add(ChatMessage("assistant", done.text))
        while (history.size > 8) history.removeAt(0)

        relaunch = done.relaunch

        // Управление музыкой — молча, чтобы не говорить поверх трека
        if (done.type == "media" || done.type == "volume") {
            showFor(Mode.REPLY, done.text, 2200)
            return
        }

        // Длинный текст не зачитываем: он целиком в панели
        if (done.text.length > 170) {
            panel?.open(done.text)
            say("Составила текст, полная версия на экране", "Полная версия в панели")
            return
        }
        panel?.let { if (it.isOpen) it.setText(done.text) }

        val hint = if (done.relaunch != null) ". Не открылось? Нажми" else ""
        say(done.text, done.text + hint)
    }

    private fun say(text: String, shown: String = text) {
        panel?.let { if (it.isOpen && text.length <= 170) it.setText(text) }
        show(Mode.REPLY, shown)
        ear?.muted = true
        // Страховка, если озвучка не сообщит об окончании
        main.postDelayed(collapse, 8000L + text.length.coerceAtMost(900) * 110L)
        voice?.speak(text) {
            main.removeCallbacks(collapse)
            main.postDelayed(collapse, if (relaunch != null) 3000L else 700L)
        }
    }

    // ---------- Звук ----------

    private fun requestFocus() {
        releaseFocus()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .build()
        (getSystemService(Context.AUDIO_SERVICE) as AudioManager).requestAudioFocus(request)
        focus = request
    }

    private fun releaseFocus() {
        focus?.let {
            (getSystemService(Context.AUDIO_SERVICE) as AudioManager).abandonAudioFocusRequest(it)
        }
        focus = null
    }

    // ---------- Островок ----------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showIsland() {
        val view = IslandView(this)
        val layout = WindowManager.LayoutParams(
            dp(104),
            dp(30),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        layout.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        layout.y = dp(2) // сразу под строкой состояния, у камеры

        view.setOnClickListener { tapped(view.mode) }

        view.setOnLongClickListener {
            packageManager.getLaunchIntentForPackage(packageName)?.let {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                startActivity(it)
            }
            true
        }

        try {
            windowManager.addView(view, layout)
            island = view
            params = layout
        } catch (e: Exception) {
            stopSelf()
        }
    }

    private fun tapped(mode: Mode) {
        when (mode) {
            Mode.IDLE -> {
                panel?.open(lastText.ifEmpty { "Спроси что-нибудь, выбери подсказку или управляй музыкой." })
            }
            Mode.REPLY -> {
                relaunch?.let { runCatching { startActivity(it) } }
                if (relaunch == null && lastText.length > 40) panel?.open(lastText)
                relaunch = null
                voice?.stop()
                collapse.run()
            }
            else -> {}
        }
    }

    private fun showFor(mode: Mode, text: String, millis: Long) {
        show(mode, text)
        ear?.muted = true
        main.postDelayed(collapse, millis)
    }

    private fun show(mode: Mode, text: String = "") {
        main.removeCallbacks(collapse)
        val view = island ?: return
        val layout = params ?: return

        view.mode = mode
        view.message = text
        view.invalidate()

        val (width, height) = when (mode) {
            Mode.IDLE -> 104 to 30
            Mode.LISTENING -> 260 to 58
            Mode.THINKING -> 210 to 46
            Mode.REPLY -> 320 to 70
        }

        val fromWidth = layout.width
        val fromHeight = layout.height
        val toWidth = dp(width)
        val toHeight = dp(height)

        resize?.cancel()
        resize = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 380
            interpolator = OvershootInterpolator(1.2f)
            addUpdateListener {
                val f = it.animatedValue as Float
                layout.width = (fromWidth + (toWidth - fromWidth) * f).toInt()
                layout.height = (fromHeight + (toHeight - fromHeight) * f).toInt()
                if (view.isAttachedToWindow) windowManager.updateViewLayout(view, layout)
            }
            start()
        }
    }

    private inner class IslandView(context: Context) : View(context) {

        var mode = Mode.IDLE
        var message = ""

        private val d = resources.displayMetrics.density
        private val violet = Color.rgb(182, 92, 255)
        private val aqua = Color.rgb(32, 221, 245)
        private val pink = Color.rgb(255, 78, 154)
        private val mint = Color.rgb(69, 230, 176)

        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
        }
        private val box = RectF()

        override fun onDraw(canvas: Canvas) {
            val t = SystemClock.uptimeMillis() / 1000f
            val w = width.toFloat()
            val h = height.toFloat()
            val radius = h / 2f

            val (first, second) = when (mode) {
                Mode.IDLE -> violet to aqua
                Mode.LISTENING -> pink to violet
                Mode.THINKING -> aqua to mint
                Mode.REPLY -> mint to aqua
            }

            // Чёрная капсула с цветной обводкой
            val stroke = 1.5f * d
            box.set(stroke, stroke, w - stroke, h - stroke)
            fill.shader = null
            fill.style = Paint.Style.FILL
            fill.color = Color.rgb(6, 6, 12)
            canvas.drawRoundRect(box, radius, radius, fill)
            fill.style = Paint.Style.STROKE
            fill.strokeWidth = stroke
            fill.shader = LinearGradient(
                w * (0.5f + 0.5f * sin(t)), 0f, w * (0.5f - 0.5f * sin(t)), h,
                first, second, Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(box, radius, radius, fill)
            fill.shader = null
            fill.style = Paint.Style.FILL

            when (mode) {
                Mode.IDLE -> {
                    fill.color = mint
                    canvas.drawCircle(h * 0.6f, h / 2f, 3.5f * d, fill)
                    label(canvas, "NOVA", h * 1.05f, 11f)
                }

                Mode.LISTENING -> {
                    val loud = ear?.level ?: 0f
                    val count = 18
                    val start = h * 0.55f
                    val step = (w * 0.58f) / count
                    line.strokeWidth = 3f * d
                    for (i in 0 until count) {
                        val envelope = sin((i + 0.5f) / count * 3.14159f)
                        val wave = abs(sin(t * 9f + i * 0.7f))
                        val half = (2f * d) + h * 0.33f * envelope * wave * (0.2f + loud)
                            .coerceAtMost(1f)
                        line.color = if (i % 2 == 0) first else aqua
                        val x = start + step * i
                        canvas.drawLine(x, h / 2f - half, x, h / 2f + half, line)
                    }
                    label(canvas, "Слушаю", w * 0.69f, 13f)
                }

                Mode.THINKING -> {
                    for (i in 0..2) {
                        val jump = abs(sin(t * 5f - i * 0.7f))
                        fill.color = if (i == 1) violet else aqua
                        canvas.drawCircle(
                            h * 0.65f + i * 13f * d, h / 2f + 4f * d - jump * 8f * d,
                            3.5f * d, fill
                        )
                    }
                    label(canvas, message.ifEmpty { "Думаю" }, h * 0.65f + 42f * d, 13f)
                }

                Mode.REPLY -> {
                    line.strokeWidth = 3f * d
                    for (i in 0..3) {
                        val half = (3f + 9f * abs(sin(t * 6f + i))) * d
                        line.color = if (i % 2 == 0) mint else aqua
                        val x = 22f * d + i * 7f * d
                        canvas.drawLine(x, h / 2f - half, x, h / 2f + half, line)
                    }
                    paragraph(canvas, 58f * d)
                }
            }

            // В покое не перерисовываем вовсе, в работе около 30 кадров в секунду
            if (mode != Mode.IDLE) postInvalidateDelayed(33)
        }

        private fun label(canvas: Canvas, value: String, x: Float, size: Float) {
            text.textSize = size * d
            val y = height / 2f - (text.ascent() + text.descent()) / 2f
            canvas.drawText(value, x, y, text)
        }

        private fun paragraph(canvas: Canvas, left: Float) {
            val available = (width - left - 16f * d).toInt()
            if (available <= 0 || message.isEmpty()) return

            text.textSize = 13f * d
            val block = StaticLayout.Builder
                .obtain(message, 0, message.length, text, available)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setMaxLines(2)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()

            canvas.save()
            canvas.translate(left, (height - block.height) / 2f)
            block.draw(canvas)
            canvas.restore()
        }
    }

    // ---------- Уведомление ----------

    private fun startAsForeground() {
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, NovaIslandService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Nova слушает своё имя")
            .setContentText("Скажи «Нова…»")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null as Icon?, "Выключить", stop).build())
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else if (Build.VERSION.SDK_INT >= 30) {
            startForeground(
                NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID, "Nova Island", NotificationManager.IMPORTANCE_LOW
        )
        channel.description = "Работа островка Nova"
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}
