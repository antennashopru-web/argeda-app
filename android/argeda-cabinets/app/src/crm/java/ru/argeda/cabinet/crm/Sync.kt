package ru.argeda.cabinet.crm

import android.content.Context
import org.json.JSONObject

/**
 * Синхронизация с сервером ARGEDA: сначала отправляем очередь (по одному, по порядку),
 * потом забираем свежие данные. Вызывается с экрана, при появлении сети и раз в 15 минут в фоне.
 * Одновременно идёт только одна синхронизация.
 */
internal object Sync {
    class Result(val online: Boolean, val loggedOut: Boolean, val sent: Int, val message: String?)

    private val lock = Any()

    fun run(c: Context): Result {
        synchronized(lock) {
            val ctx = c.applicationContext
            val token = Store.token(ctx) ?: return Result(online = true, loggedOut = true, sent = 0, message = null)
            var sent = 0
            var busy: String? = null
            for (item in Store.pending(ctx)) {
                try {
                    val r = Api.action(token, item)
                    val key = item.optString("key")
                    val error = r.optString("error")
                    if (error.isNotEmpty()) {
                        Store.markFailed(ctx, key, error)
                    } else {
                        Store.remove(ctx, key)
                        val ok = r.optString("ok")
                        if (ok.isNotEmpty() && ok != "sent") Store.addNotice(ctx, ok)
                    }
                    sent++
                } catch (e: ApiException) {
                    if (e.kind == ApiException.REFUSED) {
                        Store.markFailed(ctx, item.optString("key"), e.message ?: "Сервер отказал")
                        continue
                    }
                    if (e.kind == ApiException.AUTH) return Result(online = true, loggedOut = true, sent = sent, message = e.message)
                    // Сервер просит подождать: остальное отправим позже по порядку, а свежие данные заберём сейчас
                    if (e.kind == ApiException.BUSY) {
                        busy = e.message
                        break
                    }
                    // Нет связи: остальное отправим в следующий раз, по порядку
                    return Result(online = false, loggedOut = false, sent = sent, message = e.message)
                }
            }
            return try {
                Store.saveData(ctx, Api.sync(token, null))
                Result(online = true, loggedOut = false, sent = sent, message = busy)
            } catch (e: ApiException) {
                Result(online = e.kind != ApiException.NET, loggedOut = e.kind == ApiException.AUTH, sent = sent, message = e.message)
            }
        }
    }

    /** Другой месяц для «Зарплаты»: только при связи, в телефоне хранится текущий. */
    fun month(c: Context, month: String): JSONObject {
        val token = Store.token(c) ?: throw ApiException(ApiException.AUTH, "Войдите снова")
        return Api.sync(token, month)
    }
}
