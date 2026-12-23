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
    private val locked = mutableStateOf(false)
    private var leftAt = 0L
    private var prompting = false

    private fun lockEnabled() = getSharedPreferences("notetaker", MODE_PRIVATE).getBoolean("lock", false)

    private fun unlock() {
        if (prompting) return
        prompting = true
        val sp = getSharedPreferences("notetaker", MODE_PRIVATE)
        sp.edit().putBoolean("lock_trying", true).commit()
        window.decorView.post {
            try {
                val km = getSystemService(android.app.KeyguardManager::class.java)
                if (!km.isDeviceSecure) { sp.edit().putBoolean("lock", false).putBoolean("lock_trying", false).apply(); prompting = false; locked.value = false; return@post }
                val b = android.hardware.biometrics.BiometricPrompt.Builder(this).setTitle("Unlock Rekaton")
                if (android.os.Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK or android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                else @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true)
                b.build().authenticate(android.os.CancellationSignal(), mainExecutor, object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) { prompting = false; sp.edit().putBoolean("lock_trying", false).apply(); locked.value = false }
                    override fun onAuthenticationError(code: Int, msg: CharSequence?) { prompting = false; sp.edit().putBoolean("lock_trying", false).apply() }
                })
            } catch (e: Throwable) {
                // Never lock the user out because the prompt failed.
                prompting = false; sp.edit().putBoolean("lock_trying", false).putBoolean("lock", false).apply(); locked.value = false
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Core.init(applicationContext)
        val sp0 = getSharedPreferences("notetaker", MODE_PRIVATE)
        if (sp0.getBoolean("lock_trying", false)) sp0.edit().putBoolean("lock", false).putBoolean("lock_trying", false).apply() // last attempt crashed: lock off
        locked.value = lockEnabled()
        setContent {
            MaterialTheme(colorScheme = Scheme) { Surface(Modifier.fillMaxSize(), color = Ink) {
                if (locked.value) Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Rekaton is locked", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { unlock() }) { Text("Unlock") }
                } else Root(applicationContext)
            } }
        }
    }

    override fun onStart() { super.onStart(); Core.foreground = true; if (locked.value) unlock() }
    override fun onStop() { super.onStop(); Core.foreground = false; leftAt = System.currentTimeMillis() }
    override fun onRestart() { super.onRestart(); if (lockEnabled() && System.currentTimeMillis() - leftAt > 30_000) locked.value = true }
}

fun mmss(t: Float) = "%d:%02d".format(t.toInt() / 60, t.toInt() % 60)

data class Chat(val q: String, val a: String)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun Root(ctx: android.content.Context) {
    val store = Core.store
    val meetings = Core.meetings
    var ready by remember { mutableStateOf(store.ready()) }
    var tab by remember { mutableIntStateOf(0) }
    val saved = Core.saved.value
    var open by remember { mutableStateOf<Meeting?>(null) }
    var askScope by remember { mutableStateOf<Meeting?>(null) }

    if (!ready) { Setup(store) { ready = true }; return }

    val engine = Core.engine
    val summarizer = Core.summarizer
    val fresh = Core.justSaved.value
    LaunchedEffect(fresh) { if (fresh != null) { open = fresh; tab = 1; Core.justSaved.value = null } }

