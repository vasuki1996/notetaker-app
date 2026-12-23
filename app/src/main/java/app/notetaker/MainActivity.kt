package app.notetaker

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Home(applicationContext) } }
    }
}

fun mmss(t: Float) = "%d:%02d".format(t.toInt() / 60, t.toInt() % 60)

@Composable
fun Home(ctx: android.content.Context) {
    val store = remember { ModelStore(ctx) }
    val engine = remember { Engine(ctx) }
    var ready by remember { mutableStateOf(store.ready()) }
    var status by remember { mutableStateOf(if (store.ready()) "Ready. Everything runs on this phone." else "One-time setup needed (about 5 GB, needs Wi-Fi).") }
    var pct by remember { mutableIntStateOf(-1) }
    var recording by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var live by remember { mutableStateOf(listOf<Utterance>()) }
    var transcript by remember { mutableStateOf("") }
    var minutes by remember { mutableStateOf("") }
    val summarizer = remember { Summarizer(ctx, store) }
    val ui = remember { android.os.Handler(android.os.Looper.getMainLooper()) }

    fun begin() {
        live = emptyList(); transcript = ""; minutes = ""
        engine.onLive = { l -> ui.post { live = l } }
        recording = true; status = "Listening..."
        thread { engine.start() }
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) begin() else status = "Microphone permission is needed." }

    fun finish() {
        recording = false; busy = true; status = "Finishing transcript and working out who spoke..."
        thread {
            try {
                val list = engine.stop()
                val names = list.map { it.speaker }.filter { it >= 0 }.distinct().sorted()
                val text = list.joinToString("\n") { "[${mmss(it.start)}] Speaker ${if (it.speaker >= 0) names.indexOf(it.speaker) + 1 else "?"}: ${it.text}" }
                ui.post { transcript = text; status = "Writing minutes on the phone..." }
                val out = if (list.isEmpty()) "No speech detected." else summarizer.summarize(text) { s -> ui.post { status = s } }
                ui.post { minutes = out; status = "Done. Nothing left this phone."; busy = false }
            } catch (e: Throwable) {
                ui.post { status = "Error: ${e.message}"; busy = false }
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Text("Offline Notetaker", style = MaterialTheme.typography.headlineMedium)
        Text(status, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(12.dp))
        if (!ready) {
            var fast by remember { mutableStateOf(store.llmKey == "llm-qwen") }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Switch(checked = fast, onCheckedChange = { fast = it; store.llmKey = if (it) "llm-qwen" else "llm-phi" })
                Spacer(Modifier.width(8.dp))
                Text(if (fast) "Fast summary model (1.6 GB, lighter on memory)" else "Best-quality summary model (3.9 GB, needs free RAM)")
            }
            val askNotif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
                pct = 0; DownloadService.error = null; DownloadService.start(ctx)
            }
            Button(enabled = !DownloadService.running, onClick = {
                if (android.os.Build.VERSION.SDK_INT >= 33) askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
                else { pct = 0; DownloadService.error = null; DownloadService.start(ctx) }
            }) { Text("Download models (one time, runs in background)") }
            LaunchedEffect(Unit) {
                while (true) {
                    kotlinx.coroutines.delay(500)
                    if (DownloadService.running) { pct = DownloadService.pct; status = "Downloading ${DownloadService.status}" }
                    if (store.ready()) { ready = true; status = "Ready. You can now turn on airplane mode."; break }
                    DownloadService.error?.let { status = "Download stopped: $it. Tap again to resume." ; pct = -1 }
                }
            }
            if (pct >= 0) LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
            if (pct < 0 && DownloadService.running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            Button(enabled = !busy, onClick = {
                if (recording) finish() else askMic.launch(Manifest.permission.RECORD_AUDIO)
            }) { Text(if (recording) "Stop and summarise" else "Start recording") }
        }
        Spacer(Modifier.height(16.dp))
        if (minutes.isNotEmpty()) {
            Text("Minutes and action points", style = MaterialTheme.typography.titleMedium)
            Text(minutes); Spacer(Modifier.height(16.dp))
        }
        Text("Transcript", style = MaterialTheme.typography.titleMedium)
        Text(if (transcript.isNotEmpty()) transcript else live.joinToString("\n") { "[${mmss(it.start)}] ${it.text}" })
    }
}
