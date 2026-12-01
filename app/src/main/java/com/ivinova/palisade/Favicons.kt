package com.ivinova.palisade

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Site icons for the bookmark tiles. Each icon is fetched straight from the site itself (never from a
 * third-party icon service, which would learn what you bookmark), without cookies, and kept on the phone.
 * Prefers the large "apple-touch-icon" most sites have, then the biggest <link rel=icon>, then /favicon.ico.
 */
class Favicons(ctx: Context) {
    private val dir = File(ctx.filesDir, "favicons").apply { mkdirs() }
    private val memory = HashMap<String, Bitmap>()
    private val tried = HashSet<String>() // fetched (or failed) this session: don't hammer sites
    private val pool = Executors.newFixedThreadPool(3)
    private val disk = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /**
     * Calls [done] on the main thread with the icon, right away if known, or not at all if the site has none.
     * With [cachedOnly], never goes to the network: only an icon already saved on the phone is used.
     */
    fun load(pageUrl: String, cachedOnly: Boolean = false, done: (Bitmap) -> Unit) {
        val uri = Uri.parse(pageUrl)
        val host = uri.host ?: return
        memory[host]?.let { done(it); return }
        val file = File(dir, "$host.png")
        if (cachedOnly && !file.exists()) return
        if (host in tried && !file.exists()) return
        tried += host
        // Icons already on the phone load on their own thread, so they never wait behind slow downloads.
        (if (file.exists()) disk else pool).execute {
            val bmp = (if (file.exists()) BitmapFactory.decodeFile(file.path) else null)
                ?: fetch("${uri.scheme ?: "https"}://$host/")?.also { b ->
                    runCatching { file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                }
            if (bmp != null) main.post { memory[host] = bmp; done(bmp) }
        }
    }

    private fun fetch(origin: String): Bitmap? {
        val candidates = mutableListOf<String>()
        runCatching {
            val (html, finalUrl) = get(origin, 96 * 1024)?.let { String(it.first) to it.second } ?: return@runCatching
            val links = LINK.findAll(html).map { it.value }.filter { REL_ICON.containsMatchIn(it) }.mapNotNull { tag ->
                val href = HREF.find(tag)?.groupValues?.get(1) ?: return@mapNotNull null
                if (href.endsWith(".svg", true) || href.startsWith("data:")) return@mapNotNull null
                val size = SIZES.find(tag)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val touch = tag.contains("apple-touch-icon", true)
                Triple(URL(URL(finalUrl), href.replace("&amp;", "&")).toString(), touch, size)
            }
            candidates += links.sortedWith(compareByDescending<Triple<String, Boolean, Int>> { it.second }.thenByDescending { it.third }).map { it.first }
        }
        candidates += origin + "apple-touch-icon.png"
        candidates += origin + "favicon.ico"
        for (url in candidates.distinct()) {
            val bytes = runCatching { get(url, 512 * 1024)?.first }.getOrNull() ?: continue
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
            if (bmp.width >= 16) return bmp
        }
        return null
    }

    /** Returns the body (at most [limit] bytes) and the final URL after redirects. */
    private fun get(url: String, limit: Int): Pair<ByteArray, String>? {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 8000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android 14; Mobile; rv:140.0) Gecko/140.0 Firefox/140.0")
            if (c.responseCode !in 200..299) return null
            val bytes = c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (out.size() < limit) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            return bytes to c.url.toString()
        } finally {
            c.disconnect()
        }
    }

    private companion object {
        val LINK = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
        val REL_ICON = Regex("rel\\s*=\\s*[\"']?[^\"'>]*icon", RegexOption.IGNORE_CASE)
        val HREF = Regex("href\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        val SIZES = Regex("sizes\\s*=\\s*[\"']?(\\d+)x", RegexOption.IGNORE_CASE)
    }
}
