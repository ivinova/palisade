package com.ivinova.palisade

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateUtils
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog

/** History, bookmarks or downloads list. Tapping a page returns its URL to the browser. */
class LibraryActivity : BaseActivity() {
    /** Opened from a private tab, this screen lists your private history and private bookmarks. */
    override val showsPrivate get() = intent.getBooleanExtra(EXTRA_PRIVATE, false)
    private val private get() = showsPrivate

    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_URL = "url"
        const val EXTRA_NEW_TAB = "new_tab"
        /** Opened from a private tab: History shows the private history, Bookmarks also the private bookmarks. */
        const val EXTRA_PRIVATE = "private"
        const val HISTORY = "history"
        const val BOOKMARKS = "bookmarks"
        const val DOWNLOADS = "downloads"
    }

    private lateinit var mode: String
    private lateinit var list: ListView
    private lateinit var search: EditText
    private lateinit var empty: TextView
    private var items = listOf<Db.Entry>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent.getStringExtra(EXTRA_MODE) ?: HISTORY
        title = when (mode) { BOOKMARKS -> "Bookmarks"; DOWNLOADS -> "Downloads"; else -> if (private) "Private history" else "History" }
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val dp = resources.displayMetrics.density
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        search = EditText(this).apply {
            hint = "Search"
            isSingleLine = true
            setPadding((16 * dp).toInt(), (12 * dp).toInt(), (16 * dp).toInt(), (12 * dp).toInt())
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = reload()
            })
        }
        root.addView(search)
        empty = TextView(this).apply {
            gravity = Gravity.CENTER; alpha = 0.6f
            text = when (mode) { BOOKMARKS -> "No bookmarks yet.\nUse ⋮ → Add bookmark."; DOWNLOADS -> "No downloads yet."; else -> if (private) "No private history yet." else "No history yet." }
            setPadding(0, (48 * dp).toInt(), 0, 0)
        }
        root.addView(empty)
        list = ListView(this)
        root.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        list.setOnItemClickListener { _, _, pos, _ -> open(items[pos], false) }
        list.setOnItemLongClickListener { _, _, pos, _ -> options(items[pos]); true }
        reload()
    }

    override fun onResume() {
        super.onResume()
        if (mode == DOWNLOADS) reload()
    }

    private fun reload() {
        val q = search.text.toString().trim()
        items = when (mode) {
            BOOKMARKS -> app.db.bookmarks(q, private)
            DOWNLOADS -> app.db.downloads(q)
            else -> app.db.history(q, private)
        }
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        list.adapter = object : ArrayAdapter<Db.Entry>(this, android.R.layout.simple_list_item_2, android.R.id.text1, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent)
                val e = items[position]
                val when_ = DateUtils.getRelativeTimeSpanString(e.time)
                v.findViewById<TextView>(android.R.id.text1).apply {
                    text = (if (e.private && mode == BOOKMARKS) "🕶 " else "") + e.title.ifEmpty { e.url }; maxLines = 1
                }
                v.findViewById<TextView>(android.R.id.text2).apply {
                    maxLines = 1
                    text = if (mode == DOWNLOADS) {
                        val st = when (e.status) { Db.DL_RUNNING -> "Downloading…"; Db.DL_FAILED -> "Failed"; else -> "Saved" }
                        "$st · $when_"
                    } else "${e.url.removePrefix("https://")} · $when_"
                }
                return v
            }
        }
    }

    private fun open(e: Db.Entry, newTab: Boolean) {
        if (mode == DOWNLOADS) {
            val uri = Downloads.openUri(this, e)
            if (uri == null || e.status != Db.DL_DONE) { toast("File not available"); return }
            try {
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, e.extra.ifEmpty { contentResolver.getType(uri) })
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (ex: Exception) { toast("No app can open this file") }
            return
        }
        setResult(RESULT_OK, Intent().putExtra(EXTRA_URL, e.url).putExtra(EXTRA_NEW_TAB, newTab))
        finish()
    }

    private fun options(e: Db.Entry) {
        val opts = mutableListOf<Pair<String, () -> Unit>>()
        if (mode != DOWNLOADS) {
            opts += "Open in new tab" to { open(e, true) }
            opts += "Copy link" to {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("link", e.url)); toast("Copied")
            }
        }
        if (mode == BOOKMARKS) {
            opts += "Rename" to { rename(e) }
            opts += (if (e.private) "Make normal bookmark" else "Make private (only in private tabs)") to {
                app.db.setBookmarkPrivate(e.id, !e.private); reload()
                toast(if (e.private) "Now a normal bookmark" else "Now private: only shown in private tabs")
            }
        }
        opts += (if (mode == DOWNLOADS) "Remove from list" else "Delete") to {
            when (mode) {
                BOOKMARKS -> app.db.deleteBookmark(e.id)
                DOWNLOADS -> app.db.deleteDownload(e.id)
                else -> app.db.deleteHistory(e.id)
            }
            reload()
        }
        AlertDialog.Builder(this).setTitle(e.title.ifEmpty { e.url })
            .setItems(opts.map { it.first }.toTypedArray()) { _, i -> opts[i].second() }.show()
    }

    private fun rename(e: Db.Entry) {
        val input = EditText(this).apply { setText(e.title) }
        AlertDialog.Builder(this).setTitle("Rename bookmark").setView(input)
            .setPositiveButton("Save") { _, _ -> app.db.renameBookmark(e.id, input.text.toString()); reload() }
            .setNegativeButton("Cancel", null).show()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (mode == HISTORY) menu.add(0, 1, 0, if (private) "Clear private data…" else "Clear history…")
        if (mode == DOWNLOADS) menu.add(0, 2, 0, "System downloads")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> finish()
            1 -> ClearData.ask(this, private) { reload() }
            2 -> runCatching { startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)) }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }
}
