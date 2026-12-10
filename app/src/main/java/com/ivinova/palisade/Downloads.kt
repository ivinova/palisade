package com.ivinova.palisade

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.URLUtil
import android.widget.Toast
import org.mozilla.geckoview.WebResponse
import kotlin.concurrent.thread

object Downloads {
    private val main = Handler(Looper.getMainLooper())

    private fun toast(ctx: Context, msg: String) = main.post { Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show() }

    /** Saves a response Gecko can't display (a file download) into the public Downloads folder. */
    fun save(context: Context, response: WebResponse) {
        val ctx = context.applicationContext
        val app = ctx as App
        fun header(n: String) = response.headers.entries.firstOrNull { it.key.equals(n, true) }?.value
        val mime = header("Content-Type")?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() } ?: "application/octet-stream"
        val name = URLUtil.guessFileName(response.uri, header("Content-Disposition"), mime)
        // An add-on: offer to install it instead of saving the file.
        if (mime == "application/x-xpinstall" || name.endsWith(".xpi", ignoreCase = true)) {
            runCatching { response.body?.close() }
            AddonPrompt.installFromWeb(app, response.uri)
            return
        }
        val body = response.body ?: run { toast(ctx, "Download failed"); return }
        val id = app.db.addDownload(name, mime)
        toast(ctx, "Downloading $name")
        thread(name = "download") {
            val resolver = ctx.contentResolver
            var uri: Uri? = null
            val ok = try {
                val cv = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)!!
                uri = target
                body.use { input -> resolver.openOutputStream(target)!!.use { input.copyTo(it, 64 * 1024) } }
                resolver.update(target, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                true
            } catch (e: Exception) {
                uri?.let { runCatching { resolver.delete(it, null, null) } }
                false
            }
            app.db.finishDownload(id, if (ok) uri?.toString() else null, ok)
            toast(ctx, if (ok) "Saved $name to Downloads" else "Download failed: $name")
        }
    }

    /** Downloads a link (e.g. from the long-press menu) with Android's download manager. */
    fun enqueue(context: Context, url: String, userAgent: String?) {
        val ctx = context.applicationContext
        if (!url.startsWith("http")) { toast(ctx, "Can't download this link"); return }
        val name = URLUtil.guessFileName(url, null, null)
        try {
            val req = DownloadManager.Request(Uri.parse(url))
                .setTitle(name)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            if (userAgent != null) req.addRequestHeader("User-Agent", userAgent)
            val dmId = ctx.getSystemService(DownloadManager::class.java).enqueue(req)
            (ctx as App).db.addDownload(name, "", "dm:$dmId", Db.DL_DONE)
            toast(ctx, "Downloading $name")
        } catch (e: Exception) {
            toast(ctx, "Download failed: ${e.message}")
        }
    }

    fun openUri(ctx: Context, e: Db.Entry): Uri? = when {
        e.url.startsWith("dm:") -> ctx.getSystemService(DownloadManager::class.java)
            .getUriForDownloadedFile(e.url.removePrefix("dm:").toLong())
        e.url.isNotEmpty() -> Uri.parse(e.url)
        else -> null
    }
}
