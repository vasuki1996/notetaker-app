package app.notetaker

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.*
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

const val SR = 16000

data class Utterance(val start: Float, val end: Float, val text: String, var speaker: Int = -1)

/** Records the mic, transcribes speech live, and labels speakers after stop. All on device. */
class Engine(private val ctx: Context) {
    private val store = ModelStore(ctx)
    private var vad: Vad? = null
    private var asr: OfflineRecognizer? = null
    private val audio = ArrayList<FloatArray>()
    private var recorder: AudioRecord? = null
    @Volatile private var running = false
    private var recThread: Thread? = null
    private var asrThread: Thread? = null
    private val q = LinkedBlockingQueue<SpeechSegment>()
    private val done = SpeechSegment(-1, FloatArray(0))
    val utterances = ArrayList<Utterance>()

    var onLive: (List<Utterance>) -> Unit = {}

    fun load() {
        if (asr != null) return
        asr = OfflineRecognizer(null, OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SR, featureDim = 128),
            modelConfig = OfflineModelConfig(
                qwen3Asr = OfflineQwen3AsrModelConfig(
                    convFrontend = store.path("qwen-conv"),
                    encoder = store.path("qwen-enc"),
                    decoder = store.path("qwen-dec"),
                    tokenizer = java.io.File(store.path("qwen-merges")).parent!!,
                    maxTotalLen = 1024, maxNewTokens = 320),
                numThreads = 4)))
        vad = Vad(null, VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = store.path("vad"), threshold = 0.5f,
                minSilenceDuration = 0.5f, minSpeechDuration = 0.25f,
                windowSize = 512, maxSpeechDuration = 15f),
            sampleRate = SR, numThreads = 1))
    }

    @SuppressLint("MissingPermission")
    fun start() {
        load()
        synchronized(audio) { audio.clear() }; utterances.clear(); q.clear(); vad!!.reset()
        val minBuf = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        recorder = AudioRecord(MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, SR))
        recorder!!.startRecording()
        running = true
        asrThread = thread(name = "asr") {
            while (true) {
                val seg = q.take()
                if (seg === done) break
                val text = transcribe(seg.samples)
                if (text.isNotBlank()) {
                    val s = seg.start / SR.toFloat()
                    synchronized(utterances) { utterances.add(Utterance(s, s + seg.samples.size / SR.toFloat(), text.trim())) }
                    onLive(synchronized(utterances) { utterances.toList() })
                }
            }
        }
        recThread = thread(name = "rec") {
            val buf = ShortArray(1600)
            while (running) {
                val n = recorder!!.read(buf, 0, buf.size)
                if (n <= 0) continue
                val f = FloatArray(n) { buf[it] / 32768f }
                synchronized(audio) { audio.add(f) }
                val v = vad!!
                // feed VAD in 512-sample windows via internal buffering
                v.acceptWaveform(f)
                while (!v.empty()) { q.put(v.front()); v.pop() }
            }
        }
    }

    // ---- one-shot dictation for the chat box (same on-device ASR) ----
    private var dictRec: AudioRecord? = null
    private val dictBuf = ArrayList<FloatArray>()
    @Volatile private var dictating = false
    private var dictThread: Thread? = null

    @SuppressLint("MissingPermission")
    fun startDictation() {
        load()
        dictBuf.clear()
        val minBuf = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        dictRec = AudioRecord(MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, SR))
        dictRec!!.startRecording(); dictating = true
        dictThread = thread(name = "dict") {
            val buf = ShortArray(1600)
            while (dictating) {
                val n = dictRec!!.read(buf, 0, buf.size)
                if (n > 0) synchronized(dictBuf) { dictBuf.add(FloatArray(n) { buf[it] / 32768f }) }
            }
        }
    }

    /** Stops dictation and returns the transcript (max about 30 s is used). */
    fun stopDictation(): String {
        dictating = false; dictThread?.join()
        dictRec?.stop(); dictRec?.release(); dictRec = null
        val all = synchronized(dictBuf) { val out = FloatArray(dictBuf.sumOf { it.size }); var p = 0; for (a in dictBuf) { a.copyInto(out, p); p += a.size }; out }
        if (all.size < SR / 2) return ""
        return transcribe(if (all.size > SR * 30) all.copyOfRange(0, SR * 30) else all).trim()
    }

    private fun transcribe(samples: FloatArray): String {
        val r = asr!!
        val s = r.createStream()
        s.acceptWaveform(samples, SR)
        r.decode(s)
        val text = r.getResult(s).text
        s.release()
        return text
    }

    /** All audio of the last recording as 16 kHz mono floats (kept in memory until the next recording). */
    fun recordedAudio(): FloatArray = synchronized(audio) {
        val out = FloatArray(audio.sumOf { it.size }); var p = 0
        for (a in audio) { a.copyInto(out, p); p += a.size }
        out
    }

    /** Stops, finishes pending speech, then labels speakers. Returns utterances with speaker ids. */
    fun stop(onProgress: (Float) -> Unit = {}): List<Utterance> {
        running = false
        recThread?.join()
        recorder?.stop(); recorder?.release(); recorder = null
        vad!!.flush()
        while (!vad!!.empty()) { q.put(vad!!.front()); vad!!.pop() }
        q.put(done)
        asrThread?.join()
        val list = synchronized(utterances) { utterances.sortedBy { it.start } }
        label(list, onProgress)
        return list
    }

    private fun label(list: List<Utterance>, onProgress: (Float) -> Unit) {
        if (list.isEmpty()) return
        val all = synchronized(audio) {
            val total = audio.sumOf { it.size }
            val out = FloatArray(total); var p = 0
            for (a in audio) { a.copyInto(out, p); p += a.size }
            out
        }
        val diar = OfflineSpeakerDiarization(null, OfflineSpeakerDiarizationConfig(
            segmentation = OfflineSpeakerSegmentationModelConfig(
                pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(store.path("seg")),
                numThreads = 2),
            embedding = SpeakerEmbeddingExtractorConfig(model = store.path("spk"), numThreads = 2),
            clustering = FastClusteringConfig(numClusters = -1, threshold = 0.6f),
            minDurationOn = 0.3f, minDurationOff = 0.5f))
        val segs = diar.processWithCallback(all, { done, total, _ -> onProgress(done.toFloat() / maxOf(total, 1)); 0 })
        diar.release()
        for (u in list) {
            val per = HashMap<Int, Float>()
            for (s in segs) {
                val ov = minOf(u.end, s.end) - maxOf(u.start, s.start)
                if (ov > 0) per[s.speaker] = (per[s.speaker] ?: 0f) + ov
            }
            u.speaker = per.maxByOrNull { it.value }?.key ?: -1
        }
    }
}
