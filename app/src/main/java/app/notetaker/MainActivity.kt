package app.notetaker

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.concurrent.thread

private val Ink = Color(0xFF0E0E10)
private val Panel = Color(0xFF1A1A1D)
private val Panel2 = Color(0xFF27272C)
private val Accent = Color(0xFFFFA400)
private val AccentDim = Color(0xFF2B2210)
private val Good = Color(0xFF4ADE80)
private val Danger = Color(0xFFE5352B)

private val Scheme = darkColorScheme(
    primary = Accent, onPrimary = Color(0xFF1A1200), background = Ink, onBackground = Color(0xFFE6EDF3),
    surface = Panel, onSurface = Color(0xFFE6EDF3), surfaceVariant = Panel2, onSurfaceVariant = Color(0xFFA1A1A8),
    secondaryContainer = Color(0xFF3A2D0E), onSecondaryContainer = Color(0xFFE6EDF3), error = Danger,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = Scheme) { Surface(Modifier.fillMaxSize(), color = Ink) { Root(applicationContext) } } }
    }
}

fun mmss(t: Float) = "%d:%02d".format(t.toInt() / 60, t.toInt() % 60)

data class Chat(val q: String, val a: String)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun Root(ctx: android.content.Context) {
    val store = remember { ModelStore(ctx) }
    val meetings = remember { MeetingStore(ctx) }
    var ready by remember { mutableStateOf(store.ready()) }
    var tab by remember { mutableIntStateOf(0) }
    var saved by remember { mutableStateOf(meetings.all()) }
    var open by remember { mutableStateOf<Meeting?>(null) }
    var askScope by remember { mutableStateOf<Meeting?>(null) }

    if (!ready) { Setup(store) { ready = true }; return }

    val engine = remember { Engine(ctx) }
    val summarizer = remember { Summarizer(ctx, store) }

    Scaffold(
        containerColor = Ink,
        bottomBar = {
            if (!WindowInsets.isImeVisible) NavigationBar(containerColor = Panel) {
                val icons = listOf(Icons.Filled.Mic, Icons.AutoMirrored.Filled.List, Icons.Filled.Chat, Icons.Filled.MoreHoriz)
                listOf("Record", "Meetings", "Ask", "More").forEachIndexed { i, label ->
                    NavigationBarItem(selected = tab == i, onClick = { tab = i; if (i != 1) open = null },
                        icon = { Icon(icons[i], contentDescription = label) },
                        label = { Text(label) },
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF1A1200), selectedTextColor = Accent,
                            indicatorColor = Accent, unselectedIconColor = Color(0xFFA1A1A8), unselectedTextColor = Color(0xFFA1A1A8)))
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> RecordTab(ctx, engine, summarizer, meetings) { m -> saved = meetings.all(); open = m; tab = 1 }
                1 -> MeetingsTab(summarizer, saved, open, { open = it }, { m -> meetings.delete(m.id); saved = meetings.all(); open = null },
                    { m -> askScope = m; tab = 2 },
                    { m, from, to ->
                        val u = m.copy(lines = m.lines.map { it.replace(from, to) }, minutes = m.minutes.replace(from, to))
                        meetings.save(u); saved = meetings.all(); open = u })
                2 -> AskTab(ctx, engine, summarizer, meetings, saved, askScope, { askScope = it }, { store.llmKey = "llm-qwen"; summarizer.reset(); ready = store.ready() })
                else -> MoreTab()
            }
        }
    }
}

@Composable
fun Header(title: String, sub: String? = null) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
        Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        if (sub != null) Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
    }
}

@Composable
fun CardBox(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(16.dp), content = content)
}

