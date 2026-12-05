package ru.argeda.cabinet.crm

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Paint
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import ru.argeda.cabinet.BuildConfig
import ru.argeda.cabinet.CrashLog
import ru.argeda.cabinet.Updater
import java.io.File
import java.util.Calendar
import java.util.concurrent.Executors

/**
 * Приложение «ARGEDA CRM»: свои экраны на Kotlin, без страниц сайта.
 * Данные лежат в телефоне (Store) и синхронизируются с сервером ARGEDA (Sync): без сети всё видно,
 * а смена, задачи, фотоотчёты и чат копятся в очереди и уходят сами, когда связь появится.
 *
 * Разделы: Главная (смена, зарплата месяца, что ждёт отправки), Задачи, Отчёты (фото с точки), Чат, Зарплата.
 * Руководителю — ещё «Люди» (табель, штрафы и премии, сотрудники) и проверка задач и отчётов.
 */
class CrmActivity : Activity() {
    companion object {
        const val EXTRA_TAB = "tab"
        private const val REQ_CAMERA_PERM = 7501
        private const val REQ_NOTIFY = 7502
        private const val VERSIONS = "https://github.com/antennashopru-web/argeda-app/releases/latest/download/version.json"
        private val KINDS = arrayOf("Открытие", "Закрытие", "Другое")
    }

    private val main = Handler(Looper.getMainLooper())
    private val bg = Executors.newSingleThreadExecutor()
    private lateinit var frame: FrameLayout
    private lateinit var bar: TextView
    private lateinit var nav: LinearLayout
    private var tab = "home"
    private var online = true
    private var syncing = false
    private var lastError: String? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null

    // Черновики с фото: ключ («report.0», «chat», «task.12») → уменьшенный снимок. Переживают выгрузку приложения.
    private val drafts = HashMap<String, File>()
    private var monthView: JSONObject? = null
    private var personView: Long = 0
    /** Подраздел главной у руководителя: «points» — точки. */
    private var sub: String? = null

    private val c get() = this

    // ---------- Жизнь экрана ----------

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        CrashLog.install(this, BuildConfig.CABINET, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        tab = state?.getString("tab") ?: intent.getStringExtra(EXTRA_TAB) ?: tabFromLink(intent) ?: "home"
        loadDrafts()
        buildShell()
        render()
        if (Store.token(this) != null) {
            CrmJob.schedule(this)
            askNotifications()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        (intent.getStringExtra(EXTRA_TAB) ?: tabFromLink(intent))?.let { tab = it; personView = 0; render() }
    }

    /** Ссылка argeda.ru/crm/… (ярлык на рабочем столе, ссылка из сообщения) → нужный раздел. */
    private fun tabFromLink(i: Intent?): String? {
        val path = i?.data?.path ?: return null
        return when {
            path.startsWith("/crm/tasks") -> "tasks"
            path.startsWith("/crm/reports") -> "reports"
            path.startsWith("/crm/chat") -> "chat"
            path.startsWith("/crm/my") || path.startsWith("/crm/salary") -> "money"
            path.startsWith("/crm/team") || path.startsWith("/crm/schedule") -> "people"
            else -> "home"
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("tab", tab)
    }

    override fun onStart() {
        super.onStart()
        val cm = getSystemService(ConnectivityManager::class.java)
        if (cm != null && netCallback == null) {
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    main.post { if (!online || Store.pending(c).isNotEmpty()) syncNow() }
                }

                override fun onLost(network: Network) {
                    main.post { online = false; updateBar() }
                }
            }
            try {
                cm.registerDefaultNetworkCallback(cb)
                netCallback = cb
            } catch (e: RuntimeException) {
                netCallback = null
            }
        }
    }

