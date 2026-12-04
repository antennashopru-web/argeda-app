package ru.argeda.cabinet.crm

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.ImageView
import ru.argeda.cabinet.PhotoProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Фото для CRM: снимок камерой телефона и выбор из галереи. Снимок сразу уменьшается (длинная сторона до 1600 px,
 * JPEG) и кладётся во внутреннюю папку очереди — так фотоотчёт без сети не теряется и уходит быстро, когда связь появится.
 */
internal object Photos {
    const val REQ_CAMERA = 7401
    const val REQ_GALLERY = 7402
    private const val MAX_SIDE = 1600

    /** Куда камера пишет снимок. Помним и в настройках: пока открыта камера, Android может выгрузить приложение. */
    private fun shotFile(a: Activity): File? =
        a.getSharedPreferences("crm", Activity.MODE_PRIVATE).getString("photo.shot", null)?.let { File(it) }

    private fun setShot(a: Activity, f: File?) {
        a.getSharedPreferences("crm", Activity.MODE_PRIVATE).edit().putString("photo.shot", f?.path).apply()
    }

    /** Открыть камеру. false — на телефоне нет приложения камеры. */
    fun camera(a: Activity): Boolean {
        val dir = File(a.cacheDir, PhotoProvider.DIR)
        if (!dir.isDirectory && !dir.mkdirs()) return false
        val old = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        dir.listFiles()?.forEach { if (it.lastModified() < old) it.delete() }
        val f = File(dir, "photo-" + System.currentTimeMillis() + ".jpg")
        val uri = Uri.parse("content://" + a.packageName + ".photos/" + f.name)
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri).addFlags(flags)
        i.clipData = ClipData.newRawUri("", uri)
        val apps = a.packageManager.queryIntentActivities(i, 0)
        if (apps.isEmpty()) return false
        for (r in apps) {
            try {
                a.grantUriPermission(r.activityInfo.packageName, uri, flags)
            } catch (ignored: RuntimeException) {
            }
        }
        setShot(a, f)
        return try {
            a.startActivityForResult(i, REQ_CAMERA)
            true
        } catch (e: RuntimeException) {
            false
        }
    }

    fun gallery(a: Activity) {
        val i = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        a.startActivityForResult(Intent.createChooser(i, "Выберите фото"), REQ_GALLERY)
    }

    /** Результат камеры или галереи → уменьшенный JPEG в папке очереди. null — отменили или файл не читается. */
    fun onResult(a: Activity, requestCode: Int, resultCode: Int, data: Intent?): File? {
        if (resultCode != Activity.RESULT_OK) return null
        return try {
            when (requestCode) {
                REQ_CAMERA -> shotFile(a)?.let { f -> if (f.length() > 0) shrink(a, f.inputStreamProvider(), exifOf(f)) else null }
                REQ_GALLERY -> data?.data?.let { u -> shrink(a, { a.contentResolver.openInputStream(u) }, 0) }
                else -> null
            }
        } catch (e: Exception) {
            null
        } finally {
            if (requestCode == REQ_CAMERA) {
                shotFile(a)?.delete()
                setShot(a, null)
            }
        }
    }

    private fun File.inputStreamProvider(): () -> java.io.InputStream? = { this.inputStream() }

    private fun exifOf(f: File): Int = try {
        when (ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (e: Exception) {
        0
    }

    private fun shrink(a: Activity, open: () -> java.io.InputStream?, rotate: Int): File? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        var bmp = open()?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
        val side = maxOf(bmp.width, bmp.height)
        if (side > MAX_SIDE || rotate != 0) {
            val k = if (side > MAX_SIDE) MAX_SIDE.toFloat() / side else 1f
            val m = Matrix().apply {
                postScale(k, k)
                postRotate(rotate.toFloat())
            }
            val scaled = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (scaled != bmp) bmp.recycle()
            bmp = scaled
        }
        val out = File(Store.photoDir(a), UUID.randomUUID().toString() + ".jpg")
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        bmp.recycle()
        return out
    }

    /** Миниатюра своего файла (снятого, ещё не отправленного). */
    fun thumb(f: File, size: Int): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= size) s *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    } catch (e: Exception) {
        null
    }
}

/** Фото с сервера ARGEDA (/media/…): качаются в фоне и хранятся в кэше телефона — без сети видны уже открытые. */
internal object Images {
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    fun load(view: ImageView, path: String?, size: Int) {
        val url = Api.mediaUrl(path) ?: return
        view.tag = url
        val dir = File(view.context.cacheDir, "img").apply { mkdirs() }
        val file = File(dir, md5(url) + ".jpg")
        pool.execute {
            try {
                if (!file.exists()) {
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 15000
                    conn.readTimeout = 30000
                    try {
                        if (conn.responseCode == 200) {
                            val part = File(file.path + ".part")
                            conn.inputStream.use { inp -> part.outputStream().use { inp.copyTo(it) } }
                            part.renameTo(file)
                        }
                    } finally {
                        conn.disconnect()
                    }
                }
                val bmp = if (file.exists()) Photos.thumb(file, size) else null
                if (bmp != null) main.post { if (view.tag == url) view.setImageBitmap(bmp) }
            } catch (e: Exception) {
                // нет сети — картинки не будет, текст всё равно виден
            }
        }
    }

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { String.format("%02x", it) }
}