@Composable
fun Setup(store: ModelStore, onReady: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var fast by remember { mutableStateOf(store.llmKey == "llm-qwen") }
    var pct by remember { mutableIntStateOf(-1) }
    var status by remember { mutableStateOf("") }
    val go = { pct = 0; DownloadService.error = null; DownloadService.start(ctx) }
    val askNotif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { go() }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(500)
            if (DownloadService.running) { pct = DownloadService.pct; status = DownloadService.status }
            if (store.ready()) { onReady(); break }
            DownloadService.error?.let { status = "Stopped: $it. Tap to resume."; pct = -1 }
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(24.dp).verticalScroll(rememberScrollState())) {
        Spacer(Modifier.height(24.dp))
        Text("Offline Notetaker", fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text("Meetings, conversations and chats turned into notes, who said what, and action points. Everything runs on this phone.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(24.dp))
        CardBox {
            Text("One-time setup", fontWeight = FontWeight.SemiBold)
            Text("Downloads the speech, speaker and writing models once. After that it works in airplane mode.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = fast, onCheckedChange = { fast = it; store.llmKey = if (it) "llm-qwen" else "llm-phi" })
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(if (fast) "Fast notes (about 3 GB total)" else "Best-quality notes (about 5 GB total)")
                    Text(if (fast) "Lighter on memory" else "Needs about 4 GB free RAM; close other apps",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(16.dp))
            Button(enabled = !DownloadService.running, onClick = {
                if (android.os.Build.VERSION.SDK_INT >= 33) askNotif.launch(Manifest.permission.POST_NOTIFICATIONS) else go()
            }) { Text(if (DownloadService.running) "Downloading in background..." else "Download models") }
            if (DownloadService.running) {
                Spacer(Modifier.height(12.dp))
                if (pct >= 0) LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(status, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("You can lock the screen. It keeps going and resumes if the connection drops.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (status.isNotEmpty()) Text(status, color = Danger, fontSize = 13.sp)
        }
    }
}

@Composable
fun RecordTab(ctx: android.content.Context, engine: Engine, summarizer: Summarizer, meetings: MeetingStore, onSaved: (Meeting) -> Unit) {
    var recording by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Ready. Works fully offline.") }
    var live by remember { mutableStateOf(listOf<Utterance>()) }
    val ui = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    val listState = rememberLazyListState()
    LaunchedEffect(live.size) { if (live.isNotEmpty()) listState.animateScrollToItem(live.size - 1) }

    fun begin() {
        live = emptyList(); recording = true; status = "Listening... you can lock the screen"
        RecordingService.start(ctx)
        engine.onLive = { l -> ui.post { live = l } }
        thread { engine.start() }
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) begin() else status = "Microphone permission is needed."
    }
    fun finish() {
        recording = false; busy = true; status = "Working out who spoke..."
        val svcCtx = ctx
        thread {
            try {
                val list = engine.stop()
                RecordingService.stop(svcCtx)
                val names = list.map { it.speaker }.filter { it >= 0 }.distinct().sorted()
                val lines = list.map { "[${mmss(it.start)}] Speaker ${if (it.speaker >= 0) names.indexOf(it.speaker) + 1 else "?"}: ${it.text}" }
                if (lines.isEmpty()) { ui.post { status = "No speech detected."; busy = false }; return@thread }
                val minutes = summarizer.summarize(lines.joinToString("\n")) { s -> ui.post { status = s } }
                val now = System.currentTimeMillis()
                val m = Meeting(now, "Meeting " + java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(now)), lines, minutes)
                meetings.save(m)
                ui.post { busy = false; status = "Saved."; onSaved(m) }
            } catch (e: Throwable) { ui.post { status = "Error: ${e.message}"; busy = false } }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Header("Record", "Private by design. Audio never leaves this phone.")
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(72.dp).clip(CircleShape).background(if (recording) Danger else Accent)
                .clickable(enabled = !busy) { if (recording) finish() else askMic.launch(Manifest.permission.RECORD_AUDIO) },
                contentAlignment = Alignment.Center) {
                if (recording) Box(Modifier.size(24.dp).background(Ink, RoundedCornerShape(4.dp)))
                else Box(Modifier.size(24.dp).clip(CircleShape).background(Ink))
            }
            Spacer(Modifier.width(16.dp))
            Column {
                Text(if (recording) "Tap to stop and write notes" else if (busy) "Please wait" else "Tap to start", fontWeight = FontWeight.SemiBold)
                Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(20.dp))
        Spacer(Modifier.height(12.dp))
        Text("Live transcript", Modifier.padding(horizontal = 20.dp), fontWeight = FontWeight.SemiBold)
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 8.dp), state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(live) { u ->
                CardBox { Text(mmss(u.start), color = Accent, fontSize = 12.sp); Text(u.text) }
            }
        }
    }
}

@Composable
fun MeetingsTab(summarizer: Summarizer, list: List<Meeting>, open: Meeting?, onOpen: (Meeting?) -> Unit, onDelete: (Meeting) -> Unit, onAsk: (Meeting) -> Unit, onRename: (Meeting, String, String) -> Unit) {
    var renaming by remember { mutableStateOf<String?>(null) }
    var newName by remember { mutableStateOf("") }
    if (open != null) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onOpen(null) }) { Text("< All meetings") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { onDelete(open) }) { Text("Delete", color = Danger) }
            }
            Header(open.title, "${open.lines.size} lines transcribed on this phone")
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { onAsk(open) }) { Text("Ask about this meeting") }
                val speakers = Regex("""Speaker \d+""").findAll(open.transcript).map { it.value }.distinct().toList()
                if (speakers.isNotEmpty()) {
                    Text("Tap a speaker to give them a name", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        speakers.forEach { sp -> AssistChip(onClick = { renaming = sp; newName = "" }, label = { Text(sp) }) }
                    }
                }
                if (renaming != null) AlertDialog(
                    onDismissRequest = { renaming = null },
                    title = { Text("Who is ${renaming}?") },
                    text = { OutlinedTextField(newName, { newName = it }, singleLine = true, placeholder = { Text("Name") }) },
                    confirmButton = { TextButton(onClick = { if (newName.isNotBlank()) onRename(open, renaming!!, newName.trim()); renaming = null }) { Text("Save") } },
                    dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } })
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(AccentDim)
                    .border(1.dp, Accent.copy(alpha = 0.7f), RoundedCornerShape(16.dp)).padding(16.dp)) {
                    Text("Takeaways", fontWeight = FontWeight.SemiBold, color = Accent); Spacer(Modifier.height(6.dp))
                    Text(open.minutes, color = Color(0xFFFFD27A))
                }
                FollowupSection(open, summarizer)
                CardBox { Text("Transcript", fontWeight = FontWeight.SemiBold, color = Accent); Spacer(Modifier.height(6.dp)); Text(open.transcript, fontSize = 14.sp) }
                Spacer(Modifier.height(24.dp))
            }
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            Header("Meetings", "${list.size} saved on this phone")
            if (list.isEmpty()) Text("Nothing yet. Record your first conversation.", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(list) { m ->
                    CardBox(Modifier.clickable { onOpen(m) }) {
                        Text(m.title, fontWeight = FontWeight.SemiBold)
                        Text(m.minutes.lineSequence().firstOrNull { it.isNotBlank() && !it.startsWith("SUMMARY", true) }?.take(120) ?: "",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, maxLines = 2)
                    }
                }
            }
        }
    }
}

