
package com.nikeboss.ai.nova

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import android.view.View

class NovaIslandService : Service() {

    companion object {
        const val ACTION_STOP =
            "com.nikeboss.ai.nova.STOP_ISLAND"

        const val ACTION_START =
            "com.nikeboss.ai.nova.START_ISLAND"

        private const val CHANNEL_ID = "nova_island_channel"
        private const val NOTIFICATION_ID = 7101
    }

    private lateinit var windowManager: WindowManager
    private var islandView: LinearLayout? = null
    private var waveView: WaveView? = null

    override fun onCreate() {
        super.onCreate()

        windowManager =
            getSystemService(Context.WINDOW_SERVICE) as WindowManager

        createNotificationChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        if (intent?.action == ACTION_STOP) {
            stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !Settings.canDrawOverlays(this)
        ) {
            stopSelf()
            return START_NOT_STICKY
        }

        startAsForeground()

        if (islandView == null) {
            showIsland()
        }

        return START_STICKY
    }

    private fun startAsForeground() {
        val openIntent =
            packageManager.getLaunchIntentForPackage(packageName)

        val pendingIntent = openIntent?.let {
            PendingIntent.getActivity(
                this,
                0,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
            )
        }

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("NikeBoss AI · Nova")
            .setContentText("Nova Island активен")
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Nova Island",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Работа плавающего островка Nova"
            }

            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private fun showIsland() {
        val density = resources.displayMetrics.density

        fun dp(value: Int): Int = (value * density).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))

            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(32).toFloat()
                setColor(Color.rgb(17, 15, 32))
                setStroke(dp(1), Color.rgb(125, 65, 190))
            }

            elevation = dp(12).toFloat()
        }

        val wave = WaveView(this)
        waveView = wave

        container.addView(
            wave,
            LinearLayout.LayoutParams(dp(42), dp(30))
        )

        val label = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, 0, 0)
        }

        val title = TextView(this).apply {
            text = "NOVA"
            textSize = 13f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        }

        val subtitle = TextView(this).apply {
            text = "Готова к команде"
            textSize = 9f
            setTextColor(Color.rgb(177, 139, 230))
        }

        label.addView(title)
        label.addView(subtitle)

        container.addView(
            label,
            LinearLayout.LayoutParams(0, dp(36), 1f)
        )

        container.setOnClickListener {
            val launchIntent =
                packageManager.getLaunchIntentForPackage(packageName)

            launchIntent?.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )

            if (launchIntent != null) {
                startActivity(launchIntent)
            }
        }

        val params = WindowManager.LayoutParams(
            dp(205),
            dp(58),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(28)
        }

        try {
            windowManager.addView(container, params)
            islandView = container
            wave.startAnimation()
        } catch (_: SecurityException) {
            stopSelf()
        } catch (_: WindowManager.BadTokenException) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        waveView?.stopAnimation()
        waveView = null

        islandView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
                // View already detached
            }
        }

        islandView = null
        stopForeground(true)

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private class WaveView(context: Context) : View(context) {

        private val density =
            resources.displayMetrics.density

        private val paint = android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG
        ).apply {
            color = Color.rgb(190, 110, 255)
            strokeWidth = 3.5f * density
            strokeCap = android.graphics.Paint.Cap.ROUND
        }

        private var phase = 0f
        private var animator: ValueAnimator? = null

        fun startAnimation() {
            stopAnimation()

            animator = ValueAnimator.ofFloat(0f, 6.28f).apply {
                duration = 1400
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()

                addUpdateListener {
                    phase = it.animatedValue as Float
                    invalidate()
                }

                start()
            }
        }

        fun stopAnimation() {
            animator?.cancel()
            animator = null
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)

            val count = 9
            val centerY = height / 2f
            val spacing = width / (count + 1f)

            for (i in 0 until count) {
                val x = spacing * (i + 1)

                val wave = kotlin.math.sin(phase + i * 0.75f)

                val amplitude =
                    (5f + 6f * wave).coerceAtLeast(2f) * density

                canvas.drawLine(
                    x,
                    centerY - amplitude,
                    x,
                    centerY + amplitude,
                    paint
                )
            }
        }
    }
}
