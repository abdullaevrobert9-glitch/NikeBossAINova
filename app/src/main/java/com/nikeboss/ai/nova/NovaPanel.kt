package com.nikeboss.ai.nova

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Панель Nova под островком: полный текст с прокруткой, управление музыкой,
 * подсказки и строка ввода. Занимает чуть меньше четверти экрана.
 */
class NovaPanel(
    private val context: Context,
    private val windows: WindowManager,
    private val onSend: (String) -> Unit,
    private val onMedia: (String) -> Unit,
    private val onMic: () -> Unit
) {

    private var root: LinearLayout? = null
    private var body: TextView? = null
    private var scroll: ScrollView? = null
    private var input: EditText? = null

    val isOpen: Boolean get() = root != null

    private val d = context.resources.displayMetrics.density
    private fun dp(value: Int) = (value * d).toInt()

    private fun round(fill: Int, radius: Int, stroke: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            if (stroke != 0) setStroke(dp(1), stroke)
        }

    private fun button(label: String, size: Float = 18f, click: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = size
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = round(Color.argb(40, 255, 255, 255), 18)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            setOnClickListener { click() }
        }

    fun open(text: String) {
        if (root != null) {
            setText(text)
            return
        }

        val metrics = context.resources.displayMetrics
        val view = object : LinearLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    close()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }

            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (event.action == MotionEvent.ACTION_OUTSIDE) close()
                return super.onTouchEvent(event)
            }
        }
        view.orientation = LinearLayout.VERTICAL
        view.background = round(Color.rgb(10, 10, 20), 24, Color.rgb(182, 92, 255))
        view.setPadding(dp(12), dp(10), dp(12), dp(10))

        // Управление музыкой
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(button("⏮") { onMedia("previous") })
        top.addView(button("⏯") { onMedia("pause") }, margin())
        top.addView(button("⏭") { onMedia("next") }, margin())
        top.addView(View0(context), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(button("🎤") { onMic() }, margin())
        top.addView(button("✕") { close() }, margin())
        view.addView(top)

        // Текст и подсказки
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val message = TextView(context).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            setLineSpacing(0f, 1.15f)
            setTextIsSelectable(true)
        }
        content.addView(message)

        val chips = LinearLayout(context)
        chips.addView(button("Открыть приложение", 13f) { prefill("Открой ") })
        chips.addView(button("Найти в интернете", 13f) { prefill("Найди в интернете ") }, margin())
        chips.addView(button("Время", 13f) { send("Который час?") }, margin())
        val chipScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        }
        content.addView(chipScroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val scrollView = ScrollView(context).apply { addView(content) }
        view.addView(scrollView, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = dp(6)
            bottomMargin = dp(6)
        })

        // Строка ввода
        val field = EditText(context).apply {
            hint = "Напиши Nova..."
            textSize = 15f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(140, 145, 180))
            maxLines = 2
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            background = round(Color.argb(30, 255, 255, 255), 20)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            setOnEditorActionListener { _, _, _ ->
                send(text.toString())
                true
            }
        }
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(field, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(button("➤") { send(field.text.toString()) }, margin())
        view.addView(row)

        val params = WindowManager.LayoutParams(
            metrics.widthPixels - dp(32),
            (metrics.heightPixels * 0.235f).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        params.y = dp(52)
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING

        try {
            windows.addView(view, params)
        } catch (e: Exception) {
            return
        }
        root = view
        body = message
        scroll = scrollView
        input = field
        setText(text)
    }

    private fun margin() = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) }

    private class View0(context: Context) : android.view.View(context)

    private fun prefill(text: String) {
        input?.setText(text)
        input?.setSelection(text.length)
        input?.requestFocus()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE)
            as android.view.inputmethod.InputMethodManager)
            .showSoftInput(input, 0)
    }

    private fun send(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        input?.setText("")
        setText("Думаю…")
        onSend(clean)
    }

    fun setText(text: String) {
        body?.text = text
        scroll?.post { scroll?.scrollTo(0, 0) }
    }

    fun close() {
        val view = root ?: return
        runCatching {
            (context.getSystemService(Context.INPUT_METHOD_SERVICE)
                as android.view.inputmethod.InputMethodManager)
                .hideSoftInputFromWindow(view.windowToken, 0)
        }
        runCatching { windows.removeView(view) }
        root = null
        body = null
        scroll = null
        input = null
    }
}
