package ru.argeda.design

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

/**
 * Уведомления покупателю об этапах заказа: «Заказ A-425: Готов к выдаче».
 * Пока человек вошёл в аккаунт, раз в 15 минут (Android может реже, когда телефон спит) спрашиваем
 * GET /api/app/v1/orders тем же входом, что и страница, и сравниваем этапы с прошлыми.
 * Первая проверка только запоминает. Вход (токен) передаёт страница через мост: setSession.
 * Нажатие на уведомление открывает заказ в приложении. Сервер новых адресов для этого не требует.
 */
class OrderWatch : JobService() {
    private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        worker = Thread({
            try {
                check(applicationContext)
            } catch (ignored: Exception) {
                // нет сети или сервер недоступен: проверим в следующий раз
            }
            jobFinished(params, false)
        }, "argeda-orders").also { it.start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        worker?.interrupt()
        return true
    }

    companion object {
        private const val JOB_ID = 7
        private const val PREFS = "orders_watch"
        private const val CHANNEL = "orders"

        private val NAMES = mapOf(
            "new" to "Принят", "confirmed" to "Подтверждён", "in_work" to "Собираем",
            "ready" to "Готов к выдаче", "done" to "Выдан", "cancelled" to "Отменён",
        )

        private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        /** Страница вошла (token) или вышла (пусто). */
        fun setSession(c: Context, token: String?) {
            val p = prefs(c)
            val t = token?.trim() ?: ""
            if (t.isEmpty()) {
                p.edit().clear().apply()
                c.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
                return
            }
            if (p.getString("token", "") != t) p.edit().clear().putString("token", t).apply()
            schedule(c)
        }

        fun schedule(c: Context) {
            if (prefs(c).getString("token", "").isNullOrEmpty()) return
            val js = c.getSystemService(JobScheduler::class.java) ?: return
            if (js.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(c, OrderWatch::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(JobInfo.getMinPeriodMillis())
                .setPersisted(true)
                .build()
            try {
                js.schedule(job)
            } catch (ignored: RuntimeException) {
                // лимит заданий системы — попробуем при следующем запуске
            }
        }

        /** Страница показала свежие заказы: о том, что человек уже видел, не напоминаем. */
        fun seen(c: Context, json: String?) {
            if (json.isNullOrEmpty()) return
            val list = try {
                parse(json)
            } catch (e: Exception) {
                return
            }
            val e = prefs(c).edit()
            for ((num, st) in list) e.putString("o:$num", st.first + "|" + st.second)
            e.apply()
        }

        @Throws(Exception::class)
        fun check(c: Context) {
            val p = prefs(c)
            val token = p.getString("token", "") ?: ""
            if (token.isEmpty()) return
            val conn = URL(BuildConfig.API_BASE + "/orders").openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 15000
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", "ArgedaApp/argeda/" + BuildConfig.VERSION_NAME)
            val text: String
            try {
                val code = conn.responseCode
                if (code == 401) {
                    setSession(c, null) // вход истёк — молчим, пока человек не войдёт снова
                    return
                }
                if (code != 200) return
                text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }
            val first = !p.getBoolean("started", false)
            val e = p.edit().putBoolean("started", true)
            for ((num, st) in parse(text)) {
                val now = st.first + "|" + st.second
                val was = p.getString("o:$num", null)
                e.putString("o:$num", now)
                if (first || was == null || was == now) continue
                val name = st.second.ifEmpty { NAMES[st.first] ?: "" }
                if (name.isEmpty()) continue
                notify(c, num, c.getString(R.string.order_title, num, name), text(c, st.first))
            }
            e.apply()
        }

        private fun text(c: Context, status: String): String = when (status) {
            "ready" -> c.getString(R.string.order_ready)
            "cancelled" -> c.getString(R.string.order_cancelled)
            else -> c.getString(R.string.order_changed)
        }

        /** Номер заказа → (код этапа, подпись этапа). Сервер может отдать массив или { orders: [...] }. */
        private fun parse(json: String): List<Pair<String, Pair<String, String>>> {
            val t = json.trim()
            val arr: JSONArray = if (t.startsWith("[")) JSONArray(t) else {
                val o = JSONObject(t)
                o.optJSONArray("orders") ?: o.optJSONArray("items") ?: JSONArray()
            }
            val out = ArrayList<Pair<String, Pair<String, String>>>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val num = o.optString("number", "")
                if (num.isEmpty()) continue
                out.add(Pair(num, Pair(o.optString("status", ""), o.optString("status_text", ""))))
            }
            return out
        }

        private fun notify(c: Context, number: String, title: String, body: String) {
            val nm = c.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, c.getString(R.string.ch_orders), NotificationManager.IMPORTANCE_HIGH)
            )
            val open = Intent(Intent.ACTION_VIEW, Uri.parse("ru.argeda.design://order/" + Uri.encode(number)), c, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val id = 100 + abs(number.hashCode() % 9000)
            val tap = PendingIntent.getActivity(c, id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_mono)
                .setColor(c.getColor(R.color.blue))
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build()
            try {
                nm.notify(id, n)
            } catch (ignored: SecurityException) {
                // уведомления запрещены в настройках
            }
        }
    }
}
