package com.ivinova.palisade

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.URLUtil
import android.widget.Toast
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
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

    /**
     * Downloads a link from the long-press menu. It goes through Gecko rather than Android's download manager, so
     * it carries the site's cookies (files behind a login), works for http:// links, and a private tab's download
     * uses the private cookies. [referrer] is the page it was found on; some sites refuse files without it.
     */
    fun fetch(context: Context, url: String, private: Boolean, referrer: String?) {
        val ctx = context.applicationContext
        if (!url.startsWith("http")) { toast(ctx, "Can't download this link"); return }
        val req = WebRequest.Builder(url).apply { if (referrer?.startsWith("http") == true) referrer(referrer) }.build()
        val flags = if (private) GeckoWebExecutor.FETCH_FLAGS_PRIVATE else GeckoWebExecutor.FETCH_FLAGS_NONE
        GeckoWebExecutor((ctx as App).runtime).fetch(req, flags).accept({ response ->
            if (response == null) toast(ctx, "Download failed")
            else if (response.statusCode >= 400) { runCatching { response.body?.close() }; toast(ctx, "Download failed (error ${response.statusCode})") }
            else save(ctx, response)
        }, { e -> toast(ctx, "Download failed: ${e?.message ?: "network error"}") })
    }

    fun openUri(ctx: Context, e: Db.Entry): Uri? = when {
        e.url.startsWith("dm:") -> ctx.getSystemService(DownloadManager::class.java)
            .getUriForDownloadedFile(e.url.removePrefix("dm:").toLong())
        e.url.isNotEmpty() -> Uri.parse(e.url)
        else -> null
    }
}
