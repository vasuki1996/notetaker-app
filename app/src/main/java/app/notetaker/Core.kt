package app.notetaker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.*
import androidx.core.app.NotificationCompat
import kotlin.concurrent.thread

/** App-wide state and background jobs. Jobs run in threads held alive by JobService, so they survive switching apps. */
object Core {
    lateinit var app: Context
    private var inited = false
    fun init(ctx: Context) {
        if (inited) return
        app = ctx.applicationContext; inited = true
        saved.value = meetings.all()
    }
    val store by lazy { ModelStore(app) }
    val meetings by lazy { MeetingStore(app) }
    val engine by lazy { Engine(app) }
    val summarizer by lazy { Summarizer(app, store) }

    @Volatile var foreground = false
    val saved = mutableStateOf(listOf<Meeting>())

    // ---- meeting post-processing ----
    val postActive = mutableStateOf(false)
    val postPct = mutableFloatStateOf(0f)
    val postText = mutableStateOf("")
    val justSaved = mutableStateOf<Meeting?>(null)

    private fun post(p: Float, t: String) { postPct.floatValue = p.coerceIn(0f, 1f); postText.value = t; JobService.update(t, (p * 100).toInt()) }

    fun finishMeeting() {
        if (postActive.value) return
        postActive.value = true; justSaved.value = null
        JobService.begin(app, "Writing your meeting notes")
        thread(name = "post") {
            try {
                post(0.03f, "Finishing the transcript...")
                val list = engine.stop { f -> post(0.15f + 0.30f * f, "Working out who spoke...") }
                RecordingService.stop(app)
                val names = list.map { it.speaker }.filter { it >= 0 }.distinct().sorted()
                val lines = list.map { "[${mmss(it.start)}] Speaker ${if (it.speaker >= 0) names.indexOf(it.speaker) + 1 else "?"}: ${it.text}" }
                if (lines.isEmpty()) { post(0f, "No speech detected."); return@thread }
                post(0.45f, "Writing minutes of meeting...")
                val minutes = summarizer.summarize(lines.joinToString("\n"), { s -> postText.value = s }) { f -> post(0.45f + 0.55f * f, postText.value) }
                val now = System.currentTimeMillis()
                val m = Meeting(now, "Meeting " + java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(now)), lines, minutes)
                meetings.save(m); saved.value = meetings.all()
                post(1f, "Saved.")
                justSaved.value = m
                if (!foreground) notify("Meeting notes are ready", m.title, 10)
            } catch (e: Throwable) {
                post(0f, "Error: ${e.message}")
            } finally {
                postActive.value = false; JobService.end()
            }
        }
    }

    // ---- assistant chat ----
    val chat = mutableStateListOf<Msg>()
    val chatBusy = mutableStateOf(false)
    val chatStage = mutableStateOf("")
    val chatStreaming = mutableStateOf("")

    fun sendChat(q: String, useMeetings: Boolean, scope: Meeting?, useWeb: Boolean) {
        if (q.isBlank() || chatBusy.value) return
        val hist = chat.filter { it.text.isNotBlank() }.chunked(2).filter { it.size == 2 }.map { it[0].text to it[1].text }
        chat.add(Msg(true, q)); chatBusy.value = true; chatStreaming.value = ""
        JobService.begin(app, "Assistant is thinking")
        thread(name = "chat") {
            var srcs = emptyList<String>()
            val reply = try {
                val saved = meetings.all()
                val notes = if (useMeetings && saved.isNotEmpty()) meetings.context(q, scope) else null
                val webNow = useWeb && needsWeb(q)
                chatStage.value = if (webNow) "Searching the web..." else if (notes != null) "Reading your meetings..." else "Thinking..."
                val hits = if (webNow) WebLookup.search(q) else emptyList()
                val web = if (webNow) (if (hits.isEmpty()) "No web results found." else hits.joinToString("\n\n") { "[${it.title}] ${it.text}" }) else null
                srcs = hits.map { it.title + (if (it.url.isNotBlank()) " - " + it.url else "") }
                chatStage.value = "Writing the answer on your phone..."
                summarizer.onPartial = { t -> chatStreaming.value = parseAction(t).first }
                summarizer.chat(q, hist, notes, web)
            } catch (e: Throwable) { "Error: ${e.message}" }
            val (text, act) = parseAction(reply)
            chat.add(Msg(false, text, act, sources = srcs))
            chatBusy.value = false; chatStreaming.value = ""; chatStage.value = ""
            JobService.end()
            if (!foreground) notify("Your assistant replied", text.take(120), 11)
        }
    }

    fun markDone(i: Int) { val m = chat[i]; chat[i] = m.copy(done = true) }

    fun notify(title: String, text: String, id: Int) {
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("done", "Results", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(id, NotificationCompat.Builder(app, "done").setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).build())
    }
}
