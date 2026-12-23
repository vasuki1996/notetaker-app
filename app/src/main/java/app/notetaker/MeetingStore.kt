package app.notetaker

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Meeting(val id: Long, val title: String, val lines: List<String>, val minutes: String, val audio: String = "") {
    val date: String get() = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date(id))
    val transcript: String get() = lines.joinToString("\n")
}

/**
 * Meetings and chat live in one SQLite database in app-private storage (WAL, versioned, no destructive migration).
 * An app update keeps it; only uninstall or "Clear data" removes it. Older JSON files are imported once.
 */
class Db(private val ctx: Context) : android.database.sqlite.SQLiteOpenHelper(ctx, "notetaker.db", null, 3) {
    override fun onConfigure(db: android.database.sqlite.SQLiteDatabase) { db.enableWriteAheadLogging() }
    override fun onCreate(db: android.database.sqlite.SQLiteDatabase) {
        db.execSQL("CREATE TABLE meetings(id INTEGER PRIMARY KEY, title TEXT NOT NULL, minutes TEXT NOT NULL, lines TEXT NOT NULL, audio TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE chat_archive(id INTEGER PRIMARY KEY, title TEXT NOT NULL, body TEXT NOT NULL)")
        db.execSQL("CREATE TABLE chat(seq INTEGER PRIMARY KEY AUTOINCREMENT, from_user INTEGER NOT NULL, body TEXT NOT NULL, sources TEXT NOT NULL, retry TEXT)")
    }
    override fun onUpgrade(db: android.database.sqlite.SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) db.execSQL("CREATE TABLE IF NOT EXISTS chat_archive(id INTEGER PRIMARY KEY, title TEXT NOT NULL, body TEXT NOT NULL)")
        if (old < 3) try { db.execSQL("ALTER TABLE meetings ADD COLUMN audio TEXT NOT NULL DEFAULT ''") } catch (_: Exception) {}
        // Add migration steps for each future version. Never drop user tables.
    }
}

class MeetingStore(private val ctx: Context) {
    private val dbh = Db(ctx)
    private val db get() = dbh.writableDatabase

    init { importOldJson() }

    private fun importOldJson() {
        val dir = File(ctx.filesDir, "meetings")
        dir.listFiles()?.forEach { f ->
            try {
                val o = JSONObject(f.readText()); val a = o.getJSONArray("lines")
                save(Meeting(o.getLong("id"), o.getString("title"), List(a.length()) { i -> a.getString(i) }, o.getString("minutes")))
                f.delete()
            } catch (_: Exception) {}
        }
    }

    fun save(m: Meeting) {
        val v = android.content.ContentValues().apply { put("id", m.id); put("title", m.title); put("minutes", m.minutes); put("lines", JSONArray(m.lines).toString()); put("audio", m.audio) }
        db.insertWithOnConflict("meetings", null, v, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun delete(id: Long) { db.delete("meetings", "id=?", arrayOf(id.toString())) }

    fun all(): List<Meeting> {
        val out = ArrayList<Meeting>()
        db.rawQuery("SELECT id,title,minutes,lines,audio FROM meetings ORDER BY id DESC", null).use { c ->
            while (c.moveToNext()) {
                try { val a = JSONArray(c.getString(3)); out.add(Meeting(c.getLong(0), c.getString(1), List(a.length()) { i -> a.getString(i) }, c.getString(2), c.getString(4))) } catch (_: Exception) {}
            }
        }
        return out
    }

    fun archiveChat(title: String, body: String) {
        val v = android.content.ContentValues().apply { put("id", System.currentTimeMillis()); put("title", title); put("body", body) }
        db.insert("chat_archive", null, v)
    }
    fun archives(): List<Triple<Long, String, String>> {
        val out = ArrayList<Triple<Long, String, String>>()
        db.rawQuery("SELECT id,title,body FROM chat_archive ORDER BY id DESC", null).use { c -> while (c.moveToNext()) out.add(Triple(c.getLong(0), c.getString(1), c.getString(2))) }
        return out
    }
    fun deleteAllArchives() { db.delete("chat_archive", null, null) }
    fun deleteAllMeetings() { db.delete("meetings", null, null) }
    fun deleteArchive(id: Long) { db.delete("chat_archive", "id=?", arrayOf(id.toString())) }

    fun saveChat(msgs: List<Triple<Boolean, String, Pair<List<String>, String?>>>) {
        db.beginTransaction()
        try {
            db.delete("chat", null, null)
            msgs.forEach { (u, t, r) ->
                val v = android.content.ContentValues().apply { put("from_user", if (u) 1 else 0); put("body", t); put("sources", JSONArray(r.first).toString()); put("retry", r.second) }
                db.insert("chat", null, v)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun loadChat(): List<Triple<Boolean, String, Pair<List<String>, String?>>> {
        val out = ArrayList<Triple<Boolean, String, Pair<List<String>, String?>>>()
        db.rawQuery("SELECT from_user,body,sources,retry FROM chat ORDER BY seq", null).use { c ->
            while (c.moveToNext()) {
                val a = JSONArray(c.getString(2))
                out.add(Triple(c.getInt(0) == 1, c.getString(1), Pair(List(a.length()) { i -> a.getString(i) }, if (c.isNull(3)) null else c.getString(3))))
            }
        }
        return out
    }

    /** Picks the notes most relevant to a question: minutes of every meeting, plus the best-matching transcript chunks. */
    fun context(question: String, only: Meeting?, maxChars: Int = 6000): String {
        val meetings = if (only != null) listOf(only) else all().take(20)
        val words = question.lowercase().split(Regex("\\W+")).filter { it.length > 2 }.toSet()
        val sb = StringBuilder()
        for (m in meetings) sb.append("## ${m.title} (${m.date})\n${m.minutes.take(1500)}\n\n")
        val chunks = meetings.flatMap { m -> m.lines.chunked(4).map { c -> m to c.joinToString("\n") } }
        val ranked = chunks.sortedByDescending { (_, t) -> words.count { w -> t.lowercase().contains(w) } }
        sb.append("## Transcript excerpts\n")
        for ((m, t) in ranked) {
            if (sb.length + t.length > maxChars) break
            sb.append("[${m.title}] $t\n")
        }
        return sb.toString()
    }
}
