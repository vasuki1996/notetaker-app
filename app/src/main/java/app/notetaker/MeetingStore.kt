package app.notetaker

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Meeting(val id: Long, val title: String, val lines: List<String>, val minutes: String) {
    val date: String get() = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date(id))
    val transcript: String get() = lines.joinToString("\n")
}

/** Meetings are saved as small JSON files in app-private storage. They never leave the phone. */
class MeetingStore(ctx: Context) {
    private val dir = File(ctx.filesDir, "meetings").apply { mkdirs() }

    fun save(m: Meeting) {
        val o = JSONObject().put("id", m.id).put("title", m.title).put("minutes", m.minutes)
            .put("lines", JSONArray(m.lines))
        File(dir, "${m.id}.json").writeText(o.toString())
    }

    fun delete(id: Long) { File(dir, "$id.json").delete() }

    fun all(): List<Meeting> = (dir.listFiles() ?: emptyArray()).mapNotNull {
        try {
            val o = JSONObject(it.readText())
            val a = o.getJSONArray("lines")
            Meeting(o.getLong("id"), o.getString("title"), List(a.length()) { i -> a.getString(i) }, o.getString("minutes"))
        } catch (e: Exception) { null }
    }.sortedByDescending { it.id }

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
