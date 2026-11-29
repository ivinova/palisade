package com.ivinova.palisade

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class Db(ctx: Context) : SQLiteOpenHelper(ctx, "palisade.db", null, 2) {
    /** For downloads: url = file uri, title = file name, extra = mime type. */
    data class Entry(
        val id: Long, val url: String, val title: String, val time: Long, val extra: String = "", val status: Int = 0,
        /** Bookmarks only: shown just in private tabs. */
        val private: Boolean = false,
    )

    companion object { const val DL_RUNNING = 0; const val DL_DONE = 1; const val DL_FAILED = 2 }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE history(id INTEGER PRIMARY KEY, url TEXT UNIQUE, title TEXT, visited INTEGER)")
        db.execSQL("CREATE TABLE bookmarks(id INTEGER PRIMARY KEY, url TEXT UNIQUE, title TEXT, added INTEGER, private INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE downloads(id INTEGER PRIMARY KEY, name TEXT, uri TEXT, mime TEXT, status INTEGER, added INTEGER)")
        db.execSQL("CREATE INDEX history_visited ON history(visited)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v2: private bookmarks (existing bookmarks stay normal)
        if (oldVersion < 2) db.execSQL("ALTER TABLE bookmarks ADD COLUMN private INTEGER NOT NULL DEFAULT 0")
    }

    private fun now() = System.currentTimeMillis()

    // ---- history
    fun addVisit(url: String) {
        val cv = ContentValues().apply { put("url", url); put("visited", now()) }
        if (writableDatabase.update("history", cv, "url=?", arrayOf(url)) == 0) {
            cv.put("title", "")
            writableDatabase.insert("history", null, cv)
        }
    }

    fun setTitle(url: String, title: String) {
        val cv = ContentValues().apply { put("title", title) }
        writableDatabase.update("history", cv, "url=?", arrayOf(url))
    }

    fun history(filter: String = ""): List<Entry> = query(
        "SELECT id,url,title,visited FROM history WHERE url LIKE ?1 OR title LIKE ?1 ORDER BY visited DESC LIMIT 1000",
        arrayOf("%$filter%")
    )

    fun deleteHistory(id: Long) = writableDatabase.delete("history", "id=?", arrayOf(id.toString()))
    fun clearHistory() = writableDatabase.delete("history", null, null)

    // ---- bookmarks
    /** In a normal tab ([private] = false) a private bookmark counts as not bookmarked, so it never shows. */
    fun isBookmarked(url: String, private: Boolean = false) = readableDatabase.rawQuery(
        "SELECT 1 FROM bookmarks WHERE url=?1 AND (private=0 OR ?2='1')", arrayOf(url, if (private) "1" else "0")
    ).use { it.moveToFirst() }

    fun addBookmark(url: String, title: String, private: Boolean = false) {
        val cv = ContentValues().apply { put("url", url); put("title", title); put("added", now()); put("private", if (private) 1 else 0) }
        writableDatabase.insertWithOnConflict("bookmarks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun removeBookmark(url: String) = writableDatabase.delete("bookmarks", "url=?", arrayOf(url))
    fun deleteBookmark(id: Long) = writableDatabase.delete("bookmarks", "id=?", arrayOf(id.toString()))

    fun renameBookmark(id: Long, title: String) {
        writableDatabase.update("bookmarks", ContentValues().apply { put("title", title) }, "id=?", arrayOf(id.toString()))
    }

    fun setBookmarkPrivate(id: Long, private: Boolean) {
        writableDatabase.update("bookmarks", ContentValues().apply { put("private", if (private) 1 else 0) }, "id=?", arrayOf(id.toString()))
    }

    /**
     * Normal tabs ([private] = false) see only normal bookmarks. Private tabs see private bookmarks first,
     * then the normal ones.
     */
    fun bookmarks(filter: String = "", private: Boolean = false): List<Entry> = query(
        "SELECT id,url,title,added,private FROM bookmarks WHERE (url LIKE ?1 OR title LIKE ?1) AND (private=0 OR ?2='1') " +
            "ORDER BY private DESC, added DESC",
        arrayOf("%$filter%", if (private) "1" else "0")
    )

    /** Address bar suggestions: bookmarks first, then history. */
    fun suggest(q: String, private: Boolean = false): List<Entry> {
        val b = query("SELECT id,url,title,added,private FROM bookmarks WHERE (url LIKE ?1 OR title LIKE ?1) AND (private=0 OR ?2='1') " +
            "ORDER BY private DESC LIMIT 3", arrayOf("%$q%", if (private) "1" else "0"))
        val h = query("SELECT id,url,title,visited FROM history WHERE url LIKE ?1 OR title LIKE ?1 ORDER BY visited DESC LIMIT 8", arrayOf("%$q%"))
        return (b + h).distinctBy { it.url }.take(8)
    }

    // ---- downloads
    fun addDownload(name: String, mime: String, uri: String = "", status: Int = DL_RUNNING): Long {
        val cv = ContentValues().apply {
            put("name", name); put("mime", mime); put("uri", uri); put("status", status); put("added", now())
        }
        return writableDatabase.insert("downloads", null, cv)
    }

    fun finishDownload(id: Long, uri: String?, ok: Boolean) {
        val cv = ContentValues().apply { put("uri", uri ?: ""); put("status", if (ok) DL_DONE else DL_FAILED) }
        writableDatabase.update("downloads", cv, "id=?", arrayOf(id.toString()))
    }

    fun downloads(filter: String = ""): List<Entry> {
        val out = mutableListOf<Entry>()
        readableDatabase.rawQuery(
            "SELECT id,uri,name,added,mime,status FROM downloads WHERE name LIKE ? ORDER BY added DESC", arrayOf("%$filter%")
        ).use { c ->
            while (c.moveToNext()) out += Entry(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getLong(3), c.getString(4) ?: "", c.getInt(5))
        }
        return out
    }

    fun deleteDownload(id: Long) = writableDatabase.delete("downloads", "id=?", arrayOf(id.toString()))

    private fun query(sql: String, args: Array<String>): List<Entry> {
        val out = mutableListOf<Entry>()
        readableDatabase.rawQuery(sql, args).use { c ->
            val hasPrivate = c.columnCount > 4 && c.getColumnName(4) == "private"
            while (c.moveToNext()) out += Entry(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getLong(3),
                private = hasPrivate && c.getInt(4) == 1)
        }
        return out
    }
}
