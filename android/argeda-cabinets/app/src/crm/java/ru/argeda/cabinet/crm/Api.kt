package ru.argeda.cabinet.crm

import org.json.JSONObject
import ru.argeda.cabinet.BuildConfig
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/** Ошибка связи с сервером ARGEDA. */
internal class ApiException(val kind: Int, message: String) : Exception(message) {
    companion object {
        /** Нет сети или сервер не ответил — повторим позже. */
        const val NET = 1
        /** Вход устарел или закрыт — нужно войти снова. */
        const val AUTH = 2
        /** Сервер разобрал запрос и отказал (неверный пароль, нет прав). Повторять бесполезно. */
        const val REFUSED = 3
        /** Сервер просит подождать («слишком часто»): связь есть, отправим позже, ничего не теряем. */
        const val BUSY = 4
    }
}

/**
 * Разговор с сервером ARGEDA (описание — docs/app-api-crm.md в argeda-site).
 * Все вызовы — не на главном потоке.
 */
internal object Api {
    const val SITE = "https://argeda.ru"
    private const val BASE = "$SITE/api/app/v1/crm"
    private val UA = "ArgedaApp/crm/" + BuildConfig.VERSION_NAME

    /** Адрес фото с сервера: /media/… → https://argeda.ru/media/… */
    fun mediaUrl(path: String?): String? = when {
        path.isNullOrEmpty() -> null
        path.startsWith("https://") -> path
        path.startsWith("/") -> SITE + path
        else -> null
    }

    fun login(phone: String, password: String): String {
        val body = JSONObject().put("phone", phone).put("password", password).toString().toByteArray(Charsets.UTF_8)
        val conn = open("$BASE/login", null)
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        val r = send(conn) { it.write(body) }
        return r.optString("token").ifEmpty { throw ApiException(ApiException.REFUSED, "Сервер не выдал вход") }
    }

    fun logout(token: String) {
        val conn = open("$BASE/logout", token)
        conn.requestMethod = "POST"
        conn.doOutput = true
        send(conn) { }
    }

    /** Все данные CRM. month — «2026-12», null — текущий месяц. */
    fun sync(token: String, month: String?): JSONObject {
        val q = if (month != null) "?month=" + URLEncoder.encode(month, "UTF-8") else ""
        return send(open("$BASE/sync$q", token), null)
    }

    /**
     * Одно действие из очереди. Ответ — { ok } или { error } (сервер разобрал действие).
     * Сеть/сервер недоступны — ApiException(NET), действие остаётся в очереди.
     */
    fun action(token: String, item: JSONObject): JSONObject {
        val boundary = "argeda" + UUID.randomUUID().toString().replace("-", "")
        val conn = open("$BASE/action", token)
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.readTimeout = 60000
        conn.setChunkedStreamingMode(64 * 1024)
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        return send(conn) { out ->
            val w = DataOutputStream(out)
            fun field(name: String, value: String) {
                w.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray(Charsets.UTF_8))
                w.write(value.toByteArray(Charsets.UTF_8))
                w.write("\r\n".toByteArray(Charsets.UTF_8))
            }
            field("op", item.optString("op"))
            field("key", item.optString("key"))
            field("at", item.optLong("at").toString())
            val fields = item.optJSONObject("fields")
            fields?.keys()?.forEach { field(it, fields.optString(it)) }
            val files = item.optJSONObject("files")
            files?.keys()?.forEach { name ->
                val f = File(files.optString(name))
                if (f.isFile) {
                    w.write(("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"; filename=\"${f.name}\"\r\n" +
                        "Content-Type: image/jpeg\r\n\r\n").toByteArray(Charsets.UTF_8))
                    f.inputStream().use { it.copyTo(w) }
                    w.write("\r\n".toByteArray(Charsets.UTF_8))
                }
            }
            w.write("--$boundary--\r\n".toByteArray(Charsets.UTF_8))
            w.flush()
        }
    }

    // ---------- Общее ----------

    private fun open(url: String, token: String?): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.useCaches = false
        conn.instanceFollowRedirects = false
        conn.setRequestProperty("Accept", "application/json")
        conn.setRequestProperty("User-Agent", UA)
        if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
        return conn
    }

    private fun send(conn: HttpURLConnection, write: ((java.io.OutputStream) -> Unit)?): JSONObject {
        try {
            if (write != null) conn.outputStream.use { write(it) }
            val code = conn.responseCode
            val stream = if (code < 400) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val json = try { JSONObject(text) } catch (e: Exception) { null }
            val message = json?.optJSONObject("error")?.optString("message")
            when {
                code == 401 -> throw ApiException(ApiException.AUTH, message ?: "Войдите снова")
                code == 429 -> throw ApiException(ApiException.BUSY, message ?: "Сервер просит подождать, отправим позже")
                code >= 500 -> throw ApiException(ApiException.NET, message ?: "Сервер ARGEDA не отвечает, повторим позже")
                code >= 400 -> throw ApiException(ApiException.REFUSED, message ?: "Сервер отказал ($code)")
                json == null -> throw ApiException(ApiException.NET, "Сервер ARGEDA ответил непонятно, повторим позже")
                else -> return json
            }
        } catch (e: IOException) {
            throw ApiException(ApiException.NET, "Нет связи с сервером ARGEDA")
        } finally {
            conn.disconnect()
        }
    }
}
