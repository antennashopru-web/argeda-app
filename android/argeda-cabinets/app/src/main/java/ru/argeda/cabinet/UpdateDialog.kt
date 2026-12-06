package ru.argeda.cabinet

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/**
 * Окно обновления в стиле ARGEDA 2.0: одно окно, которое меняет вид по ходу дела —
 * «Проверяю…» (крутится) → «У вас последняя версия» / «Доступна версия» → полоса скачивания → «Устанавливаю…».
 * Ошибки (нет интернета, не скачалось) показываются в нём же с кнопкой «Повторить».
 * Всё рисуется кодом, без файлов разметки: файл одинаковый во всех приложениях ARGEDA (меняется только package).
 */
internal class UpdateDialog(val owner: Activity, night: Boolean) {

    private val c: Context = owner
    private val pal = if (night) DARK else LIGHT
    private val d = Dialog(owner)
    private val icon = IconView(owner, pal)
    private val title = TextView(owner)
    private val text = TextView(owner)
    private val bar = BarView(owner, pal)
    private val barText = TextView(owner)
    private val primary = TextView(owner)
    private val secondary = TextView(owner)

    init {
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val card = LinearLayout(owner)
        card.orientation = LinearLayout.VERTICAL
        card.gravity = Gravity.CENTER_HORIZONTAL
        card.setPadding(dp(24), dp(28), dp(24), dp(20))
        card.background = GradientDrawable().apply {
            setColor(pal.card)
            cornerRadius = dp(24).toFloat()
        }

        card.addView(icon, LinearLayout.LayoutParams(dp(72), dp(72)))

        title.setTextColor(pal.title)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
        title.typeface = Typeface.DEFAULT_BOLD
        title.gravity = Gravity.CENTER
        card.addView(title, wide(top = 18))

        text.setTextColor(pal.text)
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        text.gravity = Gravity.CENTER
        text.setLineSpacing(0f, 1.15f)
        card.addView(text, wide(top = 8))

        card.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply { topMargin = dp(20) })
        barText.setTextColor(pal.text)
        barText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        barText.gravity = Gravity.CENTER
        card.addView(barText, wide(top = 8))