data class Msg(val fromUser: Boolean, val text: String, val action: PhoneAction? = null, var done: Boolean = false, val sources: List<String> = emptyList())

data class PhoneAction(val tool: String, val label: String, val json: org.json.JSONObject)

fun parseAction(raw: String): Pair<String, PhoneAction?> {
    val i = raw.lastIndexOf("ACTION:")
    if (i < 0) return raw.trim() to null
    val text = raw.substring(0, i).trim()
    return try {
        val o = org.json.JSONObject(raw.substring(i + 7).trim().lines().first().trim())
        val label = when (o.getString("tool")) {
            "set_alarm" -> "Set alarm for %02d:%02d".format(o.getInt("hour"), o.getInt("minute")) + (o.optString("label").takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "")
            "set_timer" -> "Start a ${o.getInt("seconds") / 60} min ${o.getInt("seconds") % 60} s timer"
            "add_event" -> "Add to calendar: " + o.getString("title")
            else -> return text to null
        }
        (text.ifBlank { "Okay." }) to PhoneAction(o.getString("tool"), label, o)
    } catch (e: Exception) { raw.substring(0, i).trim() to null }
}

fun runAction(ctx: android.content.Context, a: PhoneAction) {
    val o = a.json
    val intent = when (a.tool) {
        "set_alarm" -> android.content.Intent(android.provider.AlarmClock.ACTION_SET_ALARM)
            .putExtra(android.provider.AlarmClock.EXTRA_HOUR, o.getInt("hour")).putExtra(android.provider.AlarmClock.EXTRA_MINUTES, o.getInt("minute"))
            .putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, o.optString("label")).putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true)
        "set_timer" -> android.content.Intent(android.provider.AlarmClock.ACTION_SET_TIMER)
            .putExtra(android.provider.AlarmClock.EXTRA_LENGTH, o.getInt("seconds")).putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, o.optString("label"))
            .putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true)
        else -> android.content.Intent(android.content.Intent.ACTION_INSERT).setData(android.provider.CalendarContract.Events.CONTENT_URI)
            .putExtra(android.provider.CalendarContract.Events.TITLE, o.optString("title")).putExtra(android.provider.CalendarContract.Events.DESCRIPTION, o.optString("details"))
    }
    ctx.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
