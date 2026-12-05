package ru.argeda.cabinet.crm

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Всё, что приложение CRM хранит в телефоне, чтобы работать без интернета:
 *  • токен входа (только во внутренней памяти приложения, наружу не попадает);
 *  • последние данные с сервера ARGEDA (data.json): смены, зарплата, задачи, отчёты, чат;
 *  • очередь действий (outbox.json): то, что сделали без сети и ещё не отправили. Фото очереди — в files/outbox.
 * Все записи идут через synchronized: очередь пишут и экран, и фоновая отправка.
 */
internal object Store {
    private const val PREFS = "crm"
    private val lock = Any()

    private fun prefs(c: Context): SharedPreferences = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------- Вход ----------

    fun token(c: Context): String? = prefs(c).getString("token", null)

    fun setToken(c: Context, token: String?) {
        prefs(c).edit().putString("token", token).apply()
    }

    /** Выход: стираем вход, данные и очередь (на этом телефоне может войти другой сотрудник). */
    fun clearAll(c: Context) {
        synchronized(lock) {
            prefs(c).edit().clear().apply()
            dataFile(c).delete()
            outboxFile(c).delete()
            photoDir(c).listFiles()?.forEach { it.delete() }
            cache = null
        }
    }

    // ---------- Данные с сервера ----------

    @Volatile
    private var cache: JSONObject? = null

    private fun dataFile(c: Context) = File(c.filesDir, "crm-data.json")

    fun data(c: Context): JSONObject? {
        cache?.let { return it }
        synchronized(lock) {
            val f = dataFile(c)
            if (!f.exists()) return null
            return try {
                JSONObject(f.readText(Charsets.UTF_8)).also { cache = it }
            } catch (e: Exception) {
                null
            }
        }
    }

    fun saveData(c: Context, d: JSONObject) {
        synchronized(lock) {
            val f = dataFile(c)
            val tmp = File(f.path + ".part")
            tmp.writeText(d.toString(), Charsets.UTF_8)
            tmp.renameTo(f)
            cache = d
            prefs(c).edit().putLong("syncedAt", System.currentTimeMillis()).apply()
        }
    }

    /** Когда данные последний раз пришли с сервера (0 — ни разу). */
    fun syncedAt(c: Context): Long = prefs(c).getLong("syncedAt", 0)

    fun getLong(c: Context, key: String): Long = prefs(c).getLong(key, 0)
    fun putLong(c: Context, key: String, v: Long) = prefs(c).edit().putLong(key, v).apply()

    // ---------- Очередь действий ----------

    private fun outboxFile(c: Context) = File(c.filesDir, "crm-outbox.json")
    fun photoDir(c: Context): File = File(c.filesDir, "outbox").apply { mkdirs() }

    fun outbox(c: Context): List<JSONObject> {
        synchronized(lock) {
            val f = outboxFile(c)
            if (!f.exists()) return emptyList()
            return try {
                val a = JSONArray(f.readText(Charsets.UTF_8))
                (0 until a.length()).map { a.getJSONObject(it) }
            } catch (e: Exception) {
                emptyList()
            }
        }
    }

    private fun writeOutbox(c: Context, list: List<JSONObject>) {
        val a = JSONArray()
        list.forEach { a.put(it) }
        val f = outboxFile(c)
        val tmp = File(f.path + ".part")
        tmp.writeText(a.toString(), Charsets.UTF_8)
        tmp.renameTo(f)
    }

    /**
     * Добавить действие. op — как на сервере (startShift, sendMessage…), title — подпись для человека
     * («Начать смену»), fields — поля формы, files — имя поля → файл фото (уже уменьшенный, в files/outbox).
     * Время действия запоминается сейчас: сервер запишет его, даже если отправка будет через час.
     */
    fun enqueue(c: Context, op: String, title: String, fields: Map<String, String>, files: Map<String, File> = emptyMap()): JSONObject {
        val item = JSONObject()
            .put("key", UUID.randomUUID().toString().replace("-", ""))
            .put("op", op)
            .put("title", title)
            .put("at", System.currentTimeMillis())
            .put("fields", JSONObject(fields as Map<*, *>))
            .put("files", JSONObject(files.mapValues { it.value.absolutePath } as Map<*, *>))
        synchronized(lock) {
            writeOutbox(c, outbox(c) + item)
        }
        return item
    }

    fun remove(c: Context, key: String) {
        synchronized(lock) {
            val list = outbox(c)
            list.filter { it.optString("key") == key }.forEach { deleteFiles(it) }
            writeOutbox(c, list.filter { it.optString("key") != key })
        }
    }

    /** Сервер отказал (например, «задача уже закрыта»): действие остаётся в списке с причиной, пока его не уберут. */
    fun markFailed(c: Context, key: String, error: String) {
        synchronized(lock) {
            writeOutbox(c, outbox(c).map { if (it.optString("key") == key) it.put("error", error) else it })
        }
    }

    /** «Отправить снова» (например, после исправления часов на телефоне): тот же ключ, сервер не задвоит. */
    fun retry(c: Context, key: String) {
        synchronized(lock) {
            writeOutbox(c, outbox(c).map { if (it.optString("key") == key) it.apply { remove("error") } else it })
        }
    }

    private fun deleteFiles(item: JSONObject) {
        val files = item.optJSONObject("files") ?: return
        files.keys().forEach { File(files.optString(it)).delete() }
    }

    /** Действия, которые ещё ждут отправки (без отказов сервера). */
    fun pending(c: Context): List<JSONObject> = outbox(c).filter { !it.has("error") }

    fun failed(c: Context): List<JSONObject> = outbox(c).filter { it.has("error") }

    // ---------- Ответы сервера на отправленные действия (показываем один раз) ----------

    fun addNotice(c: Context, text: String) {
        synchronized(lock) {
            val a = try { JSONArray(prefs(c).getString("notices", "[]")) } catch (e: Exception) { JSONArray() }
            a.put(text)
            prefs(c).edit().putString("notices", a.toString()).apply()
        }
    }

    fun takeNotices(c: Context): List<String> {
        synchronized(lock) {
            val a = try { JSONArray(prefs(c).getString("notices", "[]")) } catch (e: Exception) { JSONArray() }
            prefs(c).edit().remove("notices").apply()
            return (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }
        }
    }
}
