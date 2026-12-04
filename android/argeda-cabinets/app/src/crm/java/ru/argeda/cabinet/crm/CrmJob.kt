package ru.argeda.cabinet.crm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import org.json.JSONObject
import ru.argeda.cabinet.R

/**
 * Фон: раз в 15 минут, когда есть сеть, отправляет очередь и забирает новое с сервера ARGEDA.
 * О новом сообщении в чате, новой задаче, штрафе или премии — уведомление.
 */
class CrmJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            var again = false
            try {
                val r = Sync.run(this)
                again = !r.online
                if (r.online && !r.loggedOut) Alerts.check(this)
            } catch (e: Exception) {
                again = true
            }
            jobFinished(params, again)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        private const val JOB_ID = 7301
        private const val JOB_NOW = 7302

        /** Раз в 15 минут при любой сети; переживает перезагрузку. */
        fun schedule(c: Context) {
            val js = c.getSystemService(JobScheduler::class.java) ?: return
            if (js.getPendingJob(JOB_ID) != null) return
            js.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(c, CrmJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(JobInfo.getMinPeriodMillis())
                    .setPersisted(true)
                    .build()
            )
        }

        /** Отправить очередь, как только появится сеть (даже если приложение закрыли). */
        fun sendWhenOnline(c: Context) {
            val js = c.getSystemService(JobScheduler::class.java) ?: return
            js.schedule(
                JobInfo.Builder(JOB_NOW, ComponentName(c, CrmJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build()
            )
        }

        fun cancel(c: Context) {
            val js = c.getSystemService(JobScheduler::class.java) ?: return
            js.cancel(JOB_ID)
            js.cancel(JOB_NOW)
        }
    }
}

/** После перезагрузки телефона или обновления приложения снова включает фоновую синхронизацию. */
class CrmBoot : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (Store.token(context) == null) return
        CrmJob.schedule(context)
        if (Store.pending(context).isNotEmpty()) CrmJob.sendWhenOnline(context)
    }
}

/** Уведомления о новом: сравниваем свежие данные с тем, что человек уже видел. */
internal object Alerts {
    private const val CH = "crm"
    @Volatile
    var screenOpen = false

    fun check(c: Context) {
        val d = Store.data(c) ?: return
        val meId = d.optJSONObject("me")?.optLong("id") ?: return
        val first = Store.getLong(c, "seen.init") == 0L
        val chat = d.optJSONArray("chat")
        val tasks = d.optJSONArray("tasks")
        val money = d.optJSONArray("money")

        var chatMax = Store.getLong(c, "seen.chat")
        var lastMsg: JSONObject? = null
        for (i in 0 until (chat?.length() ?: 0)) {
            val m = chat!!.getJSONObject(i)
            if (m.optLong("id") > chatMax) {
                chatMax = m.optLong("id")
                if (!m.optBoolean("mine")) lastMsg = m
            }
        }
        var taskMax = Store.getLong(c, "seen.task")
        var newTask: JSONObject? = null
        for (i in 0 until (tasks?.length() ?: 0)) {
            val t = tasks!!.getJSONObject(i)
            if (t.optLong("id") > taskMax) {
                taskMax = t.optLong("id")
                if (t.optString("status") == "open") newTask = t
            }
        }
        var moneyMax = Store.getLong(c, "seen.money")
        var newMoney: JSONObject? = null
        for (i in 0 until (money?.length() ?: 0)) {
            val m = money!!.getJSONObject(i)
            if (m.optLong("id") > moneyMax) {
                moneyMax = m.optLong("id")
                if (m.optLong("userId") == meId && m.optString("kind") != "payout") newMoney = m
            }
        }
        Store.putLong(c, "seen.chat", chatMax)
        Store.putLong(c, "seen.task", taskMax)
        Store.putLong(c, "seen.money", moneyMax)
        Store.putLong(c, "seen.init", 1)
        if (first || screenOpen) return
        lastMsg?.let { notify(c, 1, "Чат: " + it.optString("name"), it.optString("text").ifEmpty { "Фото" }, "chat") }
        newTask?.let { notify(c, 2, "Новая задача", it.optString("title"), "tasks") }
        newMoney?.let {
            val what = if (it.optString("kind") == "fine") "Штраф" else "Премия"
            notify(c, 3, "$what ${Fmt.rub(it.optInt("amount"))}", it.optString("reason"), "money")
        }
    }

    private fun notify(c: Context, id: Int, title: String, text: String, tab: String) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CH, "CRM: чат, задачи, штрафы", NotificationManager.IMPORTANCE_HIGH))
        val open = Intent(c, CrmActivity::class.java).putExtra(CrmActivity.EXTRA_TAB, tab)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val tap = PendingIntent.getActivity(c, id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(c, CH)
            .setSmallIcon(R.drawable.ic_mono)
            .setColor(Ui.BLUE)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        try {
            nm.notify(id, n)
        } catch (e: SecurityException) {
            // уведомления запрещены — ничего страшного
        }
    }
}