    override fun onStop() {
        val cb = netCallback
        if (cb != null) {
            try {
                getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb)
            } catch (ignored: RuntimeException) {
            }
            netCallback = null
        }
        super.onStop()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (Store.token(c) != null) syncNow(quiet = true)
            main.postDelayed(this, 60_000)
        }
    }

    override fun onResume() {
        super.onResume()
        Alerts.screenOpen = true
        Updater.resume(this)
        Updater.checkQuietly(this, VERSIONS, BuildConfig.CABINET, BuildConfig.VERSION_CODE)
        if (Store.token(this) != null) syncNow()
        main.postDelayed(tick, 60_000)
    }

    override fun onPause() {
        Alerts.screenOpen = false
        main.removeCallbacks(tick)
        Updater.pause(this)
        super.onPause()
    }

    @Deprecated("Кнопка «Назад» по-старому: работает на всех Android с 10-го")
    override fun onBackPressed() {
        when {
            personView != 0L -> { personView = 0; render() }
            monthView != null -> { monthView = null; render() }
            tab != "home" && Store.token(this) != null -> { tab = "home"; render() }
            else -> {
                @Suppress("DEPRECATION")
                super.onBackPressed()
            }
        }
    }

    // ---------- Каркас: шапка, полоса связи, содержимое, нижнее меню ----------

    private fun buildShell() {
        val root = Ui.column(this)
        root.setBackgroundColor(Ui.PAGE)
        bar = Ui.text(this, "", 13f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            setPadding(Ui.dp(c, 12), Ui.dp(c, 6), Ui.dp(c, 12), Ui.dp(c, 6))
            setOnClickListener { syncNow() }
        }
        frame = FrameLayout(this)
        nav = Ui.row(this).apply {
            setBackgroundColor(Ui.NAVY)
            setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 4))
        }
        root.addView(bar, Ui.fill())
        root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(nav, Ui.fill())
        // Рисуем под системными панелями и отступаем от них и от клавиатуры
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        window.statusBarColor = Ui.NAVY
        window.navigationBarColor = Ui.NAVY
        setContentView(root)
    }

    private fun data(): JSONObject? = Store.data(this)
    private fun me(): JSONObject = data()?.optJSONObject("me") ?: JSONObject()
    private fun meId(): Long = me().optLong("id")
    private fun isWorker() = me().optBoolean("worker")
    private fun isManager() = me().optBoolean("manager")
    private fun canEdit() = me().optBoolean("edit")
    private fun isOwner() = me().optBoolean("owner")

    private fun tabs(): List<Pair<String, String>> {
        val t = mutableListOf("home" to "Главная", "tasks" to "Задачи", "reports" to "Отчёты", "chat" to "Чат")
        if (isWorker()) t.add("money" to "Зарплата")
        if (isManager()) t.add("people" to "Люди")
        return t
    }

    private fun render() {
        frame.removeAllViews()
        if (Store.token(this) == null) {
            nav.visibility = View.GONE
            bar.visibility = View.GONE
            frame.addView(loginScreen())
            return
        }
        if (data() == null) {
            nav.visibility = View.GONE
            updateBar()
            frame.addView(page { addView(Ui.title(c, "Загружаю данные CRM…")); addView(Ui.muted(c, "Нужна связь один раз: дальше приложение работает и без интернета.")) })
            return
        }
        nav.visibility = View.VISIBLE
        if (tabs().none { it.first == tab }) tab = "home"
        renderNav()
        updateBar()
        Store.takeNotices(this).forEach { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
        val v = when {
            tab == "people" && personView != 0L -> personScreen(personView)
            tab == "home" && sub == "points" && isManager() -> pointsScreen()
            tab == "home" -> homeScreen()
            tab == "tasks" -> tasksScreen()
            tab == "reports" -> reportsScreen()
            tab == "chat" -> chatScreen()
            tab == "money" -> moneyScreen()
            tab == "people" -> peopleScreen()
            else -> homeScreen()
        }
        frame.addView(v)
    }

    private fun renderNav() {
        nav.removeAllViews()
        for ((key, label) in tabs()) {
            val count = when (key) {
                "tasks" -> openTasksForMe()
                "reports" -> if (isManager()) arr("reports").count { it.optString("status") == "new" } else 0
                else -> 0
            }
            val t = Ui.text(this, if (count > 0) "$label · $count" else label, 12f, if (key == tab) Color.WHITE else Color.parseColor("#9FB3CC"), key == tab).apply {
                gravity = Gravity.CENTER
                setPadding(0, Ui.dp(c, 10), 0, Ui.dp(c, 10))
                setOnClickListener { tab = key; personView = 0; monthView = null; sub = null; render() }
            }
            nav.addView(t, Ui.weight())
        }
    }

    /** Полоса сверху: есть ли связь, когда обновлено, сколько действий ждут отправки. */
    private fun updateBar() {
        if (Store.token(this) == null) return
        val pending = Store.pending(this).size
        val at = Store.syncedAt(this)
        val (txt, color) = when {
            syncing -> "Обновляю…" to Ui.BLUE
            !online -> ("Нет связи · данные от " + (if (at > 0) Fmt.dayTime(at) else "—") +
                (if (pending > 0) " · ждут отправки: $pending" else "")) to Ui.ORANGE
            pending > 0 -> "Ждут отправки: $pending · нажмите, чтобы отправить" to Ui.ORANGE
            lastError != null -> "$lastError · нажмите, чтобы повторить" to Ui.ORANGE
            else -> ("Обновлено в " + (if (at > 0) Fmt.time(at) else "—")) to Ui.GREEN
        }
        bar.text = txt
        bar.setBackgroundColor(color)
        bar.visibility = View.VISIBLE
    }

    /** Отправить очередь и забрать свежее. quiet — без надписи «Обновляю…» (раз в минуту, пока экран открыт). */
    private fun syncNow(quiet: Boolean = false) {
        if (syncing || Store.token(this) == null) return
        syncing = true
        if (!quiet) updateBar()
        bg.execute {
            val r = try { Sync.run(this) } catch (e: Exception) { Sync.Result(false, false, 0, "Ошибка: " + e.javaClass.simpleName) }
            if (r.online && !r.loggedOut) Alerts.check(this)
            main.post {
                syncing = false
                online = r.online
                lastError = if (r.online) r.message else null
                if (r.loggedOut) {
                    signOutKeep("Вход устарел или закрыт. Войдите снова.")
                    return@post
                }
                if (!r.online && Store.pending(this).isNotEmpty()) CrmJob.sendWhenOnline(this)
                if (!isFinishing) render()
            }
        }
    }

    /** Сделать действие: в очередь, и сразу попробовать отправить. Без сети — уйдёт само позже. */
    private fun act(op: String, title: String, fields: Map<String, String>, files: Map<String, File> = emptyMap()) {
        Store.enqueue(this, op, title, fields, files)
        render()
        syncNow()
    }

    // ---------- Вход ----------

    private fun loginScreen(): View = page {
        gravity = Gravity.CENTER_HORIZONTAL
        addView(Ui.space(c, 40))
        addView(Ui.text(c, "ARGEDA CRM", 28f, Ui.NAVY, true))
        addView(Ui.muted(c, "Смены, зарплата, задачи, фотоотчёты и общий чат", 14f))
        addView(Ui.space(c, 24))
        val phone = Ui.input(c, "Телефон, например +7 999 123-45-67", InputType.TYPE_CLASS_PHONE)
        val pass = Ui.input(c, "Пароль", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val err = Ui.text(c, "", 14f, Ui.RED)
        addView(phone, Ui.fill())
        addView(Ui.space(c, 10))
        addView(pass, Ui.fill())
        addView(Ui.space(c, 8))
        addView(err)
        addView(Ui.space(c, 8))
        val btn = Ui.button(c, "Войти") {}
        btn.setOnClickListener {
            val ph = phone.text.toString().trim()
            val pw = pass.text.toString()
            if (ph.isEmpty() || pw.isEmpty()) { err.text = "Введите телефон и пароль"; return@setOnClickListener }
            btn.isEnabled = false
            err.text = ""
            bg.execute {
                val msg = try {
                    val token = Api.login(ph, pw)
                    // В телефоне остались неотправленные действия (вход устарел, пароль сменили). Отправим их,
                    // только если вошёл тот же человек: чужие отметки не должны уйти под другим именем.
                    val prevId = Store.data(c)?.optJSONObject("me")?.optLong("id") ?: 0L
                    if (Store.outbox(c).isNotEmpty() && Api.sync(token, null).optJSONObject("me")?.optLong("id") != prevId) {
                        val lost = Store.outbox(c).size
                        Store.clearAll(c)
                        Store.addNotice(c, "Неотправленные действия прежнего входа ($lost) удалены: вошёл другой сотрудник")
                    }
                    Store.setToken(c, token)
                    Sync.run(c)
                    null
                } catch (e: ApiException) {
                    if (e.kind == ApiException.NET) "Нет связи с сервером ARGEDA. Для первого входа нужен интернет." else e.message
                }
                main.post {
                    btn.isEnabled = true
                    if (msg != null) err.text = msg else {
                        online = true
                        CrmJob.schedule(c)
                        askNotifications()
                        tab = "home"
                        render()
                    }
                }
            }
        }
        addView(btn, Ui.fill())
        addView(Ui.space(c, 16))
        addView(Ui.muted(c, "Вход — по телефону и паролю, который выдал руководитель. Тот же, что на сайте CRM."))
        addView(Ui.space(c, 24))
        addView(Ui.muted(c, "Версия " + BuildConfig.VERSION_NAME, 12f))
    }

    /**
     * Вход закрыт сервером (устарел, сменили пароль). Неотправленное не стираем: оно уйдёт, когда тот же сотрудник
     * войдёт снова. Стираем всё только при ручном «Выйти» или если очередь пуста.
     */
    private fun signOutKeep(message: String) {
        if (Store.outbox(this).isEmpty()) { signOutLocal(message); return }
        CrmJob.cancel(this)
        Store.setToken(this, null)
        tab = "home"
        render()
        Toast.makeText(this, message + " Неотправленные действия сохранены и уйдут после входа.", Toast.LENGTH_LONG).show()
    }

    private fun signOutLocal(message: String?) {
        CrmJob.cancel(this)
        Store.clearAll(this)
        drafts.clear()
        tab = "home"
        render()
        if (message != null) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun signOut() {
        val pending = Store.pending(this).size
        val text = if (pending > 0) "Не отправлено действий: $pending. При выходе они пропадут. Выйти?" else "Выйти из CRM на этом телефоне?"
        AlertDialog.Builder(this).setMessage(text)
            .setPositiveButton("Выйти") { _, _ ->
                val token = Store.token(c)
                if (token != null) bg.execute { try { Api.logout(token) } catch (ignored: Exception) {} }
                signOutLocal(null)
            }
            .setNegativeButton("Отмена", null).show()
    }

    // ---------- Главная ----------

    private fun homeScreen(): View = page {
        val me = me()
        addView(Ui.title(c, "Здравствуйте, " + me.optString("name").ifEmpty { me.optString("phone") }))
        val pointName = pointName(me.optLong("pointId"))
        val sub = listOf(me.optString("position"), pointName).filter { it.isNotEmpty() }.joinToString(" · ")
        if (sub.isNotEmpty()) addView(Ui.muted(c, sub, 14f).apply { setPadding(0, 0, 0, Ui.dp(c, 10)) })

        if (isWorker()) addView(shiftCard())
        if (isWorker()) addView(payCard(data()?.optJSONObject("myPay"), "Зарплата за " + Fmt.month(data()?.optString("month") ?: "").lowercase()))
        if (isManager()) addView(todayCard())
        addView(queueCard())

        val open = openTasksForMe()
        if (isWorker() && open > 0) addView(Ui.card(c).apply {
            addView(Ui.text(c, "Задачи в работе: $open", 16f, Ui.NAVY, true))
            addView(Ui.button(c, "Открыть задачи", false) { tab = "tasks"; render() }, Ui.gap(c, top = 8))
        })

        addView(Ui.card(c).apply {
            addView(Ui.muted(c, "ARGEDA CRM " + BuildConfig.VERSION_NAME + " · данные хранятся в телефоне и обновляются с сервера ARGEDA"))
            val r = Ui.row(c)
            r.addView(Ui.button(c, "Обновить", false) { syncNow() }, Ui.weight())
            r.addView(Ui.button(c, "Новая версия?", false) {
                Updater.checkNow(this@CrmActivity, VERSIONS, BuildConfig.CABINET, BuildConfig.VERSION_CODE)
            }, Ui.weight().apply { leftMargin = Ui.dp(c, 8) })
            addView(r, Ui.fill().apply { topMargin = Ui.dp(c, 10) })
            if (isManager()) {
                val m = Ui.row(c)
                m.addView(Ui.button(c, "Точки", false) { this@CrmActivity.sub = "points"; render() }, Ui.weight())
                if (isOwner()) m.addView(Ui.button(c, "Настройки CRM", false) { settingsDialog() }, Ui.weight().apply { leftMargin = Ui.dp(c, 8) })
                addView(m, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
            }
            val r2 = Ui.row(c)
            r2.addView(Ui.button(c, "Сменить пароль", false) { passwordDialog() }, Ui.weight())
            r2.addView(Ui.button(c, "Выйти", false) { signOut() }, Ui.weight().apply { leftMargin = Ui.dp(c, 8) })
            addView(r2, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
        })
    }

    /** Действие, которое делается только при связи и не ложится в очередь (пароли не храним в телефоне). */
    private fun direct(op: String, fields: Map<String, String>, noNet: String, done: (JSONObject) -> Unit) {
        val token = Store.token(this) ?: return
        val item = JSONObject().put("op", op).put("key", java.util.UUID.randomUUID().toString().replace("-", "")).put("at", System.currentTimeMillis())
            .put("fields", JSONObject(fields as Map<*, *>))
        bg.execute {
            val r = try { Api.action(token, item) } catch (e: ApiException) {
                JSONObject().put("error", if (e.kind == ApiException.NET) noNet else e.message).put("auth", e.kind == ApiException.AUTH)
            }
            main.post { if (!isFinishing) done(r) }
        }
    }

    /** Свой пароль. Только при связи; после смены вход везде заново. */
    private fun passwordDialog() {
        val box = Ui.column(this).apply { setPadding(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), 0) }
        val pwType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val cur = Ui.input(this, "Текущий пароль", pwType)
        val next = Ui.input(this, "Новый пароль", pwType)
        box.addView(cur, Ui.fill())
        box.addView(next, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
        box.addView(Ui.muted(this, "Нужен интернет. После смены войдите с новым паролем на всех телефонах.", 12f), Ui.gap(c, top = 6))
        AlertDialog.Builder(this).setTitle("Сменить пароль").setView(box)
            .setPositiveButton("Сменить") { _, _ ->
                direct("changePassword", mapOf("current" to cur.text.toString(), "next" to next.text.toString()), "Нет связи: пароль меняется только с интернетом") { r ->
                    val err = r.optString("error")
                    if (err.isNotEmpty() && !r.optBoolean("auth")) AlertDialog.Builder(this).setMessage(err).setPositiveButton("Понятно", null).show()
                    else signOutKeep(if (err.isNotEmpty()) err else "Пароль изменён. Войдите с новым паролем.")
                }
            }
            .setNegativeButton("Отмена", null).show()
    }

    /** Настройки CRM (владелец): пункты фотоотчёта, готовые штрафы, минуты без опоздания. */
    private fun settingsDialog() {
        val st = data()?.optJSONObject("settings") ?: JSONObject()
        val box = Ui.column(this).apply { setPadding(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), 0) }
        val multi = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        val list = Ui.input(this, "Пункты фотоотчёта — по строке", multi).apply { setText(strings(st.optJSONArray("checklist")).joinToString("\n")); minLines = 3; isSingleLine = false }
        val fa = st.optJSONArray("fines")
        val finesText = (0 until (fa?.length() ?: 0)).map { fa!!.getJSONObject(it) }.joinToString("\n") { it.optString("reason") + " = " + it.optInt("amount") }
        val fines = Ui.input(this, "Готовые штрафы: «Опоздание = 300» по строке", multi).apply { setText(finesText); minLines = 3; isSingleLine = false }
        val grace = Ui.input(this, "Сколько минут опоздания не считать", InputType.TYPE_CLASS_NUMBER).apply { setText(st.optInt("graceMin").toString()) }
        box.addView(Ui.muted(this, "Фотоотчёт с точки"), Ui.fill())
        box.addView(list, Ui.fill())
        box.addView(Ui.muted(this, "Готовые штрафы"), Ui.gap(c, top = 8))
        box.addView(fines, Ui.fill())
        box.addView(Ui.muted(this, "Опоздание не считается, минут"), Ui.gap(c, top = 8))
        box.addView(grace, Ui.fill())
        AlertDialog.Builder(this).setTitle("Настройки CRM").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Сохранить") { _, _ ->
                act("saveSettings", "Настройки CRM", mapOf("checklist" to list.text.toString(), "fines" to fines.text.toString(), "grace" to grace.text.toString()))
            }
            .setNegativeButton("Отмена", null).show()
    }

    // ---------- Точки (руководитель) ----------

    private fun pointsScreen(): View = page {
        addView(Ui.button(c, "‹ Главная", false) { sub = null; render() }, Ui.gap(c))
        val head = Ui.row(c)
        head.addView(Ui.title(c, "Точки"), Ui.weight())
        if (canEdit()) head.addView(Ui.button(c, "+ Точка", false) { pointDialog(null) })
        addView(head, Ui.fill())
        val points = arr("points")
        if (points.isEmpty()) addView(Ui.muted(c, "Точек пока нет.", 14f))
        for (pt in points) addView(Ui.card(c).apply {
            addView(Ui.text(c, pt.optString("name"), 16f, Ui.NAVY, true))
            addView(Ui.muted(c, listOf(pt.optString("kindText"), pt.optString("address"), "смена с " + pt.optString("opensAt")).filter { it.isNotEmpty() }.joinToString(" · ")))
            if (!pt.optBoolean("active", true)) addView(Ui.tag(c, "закрыта", Ui.MUTED, Ui.PAGE), Ui.gap(c, top = 6))
            if (canEdit()) setOnClickListener { pointDialog(pt) }
        })
        addView(Ui.muted(c, "Изменения точек можно делать и без связи — уйдут сами.", 12f), Ui.gap(c, top = 6))
    }

    private fun pointDialog(pt: JSONObject?) {
        val kinds = listOf("argeda_pvz" to "Пункт ARGEDA", "ozon_pvz" to "Пункт Ozon", "wb_pvz" to "Пункт Wildberries", "shop" to "Магазин", "sklad" to "Склад", "other" to "Другое")
        val box = Ui.column(this).apply { setPadding(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), 0) }
        val name = Ui.input(this, "Название").apply { setText(pt?.optString("name") ?: "") }
        val address = Ui.input(this, "Адрес").apply { setText(pt?.optString("address") ?: "") }
        val opens = Ui.input(this, "Начало смены, например 10:00", InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME).apply { setText(pt?.optString("opensAt") ?: "10:00") }
        val kind = spinner(kinds.map { it.second }, kinds.indexOfFirst { it.first == pt?.optString("kind") }.coerceAtLeast(0))
        val active = spinner(listOf("Работает", "Закрыта"), if (pt == null || pt.optBoolean("active", true)) 0 else 1)
        box.addView(name, Ui.fill())
        box.addView(Ui.muted(this, "Тип"), Ui.gap(c, top = 8))
        box.addView(kind, Ui.fill())
        box.addView(address, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
        box.addView(opens, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
        box.addView(active, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
        AlertDialog.Builder(this).setTitle(if (pt == null) "Новая точка" else pt.optString("name")).setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Сохранить") { _, _ ->
                val f = mutableMapOf("name" to name.text.toString(), "kind" to kinds[kind.selectedItemPosition].first, "address" to address.text.toString(),
                    "opensAt" to opens.text.toString(), "active" to (if (active.selectedItemPosition == 0) "1" else "0"))
                if (pt != null) f["id"] = pt.optString("id")
                act("savePoint", "Точка · " + name.text, f)
            }
            .setNegativeButton("Отмена", null).show()
    }

    /** Смена сегодня: начать, закончить, или что уже отмечено. Учитывает действия, которые ещё ждут отправки. */
    private fun shiftCard(): View = Ui.card(c).apply {
        addView(Ui.text(c, "Смена сегодня, " + Fmt.day(Fmt.today()), 16f, Ui.NAVY, true))
        val shift = arr("shifts").firstOrNull { it.optLong("userId") == meId() && it.optString("day") == Fmt.today() }
        val waitStart = Store.pending(c).firstOrNull { it.optString("op") == "startShift" }
        val waitEnd = Store.pending(c).firstOrNull { it.optString("op") == "endShift" }
        val status = shift?.optString("status") ?: "none"
        when {
            waitEnd != null -> {
                addView(Ui.text(c, "Смена закончена в " + Fmt.time(waitEnd.optLong("at"))))
                addView(Ui.tag(c, "ждёт отправки", Ui.ORANGE, Ui.SOFT_ORANGE), Ui.gap(c, top = 6))
            }
            waitStart != null || status == "open" -> {
                val from = if (waitStart != null) Fmt.time(waitStart.optLong("at")) else Fmt.time(shift?.optString("startedAt"))
                val point = if (waitStart != null) pointName(waitStart.optJSONObject("fields")?.optString("pointId")?.toLongOrNull() ?: 0) else pointName(shift?.optLong("pointId") ?: 0)
                addView(Ui.text(c, "На смене с $from" + (if (point.isNotEmpty()) " · $point" else "")))
                val tags = Ui.row(c)
                if (waitStart != null) tags.addView(Ui.tag(c, "ждёт отправки", Ui.ORANGE, Ui.SOFT_ORANGE), Ui.gap(c, top = 6))
                if ((shift?.optInt("lateMin") ?: 0) > 0) tags.addView(Ui.tag(c, "опоздание " + shift!!.optInt("lateMin") + " мин", Ui.ORANGE, Ui.SOFT_ORANGE), Ui.gap(c, left = 6, top = 6))
                if (shift?.optBoolean("offline") == true) tags.addView(Ui.tag(c, "отмечено без сети", Ui.MUTED, Ui.PAGE), Ui.gap(c, left = 6, top = 6))
                addView(tags)
                addView(Ui.button(c, "Закончить смену") {
                    confirm("Закончить смену сейчас?") { act("endShift", "Закончить смену", emptyMap()) }
                }, Ui.fill().apply { topMargin = Ui.dp(c, 12) })
            }
            status == "done" -> {
                addView(Ui.text(c, "Смена отработана: " + Fmt.time(shift?.optString("startedAt")) + "–" + Fmt.time(shift?.optString("endedAt"))))
                addView(Ui.tag(c, "отработана", Ui.GREEN, Ui.SOFT_GREEN), Ui.gap(c, top = 6))
            }
            else -> {
                if (status == "planned") addView(Ui.muted(c, "По графику вы сегодня работаете" + pointName(shift?.optLong("pointId") ?: 0).let { if (it.isEmpty()) "" else " · $it" }))
                if (status == "absent") addView(Ui.muted(c, "В табеле стоит «не вышел». Если вы на месте — отметьте приход."))
                val points = activePoints()
                if (points.isEmpty()) {
                    addView(Ui.muted(c, "Точек пока нет: их добавляет руководитель."))
                } else {
                    val defaultPoint = shift?.optLong("pointId")?.takeIf { it > 0 } ?: me().optLong("pointId")
                    val sp = spinner(points.map { it.optString("name") }, points.indexOfFirst { it.optLong("id") == defaultPoint }.coerceAtLeast(0))
                    addView(Ui.muted(c, "Точка"), Ui.gap(c, top = 8))
                    addView(sp, Ui.fill())
                    addView(Ui.button(c, "Начать смену") {
                        val p = points[sp.selectedItemPosition]
                        act("startShift", "Начать смену · " + p.optString("name"), mapOf("pointId" to p.optLong("id").toString()))
                    }, Ui.fill().apply { topMargin = Ui.dp(c, 12) })
                    addView(Ui.muted(c, "Без интернета тоже можно: время прихода запишется сейчас, отправится, когда появится связь.", 12f), Ui.gap(c, top = 6))
                }
            }
        }
    }

    private fun payCard(pay: JSONObject?, title: String): View = Ui.card(c).apply {
        addView(Ui.text(c, title, 16f, Ui.NAVY, true))
        val p = pay ?: JSONObject()
        fun line(label: String, v: String, color: Int = Ui.NAVY, bold: Boolean = false) {
            val r = Ui.row(c)
            r.addView(Ui.text(c, label, 14f, Ui.MUTED), Ui.weight())
            r.addView(Ui.text(c, v, 15f, color, bold))
            addView(r, Ui.fill().apply { topMargin = Ui.dp(c, 6) })
        }
        line("Смен", p.optInt("shifts").toString())
        line("За смены", Fmt.rub(p.optInt("forShifts")))
        if (p.optInt("bonus") > 0) line("Премии", "+ " + Fmt.rub(p.optInt("bonus")), Ui.GREEN)
        if (p.optInt("fine") > 0) line("Штрафы", "− " + Fmt.rub(p.optInt("fine")), Ui.RED)
        line("Заработано", Fmt.rub(p.optInt("earned")), Ui.NAVY, true)
        if (p.optInt("paid") > 0) line("Выдано", Fmt.rub(p.optInt("paid")))
        line("Осталось получить", Fmt.rub(p.optInt("left")), Ui.BLUE, true)
    }

    /** Руководителю: кто сегодня на смене, что проверить. */
    private fun todayCard(): View = Ui.card(c).apply {
        addView(Ui.text(c, "Сегодня на точках", 16f, Ui.NAVY, true))
        val today = arr("shifts").filter { it.optString("day") == Fmt.today() }
        if (today.isEmpty()) addView(Ui.muted(c, "Смен на сегодня нет"))
        for (s in today) {
            val who = personName(s.optLong("userId"))
            val what = when (s.optString("status")) {
                "open" -> "на смене с " + Fmt.time(s.optString("startedAt"))
                "done" -> Fmt.time(s.optString("startedAt")) + "–" + Fmt.time(s.optString("endedAt"))
                "planned" -> "в графике, ещё не пришёл"
                else -> "не вышел"
            }
            val r = Ui.row(c)
            r.addView(Ui.text(c, "$who · " + pointName(s.optLong("pointId")) + " · $what", 14f), Ui.weight())
            if (s.optInt("lateMin") > 0) r.addView(Ui.tag(c, "+" + s.optInt("lateMin") + " мин", Ui.ORANGE, Ui.SOFT_ORANGE))
            if (s.optBoolean("offline")) r.addView(Ui.tag(c, "без сети", Ui.MUTED, Ui.PAGE), Ui.gap(c, left = 4))
            addView(r, Ui.fill().apply { topMargin = Ui.dp(c, 6) })
        }
        val newReports = arr("reports").count { it.optString("status") == "new" }
        val doneTasks = arr("tasks").count { it.optString("status") == "done" }
        if (newReports > 0) addView(Ui.button(c, "Отчёты на проверку: $newReports", false) { tab = "reports"; render() }, Ui.fill().apply { topMargin = Ui.dp(c, 10) })
        if (doneTasks > 0) addView(Ui.button(c, "Задачи сделаны, проверить: $doneTasks", false) { tab = "tasks"; render() }, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
    }

    /** Что ждёт отправки и от чего сервер отказался. */
    private fun queueCard(): View {
        val pending = Store.pending(this)
        val failed = Store.failed(this)
        if (pending.isEmpty() && failed.isEmpty()) return View(this)
        return Ui.card(c).apply {
            if (pending.isNotEmpty()) {
                addView(Ui.text(c, "Ждут отправки: " + pending.size, 16f, Ui.ORANGE, true))
                addView(Ui.muted(c, "Уйдут сами, как только появится связь. Время каждого действия уже записано."))
                for (p in pending) addView(Ui.text(c, "• " + p.optString("title") + " — " + Fmt.dayTime(p.optLong("at")), 14f), Ui.gap(c, top = 4))
            }
            for (f in failed) {
                addView(Ui.text(c, "Не принято сервером: " + f.optString("title"), 15f, Ui.RED, true), Ui.gap(c, top = 10))
                addView(Ui.text(c, f.optString("error"), 14f))
                val r = Ui.row(c)
                r.addView(Ui.button(c, "Отправить снова", false) { Store.retry(c, f.optString("key")); render(); syncNow() }, Ui.weight())
                r.addView(Ui.button(c, "Убрать", false) {
                    confirm("Убрать «" + f.optString("title") + "»? Действие не будет отправлено.") { Store.remove(c, f.optString("key")); render() }
                }, Ui.weight().apply { leftMargin = Ui.dp(c, 8) })
                addView(r, Ui.fill().apply { topMargin = Ui.dp(c, 6) })
            }
        }
    }

    // ---------- Задачи ----------

    private fun tasksScreen(): View = page {
        val head = Ui.row(c)
        head.addView(Ui.title(c, "Задачи"), Ui.weight())
        if (canEdit()) head.addView(Ui.button(c, "+ Задача", false) { newTaskDialog() })
        addView(head, Ui.fill())
        val tasks = arr("tasks")
        val waiting = Store.pending(c).filter { it.optString("op") == "doneTask" }.map { it.optJSONObject("fields")?.optString("id") }.toSet()
        val groups = listOf("open" to "В работе", "done" to "Сделаны — ждут проверки", "accepted" to "Приняты")
        var any = false
        for ((st, label) in groups) {
            val list = tasks.filter { it.optString("status") == st }
            if (list.isEmpty()) continue
            any = true
            addView(Ui.text(c, label, 15f, Ui.MUTED, true).apply { setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 6)) })
            for (t in list) addView(taskCard(t, t.optLong("id").toString() in waiting))
        }
        if (!any) addView(Ui.muted(c, "Задач нет. Новые придут сюда и уведомлением.", 14f))
    }

    private fun taskCard(t: JSONObject, waiting: Boolean): View = Ui.card(c).apply {
        addView(Ui.text(c, t.optString("title"), 16f, Ui.NAVY, true))
        if (t.optString("text").isNotEmpty()) addView(Ui.text(c, t.optString("text"), 14f), Ui.gap(c, top = 4))
        val info = listOfNotNull(
            t.optString("assigneeName").takeIf { it.isNotEmpty() && it != "null" } ?: t.optString("pointName").takeIf { it.isNotEmpty() && it != "null" }?.let { "Вся точка: $it" },
            t.optString("due").takeIf { it.isNotEmpty() && it != "null" }?.let { "до " + Fmt.day(it) },
            "от " + t.optString("createdBy"),
        ).joinToString(" · ")
        addView(Ui.muted(c, info), Ui.gap(c, top = 4))
        val tags = Ui.row(c)
        if (t.optBoolean("needPhoto")) tags.addView(Ui.tag(c, "нужно фото", Ui.BLUE, Ui.SOFT_BLUE), Ui.gap(c, top = 6))
        if (t.optString("due") == Fmt.today() && t.optString("status") == "open") tags.addView(Ui.tag(c, "сегодня", Ui.ORANGE, Ui.SOFT_ORANGE), Ui.gap(c, left = 6, top = 6))
        if (waiting) tags.addView(Ui.tag(c, "сделано · ждёт отправки", Ui.ORANGE, Ui.SOFT_ORANGE), Ui.gap(c, left = 6, top = 6))
        addView(tags)
        if (t.optString("status") != "open") {
            addView(Ui.muted(c, "Сделал(а) " + t.optString("doneBy") + " · " + Fmt.dayTime(t.optString("doneAt"))), Ui.gap(c, top = 6))
            if (t.optString("doneNote").isNotEmpty()) addView(Ui.text(c, t.optString("doneNote"), 14f))
            photoView(t.optString("donePhoto").takeIf { it.isNotEmpty() && it != "null" })?.let { addView(it, Ui.gap(c, top = 6)) }
        }
        val mine = t.optLong("assigneeId") == meId() || (t.isNull("assigneeId") && t.optLong("pointId") == me().optLong("pointId"))
        when (t.optString("status")) {
            "open" -> {
                if (!waiting && (mine || canEdit())) addView(Ui.button(c, "Сделано") { doneTaskDialog(t) }, Ui.fill().apply { topMargin = Ui.dp(c, 10) })
                if (canEdit()) addView(Ui.button(c, "Убрать задачу", false) {
                    confirm("Убрать задачу «" + t.optString("title") + "»?") { act("checkTask", "Убрать задачу", mapOf("id" to t.optString("id"), "do" to "delete")) }
                }, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
            }
            "done" -> if (canEdit()) {
                val r = Ui.row(c)
                r.addView(Ui.button(c, "Принять") { act("checkTask", "Принять задачу", mapOf("id" to t.optString("id"), "do" to "accept")) }, Ui.weight())
                r.addView(Ui.button(c, "Вернуть", false) { act("checkTask", "Вернуть задачу", mapOf("id" to t.optString("id"), "do" to "reopen")) }, Ui.weight().apply { leftMargin = Ui.dp(c, 8) })
                addView(r, Ui.fill().apply { topMargin = Ui.dp(c, 10) })
            }
        }
    }

    private fun doneTaskDialog(t: JSONObject) {
        val key = "task." + t.optString("id")
        val box = Ui.column(this).apply { setPadding(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), 0) }
        val note = Ui.input(this, "Комментарий (необязательно)")
        box.addView(note, Ui.fill())
        box.addView(photoField(key, if (t.optBoolean("needPhoto")) "Фото — обязательно" else "Фото (если нужно)"), Ui.fill().apply { topMargin = Ui.dp(c, 10) })
        AlertDialog.Builder(this).setTitle(t.optString("title")).setView(box)
            .setPositiveButton("Отметить: сделано") { _, _ ->
                val photo = drafts[key]
                if (t.optBoolean("needPhoto") && photo == null) {
                    Toast.makeText(this, "К этой задаче нужно фото", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                act("doneTask", "Задача сделана · " + t.optString("title"), mapOf("id" to t.optString("id"), "note" to note.text.toString()),
                    if (photo != null) mapOf("photo" to photo) else emptyMap())
                dropDraft(key, keepFile = true)
            }
            .setNegativeButton("Отмена", null).show()
    }

    private fun newTaskDialog() {
        val box = Ui.column(this).apply { setPadding(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), 0) }
        val title = Ui.input(this, "Что сделать")
        val details = Ui.input(this, "Подробнее (необязательно)")
        val people = arr("people").filter { it.optBoolean("active", true) }
        val points = activePoints()
        val whom = people.map { "Сотрудник: " + (it.optString("name").ifEmpty { it.optString("phone") }) } + points.map { "Вся точка: " + it.optString("name") }
        val sp = spinner(whom, 0)
        var due = ""
        val dueBtn = Ui.button(this, "Срок: без срока", false) {}
        dueBtn.setOnClickListener { pickDay { d -> due = d; dueBtn.text = "Срок: " + Fmt.day(d) } }
        val needPhoto = CheckBox(this)
        needPhoto.text = "Нужно фото «сделано»"
        box.addView(title, Ui.fill())
        box.addView(details, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
        box.addView(Ui.muted(this, "Кому"), Ui.gap(c, top = 8))
        box.addView(sp, Ui.fill())
        box.addView(dueBtn, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
        box.addView(needPhoto)
        AlertDialog.Builder(this).setTitle("Новая задача").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Добавить") { _, _ ->
                if (whom.isEmpty()) return@setPositiveButton
                val i = sp.selectedItemPosition
                val f = hashMapOf("title" to title.text.toString(), "text" to details.text.toString(), "due" to due, "needPhoto" to if (needPhoto.isChecked) "1" else "0")
                if (i < people.size) f["assigneeId"] = people[i].optString("id") else f["pointId"] = points[i - people.size].optString("id")
                act("createTask", "Новая задача · " + title.text.toString(), f)
            }
            .setNegativeButton("Отмена", null).show()
    }

    // ---------- Фотоотчёты ----------

    private fun reportsScreen(): View = page {
        addView(Ui.title(c, "Фотоотчёты"))
        if (isWorker()) addView(reportForm())
        val pending = Store.pending(c).filter { it.optString("op") == "sendReport" }
        for (p in pending) addView(Ui.card(c).apply {
            addView(Ui.text(c, p.optString("title"), 15f, Ui.NAVY, true))
            addView(Ui.tag(c, "ждёт отправки · " + Fmt.dayTime(p.optLong("at")), Ui.ORANGE, Ui.SOFT_ORANGE), Ui.gap(c, top = 6))
        })
        val reports = arr("reports")
        if (reports.isNotEmpty()) addView(Ui.text(c, if (isManager()) "Последние отчёты" else "Мои отчёты", 15f, Ui.MUTED, true).apply { setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 6)) })
        for (r in reports) addView(reportCard(r))
    }

    private fun reportForm(): View = Ui.card(c).apply {
        addView(Ui.text(c, "Отправить фотоотчёт с точки", 16f, Ui.NAVY, true))
        val points = activePoints()
        if (points.isEmpty()) {
            addView(Ui.muted(c, "Точек пока нет: их добавляет руководитель."))
            return@apply
        }
        val sp = spinner(points.map { it.optString("name") }, points.indexOfFirst { it.optLong("id") == me().optLong("pointId") }.coerceAtLeast(0))
        val kind = spinner(KINDS.toList(), if (arr("shifts").any { it.optLong("userId") == meId() && it.optString("day") == Fmt.today() && it.optString("status") == "open" }) 1 else 0)
        addView(Ui.muted(c, "Точка"), Ui.gap(c, top = 8))
        addView(sp, Ui.fill())
        addView(Ui.muted(c, "Когда"), Ui.gap(c, top = 8))
        addView(kind, Ui.fill())
        val labels = strings(data()?.optJSONObject("settings")?.optJSONArray("checklist"))
        labels.forEachIndexed { i, label -> addView(photoField("report.$i", label), Ui.fill().apply { topMargin = Ui.dp(c, 10) }) }
        addView(photoField("report.extra", "Ещё фото (необязательно)"), Ui.fill().apply { topMargin = Ui.dp(c, 10) })
        val note = Ui.input(c, "Комментарий, например: разбита плитка у входа")
        addView(note, Ui.fill().apply { topMargin = Ui.dp(c, 10) })
        addView(Ui.button(c, "Отправить отчёт") {
            val files = HashMap<String, File>()
            labels.indices.forEach { i -> drafts["report.$i"]?.let { files["photo_$i"] = it } }
            drafts["report.extra"]?.let { files["photo_extra"] = it }
            if (files.isEmpty()) {
                Toast.makeText(c, "Добавьте хотя бы одно фото", Toast.LENGTH_LONG).show()
                return@button
            }
            val p = points[sp.selectedItemPosition]
            act("sendReport", "Фотоотчёт · " + KINDS[kind.selectedItemPosition] + " · " + p.optString("name"),
                mapOf("pointId" to p.optString("id"), "kind" to KINDS[kind.selectedItemPosition], "note" to note.text.toString()), files)
            labels.indices.forEach { dropDraft("report.$it", keepFile = true) }
            dropDraft("report.extra", keepFile = true)
            render()
        }, Ui.fill().apply { topMargin = Ui.dp(c, 12) })
        addView(Ui.muted(c, "Без интернета отчёт сохранится в телефоне и уйдёт сам. Фото уменьшаются автоматически.", 12f), Ui.gap(c, top = 6))
    }

    private fun reportCard(r: JSONObject): View = Ui.card(c).apply {
        val st = r.optString("status")
        val head = Ui.row(c)
        head.addView(Ui.text(c, r.optString("kind") + " · " + pointName(r.optLong("pointId")), 15f, Ui.NAVY, true), Ui.weight())
        head.addView(when (st) {
            "ok" -> Ui.tag(c, "принят", Ui.GREEN, Ui.SOFT_GREEN)
            "redo" -> Ui.tag(c, "переделать", Ui.RED, Ui.SOFT_ORANGE)
            else -> Ui.tag(c, "на проверке", Ui.BLUE, Ui.SOFT_BLUE)
        })
        addView(head, Ui.fill())
        addView(Ui.muted(c, r.optString("userName") + " · " + Fmt.dayTime(r.optString("createdAt"))), Ui.gap(c, top = 2))
        if (r.optString("note").isNotEmpty()) addView(Ui.text(c, r.optString("note"), 14f), Ui.gap(c, top = 4))
        val items = r.optJSONArray("items")
        val strip = Ui.row(c)
        for (i in 0 until (items?.length() ?: 0)) {
            val it = items!!.getJSONObject(i)
            val cell = Ui.column(c)
            photoView(it.optString("photo"), 96)?.let { v -> cell.addView(v) }
            cell.addView(Ui.text(c, it.optString("label"), 11f, Ui.MUTED).apply { maxWidth = Ui.dp(c, 96) })
            strip.addView(cell, Ui.gap(c, left = if (i == 0) 0 else 8))
        }
        addView(HorizontalScrollView(c).apply { addView(strip) }, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
        if (r.optString("reviewNote").isNotEmpty()) addView(Ui.text(c, "Руководитель: " + r.optString("reviewNote"), 14f), Ui.gap(c, top = 6))
        if (canEdit() && st == "new") {
            val row = Ui.row(c)
            row.addView(Ui.button(c, "Принять") { act("reviewReport", "Отчёт принят", mapOf("id" to r.optString("id"), "status" to "ok")) }, Ui.weight())
            row.addView(Ui.button(c, "Переделать", false) {
                ask("Что переделать?", "Комментарий для сотрудника") { note -> act("reviewReport", "Отчёт: переделать", mapOf("id" to r.optString("id"), "status" to "redo", "note" to note)) }
            }, Ui.weight().apply { leftMargin = Ui.dp(c, 8) })
            addView(row, Ui.fill().apply { topMargin = Ui.dp(c, 10) })
        }
    }

    // ---------- Чат ----------

    private fun chatScreen(): View {
        val wrap = Ui.column(this)
        val scroll = ScrollView(this)
        val list = Ui.column(this).apply { setPadding(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12)) }
        val chat = arr("chat")
        if (chat.isEmpty()) list.addView(Ui.muted(this, "Сообщений пока нет. Напишите первым!", 14f))
        for (m in chat) list.addView(bubble(m.optString("name"), m.optString("text"), m.optString("photo").takeIf { it.isNotEmpty() && it != "null" }, null,
            Fmt.dayTime(m.optString("at")), m.optBoolean("mine"), false, m))
        for (p in Store.pending(this).filter { it.optString("op") == "sendMessage" }) {
            val f = p.optJSONObject("files")?.optString("photo")?.takeIf { it.isNotEmpty() }?.let { File(it) }
            list.addView(bubble("Вы", p.optJSONObject("fields")?.optString("text") ?: "", null, f, Fmt.dayTime(p.optLong("at")), true, true, null))
        }
        scroll.addView(list)
        wrap.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val input = Ui.row(this).apply {
            setBackgroundColor(Color.WHITE)
            setPadding(Ui.dp(c, 8), Ui.dp(c, 6), Ui.dp(c, 8), Ui.dp(c, 6))
        }
        val photo = drafts["chat"]
        val cam = Ui.button(this, if (photo != null) "Фото ✓" else "Фото", false) { pickPhoto("chat") }
        val field = Ui.input(this, "Сообщение")
        field.maxLines = 4
        val send = Ui.button(this, "Отпр.") {
            val txt = field.text.toString().trim()
            val ph = drafts["chat"]
            if (txt.isEmpty() && ph == null) return@button
            act("sendMessage", "Сообщение в чат", mapOf("text" to txt), if (ph != null) mapOf("photo" to ph) else emptyMap())
            dropDraft("chat", keepFile = true)
        }
        input.addView(cam)
        input.addView(field, Ui.weight().apply { leftMargin = Ui.dp(c, 6); rightMargin = Ui.dp(c, 6) })
        input.addView(send)
        wrap.addView(input, Ui.fill())
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        return wrap
    }

    private fun bubble(name: String, text: String, photo: String?, local: File?, time: String, mine: Boolean, waiting: Boolean, m: JSONObject?): View {
        val outer = LinearLayout(this).apply { gravity = if (mine) Gravity.END else Gravity.START }
        val b = Ui.column(this).apply {
            background = Ui.round(if (mine) Ui.SOFT_BLUE else Color.WHITE, Ui.dp(c, 14).toFloat(), 1, Ui.LINE)
            setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8))
        }
        if (!mine) b.addView(Ui.text(this, name, 13f, Ui.BLUE, true))
        if (text.isNotEmpty()) b.addView(Ui.text(this, text, 15f))
        if (photo != null) photoView(photo, 200)?.let { b.addView(it, Ui.gap(c, top = 4)) }
        if (local != null) localPhoto(local, 200)?.let { b.addView(it, Ui.gap(c, top = 4)) }
        b.addView(Ui.text(this, if (waiting) "$time · ждёт отправки" else time, 11f, if (waiting) Ui.ORANGE else Ui.MUTED))
        if (m != null && (mine || canEdit())) b.setOnLongClickListener {
            confirm("Убрать это сообщение из чата?") { act("hideMessage", "Убрать сообщение", mapOf("id" to m.optString("id"))) }
            true
        }
        outer.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = Ui.dp(c, 6)
            if (mine) leftMargin = Ui.dp(c, 48) else rightMargin = Ui.dp(c, 48)
        })
        return outer
    }

    // ---------- Зарплата (сотрудник) ----------

    private fun moneyScreen(): View = page {
        val d = monthView ?: data() ?: JSONObject()
        val month = d.optString("month")
        val nav = Ui.row(c)
        nav.addView(Ui.button(c, "‹", false) { openMonth(Fmt.shiftMonth(month, -1)) })
        nav.addView(Ui.text(c, Fmt.month(month), 18f, Ui.NAVY, true).apply { gravity = Gravity.CENTER }, Ui.weight())
        nav.addView(Ui.button(c, "›", false) { openMonth(Fmt.shiftMonth(month, 1)) })
        addView(nav, Ui.fill().apply { bottomMargin = Ui.dp(c, 10) })
        if (monthView != null) addView(Ui.muted(c, "Этот месяц открыт с сервера. Без сети в телефоне хранится только текущий.", 12f).apply { setPadding(0, 0, 0, Ui.dp(c, 8)) })
        addView(payCard(d.optJSONObject("myPay"), "Итого за месяц"))
        addView(shiftsCard(jarr(d, "shifts").filter { it.optLong("userId") == meId() }))
        addView(moneyCard(jarr(d, "money").filter { it.optLong("userId") == meId() }, false))
    }

    private fun openMonth(month: String) {
        if (month == data()?.optString("month")) { monthView = null; render(); return }
        bar.text = "Загружаю " + Fmt.month(month).lowercase() + "…"
        bg.execute {
            val r = try { Sync.month(this, month) } catch (e: ApiException) { null }
            main.post {
                if (r == null) Toast.makeText(this, "Нет связи: другие месяцы открываются только с интернетом", Toast.LENGTH_LONG).show()
                else monthView = r
                render()
            }
        }
    }

    /** Смены за месяц. person — руководителю: нажатие на смену открывает её правку. */
    private fun shiftsCard(shifts: List<JSONObject>, person: JSONObject? = null): View = Ui.card(c).apply {
        addView(Ui.text(c, "Смены", 16f, Ui.NAVY, true))
        if (person != null && shifts.isNotEmpty()) addView(Ui.muted(c, "Нажмите на смену, чтобы поправить или убрать", 12f))
        if (shifts.isEmpty()) addView(Ui.muted(c, "Смен в этом месяце нет"))
        for (s in shifts) {
            val r = Ui.row(c)
            val time = if (s.isNull("startedAt")) "" else " · " + Fmt.time(s.optString("startedAt")) + "–" + (if (s.isNull("endedAt")) "…" else Fmt.time(s.optString("endedAt")))
            r.addView(Ui.column(c).apply {
                addView(Ui.text(c, Fmt.day(s.optString("day")) + time, 14f, Ui.NAVY, true))
                addView(Ui.muted(c, pointName(s.optLong("pointId")) + " · " + s.optString("statusText")))
            }, Ui.weight())
            if (s.optInt("lateMin") > 0) r.addView(Ui.tag(c, "+" + s.optInt("lateMin") + " мин", Ui.ORANGE, Ui.SOFT_ORANGE))
            if (s.optBoolean("offline")) r.addView(Ui.tag(c, "без сети", Ui.MUTED, Ui.PAGE), Ui.gap(c, left = 4))
            val paid = s.optString("status") == "open" || s.optString("status") == "done"
            r.addView(Ui.text(c, if (paid) Fmt.rub(s.optInt("rate")) else "—", 14f, Ui.NAVY, true), Ui.gap(c, left = 8))
            if (s.optString("note").isNotEmpty()) addView(Ui.muted(c, s.optString("note"), 12f))
            if (person != null) r.setOnClickListener { shiftDialog(person, s) }
            addView(r, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
        }
    }

    private fun moneyCard(money: List<JSONObject>, manage: Boolean): View = Ui.card(c).apply {
        addView(Ui.text(c, "Премии, штрафы, выдано", 16f, Ui.NAVY, true))
        if (money.isEmpty()) addView(Ui.muted(c, "Записей нет"))
        for (m in money) {
            val kind = m.optString("kind")
            val (label, color, sign) = when (kind) {
                "bonus" -> Triple("Премия", Ui.GREEN, "+ ")
                "fine" -> Triple("Штраф", Ui.RED, "− ")
                else -> Triple("Выдано", Ui.NAVY, "")
            }
            val r = Ui.row(c)
            val left = Ui.column(c)
            left.addView(Ui.text(c, label + " · " + Fmt.day(m.optString("day")), 14f, Ui.NAVY, true))
            val reason = listOf(m.optString("reason"), "записал(а) " + m.optString("byName")).filter { it.isNotEmpty() }.joinToString(" · ")
            left.addView(Ui.muted(c, reason))
            r.addView(left, Ui.weight())
            val amount = Ui.text(c, sign + Fmt.rub(m.optInt("amount")), 15f, color, true)
            if (m.optBoolean("cancelled")) {
                amount.paintFlags = amount.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                amount.setTextColor(Ui.MUTED)
            }
            r.addView(amount)
            addView(r, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
            if (m.optBoolean("cancelled")) addView(Ui.muted(c, "отменено", 12f))
            else if (manage && canEdit() && (kind != "payout" || isOwner())) addView(Ui.button(c, "Отменить запись", false) {
                confirm("Отменить: $label " + Fmt.rub(m.optInt("amount")) + "?") { act("cancelMoney", "Отменить: $label", mapOf("id" to m.optString("id"))) }
            }, Ui.gap(c, top = 4))
        }
    }

    // ---------- Люди (руководитель) ----------

    private fun peopleScreen(): View = page {
        val head = Ui.row(c)
        head.addView(Ui.title(c, "Люди · " + Fmt.month(data()?.optString("month") ?: "").lowercase()), Ui.weight())
        if (canEdit()) head.addView(Ui.button(c, "+ Сотрудник", false) { addPersonDialog() })
        addView(head, Ui.fill())
        val people = arr("people")
        if (people.isEmpty()) addView(Ui.muted(c, "Сотрудников с личным кабинетом пока нет.", 14f))
        val pay = data()?.optJSONObject("pay") ?: JSONObject()
        var total = 0
        for (p in people) {
            val pp = pay.optJSONObject(p.optString("id")) ?: JSONObject()
            total += pp.optInt("left")
            addView(Ui.card(c).apply {
                val r = Ui.row(c)
                r.addView(Ui.column(c).apply {
                    addView(Ui.text(c, p.optString("name").ifEmpty { p.optString("phone") }, 16f, Ui.NAVY, true))
                    addView(Ui.muted(c, listOf(p.optString("position"), pointName(p.optLong("pointId")), "ставка " + Fmt.rub(p.optInt("rate"))).filter { it.isNotEmpty() }.joinToString(" · ")))
                    addView(Ui.muted(c, "Смен: " + pp.optInt("shifts") + " · заработано " + Fmt.rub(pp.optInt("earned")) + (if (pp.optInt("fine") > 0) " · штрафы " + Fmt.rub(pp.optInt("fine")) else "")))
                }, Ui.weight())
                r.addView(Ui.column(c).apply {
                    gravity = Gravity.END
                    addView(Ui.muted(c, "осталось", 12f))
                    addView(Ui.text(c, Fmt.rub(pp.optInt("left")), 16f, Ui.BLUE, true))
                })
                addView(r, Ui.fill())
                if (!p.optBoolean("active", true)) addView(Ui.tag(c, "вход закрыт", Ui.MUTED, Ui.PAGE), Ui.gap(c, top = 6))
                setOnClickListener { personView = p.optLong("id"); render() }
            })
        }
        if (people.isNotEmpty()) addView(Ui.text(c, "Всего осталось выдать: " + Fmt.rub(total), 15f, Ui.NAVY, true).apply { setPadding(0, Ui.dp(c, 4), 0, 0) })
    }

    private fun personScreen(id: Long): View = page {
        val p = arr("people").firstOrNull { it.optLong("id") == id } ?: JSONObject()
        val back = Ui.button(c, "‹ Все сотрудники", false) { personView = 0; render() }
        addView(back, Ui.gap(c))
        addView(Ui.title(c, p.optString("name").ifEmpty { p.optString("phone") }))
        addView(Ui.muted(c, listOf(p.optString("phone"), p.optString("position"), pointName(p.optLong("pointId")), "ставка " + Fmt.rub(p.optInt("rate"))).filter { it.isNotEmpty() }.joinToString(" · ")).apply { setPadding(0, 0, 0, Ui.dp(c, 10)) })
        if (canEdit()) {
            val r1 = Ui.row(c)
            r1.addView(Ui.button(c, "Штраф", false) { moneyDialog(p, "fine") }, Ui.weight())
            r1.addView(Ui.button(c, "Премия", false) { moneyDialog(p, "bonus") }, Ui.weight().apply { leftMargin = Ui.dp(c, 8) })
            if (isOwner()) r1.addView(Ui.button(c, "Выдано", false) { moneyDialog(p, "payout") }, Ui.weight().apply { leftMargin = Ui.dp(c, 8) })
            addView(r1, Ui.fill())
            val r2 = Ui.row(c)
            r2.addView(Ui.button(c, "Смена в табель", false) { shiftDialog(p) }, Ui.weight())
            r2.addView(Ui.button(c, "Ставка, точка", false) { personDialog(p) }, Ui.weight().apply { leftMargin = Ui.dp(c, 8) })
            addView(r2, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
            addView(Ui.button(c, "Новый пароль для входа", false) {
                confirm("Создать новый пароль? Старый перестанет работать, сотрудник выйдет на всех телефонах.") {
                    direct("resetPassword", mapOf("id" to id.toString()), "Нет связи: новый пароль создаётся только с интернетом") { r ->
                        val err = r.optString("error")
                        val text = if (err.isNotEmpty()) err else r.optString("ok") + "\n\nВход: " + r.optString("phone") + "\nПароль: " + r.optString("password") +
                            "\n\nПередайте пароль сотруднику. Больше он нигде не покажется."
                        AlertDialog.Builder(this@CrmActivity).setMessage(text).setPositiveButton("Готово", null).show()
                    }
                }
            }, Ui.fill().apply { topMargin = Ui.dp(c, 8); bottomMargin = Ui.dp(c, 10) })
        }
        addView(payCard(data()?.optJSONObject("pay")?.optJSONObject(id.toString()), "Зарплата за " + Fmt.month(data()?.optString("month") ?: "").lowercase()))
        addView(shiftsCard(arr("shifts").filter { it.optLong("userId") == id }, if (canEdit()) p else null))
        addView(moneyCard(arr("money").filter { it.optLong("userId") == id }, true))
        if (canEdit() && id != meId() && p.optBoolean("active", true)) addView(Ui.button(c, "Закрыть личный кабинет (уволился)", false) {
            confirm("Закрыть личный кабинет сотрудника? История смен и денег останется.") { act("closePerson", "Закрыть кабинет · " + p.optString("name"), mapOf("id" to id.toString())); personView = 0 }
        }, Ui.fill())
    }

    private fun moneyDialog(p: JSONObject, kind: String) {
        val title = when (kind) { "fine" -> "Штраф"; "bonus" -> "Премия"; else -> "Выдано (аванс, зарплата)" }
        val box = Ui.column(this).apply { setPadding(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), 0) }
        val amount = Ui.input(this, "Сумма, ₽", InputType.TYPE_CLASS_NUMBER)
        val reason = Ui.input(this, if (kind == "payout") "Комментарий (необязательно)" else "Причина — сотрудник её увидит")
        if (kind == "fine") {
            val presets = data()?.optJSONObject("settings")?.optJSONArray("fines")
            val row = Ui.column(this)
            for (i in 0 until (presets?.length() ?: 0)) {
                val f = presets!!.getJSONObject(i)
                row.addView(Ui.button(this, f.optString("reason") + " — " + Fmt.rub(f.optInt("amount")), false) {
                    amount.setText(f.optInt("amount").toString())
                    reason.setText(f.optString("reason"))
                }, Ui.fill().apply { bottomMargin = Ui.dp(c, 6) })
            }
            box.addView(row, Ui.fill())
        }
        box.addView(amount, Ui.fill())
        box.addView(reason, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
        AlertDialog.Builder(this).setTitle(title + " · " + p.optString("name")).setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Записать") { _, _ ->
                act("addMoney", title + " · " + p.optString("name") + " · " + amount.text + " ₽",
                    mapOf("userId" to p.optString("id"), "kind" to kind, "amount" to amount.text.toString(), "reason" to reason.text.toString(), "day" to Fmt.today()))
            }
            .setNegativeButton("Отмена", null).show()
    }

    /** Смена в табель: новая или правка существующей (shift). Можно без связи — уйдёт в очередь. */
    private fun shiftDialog(p: JSONObject, shift: JSONObject? = null) {
        val box = Ui.column(this).apply { setPadding(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), 0) }
        var day = shift?.optString("day") ?: Fmt.today()
        val dayBtn = Ui.button(this, "День: " + Fmt.day(day), false) {}
        if (shift == null) dayBtn.setOnClickListener { pickDay { d -> day = d; dayBtn.text = "День: " + Fmt.day(d) } }
        val points = activePoints()
        val wantPoint = shift?.optLong("pointId") ?: p.optLong("pointId")
        val sp = spinner(points.map { it.optString("name") }, points.indexOfFirst { it.optLong("id") == wantPoint }.coerceAtLeast(0))
        val statuses = listOf("planned" to "В графике", "done" to "Отработана", "open" to "На смене", "absent" to "Не вышел")
        val st = spinner(statuses.map { it.second }, statuses.indexOfFirst { it.first == shift?.optString("status") }.coerceAtLeast(0))
        val rate = Ui.input(this, "Ставка, ₽ (пусто — " + Fmt.rub(p.optInt("rate")) + ")", InputType.TYPE_CLASS_NUMBER).apply { if (shift != null) setText(shift.optInt("rate").toString()) }
        val late = Ui.input(this, "Опоздание, мин", InputType.TYPE_CLASS_NUMBER).apply { setText((shift?.optInt("lateMin") ?: 0).toString()) }
        val note = Ui.input(this, "Заметка (например: подменял Ивана)").apply { setText(shift?.optString("note") ?: "") }
        box.addView(dayBtn, Ui.fill())
        if (shift != null && !shift.isNull("startedAt")) box.addView(Ui.muted(this, "Отметка сотрудника: пришёл " + Fmt.time(shift.optString("startedAt")) +
            (if (shift.isNull("endedAt")) "" else ", ушёл " + Fmt.time(shift.optString("endedAt"))) + (if (shift.optBoolean("offline")) " · без сети" else "")), Ui.gap(c, top = 6))
        box.addView(Ui.muted(this, "Точка"), Ui.gap(c, top = 8))
        box.addView(sp, Ui.fill())
        box.addView(Ui.muted(this, "Что за смена"), Ui.gap(c, top = 8))
        box.addView(st, Ui.fill())
        box.addView(rate, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
        box.addView(late, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
        box.addView(note, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
        val dlg = AlertDialog.Builder(this).setTitle("Смена · " + p.optString("name")).setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Сохранить") { _, _ ->
                if (points.isEmpty()) return@setPositiveButton
                act("saveShift", "Табель · " + p.optString("name") + " · " + Fmt.day(day),
                    mapOf("userId" to p.optString("id"), "pointId" to points[sp.selectedItemPosition].optString("id"), "day" to day,
                        "status" to statuses[st.selectedItemPosition].first, "rate" to rate.text.toString(), "lateMin" to late.text.toString(), "note" to note.text.toString()))
            }
            .setNegativeButton("Отмена", null)
        if (shift != null) dlg.setNeutralButton("Убрать смену") { _, _ ->
            confirm("Убрать смену " + Fmt.day(day) + " из табеля?") {
                act("deleteShift", "Убрать смену · " + p.optString("name") + " · " + Fmt.day(day), mapOf("id" to shift.optString("id")))
            }
        }
        dlg.show()
    }

    private fun personDialog(p: JSONObject) {
        val box = Ui.column(this).apply { setPadding(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), 0) }
        val name = Ui.input(this, "Имя").apply { setText(p.optString("name")) }
        val position = Ui.input(this, "Должность").apply { setText(p.optString("position")) }
        val rate = Ui.input(this, "Ставка за смену, ₽", InputType.TYPE_CLASS_NUMBER).apply { setText(p.optInt("rate").toString()) }
        val points = activePoints()
        val names = listOf("Без точки") + points.map { it.optString("name") }
        val sp = spinner(names, points.indexOfFirst { it.optLong("id") == p.optLong("pointId") } + 1)
        box.addView(name, Ui.fill())
        box.addView(position, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
        box.addView(rate, Ui.fill().apply { topMargin = Ui.dp(c, 8) })
        box.addView(Ui.muted(this, "Основная точка"), Ui.gap(c, top = 8))
        box.addView(sp, Ui.fill())
        AlertDialog.Builder(this).setTitle(p.optString("name")).setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Сохранить") { _, _ ->
                val i = sp.selectedItemPosition
                act("savePerson", "Сотрудник · " + name.text, mapOf("id" to p.optString("id"), "name" to name.text.toString(), "position" to position.text.toString(),
                    "rate" to rate.text.toString(), "pointId" to (if (i == 0) "" else points[i - 1].optString("id"))))
            }
            .setNegativeButton("Отмена", null).show()
    }

    /** Новый сотрудник: только при связи — сервер сразу отдаёт пароль, его нужно показать один раз. */
    private fun addPersonDialog() {
        val box = Ui.column(this).apply { setPadding(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), 0) }
        val name = Ui.input(this, "Имя")
        val phone = Ui.input(this, "Телефон", InputType.TYPE_CLASS_PHONE)
        val position = Ui.input(this, "Должность (необязательно)")
        val rate = Ui.input(this, "Ставка за смену, ₽", InputType.TYPE_CLASS_NUMBER)
        val points = activePoints()
        val sp = spinner(listOf("Без точки") + points.map { it.optString("name") }, 0)
        listOf<View>(name, phone, position, rate).forEachIndexed { i, v -> box.addView(v, Ui.fill().apply { if (i > 0) topMargin = Ui.dp(c, 8) }) }
        box.addView(Ui.muted(this, "Основная точка"), Ui.gap(c, top = 8))
        box.addView(sp, Ui.fill())
        AlertDialog.Builder(this).setTitle("Новый сотрудник").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Добавить") { _, _ ->
                val i = sp.selectedItemPosition
                val item = JSONObject().put("op", "addPerson").put("key", java.util.UUID.randomUUID().toString().replace("-", "")).put("at", System.currentTimeMillis())
                    .put("fields", JSONObject(mapOf("name" to name.text.toString(), "phone" to phone.text.toString(), "position" to position.text.toString(),
                        "rate" to rate.text.toString(), "pointId" to (if (i == 0) "" else points[i - 1].optString("id"))) as Map<*, *>))
                val token = Store.token(this) ?: return@setPositiveButton
                bg.execute {
                    val r = try { Api.action(token, item) } catch (e: ApiException) { JSONObject().put("error", if (e.kind == ApiException.NET) "Нет связи: сотрудника можно добавить только с интернетом" else e.message) }
                    main.post {
                        val err = r.optString("error")
                        val pw = r.optString("password")
                        val text = when {
                            err.isNotEmpty() -> err
                            pw.isNotEmpty() -> r.optString("ok") + "\n\nВход: " + r.optString("phone") + "\nПароль: " + pw + "\n\nПередайте пароль сотруднику. Больше он нигде не покажется."
                            else -> r.optString("ok")
                        }
                        AlertDialog.Builder(this).setMessage(text).setPositiveButton("Готово", null).show()
                        syncNow()
                    }
                }
            }
            .setNegativeButton("Отмена", null).show()
    }

    // ---------- Фото ----------

    private var photoTarget: String?
        get() = getSharedPreferences("crm", MODE_PRIVATE).getString("photo.target", null)
        set(v) { getSharedPreferences("crm", MODE_PRIVATE).edit().putString("photo.target", v).apply() }

    /** Поле «фото»: подпись, миниатюра снятого, кнопки «Снять» и «Убрать». */
    private fun photoField(key: String, label: String): View = Ui.column(this).apply {
        val r = Ui.row(c)
        val f = drafts[key]
        r.addView(Ui.text(c, label, 14f, Ui.NAVY, f == null), Ui.weight())
        r.addView(Ui.button(c, if (f == null) "Снять" else "Переснять", f != null) { pickPhoto(key) })
        addView(r, Ui.fill())
        if (f != null) {
            val r2 = Ui.row(c)
            localPhoto(f, 72)?.let { r2.addView(it) }
            r2.addView(Ui.text(c, "Убрать", 14f, Ui.RED).apply {
                setPadding(Ui.dp(c, 12), 0, 0, 0)
                setOnClickListener { dropDraft(key, keepFile = false); render() }
            })
            addView(r2, Ui.gap(c, top = 6))
        }
    }

    private fun pickPhoto(key: String) {
        AlertDialog.Builder(this).setItems(arrayOf("Снять камерой", "Выбрать из галереи")) { _, which ->
            photoTarget = key
            if (which == 1) Photos.gallery(this)
            else if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA_PERM)
            else if (!Photos.camera(this)) Toast.makeText(this, "Не нашлось приложения камеры", Toast.LENGTH_LONG).show()
        }.show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        if (requestCode == REQ_CAMERA_PERM) {
            if (results.isNotEmpty() && results[0] == PackageManager.PERMISSION_GRANTED) {
                if (!Photos.camera(this)) Toast.makeText(this, "Не нашлось приложения камеры", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "Без разрешения на камеру фото можно выбрать из галереи", Toast.LENGTH_LONG).show()
            }
            return
        }
        super.onRequestPermissionsResult(requestCode, permissions, results)
    }

    @Deprecated("Результат камеры и галереи")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == Photos.REQ_CAMERA || requestCode == Photos.REQ_GALLERY) {
            val key = photoTarget
            val activity = this
            bg.execute {
                val f = Photos.onResult(activity, requestCode, resultCode, data)
                main.post {
                    if (f != null && key != null) {
                        drafts[key]?.delete()
                        drafts[key] = f
                        saveDrafts()
                        if (key.startsWith("task.")) {
                            // Окно «Сделано» закрылось на время камеры — откроем снова, фото уже в нём
                            val t = arr("tasks").firstOrNull { "task." + it.optString("id") == key }
                            render()
                            if (t != null) doneTaskDialog(t)
                            return@post
                        }
                    } else if (resultCode == RESULT_OK) {
                        Toast.makeText(activity, "Не удалось прочитать фото", Toast.LENGTH_LONG).show()
                    }
                    render()
                }
            }
            return
        }
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
    }

    private fun saveDrafts() {
        val o = JSONObject()
        drafts.forEach { (k, f) -> o.put(k, f.absolutePath) }
        getSharedPreferences("crm", MODE_PRIVATE).edit().putString("photo.drafts", o.toString()).apply()
    }

    private fun loadDrafts() {
        val raw = getSharedPreferences("crm", MODE_PRIVATE).getString("photo.drafts", null) ?: return
        try {
            val o = JSONObject(raw)
            o.keys().forEach { k -> File(o.optString(k)).takeIf { it.isFile }?.let { drafts[k] = it } }
        } catch (ignored: Exception) {
        }
    }

    /** keepFile — фото ушло в очередь (файл теперь её), иначе удаляем. */
    private fun dropDraft(key: String, keepFile: Boolean) {
        val f = drafts.remove(key)
        if (!keepFile) f?.delete()
        saveDrafts()
    }

    private fun photoView(path: String?, size: Int = 160): ImageView? {
        if (path.isNullOrEmpty()) return null
        val iv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.round(Ui.LINE, Ui.dp(c, 8).toFloat())
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, size), Ui.dp(c, size))
            setOnClickListener { showPhoto(path) }
        }
        Images.load(iv, path, 1200)
        return iv
    }

    private fun localPhoto(f: File, size: Int): ImageView? {
        val bmp = Photos.thumb(f, 600) ?: return null
        return ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageBitmap(bmp)
            clipToOutline = true
            background = Ui.round(Ui.LINE, Ui.dp(c, 8).toFloat())
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, size), Ui.dp(c, size))
        }
    }

    private fun showPhoto(path: String) {
        val iv = ImageView(this).apply { adjustViewBounds = true; setBackgroundColor(Color.BLACK) }
        Images.load(iv, path, 1600)
        AlertDialog.Builder(this).setView(iv).setPositiveButton("Закрыть", null).show()
    }

    // ---------- Мелочи ----------

    private fun page(fill: LinearLayout.() -> Unit): View {
        val col = Ui.column(this).apply { setPadding(Ui.dp(c, 16), Ui.dp(c, 16), Ui.dp(c, 16), Ui.dp(c, 24)) }
        col.fill()
        return ScrollView(this).apply { addView(col); isFillViewport = true }
    }

    private fun arr(name: String): List<JSONObject> = jarr(data(), name)

    private fun jarr(d: JSONObject?, name: String): List<JSONObject> {
        val a: JSONArray = d?.optJSONArray(name) ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    private fun strings(a: JSONArray?): List<String> = (0 until (a?.length() ?: 0)).map { a!!.optString(it) }

    private fun activePoints(): List<JSONObject> = arr("points").filter { it.optBoolean("active", true) }

    private fun pointName(id: Long): String = if (id <= 0) "" else arr("points").firstOrNull { it.optLong("id") == id }?.optString("name") ?: ""

    private fun personName(id: Long): String {
        if (id == meId()) return me().optString("name").ifEmpty { "Вы" }
        val p = arr("people").firstOrNull { it.optLong("id") == id } ?: return "Сотрудник"
        return p.optString("name").ifEmpty { p.optString("phone") }
    }

    private fun openTasksForMe(): Int {
        val pointId = me().optLong("pointId")
        return arr("tasks").count {
            it.optString("status") == "open" && (it.optLong("assigneeId") == meId() || (it.isNull("assigneeId") && pointId > 0 && it.optLong("pointId") == pointId))
        }
    }

    private fun spinner(items: List<String>, selected: Int): Spinner = Spinner(this).apply {
        adapter = ArrayAdapter(c, android.R.layout.simple_spinner_dropdown_item, items)
        if (selected in items.indices) setSelection(selected)
        background = Ui.round(Color.WHITE, Ui.dp(c, 12).toFloat(), Ui.dp(c, 1), Ui.LINE)
        minimumHeight = Ui.dp(c, 48)
    }

    private fun confirm(text: String, yes: () -> Unit) {
        AlertDialog.Builder(this).setMessage(text).setPositiveButton("Да") { _, _ -> yes() }.setNegativeButton("Нет", null).show()
    }

    private fun ask(title: String, hint: String, done: (String) -> Unit) {
        val input = Ui.input(this, hint)
        val box = FrameLayout(this).apply { setPadding(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), 0); addView(input) }
        AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton("Готово") { _, _ -> done(input.text.toString()) }.setNegativeButton("Отмена", null).show()
    }

    private fun pickDay(done: (String) -> Unit) {
        val cal = Calendar.getInstance()
        DatePickerDialog(this, { _, y, m, d -> done(String.format(java.util.Locale.US, "%04d-%02d-%02d", y, m + 1, d)) },
            cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
        }
    }
}
