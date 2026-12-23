package app.notetaker

import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import androidx.core.content.FileProvider
import org.json.JSONArray
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

/** A future task or event found in a conversation. date is yyyy-MM-dd and time HH:mm, either may be empty. */
data class Followup(val title: String, val date: String, val time: String, val details: String) {
    val whenText: String get() = if (date.isBlank()) "No date mentioned" else date + if (time.isBlank()) " (all day)" else " $time"

    private fun startMillis(): Long? = try {
        val f = SimpleDateFormat(if (time.isBlank()) "yyyy-MM-dd" else "yyyy-MM-dd HH:mm", Locale.US)
        if (date.isBlank()) null else f.parse(if (time.isBlank()) date else "$date $time")?.time
    } catch (e: Exception) { null }

    fun calendarIntent(): Intent {
        val i = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title).putExtra(CalendarContract.Events.DESCRIPTION, details)
        startMillis()?.let {
            i.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, it)
            if (time.isBlank()) i.putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true) else i.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, it + 30 * 60 * 1000)
        }
        return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun ics(): String {
        fun esc(t: String) = t.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\n", "\\n")
        val stamp = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        val sb = StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Offline Notetaker//EN\r\nBEGIN:VEVENT\r\n")
        sb.append("UID:${UUID.randomUUID()}@notetaker\r\nDTSTAMP:$stamp\r\n")
        val d = date.replace("-", "")
        if (date.isNotBlank()) {
            if (time.isBlank()) sb.append("DTSTART;VALUE=DATE:$d\r\n")
            else {
                val t = time.replace(":", "") + "00"
                sb.append("DTSTART:${d}T$t\r\nDURATION:PT30M\r\n")
            }
        }
        sb.append("SUMMARY:${esc(title)}\r\nDESCRIPTION:${esc(details)}\r\nBEGIN:VALARM\r\nTRIGGER:-PT15M\r\nACTION:DISPLAY\r\nDESCRIPTION:Reminder\r\nEND:VALARM\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n")
        return sb.toString()
    }

    /** Opens the share sheet with a .ics file so any calendar app can import it. */
    fun shareIcs(ctx: Context) {
        val dir = File(ctx.cacheDir, "ics").apply { mkdirs() }
        val f = File(dir, title.take(30).replace(Regex("[^A-Za-z0-9]+"), "_") + ".ics").apply { writeText(ics()) }
        val uri = FileProvider.getUriForFile(ctx, "app.notetaker.files", f)
        val send = Intent(Intent.ACTION_SEND).setType("text/calendar").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, "Add to calendar").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    companion object {
        /** Parses the model's JSON array; tolerant of extra text around it. */
        fun parse(raw: String): List<Followup> = try {
            val a = JSONArray(raw.substring(raw.indexOf('['), raw.lastIndexOf(']') + 1))
            (0 until a.length()).mapNotNull {
                val o = a.optJSONObject(it) ?: return@mapNotNull null
                val t = o.optString("title").trim(); if (t.isBlank()) null
                else Followup(t, o.optString("date").trim().takeIf { d -> Regex("\\d{4}-\\d{2}-\\d{2}").matches(d) } ?: "",
                    o.optString("time").trim().takeIf { d -> Regex("\\d{2}:\\d{2}").matches(d) } ?: "", o.optString("details").trim())
            }
        } catch (e: Exception) { emptyList() }
    }
}
