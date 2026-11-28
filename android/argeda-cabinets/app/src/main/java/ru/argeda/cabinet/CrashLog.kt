package ru.argeda.cabinet

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Отчёты о вылетах. Если приложение упало, перед закрытием записываем коротко, где и что сломалось
 * (версия, модель телефона, Android, место в коде) — без личных данных, адресов страниц и входа.
 * При следующем запуске отчёты уходят на сервер: POST <url> с JSON. Пока сервер такого адреса не знает
 * (404/405/501) или лежит, отчёты ждут на телефоне — не больше 5 и не дольше 30 дней. Описание: docs/ispravleniya-1-25.md.
 */
internal object CrashLog {
    private const val DIR = "crashes"
    private const val KEEP = 5
    private const val MAX_AGE = 30L * 24 * 60 * 60 * 1000

    fun install(c: Context, app: String, version: String, code: Int) {
        val ctx = c.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(object : Thread.UncaughtExceptionHandler {
            override fun uncaughtException(t: Thread, e: Throwable) {
                try {
                    save(ctx, app, version, code, t, e)
                } catch (ignored: Throwable) {
                    // записать не вышло — главное не мешать системе закрыть приложение
                }
                prev?.uncaughtException(t, e)
            }
        })
    }

    private fun save(c: Context, app: String, version: String, code: Int, t: Thread, e: Throwable) {
        val dir = File(c.filesDir, DIR)
        if (!dir.isDirectory && !dir.mkdirs()) return
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        var stack = sw.toString()
        if (stack.length > 8000) stack = stack.substring(0, 8000)
        val j = JSONObject()
            .put("app", app)
            .put("version", version)
            .put("code", code)
            .put("android", Build.VERSION.SDK_INT)
            .put("model", (Build.MANUFACTURER ?: "") + " " + (Build.MODEL ?: ""))
            .put("at", System.currentTimeMillis())
            .put("thread", t.name)
            .put("error", e.javaClass.name)
            .put("stack", stack)
        File(dir, "crash-" + System.currentTimeMillis() + ".json").writeText(j.toString(), Charsets.UTF_8)
        val files = dir.listFiles()?.sortedBy { it.name } ?: return
        if (files.size > KEEP) files.take(files.size - KEEP).forEach { it.delete() }
    }

    /** При запуске: отправить накопленные отчёты (в фоне). */
    fun sendPending(c: Context, url: String) {
        val dir = File(c.applicationContext.filesDir, DIR)
        val files = dir.listFiles() ?: return
        if (files.isEmpty()) return
        Thread({
            val old = System.currentTimeMillis() - MAX_AGE
            for (f in files.sortedBy { it.name }) {
                if (f.lastModified() < old) {
                    f.delete()
                    continue
                }
                try {
                    val body = f.readText(Charsets.UTF_8).toByteArray(Charsets.UTF_8)
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 10000
                    conn.readTimeout = 10000
                    conn.requestMethod = "POST"
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    try {
                        conn.outputStream.use { it.write(body) }
                        val code = conn.responseCode
                        if (code in 200..299 || code == 400 || code == 413) f.delete() // принят или сервер его не возьмёт никогда
                        else break // сервер ещё не готов — попробуем при следующем запуске
                    } finally {
                        conn.disconnect()
                    }
                } catch (e: Exception) {
                    break // нет связи
                }
            }
        }, "argeda-crash-send").start()
    }
}
