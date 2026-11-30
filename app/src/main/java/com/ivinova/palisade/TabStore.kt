package com.ivinova.palisade

import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession
import java.io.File

/**
 * Normal tabs on disk, with each tab's whole session state (back/forward history, scroll positions, form
 * text), so they come back as you left them. A file rather than preferences: a state can be large.
 * Kept out of cloud backup like everything else (allowBackup=false).
 */
object TabStore {
    class Saved(val url: String, val title: String, val state: GeckoSession.SessionState?)

    /** Settings → Tabs → "Reopen your tabs". Off: a fresh launch starts on the bookmarks page. */
    fun reopen(p: SharedPreferences) = p.getBoolean("restore_tabs", true)

    private fun file(ctx: Context) = AtomicFile(File(ctx.filesDir, "tabs.json"))

    fun save(ctx: Context, tabs: List<Tab>, current: Int) {
        val list = JSONArray()
        tabs.forEach { t ->
            list.put(JSONObject().put("url", t.url).put("title", t.title)
                .put("state", (t.state ?: t.pendingState)?.toString()))
        }
        val json = JSONObject().put("current", current.coerceAtLeast(0)).put("tabs", list).toString()
        val f = file(ctx)
        val out = f.startWrite()
        try { out.write(json.toByteArray()); f.finishWrite(out) } catch (e: Exception) { f.failWrite(out) }
    }

    fun load(ctx: Context): Pair<List<Saved>, Int> = runCatching {
        val json = JSONObject(String(file(ctx).readFully()))
        val list = json.getJSONArray("tabs")
        val saved = (0 until list.length()).map { i ->
            val o = list.getJSONObject(i)
            val state = o.optString("state").takeIf { it.isNotEmpty() && it != "null" }
                ?.let { runCatching { GeckoSession.SessionState.fromString(it) }.getOrNull() }
            Saved(o.getString("url"), o.optString("title"), state)
        }
        saved to json.optInt("current")
    }.getOrDefault(emptyList<Saved>() to 0)

    fun clear(ctx: Context) = file(ctx).delete()
}
