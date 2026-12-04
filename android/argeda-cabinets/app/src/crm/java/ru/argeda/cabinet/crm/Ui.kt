package ru.argeda.cabinet.crm

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Внешний вид экранов CRM: цвета и шрифт ARGEDA, карточки, кнопки. Всё строится кодом, без разметки XML. */
internal object Ui {
    val BLUE = Color.parseColor("#1668D9")
    val NAVY = Color.parseColor("#0E2A47")
    val PAGE = Color.parseColor("#F4F7FB")
    val MUTED = Color.parseColor("#6B7A90")
    val LINE = Color.parseColor("#E3E9F2")
    val GREEN = Color.parseColor("#12805C")
    val ORANGE = Color.parseColor("#E0700F")
    val RED = Color.parseColor("#D93025")
    val SOFT_BLUE = Color.parseColor("#E8F1FD")
    val SOFT_ORANGE = Color.parseColor("#FFF1E3")
    val SOFT_GREEN = Color.parseColor("#E5F5EE")

    fun dp(c: Context, v: Int): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), c.resources.displayMetrics).toInt()

    fun round(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
            if (stroke > 0) setStroke(stroke, strokeColor)
        }

    fun column(c: Context): LinearLayout = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }

    fun row(c: Context): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    /** Белая карточка со скруглением — основной блок экрана. */
    fun card(c: Context): LinearLayout = column(c).apply {
        background = round(Color.WHITE, dp(c, 14).toFloat(), 1, LINE)
        val p = dp(c, 14)
        setPadding(p, p, p, p)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(c, 10)
        }
    }

    fun text(c: Context, s: CharSequence, size: Float = 15f, color: Int = NAVY, bold: Boolean = false): TextView =
        TextView(c).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(0f, 1.15f)
        }

    fun title(c: Context, s: CharSequence): TextView = text(c, s, 20f, NAVY, true).apply {
        setPadding(0, dp(c, 4), 0, dp(c, 10))
    }

    fun muted(c: Context, s: CharSequence, size: Float = 13f): TextView = text(c, s, size, MUTED)

    /** Метка-пилюля: «на смене», «ждёт отправки», «опоздание 12 мин». */
    fun tag(c: Context, s: String, fg: Int, bg: Int): TextView = text(c, s, 12f, fg, true).apply {
        background = round(bg, dp(c, 10).toFloat())
        setPadding(dp(c, 8), dp(c, 3), dp(c, 8), dp(c, 3))
    }

    fun button(c: Context, s: String, primary: Boolean = true, onClick: () -> Unit): Button = Button(c).apply {
        text = s
        isAllCaps = false
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        stateListAnimator = null
        setTextColor(if (primary) Color.WHITE else BLUE)
        background = round(if (primary) BLUE else SOFT_BLUE, dp(c, 12).toFloat())
        minHeight = dp(c, 48)
        setPadding(dp(c, 16), 0, dp(c, 16), 0)
        setOnClickListener { onClick() }
    }

    fun input(c: Context, hint: String, type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES): EditText =
        EditText(c).apply {
            this.hint = hint
            inputType = type
            textSize = 16f
            setTextColor(NAVY)
            background = round(Color.WHITE, dp(c, 12).toFloat(), dp(c, 1), LINE)
            setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10))
            minHeight = dp(c, 48)
        }

    fun space(c: Context, h: Int): View = View(c).apply { layoutParams = LinearLayout.LayoutParams(1, dp(c, h)) }

    fun fill(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    fun weight(w: Float = 1f): LinearLayout.LayoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w)

    fun gap(c: Context, left: Int = 0, top: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(c, left)
            topMargin = dp(c, top)
        }
}

/** Числа, деньги и время — по-русски и по Москве (CRM считает дни по Москве). */
internal object Fmt {
    private val MSK: TimeZone = TimeZone.getTimeZone("Europe/Moscow")
    private val RU = Locale("ru", "RU")

    fun rub(v: Int): String {
        val s = String.format(RU, "%,d", v).replace(',', ' ').replace(' ', ' ')
        return "$s ₽"
    }

    private fun fmt(pattern: String): SimpleDateFormat = SimpleDateFormat(pattern, RU).apply { timeZone = MSK }

    private fun parse(iso: String?): Date? {
        if (iso.isNullOrEmpty() || iso == "null") return null
        return try {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(iso)
        } catch (e: Exception) {
            null
        }
    }

    fun time(iso: String?): String = parse(iso)?.let { fmt("HH:mm").format(it) } ?: "—"
    fun time(ms: Long): String = fmt("HH:mm").format(Date(ms))
    fun dayTime(iso: String?): String = parse(iso)?.let { fmt("d MMM, HH:mm").format(it) } ?: ""
    fun dayTime(ms: Long): String = fmt("d MMM, HH:mm").format(Date(ms))

    /** Сегодня по Москве: «2026-12-04». */
    fun today(): String = fmt("yyyy-MM-dd").format(Date())

    /** «2026-12-04» → «4 дек, пт». */
    fun day(key: String): String = try {
        val d = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = MSK }.parse(key)
        if (d == null) key else fmt("d MMM, EE").format(d)
    } catch (e: Exception) {
        key
    }

    /** «2026-12» → «Декабрь 2026». */
    fun month(key: String): String = try {
        val d = SimpleDateFormat("yyyy-MM", Locale.US).apply { timeZone = MSK }.parse(key)
        if (d == null) key else fmt("LLLL yyyy").format(d).replaceFirstChar { it.uppercase(RU) }
    } catch (e: Exception) {
        key
    }

    fun shiftMonth(key: String, delta: Int): String {
        val y = key.substring(0, 4).toInt()
        val m = key.substring(5, 7).toInt() - 1 + delta
        val yy = y + Math.floorDiv(m, 12)
        val mm = Math.floorMod(m, 12) + 1
        return String.format(Locale.US, "%04d-%02d", yy, mm)
    }
}
