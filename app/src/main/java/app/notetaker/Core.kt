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
        loadChat()
        resumePending()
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

    @Volatile var postCancel = false

    /** Saves the recording as a WAV in Downloads/Rekaton so any file manager can open it. Returns the content URI, or "" on failure. */
    private fun saveWav(id: Long, pcm: FloatArray): String {
        if (pcm.isEmpty()) return ""
        return try {
            val name = "Rekaton-" + java.text.SimpleDateFormat("yyyy-MM-dd-HHmm", java.util.Locale.US).format(java.util.Date(id)) + ".wav"
            val v = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "audio/wav")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Download/Rekaton")
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = app.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: return ""
            app.contentResolver.openOutputStream(uri)!!.use { o ->
                val n = pcm.size * 2
                val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                h.put("RIFF".toByteArray()).putInt(36 + n).put("WAVE".toByteArray()).put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
                    .putInt(SR).putInt(SR * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(n)
                o.write(h.array())
                val b = java.nio.ByteBuffer.allocate(8192 * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                var i = 0
                while (i < pcm.size) {
                    b.clear(); val end = minOf(pcm.size, i + 8192)
                    while (i < end) { b.putShort((pcm[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()); i++ }
                    o.write(b.array(), 0, b.position())
                }
            }
            app.contentResolver.update(uri, android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            uri.toString()
        } catch (e: Throwable) { "" }
    }

    fun deleteRecording(uri: String) { if (uri.isNotBlank()) try { app.contentResolver.delete(android.net.Uri.parse(uri), null, null) } catch (_: Exception) {} }

    fun deleteMeeting(m: Meeting) { deleteRecording(m.audio); meetings.delete(m.id); saved.value = meetings.all() }
    fun deleteAllMeetings() { meetings.all().forEach { deleteRecording(it.audio) }; meetings.deleteAllMeetings(); saved.value = meetings.all() }
    fun deleteAllRecordings() { meetings.all().forEach { if (it.audio.isNotBlank()) { deleteRecording(it.audio); meetings.save(it.copy(audio = "")) } }; saved.value = meetings.all() }
    fun deleteAllChats() { if (chatBusy.value) return; chat.clear(); saveChat(); meetings.deleteAllArchives() }

    fun finishMeeting() {
        if (postActive.value) return
        postActive.value = true; justSaved.value = null; postCancel = false
        JobService.begin(app, "Writing your meeting notes")
        thread(name = "post") {
            try {
                post(0.03f, "Finishing the transcript...")
                val list = engine.stop { f -> post(0.15f + 0.30f * f, "Working out who spoke...") }
                RecordingService.stop(app)
                val names = list.map { it.speaker }.filter { it >= 0 }.distinct().sorted()
                val lines = list.map { "[${mmss(it.start)}] Speaker ${if (it.speaker >= 0) names.indexOf(it.speaker) + 1 else "?"}: ${it.text}" }
                if (lines.isEmpty()) { post(0f, "No speech detected."); return@thread }
                val now = System.currentTimeMillis()
                // Save the transcript right away, so nothing is lost if Android closes the app while minutes are written.
                val audioUri = if (prefs.getBoolean("save_audio", true)) saveWav(now, engine.recordedAudio()) else ""
                val draft = Meeting(now, "Meeting " + java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(now)), lines, "", audioUri)
                meetings.save(draft); saved.value = meetings.all()
                writeMinutesBody(draft, 0.45f)
            } catch (e: Throwable) {
                post(0f, "Error: ${e.message}")
            } finally {
                postActive.value = false; JobService.end()
            }
        }
    }

    private fun writeMinutesBody(m: Meeting, base: Float) {
        post(base, "Writing minutes of meeting...")
        val minutes = summarizer.summarize(m.transcript, { s -> postText.value = s }) { f -> post(base + (1 - base) * f, postText.value) }
        val done = if (postCancel) m.copy(minutes = "(cancelled) Minutes were not finished. Tap Write minutes to try again.") else m.copy(minutes = minutes)
        meetings.save(done); saved.value = meetings.all()
        post(1f, if (postCancel) "Cancelled." else "Saved.")
        justSaved.value = done
        if (!foreground) notify(if (postCancel) "Notes stopped" else "Meeting notes are ready", m.title, 10)
    }

    /** Writes minutes for a saved transcript that has none yet (after a kill, or after cancelling). */
    fun writeMinutes(m: Meeting) {
        if (postActive.value) return
        postActive.value = true; postCancel = false
        JobService.begin(app, "Writing your meeting notes")
        thread(name = "minutes") {
            try { writeMinutesBody(m, 0.05f) } catch (e: Throwable) { post(0f, "Error: ${e.message}") }
            finally { postActive.value = false; JobService.end() }
        }
    }

    private fun resumePending() {
        meetings.all().firstOrNull { it.minutes.isBlank() }?.let { writeMinutes(it) }
    }

    fun cancelCurrent() {
        if (chatBusy.value) cancelChat()
        if (postActive.value) { postCancel = true; summarizer.cancel() }
    }

    // ---- assistant chat ----
    val chat = mutableStateListOf<Msg>()
    val chatBusy = mutableStateOf(false)
    val chatStage = mutableStateOf("")
    val chatStreaming = mutableStateOf("")
    @Volatile private var chatCancelled = false
    @Volatile private var approval: java.util.concurrent.CompletableFuture<String?>? = null
    private val prefs get() = app.getSharedPreferences("notetaker", Context.MODE_PRIVATE)

    private fun saveChat() {
        try { meetings.saveChat(chat.filter { it.pendingQuery == null }.takeLast(60).map { Triple(it.fromUser, it.text, Pair(it.sources, it.retry)) }) } catch (_: Exception) {}
    }

    private fun loadChat() {
        try { meetings.loadChat().forEach { (u, t, r) -> chat.add(Msg(u, t, sources = r.first, retry = r.second)) } } catch (_: Exception) {}
        val pending = prefs.getString("pending_q", null)
        if (!pending.isNullOrBlank()) {
            prefs.edit().remove("pending_q").apply()
            chat.add(Msg(false, "That reply was interrupted when Android closed the app.", retry = pending)); saveChat()
        }
    }

    private fun chatJson(): String {
        val a = org.json.JSONArray()
        chat.filter { it.pendingQuery == null && it.text.isNotBlank() }.forEach { a.put(org.json.JSONObject().put("u", it.fromUser).put("t", it.text).put("s", org.json.JSONArray(it.sources))) }
        return a.toString()
    }

    private fun archiveCurrent() {
        val firstQ = chat.firstOrNull { it.fromUser }?.text ?: return
        try { meetings.archiveChat(firstQ.take(60), chatJson()) } catch (_: Exception) {}
    }

    fun newChat() { if (chatBusy.value) return; archiveCurrent(); chat.clear(); saveChat() }

    fun restoreChat(id: Long) {
        if (chatBusy.value) return
        val row = meetings.archives().firstOrNull { it.first == id } ?: return
        archiveCurrent(); chat.clear()
        try { val a = org.json.JSONArray(row.third)
            for (i in 0 until a.length()) { val o = a.getJSONObject(i); val sa = o.getJSONArray("s")
                chat.add(Msg(o.getBoolean("u"), o.getString("t"), sources = List(sa.length()) { k -> sa.getString(k) })) } } catch (_: Exception) {}
        meetings.deleteArchive(id); saveChat()
    }

    fun archivedChats() = meetings.archives()
    fun deleteArchived(id: Long) = meetings.deleteArchive(id)

    // ---- spoken recap ----
    private var tts: android.speech.tts.TextToSpeech? = null
    val speaking = mutableStateOf(false)
    fun speak(text: String) {
        if (speaking.value) { tts?.stop(); speaking.value = false; return }
        val clean = text.replace(Regex("[#*_`>-]+"), " ").replace(Regex("\\s+"), " ").trim().take(3500)
        fun go() {
            tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(u: String?) {}
                override fun onDone(u: String?) { speaking.value = false }
                @Deprecated("x") override fun onError(u: String?) { speaking.value = false }
            })
            speaking.value = true
            tts?.speak(clean, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "recap")
        }
        if (tts == null) tts = android.speech.tts.TextToSpeech(app) { st -> if (st == android.speech.tts.TextToSpeech.SUCCESS) { tts?.language = java.util.Locale.getDefault(); go() } else tts = null } else go()
    }

    fun cancelChat() {
        chatCancelled = true
        approval?.complete(null)
        summarizer.cancel()
    }

    /** User answer to the "search for this?" card. null skips the web search. */
    fun approveQuery(query: String?) { approval?.complete(query) }

    fun sendChat(q: String, useMeetings: Boolean, scope: Meeting?, useWeb: Boolean) {
        if (q.isBlank() || chatBusy.value) return
        val hist = chat.filter { it.text.isNotBlank() && it.pendingQuery == null }.chunked(2).filter { it.size == 2 }.map { it[0].text to it[1].text }
        chat.removeAll { it.retry != null && !it.fromUser }
        chat.add(Msg(true, q)); chatBusy.value = true; chatStreaming.value = ""; chatCancelled = false
        prefs.edit().putString("pending_q", q).apply(); saveChat()
        JobService.begin(app, "Assistant is thinking")
        thread(name = "chat") {
            var srcs = emptyList<String>()
            val reply = try {
                val savedM = meetings.all()
                val notes = if (useMeetings && savedM.isNotEmpty()) meetings.context(q, scope) else null
                var query: String? = q
                val webWanted = useWeb && needsWeb(q)
                if (webWanted && notes != null && Regex("meeting|said|told|mention|discuss|fact.?check|verify|claim|true", RegexOption.IGNORE_CASE).containsMatchIn(q)) {
                    // The search query may use words from your meeting, so you approve the exact text first.
                    chatStage.value = "Preparing a search query..."
                    val proposed = summarizer.searchQuery(q, notes)
                    val fut = java.util.concurrent.CompletableFuture<String?>(); approval = fut
                    chat.add(Msg(false, "", pendingQuery = proposed))
                    chatStage.value = "Waiting for your OK to search the web..."
                    if (!chatCancelled) { JobService.update("Waiting for your OK to search", 0); notify("Approve a web search", proposed, 12) }
                    query = try { fut.get(15, java.util.concurrent.TimeUnit.MINUTES) } catch (e: Exception) { null }
                    chat.removeAll { it.pendingQuery != null }
                    approval = null
                    if (query != null) chat.add(Msg(false, "Searching the web for: $query", sources = emptyList()))
                }
                if (chatCancelled) throw java.util.concurrent.CancellationException()
                val doWeb = webWanted && query != null
                chatStage.value = if (doWeb) "Searching the web..." else if (notes != null) "Reading your meetings..." else "Thinking..."
                val hits = if (doWeb) WebLookup.search(query!!) { chatStage.value = it } else emptyList()
                val web = if (doWeb) (if (hits.isEmpty()) "No relevant web results found." else hits.joinToString("\n\n") { "[${it.title}] ${it.text}" }) else null
                srcs = hits.map { it.title + (if (it.url.isNotBlank()) " - " + it.url else "") }
                chatStage.value = "Writing the answer on your phone..."
                summarizer.onPartial = { t -> chatStreaming.value = parseAction(t).first }
                val out = summarizer.chat(q, hist, notes, web)
                if (chatCancelled) (chatStreaming.value + "\n\n(Stopped)").trim() else out
            } catch (e: java.util.concurrent.CancellationException) { "Stopped."
            } catch (e: Throwable) { if (chatCancelled) (chatStreaming.value + "\n\n(Stopped)").trim() else "Error: ${e.message}" }
            val (text, act0) = parseAction(reply)
            val act = if (Regex("alarm|timer|remind|calendar|schedule|wake me|event|appointment", RegexOption.IGNORE_CASE).containsMatchIn(q)) act0 else null
            chat.removeAll { it.pendingQuery != null }
            chat.add(Msg(false, text, act, sources = srcs))
            chatBusy.value = false; chatStreaming.value = ""; chatStage.value = ""
            prefs.edit().remove("pending_q").apply(); saveChat()
            JobService.end()
            if (!foreground && !chatCancelled) notify("Your assistant replied", text.take(120), 11)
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