    Scaffold(
        containerColor = Ink,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (!WindowInsets.isImeVisible) NavigationBar(containerColor = Panel) {
                val icons = listOf(Icons.Filled.Mic, Icons.AutoMirrored.Filled.List, Icons.Filled.Chat, Icons.Filled.Settings)
                listOf("Record", "Meetings", "Ask", "Settings").forEachIndexed { i, label ->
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
                0 -> RecordTab(ctx, engine)
                1 -> MeetingsTab(summarizer, saved, open, { open = it }, { m -> Core.deleteMeeting(m); open = null },
                    { m -> askScope = m; tab = 2 },
                    { m, from, to ->
                        val u = m.copy(lines = m.lines.map { it.replace(from, to) }, minutes = m.minutes.replace(from, to))
                        meetings.save(u); Core.saved.value = meetings.all(); open = u })
                2 -> AskTab(ctx, engine, saved, askScope, { askScope = it }, { store.llmKey = "llm-qwen"; summarizer.reset(); ready = store.ready() })
                else -> MoreTab(store, summarizer) { ready = store.ready() }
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
        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.logo), contentDescription = null, modifier = Modifier.size(88.dp))
        Text("Rekaton", fontSize = 32.sp, fontWeight = FontWeight.Bold)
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
fun RecordTab(ctx: android.content.Context, engine: Engine) {
    var recording by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Ready. Works fully offline.") }
    var live by remember { mutableStateOf(listOf<Utterance>()) }
    val busy = Core.postActive.value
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
    fun finish() { recording = false; status = "Processing in the background. You can use other apps."; Core.finishMeeting() }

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
                Text(if (recording) "Tap to stop and write notes" else if (busy) "Writing your notes" else "Tap to start", fontWeight = FontWeight.SemiBold)
                Text(if (busy) Core.postText.value else status, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
        }
        if (busy) Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            LinearProgressIndicator(progress = { Core.postPct.floatValue }, modifier = Modifier.fillMaxWidth())
            Text("${(Core.postPct.floatValue * 100).toInt()}%  You can switch apps. We will notify you when it is ready.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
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
                val rctx = androidx.compose.ui.platform.LocalContext.current
                if (open.audio.isNotBlank()) OutlinedButton(onClick = {
                    try { rctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse(open.audio), "audio/wav").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
                }) { Text("Play recording (Downloads/Rekaton)") }
                if (open.minutes.isNotBlank() && !open.minutes.startsWith("(cancelled)")) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val msg = "Recap: " + open.title + "\n\n" + open.minutes.replace(Regex("[#*]+"), "").trim().take(3000) + "\n\n(Written on my phone with Rekaton, nothing left the device)"
                        val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, msg)
                        try { rctx.startActivity(android.content.Intent(i).setPackage("com.whatsapp").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        catch (_: Exception) { rctx.startActivity(android.content.Intent.createChooser(i, "Share recap").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }) { Text("Share recap") }
                    OutlinedButton(onClick = { Core.speak(open.title + ". " + open.minutes) }) { Text(if (Core.speaking.value) "Stop" else "Listen") }
                }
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
                if (open.minutes.isBlank() || open.minutes.startsWith("(cancelled)")) CardBox {
                    Text(if (open.minutes.isBlank()) "Minutes not written yet" else "Minutes were cancelled", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    if (Core.postActive.value) { LinearProgressIndicator(progress = { Core.postPct.floatValue }, modifier = Modifier.fillMaxWidth()); Text(Core.postText.value, fontSize = 12.sp) }
                    else Button(onClick = { Core.writeMinutes(open) }) { Text("Write minutes") }
                } else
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

data class Msg(val fromUser: Boolean, val text: String, val action: PhoneAction? = null, var done: Boolean = false, val sources: List<String> = emptyList(), val pendingQuery: String? = null, val retry: String? = null)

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
fun AskTab(ctx: android.content.Context, engine: Engine, saved: List<Meeting>, scope: Meeting?, setScope: (Meeting?) -> Unit, useFastModel: () -> Unit) {
    val chat = Core.chat
    var input by remember { mutableStateOf("") }
    var dictating by remember { mutableStateOf(false) }
    val thinking = Core.chatBusy.value || dictating
    val streaming = Core.chatStreaming.value
    val stage = Core.chatStage.value
    var waited by remember { mutableIntStateOf(0) }
    LaunchedEffect(thinking) { waited = 0; while (thinking) { kotlinx.coroutines.delay(1000); waited++ } }
    val busyChat = Core.chatBusy.value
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
        input = ""
        Core.sendChat(q, useMeetings, scope, useWeb)
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) { listening = true; thread { engine.startDictation() } }
    }
    fun micTap() {
        if (listening) {
            listening = false; dictating = true
            thread {
                val t = try { engine.stopDictation() } catch (e: Throwable) { "" }
                ui.post { dictating = false; if (t.isNotBlank()) send(t) }
            }
        } else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }

    Column(Modifier.fillMaxSize()) {
        var showHist by remember { mutableStateOf(false) }
        Box(Modifier.fillMaxWidth()) {
            Box(Modifier.padding(start = 44.dp, end = 44.dp)) { Header("Assistant", if (useWeb) "Web on: only your question, or a search text you approve, is sent. Notes and audio stay here." else if (!online) "Offline. Everything runs on this phone." else "Private. Runs on this phone.") }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(Panel2).clickable { Core.newChat() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Add, contentDescription = "New chat", tint = Accent)
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(40.dp).clip(CircleShape).background(Panel2).clickable { showHist = true }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.History, contentDescription = "Chat history", tint = Accent)
                }
            }
        }
        if (showHist) {
            val rows = remember(showHist, chat.size) { Core.archivedChats() }
            AlertDialog(onDismissRequest = { showHist = false }, title = { Text("Earlier chats") },
                text = { if (rows.isEmpty()) Text("No earlier chats yet. Tap New chat to start a fresh one; the current one is kept here.") else LazyColumn { items(rows) { r ->
                    Row(Modifier.fillMaxWidth().clickable { Core.restoreChat(r.first); showHist = false }.padding(vertical = 10.dp)) {
                        Text(r.second, Modifier.weight(1f), maxLines = 2)
                        Text("Delete", color = Danger, modifier = Modifier.clickable { Core.deleteArchived(r.first); showHist = false })
                    } } } },
                confirmButton = { TextButton(onClick = { showHist = false }) { Text("Close") } })
        }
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
                } else if (m.pendingQuery != null) {
                    var edit by remember(m.pendingQuery) { mutableStateOf(m.pendingQuery) }
                    CardBox {
                        Text("Search the web for this?", fontWeight = FontWeight.SemiBold, color = Accent)
                        Text("This exact text will be sent to DuckDuckGo. Your notes and audio are not sent.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(edit, { edit = it }, Modifier.fillMaxWidth().padding(top = 8.dp))
                        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { Core.approveQuery(edit.trim().ifBlank { null }) }) { Text("Search") }
                            OutlinedButton(onClick = { Core.approveQuery(null) }) { Text("Skip web") }
                        }
                    }
                } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(m.text)
                    if (m.retry != null) Button(onClick = { Core.sendChat(m.retry, useMeetings, scope, useWeb) }) { Text("Retry") }
                    if (m.sources.isNotEmpty()) Text("Sources (web): " + m.sources.joinToString("; "), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (m.action != null) CardBox {
                        Text(m.action.label, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        if (m.action.tool == "add_event") OutlinedButton(onClick = { Followup(m.action.json.optString("title"), "", "", m.action.json.optString("details")).shareIcs(ctx) }) { Text(".ics file") }
                        if (m.done) Text("Done", color = Good) else Button(onClick = {
                            try { runAction(ctx, m.action); Core.markDone(chat.indexOf(m)) } catch (e: Exception) { chat.add(Msg(false, "I could not do that: ${e.message}")) }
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
            if (Core.chatBusy.value) Box(Modifier.size(44.dp).clip(CircleShape).background(Danger).clickable { Core.cancelChat() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Stop, contentDescription = "Stop", tint = Color.White)
            } else Box(Modifier.size(44.dp).clip(CircleShape).background(Accent).clickable { send(input) }, contentAlignment = Alignment.Center) {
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

data class Soon(val title: String, val body: String, val tag: String, val live: Boolean = false)

@Composable
fun MoreTab(store: ModelStore, summarizer: Summarizer, onModelChanged: () -> Unit) {
    val items = listOf(
        Soon("Sign in with Google and sync", "Optional encrypted backup of summaries across your devices. Local-only stays the default.", "Account"),
        Soon("Web dashboard", "Browse and search your meetings from a laptop, on the same account.", "Web"),
        Soon("Reminders and calendar", "Open a meeting and tap Find follow-ups: add to your calendar or export a .ics file.", "Actions", true),
        Soon("Share to WhatsApp", "Open a meeting and tap Share recap. WhatsApp opens with the draft; nothing is sent until you tap send.", "Actions", true),
        Soon("Play the moment", "Tap a line or an action point to hear the exact audio it came from.", "Trust"),
        Soon("Voices I know", "Remember voices across meetings, with consent, so names fill in by themselves.", "Voice"),
        Soon("Smart glasses capture", "One-tap start from your Lenskart glasses and hands-free notes.", "Glasses"),
        Soon("Spoken recap", "Open a meeting and tap Listen to hear the minutes read out by your phone.", "Voice", true),
        Soon("Privacy lock", "Fingerprint or screen lock when the app opens. Use the switch above.", "Privacy", true),
        Soon("Regional languages", "Kannada, Tamil, Telugu and mixed speech such as Kanglish and Tanglish.", "Languages"),
    )
    Column(Modifier.fillMaxSize()) {
        Header("Settings", "Privacy, models and your data")
        val mctx = androidx.compose.ui.platform.LocalContext.current
        val mprefs = remember { mctx.getSharedPreferences("notetaker", android.content.Context.MODE_PRIVATE) }
        var lock by remember { mutableStateOf(mprefs.getBoolean("lock", false)) }
        var saveAudio by remember { mutableStateOf(mprefs.getBoolean("save_audio", true)) }
        var llm by remember { mutableStateOf(store.llmKey) }
        var confirm by remember { mutableStateOf<String?>(null) }
        val meetingCount = Core.saved.value.size
        val recCount = Core.saved.value.count { it.audio.isNotBlank() }
        val chatCount = Core.chat.size
        fun llmFile(k: String) = java.io.File(java.io.File(mctx.filesDir, "models"), if (k == "llm-phi") "phi4-mini-q8.task" else "qwen2.5-1.5b-q8.task").exists()
        if (confirm != null) AlertDialog(onDismissRequest = { confirm = null },
            title = { Text(when (confirm) { "meetings" -> "Delete all meetings?"; "recs" -> "Delete all recordings?"; else -> "Delete all chats?" }) },
            text = { Text(when (confirm) { "meetings" -> "Transcripts, minutes and their recordings are removed from this phone. This cannot be undone."; "recs" -> "The audio files in Downloads/Rekaton are deleted. Transcripts and minutes stay."; else -> "The current chat and all earlier chats are removed." }) },
            confirmButton = { TextButton(onClick = { when (confirm) { "meetings" -> Core.deleteAllMeetings(); "recs" -> Core.deleteAllRecordings(); else -> Core.deleteAllChats() }; confirm = null }) { Text("Delete", color = Danger) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
        LazyColumn(Modifier.weight(1f).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { SettingTitle("Privacy") }
            item { CardBox { Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Privacy lock", fontWeight = FontWeight.SemiBold); Text("Fingerprint or screen lock when the app opens. It hides the app screens; it does not encrypt files or recordings.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Switch(checked = lock, onCheckedChange = { lock = it; mprefs.edit().putBoolean("lock", it).apply() })
            } } }
            item { SettingTitle("AI model for notes and chat") }
            item { CardBox {
                listOf("llm-qwen" to "Fast: Qwen 1.5B (1.6 GB)", "llm-phi" to "Quality: Phi-4-mini (3.9 GB)").forEach { (k, label) ->
                    Row(Modifier.fillMaxWidth().clickable { store.llmKey = k; llm = k; summarizer.reset(); onModelChanged() }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = llm == k, onClick = { store.llmKey = k; llm = k; summarizer.reset(); onModelChanged() })
                        Column { Text(label); Text(if (llmFile(k)) "Downloaded" else "Not downloaded yet. Switching opens the download screen.", fontSize = 12.sp, color = if (llmFile(k)) Good else MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            } }
            item { SettingTitle("Recordings") }
            item { CardBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Save recordings on this phone", fontWeight = FontWeight.SemiBold)
                        Text("Saves each meeting as a .wav in Downloads/Rekaton so you can open it in any file manager. Other apps with file access can read that folder, and the privacy lock does not cover it. Nothing is uploaded.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Switch(checked = saveAudio, onCheckedChange = { saveAudio = it; mprefs.edit().putBoolean("save_audio", it).apply() })
                }
            } }
            item { SettingTitle("Your data") }
            item { CardBox {
                Text("$meetingCount meetings, $recCount recordings, $chatCount messages in the current chat", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { confirm = "chats" }) { Text("Delete chats") }
                    OutlinedButton(onClick = { confirm = "recs" }) { Text("Delete recordings") }
                }
                OutlinedButton(onClick = { confirm = "meetings" }, modifier = Modifier.padding(top = 6.dp)) { Text("Delete all meetings", color = Danger) }
            } }
            item { SettingTitle("Backup") }
            item { CardBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Nightly Google Drive backup", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Box(Modifier.clip(RoundedCornerShape(50)).background(Panel2).padding(horizontal = 10.dp, vertical = 4.dp)) { Text("Coming soon", fontSize = 11.sp, color = Accent) }
                }
                Text("Arrives with Google sign-in. Backups will go to your own Drive, off by default.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
            item { SettingTitle("What we are building next") }
            items(items) { m ->
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(m.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Box(Modifier.clip(RoundedCornerShape(50)).background(Panel2).padding(horizontal = 10.dp, vertical = 4.dp)) {
                            Text(if (m.live) "Available" else "Coming soon", fontSize = 11.sp, color = if (m.live) Good else Accent)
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

@Composable
fun SettingTitle(t: String) { Text(t.uppercase(), fontSize = 12.sp, color = Accent, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp)) }