fun AskTab(ctx: android.content.Context, engine: Engine, summarizer: Summarizer, meetings: MeetingStore, saved: List<Meeting>, scope: Meeting?, setScope: (Meeting?) -> Unit, useFastModel: () -> Unit) {
    var chat by remember { mutableStateOf(listOf<Msg>()) }
    var input by remember { mutableStateOf("") }
    var thinking by remember { mutableStateOf(false) }
    var streaming by remember { mutableStateOf("") }
    var stage by remember { mutableStateOf("") }
    var waited by remember { mutableIntStateOf(0) }
    LaunchedEffect(thinking) { waited = 0; while (thinking) { kotlinx.coroutines.delay(1000); waited++ } }
    var listening by remember { mutableStateOf(false) }
    var useMeetings by remember { mutableStateOf(true) }
    val prefs = remember { ctx.getSharedPreferences("notetaker", android.content.Context.MODE_PRIVATE) }
    var webPref by remember { mutableStateOf(if (prefs.contains("web")) prefs.getBoolean("web", true) else null) }
    var online by remember { mutableStateOf(isOnline(ctx)) }
    LaunchedEffect(Unit) { while (true) { online = isOnline(ctx); kotlinx.coroutines.delay(3000) } }
    val useWeb = online && webPref != false
    val ui = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    val state = rememberLazyListState()
    LaunchedEffect(chat.size, thinking, streaming.length / 40) { if (chat.isNotEmpty()) state.animateScrollToItem(chat.size) }

    fun send(q: String) {
        if (q.isBlank() || thinking) return
        input = ""; thinking = true
        val hist = chat.filter { it.text.isNotBlank() }.chunked(2).filter { it.size == 2 }.map { it[0].text to it[1].text }
        chat = chat + Msg(true, q)
        thread {
            var srcs = emptyList<String>()
            val reply = try {
                val notes = if (useMeetings && saved.isNotEmpty()) meetings.context(q, scope) else null
                val webNow = useWeb && needsWeb(q)
                ui.post { stage = if (webNow) "Searching the web..." else if (useMeetings && saved.isNotEmpty()) "Reading your meetings..." else "Thinking..." }
                val hits = if (webNow) WebLookup.search(q) else emptyList()
                val web = if (webNow) (if (hits.isEmpty()) "No web results found." else hits.joinToString("\n\n") { "[${it.title}] ${it.text}" }) else null
                srcs = hits.map { it.title + (if (it.url.isNotBlank()) " - " + it.url else "") }
                ui.post { stage = "Writing the answer on your phone..." }
                summarizer.onPartial = { t -> ui.post { streaming = parseAction(t).first } }
                summarizer.chat(q, hist, notes, web)
            } catch (e: Throwable) { "Error: ${e.message}" }
            val (text, act) = parseAction(reply)
            val used = srcs
            ui.post { chat = chat + Msg(false, text, act, sources = used); thinking = false; streaming = ""; stage = "" }
        }
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) { listening = true; thread { engine.startDictation() } }
    }
    fun micTap() {
        if (listening) {
            listening = false; thinking = true
            thread {
                val t = try { engine.stopDictation() } catch (e: Throwable) { "" }
                ui.post { thinking = false; if (t.isNotBlank()) send(t) }
            }
        } else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Header("Assistant", if (useWeb) "Web on: only the question you type is sent. Notes and audio stay here." else if (!online) "Offline. Everything runs on this phone." else "Private. Runs on this phone.")
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = useMeetings, onClick = { useMeetings = !useMeetings }, label = { Text("My meetings") })
            FilterChip(selected = useWeb, enabled = online, onClick = { webPref = !useWeb; prefs.edit().putBoolean("web", !useWeb).apply() }, label = { Text(if (!online) "Offline" else if (useWeb) "Web on" else "Web off") })
            if (useMeetings && scope != null) FilterChip(selected = true, onClick = { setScope(null) }, label = { Text(scope.title + "  x", maxLines = 1) })
        }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 20.dp, vertical = 8.dp), state = state, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (chat.isEmpty()) item {
                Column(Modifier.padding(top = 24.dp)) {
                    Text("How can I help?", fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    listOf("What did we decide last time?", "What are my action items?", "Set an alarm for 6:30 tomorrow", "Start a 10 minute timer").forEach { t ->
                        Box(Modifier.padding(bottom = 8.dp).clip(RoundedCornerShape(50)).background(Panel2).clickable { send(t) }.padding(horizontal = 16.dp, vertical = 10.dp)) { Text(t, fontSize = 14.sp) }
                    }
                }
            }
            items(chat) { m ->
                if (m.fromUser) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    Box(Modifier.clip(RoundedCornerShape(18.dp)).background(Panel2).padding(horizontal = 14.dp, vertical = 10.dp)) { Text(m.text) }
                } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(m.text)
                    if (m.sources.isNotEmpty()) Text("Sources (web): " + m.sources.joinToString("; "), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (m.action != null) CardBox {
                        Text(m.action.label, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        if (m.action.tool == "add_event") OutlinedButton(onClick = { Followup(m.action.json.optString("title"), "", "", m.action.json.optString("details")).shareIcs(ctx) }) { Text(".ics file") }
                        if (m.done) Text("Done", color = Good) else Button(onClick = {
                            try { runAction(ctx, m.action); m.done = true; chat = chat.toList() } catch (e: Exception) { chat = chat + Msg(false, "I could not do that: ${e.message}") }
                        }) { Text("Confirm") }
                    }
                }
            }
            if (thinking) item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (stage.isNotBlank()) Text(stage, color = Accent, fontSize = 13.sp)
                    if (streaming.isNotBlank()) Text(streaming)
                    else Text(if (listening) "Listening..." else "Loading the model (the first reply takes longer)... ${waited}s", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    if (waited > 40 && streaming.isBlank() && !listening) {
                        Text("Taking long. The quality model needs about 4.5 GB of free memory. Close other apps, or switch to the fast model.", fontSize = 13.sp, color = Danger)
                        OutlinedButton(onClick = useFastModel) { Text("Use the fast model") }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(28.dp)).background(Panel2).padding(start = 18.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            BasicInput(input, { input = it }, if (listening) "Listening... tap the mic to send" else "Ask anything", Modifier.weight(1f))
            Box(Modifier.size(44.dp).clip(CircleShape).background(if (listening) Danger else Panel).clickable { micTap() }, contentAlignment = Alignment.Center) {
                Icon(if (listening) Icons.Filled.Stop else Icons.Filled.Mic, contentDescription = "Voice", tint = if (listening) Color.White else Accent)
            }
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(44.dp).clip(CircleShape).background(Accent).clickable { send(input) }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.ArrowUpward, contentDescription = "Send", tint = Color(0xFF1A1200))
            }
        }
    }
}