        primary.setTextColor(Color.WHITE)
        primary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        primary.typeface = Typeface.DEFAULT_BOLD
        primary.gravity = Gravity.CENTER
        primary.isAllCaps = false
        primary.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(BLUE, VIOLET)).apply {
            cornerRadius = dp(14).toFloat()
        }
        primary.isClickable = true
        card.addView(primary, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)).apply { topMargin = dp(24) })

        secondary.setTextColor(pal.link)
        secondary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        secondary.typeface = Typeface.DEFAULT_BOLD
        secondary.gravity = Gravity.CENTER
        secondary.isClickable = true
        card.addView(secondary, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply { topMargin = dp(4) })

        d.setContentView(card)
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val width = minOf(owner.resources.displayMetrics.widthPixels - dp(40), dp(380))
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    val isShowing: Boolean
        get() = !owner.isFinishing && !owner.isDestroyed && d.isShowing

    fun dismiss() {
        try {
            if (d.isShowing) d.dismiss()
        } catch (ignored: RuntimeException) {
        }
    }

    // ───────────────────────── состояния ─────────────────────────

    /** Сразу после нажатия: крутится значок, кнопки нет — видно, что проверка идёт. */
    fun checking(current: String) {
        set(IconView.SPIN, c.getString(R.string.upd_checking_title), c.getString(R.string.upd_checking_text, current))
        buttons(null, null, c.getString(R.string.upd_hide), Runnable { dismiss() })
        show(true)
    }

    fun latest(current: String) {
        set(IconView.CHECK, c.getString(R.string.upd_latest), c.getString(R.string.upd_latest_text, current))
        buttons(c.getString(R.string.upd_ok), Runnable { dismiss() }, null, null)
        show(true)
    }

    fun available(name: String, current: String, notes: String, must: Boolean, onUpdate: Runnable, onLater: Runnable?) {
        var body = c.getString(R.string.upd_text, name)
        if (notes.isNotEmpty()) body = notes + "\n\n" + body
        if (must) body = c.getString(R.string.upd_must) + "\n\n" + body
        set(IconView.DOWNLOAD, c.getString(R.string.upd_available_title, name), body)
        barText.text = c.getString(R.string.upd_from_to, current, name)
        barText.visibility = View.VISIBLE
        buttons(c.getString(R.string.upd_install), onUpdate, if (onLater != null) c.getString(R.string.upd_later) else null, onLater)
        show(!must)
    }

    /** Полоса скачивания; total = 0 — размер ещё неизвестен (полоса бегает). */
    fun downloading(done: Long, total: Long) {
        if (icon.mode != IconView.DOWNLOADING) {
            set(IconView.DOWNLOADING, c.getString(R.string.upd_downloading_title), c.getString(R.string.upd_downloading_text))
            buttons(null, null, c.getString(R.string.upd_hide), Runnable { dismiss() })
            bar.visibility = View.VISIBLE
            barText.visibility = View.VISIBLE
            show(true)
        }
        bar.fraction = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else -1f
        val mb = 1024.0 * 1024.0
        barText.text = if (total > 0) {
            c.getString(
                R.string.upd_progress_short,
                String.format(Locale.US, "%.1f", done / mb), String.format(Locale.US, "%.1f", total / mb),
                (done * 100 / total).toInt()
            )
        } else {
            c.getString(R.string.upd_progress_start)
        }
    }

    fun installing() {
        set(IconView.SPIN, c.getString(R.string.upd_installing_title), c.getString(R.string.upd_installing))
        buttons(null, null, c.getString(R.string.upd_hide), Runnable { dismiss() })
        show(true)
    }

    fun permission(onOpen: Runnable, onLater: Runnable) {
        set(IconView.SHIELD, c.getString(R.string.upd_perm_title), c.getString(R.string.upd_perm_text))
        buttons(c.getString(R.string.upd_perm_open), onOpen, c.getString(R.string.upd_later), onLater)
        show(false)
    }

    /** Ошибка: retry — кнопка «Повторить» (или своя подпись actionText), без неё — только «Закрыть». */
    fun error(titleText: String, body: String, actionText: String?, action: Runnable?) {
        set(IconView.ALERT, titleText, body)
        if (action != null) {
            buttons(actionText ?: c.getString(R.string.upd_retry), action, c.getString(R.string.upd_close), Runnable { dismiss() })
        } else {
            buttons(c.getString(R.string.upd_close), Runnable { dismiss() }, null, null)
        }
        show(true)
    }

    // ───────────────────────── устройство ─────────────────────────

    private fun set(mode: Int, t: String, body: String) {
        icon.mode = mode
        title.text = t
        text.text = body
        text.visibility = if (TextUtils.isEmpty(body)) View.GONE else View.VISIBLE
        bar.visibility = View.GONE
        barText.visibility = View.GONE
    }

    private fun buttons(main: String?, onMain: Runnable?, second: String?, onSecond: Runnable?) {
        button(primary, main, onMain)
        button(secondary, second, onSecond)
    }

    private fun button(b: TextView, label: String?, on: Runnable?) {
        if (label == null) {
            b.visibility = View.GONE
            b.setOnClickListener(null)
            return
        }
        b.text = label
        b.visibility = View.VISIBLE
        b.setOnClickListener(View.OnClickListener { on?.run() })
    }

    private fun show(cancelable: Boolean) {
        d.setCancelable(cancelable)
        d.setCanceledOnTouchOutside(false)
        if (!d.isShowing && !owner.isFinishing && !owner.isDestroyed) {
            try {
                d.show()
            } catch (ignored: RuntimeException) {
            }
        }
    }

    private fun wide(top: Int) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        .apply { topMargin = dp(top) }

    private fun dp(v: Int): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()

    // ───────────────────────── цвета ─────────────────────────

    private class Palette(
        val card: Int, val title: Int, val text: Int, val link: Int,
        val iconBg: Int, val track: Int, val alert: Int, val alertBg: Int,
    )

    // ───────────────────────── значок ─────────────────────────

    /** Круглый значок 72 dp: строгие линейные значки (как Lucide) с сине-фиолетовым градиентом. */
    private class IconView(ctx: Context, private val pal: Palette) : View(ctx) {
        var mode = SPIN
            set(v) {
                field = v
                invalidate()
            }

        private val d = ctx.resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()
        private val oval = RectF()
        private var shaderFor = 0

        override fun onDraw(cv: Canvas) {
            val w = width.toFloat()
            val r = w / 2f
            val alert = mode == ALERT
            fill.color = if (alert) pal.alertBg else pal.iconBg
            cv.drawCircle(r, r, r, fill)
            if (shaderFor != width) {
                stroke.shader = LinearGradient(0f, 0f, w, w, BLUE, VIOLET, Shader.TileMode.CLAMP)
                shaderFor = width
            }
            val gradient = stroke.shader
            if (alert) {
                stroke.shader = null
                stroke.color = pal.alert
            }
            stroke.strokeWidth = 2.4f * d
            when (mode) {
                SPIN, DOWNLOADING -> spinner(cv, w)
                else -> glyph(cv, w)
            }
            stroke.shader = gradient
        }

        private fun spinner(cv: Canvas, w: Float) {
            val inset = w * 0.24f
            oval.set(inset, inset, w - inset, w - inset)
            stroke.strokeWidth = 3.2f * d
            val saved = stroke.shader
            stroke.shader = null
            stroke.color = pal.track
            cv.drawArc(oval, 0f, 360f, false, stroke)
            stroke.shader = saved
            val angle = (SystemClock.uptimeMillis() % 1000L) * 360f / 1000f
            cv.drawArc(oval, angle, 100f, false, stroke)
            if (mode == DOWNLOADING) {
                // стрелка вниз внутри кольца
                stroke.strokeWidth = 2.2f * d
                val s = w / 24f * 0.5f
                val o = w / 2f - 12f * s
                path.reset()
                path.moveTo(o + 12f * s, o + 6f * s); path.lineTo(o + 12f * s, o + 17f * s)
                path.moveTo(o + 7.5f * s, o + 12.5f * s); path.lineTo(o + 12f * s, o + 17f * s); path.lineTo(o + 16.5f * s, o + 12.5f * s)
                cv.drawPath(path, stroke)
            }
            postInvalidateOnAnimation()
        }

        /** Значок в сетке 24×24 (как SVG), отмасштабированный в середину круга. */
        private fun glyph(cv: Canvas, w: Float) {
            val s = w * 0.44f / 24f
            val o = (w - 24f * s) / 2f
            fun x(v: Float) = o + v * s
            path.reset()
            when (mode) {
                CHECK -> {
                    path.moveTo(x(4.5f), x(12.5f)); path.lineTo(x(9.5f), x(17.5f)); path.lineTo(x(19.5f), x(6.5f))
                }
                DOWNLOAD -> {
                    path.moveTo(x(12f), x(3.5f)); path.lineTo(x(12f), x(15f))
                    path.moveTo(x(7f), x(10f)); path.lineTo(x(12f), x(15f)); path.lineTo(x(17f), x(10f))
                    path.moveTo(x(4f), x(15f)); path.lineTo(x(4f), x(18f))
                    path.quadTo(x(4f), x(20f), x(6f), x(20f)); path.lineTo(x(18f), x(20f))
                    path.quadTo(x(20f), x(20f), x(20f), x(18f)); path.lineTo(x(20f), x(15f))
                }
                SHIELD -> {
                    path.moveTo(x(12f), x(2.5f)); path.lineTo(x(19.5f), x(5.5f)); path.lineTo(x(19.5f), x(11f))
                    path.cubicTo(x(19.5f), x(15.8f), x(16.2f), x(19.4f), x(12f), x(21.5f))
                    path.cubicTo(x(7.8f), x(19.4f), x(4.5f), x(15.8f), x(4.5f), x(11f))
                    path.lineTo(x(4.5f), x(5.5f)); path.close()
                    path.moveTo(x(9f), x(12f)); path.lineTo(x(11f), x(14f)); path.lineTo(x(15f), x(10f))
                }
                ALERT -> {
                    path.addCircle(x(12f), x(12f), 9.5f * s, Path.Direction.CW)
                    path.moveTo(x(12f), x(7.5f)); path.lineTo(x(12f), x(13f))
                    path.moveTo(x(12f), x(16.6f)); path.lineTo(x(12f), x(16.7f))
                }
            }
            cv.drawPath(path, stroke)
        }

        companion object {
            const val SPIN = 0
            const val CHECK = 1
            const val DOWNLOAD = 2
            const val DOWNLOADING = 3
            const val SHIELD = 4
            const val ALERT = 5
        }
    }

    // ───────────────────────── полоса скачивания ─────────────────────────

    private class BarView(ctx: Context, private val pal: Palette) : View(ctx) {
        /** 0…1; меньше нуля — размер неизвестен, бегает кусочек полосы. */
        var fraction = -1f
            set(v) {
                field = v
                invalidate()
            }

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private var shaderFor = 0
        private var shader: Shader? = null

        override fun onDraw(cv: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val r = h / 2f
            paint.shader = null
            paint.color = pal.track
            rect.set(0f, 0f, w, h)
            cv.drawRoundRect(rect, r, r, paint)
            if (shaderFor != width) {
                shader = LinearGradient(0f, 0f, w, 0f, BLUE, VIOLET, Shader.TileMode.CLAMP)
                shaderFor = width
            }
            paint.shader = shader
            if (fraction >= 0f) {
                if (fraction > 0f) {
                    rect.set(0f, 0f, maxOf(h, w * fraction), h)
                    cv.drawRoundRect(rect, r, r, paint)
                }
            } else {
                val t = (SystemClock.uptimeMillis() % 1400L) / 1400f
                val seg = w * 0.3f
                val left = -seg + (w + seg) * t
                rect.set(maxOf(0f, left), 0f, minOf(w, left + seg), h)
                if (rect.width() > 0f) cv.drawRoundRect(rect, r, r, paint)
                postInvalidateOnAnimation()
            }
        }
    }

    companion object {
        private val BLUE = Color.rgb(0x16, 0x68, 0xD9)
        private val VIOLET = Color.rgb(0x5B, 0x3D, 0xF0)
        private val LIGHT = Palette(
            card = Color.WHITE, title = Color.rgb(0x0E, 0x2A, 0x47), text = Color.rgb(0x5B, 0x6B, 0x80),
            link = BLUE, iconBg = Color.rgb(0xEE, 0xF2, 0xFE), track = Color.rgb(0xE3, 0xE9, 0xF4),
            alert = Color.rgb(0xE5, 0x48, 0x4D), alertBg = Color.rgb(0xFD, 0xEE, 0xEE),
        )
        private val DARK = Palette(
            card = Color.rgb(0x15, 0x1D, 0x2D), title = Color.rgb(0xF2, 0xF5, 0xFA), text = Color.rgb(0x9A, 0xA8, 0xBC),
            link = Color.rgb(0x7C, 0xA9, 0xFF), iconBg = Color.rgb(0x1E, 0x2A, 0x45), track = Color.rgb(0x26, 0x33, 0x4D),
            alert = Color.rgb(0xFF, 0x6B, 0x6B), alertBg = Color.rgb(0x3A, 0x1F, 0x26),
        )
    }
}
