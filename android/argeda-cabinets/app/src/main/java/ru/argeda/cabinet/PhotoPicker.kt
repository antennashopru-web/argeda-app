package ru.argeda.cabinet

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import java.io.File

/**
 * Выбор файла для страницы (фото товара, документы, поиск по фото): окно «Камера или файлы».
 * Камера снимает в полном качестве в cache/photos (через [PhotoProvider]), файлы — как раньше, можно несколько сразу.
 * Если приложение объявило разрешение CAMERA, Android не даст открыть камеру без него — сначала спрашиваем.
 */
internal class PhotoPicker(private val a: Activity, private val reqPick: Int, private val reqPerm: Int) {
    private var callback: ValueCallback<Array<Uri>?>? = null
    private var params: WebChromeClient.FileChooserParams? = null
    private var photo: File? = null
    private var photoUri: Uri? = null

    /** Из onShowFileChooser. false — окно не открылось, WebView сам считает выбор отменённым. */
    fun open(cb: ValueCallback<Array<Uri>?>, p: WebChromeClient.FileChooserParams): Boolean {
        callback?.onReceiveValue(null)
        callback = cb
        params = p
        val camera = wantsPhoto(p) && hasCameraApp()
        if (camera && cameraBlocked()) {
            a.requestPermissions(arrayOf(Manifest.permission.CAMERA), reqPerm)
            return true
        }
        if (launch(camera)) return true
        callback = null
        return false
    }

    /** Ответ на вопрос о камере: разрешили — окно с камерой, нет — только файлы. */
    fun onPermission(granted: Boolean) {
        val cb = callback ?: return
        val p = params
        if (p != null && launch(granted && wantsPhoto(p) && hasCameraApp())) return
        callback = null
        cb.onReceiveValue(null)
    }

    /** Из onActivityResult. true — это был наш выбор файла. */
    fun onResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != reqPick) return false
        val cb = callback ?: return true
        callback = null
        val shot = photoUri
        val list = ArrayList<Uri>()
        if (resultCode == Activity.RESULT_OK) {
            val clip = data?.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) {
                    val u = clip.getItemAt(i).uri
                    if (u != null && u != shot) list.add(u)
                }
            }
            val one = data?.data
            if (list.isEmpty() && one != null && one != shot) list.add(one)
            val f = photo
            if (list.isEmpty() && shot != null && f != null && f.length() > 0) list.add(shot)
        }
        if (shot != null) {
            try {
                a.revokeUriPermission(shot, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            } catch (ignored: RuntimeException) {
            }
        }
        photo = null
        photoUri = null
        val multiple = params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        params = null
        cb.onReceiveValue(
            when {
                list.isEmpty() -> null
                multiple -> list.toTypedArray()
                else -> arrayOf(list[0])
            }
        )
        return true
    }

    private fun launch(withCamera: Boolean): Boolean {
        val p = params ?: return false
        val camera = if (withCamera) cameraIntent() else null
        val pick = try {
            p.createIntent()
        } catch (e: RuntimeException) {
            null
        }
        val intent = when {
            camera != null && (p.isCaptureEnabled || pick == null) -> camera
            camera != null && pick != null ->
                Intent.createChooser(pick, a.getString(R.string.photo_pick))
                    .putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(camera))
            else -> pick
        } ?: return false
        return try {
            a.startActivityForResult(intent, reqPick)
            true
        } catch (e: ActivityNotFoundException) {
            fallback(pick, intent)
        } catch (e: SecurityException) {
            fallback(pick, intent)
        }
    }

    /** Камера не открылась — пробуем просто выбор файлов. */
    private fun fallback(pick: Intent?, tried: Intent): Boolean {
        if (pick == null || pick === tried) return false
        return try {
            a.startActivityForResult(pick, reqPick)
            true
        } catch (e: RuntimeException) {
            false
        }
    }

    private fun cameraIntent(): Intent? {
        val dir = File(a.cacheDir, PhotoProvider.DIR)
        if (!dir.isDirectory && !dir.mkdirs()) return null
        // Снимки старше суток не копим
        val old = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        dir.listFiles()?.forEach { if (it.lastModified() < old) it.delete() }
        val f = File(dir, "photo-" + System.currentTimeMillis() + ".jpg")
        val uri = Uri.parse("content://" + a.packageName + ".photos/" + f.name)
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(flags)
        i.clipData = ClipData.newRawUri("", uri)
        // Права на один файл — каждому приложению камеры: из окна выбора камеру запускает система
        for (r in a.packageManager.queryIntentActivities(i, 0)) {
            try {
                a.grantUriPermission(r.activityInfo.packageName, uri, flags)
            } catch (ignored: RuntimeException) {
            }
        }
        photo = f
        photoUri = uri
        return i
    }

    private fun hasCameraApp(): Boolean = try {
        a.packageManager.queryIntentActivities(Intent(MediaStore.ACTION_IMAGE_CAPTURE), 0).isNotEmpty()
    } catch (e: RuntimeException) {
        false
    }

    /** Разрешение CAMERA объявлено, но не выдано: камеру Android тогда не откроет. */
    private fun cameraBlocked(): Boolean {
        if (a.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) return false
        return try {
            a.packageManager.getPackageInfo(a.packageName, PackageManager.GET_PERMISSIONS)
                .requestedPermissions?.contains(Manifest.permission.CAMERA) == true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    companion object {
        /** Страница просит картинки (или что угодно) — тогда предлагаем и камеру. */
        fun wantsPhoto(p: WebChromeClient.FileChooserParams): Boolean {
            val types = (p.acceptTypes ?: emptyArray()).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            if (types.isEmpty()) return true
            return types.any {
                it.startsWith("image/") || it == "*/*" || it == ".jpg" || it == ".jpeg" || it == ".png" || it == ".heic" || it == ".webp"
            }
        }
    }
}