@Composable
fun BasicInput(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier) {
    androidx.compose.foundation.text.BasicTextField(value, onChange, modifier = modifier.padding(vertical = 10.dp), singleLine = false, maxLines = 4,
        textStyle = androidx.compose.ui.text.TextStyle(color = Color(0xFFE6EDF3), fontSize = 16.sp),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(Accent),
        decorationBox = { inner -> if (value.isEmpty()) Text(hint, color = Color(0xFFA1A1A8), fontSize = 16.sp); inner() })
}

data class Soon(val title: String, val body: String, val tag: String)

@Composable
fun MoreTab() {
    val items = listOf(
        Soon("Sign in with Google and sync", "Optional encrypted backup of summaries across your devices. Local-only stays the default.", "Account"),
        Soon("Web dashboard", "Browse and search your meetings from a laptop, on the same account.", "Web"),
        Soon("Reminders and calendar", "Turn an action point into a reminder or event with one tap.", "Actions"),
        Soon("Share to WhatsApp", "Draft a recap message for the people in the meeting. Nothing is sent until you tap.", "Actions"),
        Soon("Play the moment", "Tap a line or an action point to hear the exact audio it came from.", "Trust"),
        Soon("Voices I know", "Remember voices across meetings, with consent, so names fill in by themselves.", "Voice"),
        Soon("Smart glasses capture", "One-tap start from your Lenskart glasses and hands-free notes.", "Glasses"),
        Soon("Spoken recap", "Hear a short summary read out on your way home.", "Voice"),
        Soon("Privacy lock", "Fingerprint lock, auto-delete audio, and a screen showing what left the phone: nothing.", "Privacy"),
        Soon("Regional languages", "Kannada, Tamil, Telugu and mixed speech such as Kanglish and Tanglish.", "Languages"),
    )
    Column(Modifier.fillMaxSize()) {
        Header("More", "What we are building next")
        LazyColumn(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(items) { m ->
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(m.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Box(Modifier.clip(RoundedCornerShape(50)).background(Panel2).padding(horizontal = 10.dp, vertical = 4.dp)) {
                            Text("Coming soon", fontSize = 11.sp, color = Accent)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(m.body, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(m.tag.uppercase(), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
fun FollowupSection(m: Meeting, summarizer: Summarizer) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var items by remember(m.id) { mutableStateOf<List<Followup>?>(null) }
    var busy by remember(m.id) { mutableStateOf(false) }
    val ui = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    CardBox {
        Text("Reminders and follow-ups", fontWeight = FontWeight.SemiBold, color = Accent)
        Text("Finds future tasks and events in this conversation. You review each one before anything is added.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        if (items == null) Button(enabled = !busy, onClick = {
            busy = true
            thread { val r = try { summarizer.findFollowups(m.transcript, m.id) } catch (e: Throwable) { emptyList() }; ui.post { items = r; busy = false } }
        }) { Text(if (busy) "Looking..." else "Find follow-ups") }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        items?.let { list ->
            if (list.isEmpty()) Text("No future tasks or events found.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            list.forEach { f ->
                Column(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel2).padding(12.dp)) {
                    Text(f.title, fontWeight = FontWeight.SemiBold)
                    Text(f.whenText, color = Accent, fontSize = 13.sp)
                    if (f.details.isNotBlank()) Text(f.details, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { try { ctx.startActivity(f.calendarIntent()) } catch (_: Exception) {} }) { Text("Add to calendar") }
                        OutlinedButton(onClick = { f.shareIcs(ctx) }) { Text(".ics file") }
                    }
                }
            }
        }
    }
}

fun isOnline(ctx: android.content.Context): Boolean {
    val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

/** Skip the web for small talk and phone commands. */
fun needsWeb(q: String): Boolean {
    val t = q.trim()
    if (t.length < 12) return false
    if (Regex("^(hi|hello|hey|thanks|thank you|how are you|good (morning|evening|night)|set |start |remind |add )", RegexOption.IGNORE_CASE).containsMatchIn(t)) return false
    return true
}
