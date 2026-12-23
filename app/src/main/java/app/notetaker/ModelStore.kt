package app.notetaker

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class ModelFile(val key: String, val file: String, val url: String, val approxMb: Int)

/** One-time model download (needs Wi-Fi once). After that the app is fully offline. */
class ModelStore(ctx: Context) {
    private val dir = File(ctx.filesDir, "models").apply { mkdirs() }
    private val prefs = ctx.getSharedPreferences("notetaker", Context.MODE_PRIVATE)
    /** "llm-phi" (best quality, 3.9 GB) or "llm-qwen" (faster, 1.6 GB). */
    var llmKey: String
        get() = prefs.getString("llm", "llm-phi") ?: "llm-phi"
        set(v) { prefs.edit().putString("llm", v).apply() }
    private fun active() = MODELS.filter { !it.key.startsWith("llm") || it.key == llmKey }
    fun path(key: String): String = File(dir, MODELS.first { it.key == (if (key == "llm") llmKey else key) }.file).absolutePath
    fun missing(): List<ModelFile> = active().filter { !File(dir, it.file).exists() }
    fun ready() = missing().isEmpty()

    fun download(onProgress: (String, Int) -> Unit) {
        val todo = missing()
        for ((i, m) in todo.withIndex()) {
            val tmp = File(dir, m.file + ".part")
            tmp.delete()
            var conn = URL(m.url).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 20000; conn.readTimeout = 60000
            val total = conn.contentLengthLong
            conn.inputStream.use { inp ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16); var done = 0L; var last = -1
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                        if (pct != last) { last = pct; onProgress("${i + 1}/${todo.size} ${m.key} (${m.approxMb} MB)", pct) }
                    }
                }
            }
            tmp.renameTo(File(dir, m.file))
        }
    }

    companion object {
        private const val HF = "https://huggingface.co"
        private const val GH = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
        val MODELS = listOf(
            ModelFile("vad", "silero_vad.onnx", "$GH/asr-models/silero_vad.onnx", 1),
            ModelFile("seg", "seg.int8.onnx", "$HF/csukuangfj/sherpa-onnx-pyannote-segmentation-3-0/resolve/main/model.int8.onnx", 2),
            ModelFile("spk", "titanet_small.onnx", "$GH/speaker-recongition-models/nemo_en_titanet_small.onnx", 40),
            ModelFile("whisper-tokens", "small-tokens.txt", "$HF/csukuangfj/sherpa-onnx-whisper-small/resolve/main/small-tokens.txt", 1),
            ModelFile("whisper-enc", "small-encoder.int8.onnx", "$HF/csukuangfj/sherpa-onnx-whisper-small/resolve/main/small-encoder.int8.onnx", 112),
            ModelFile("whisper-dec", "small-decoder.int8.onnx", "$HF/csukuangfj/sherpa-onnx-whisper-small/resolve/main/small-decoder.int8.onnx", 262),
            ModelFile("llm-phi", "phi4-mini-q8.task", "$HF/litert-community/Phi-4-mini-instruct/resolve/main/Phi-4-mini-instruct_multi-prefill-seq_q8_ekv4096.task", 3900),
            ModelFile("llm-qwen", "qwen2.5-1.5b-q8.task", "$HF/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.task", 1600),
        )
    }
}
