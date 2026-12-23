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

    /** Downloads missing files, resuming partial ones (HTTP Range). Retries on network drops. */
    fun download(onProgress: (String, Int) -> Unit) {
        val todo = missing()
        for ((i, m) in todo.withIndex()) {
            File(dir, m.file).parentFile?.mkdirs()
            val tmp = File(dir, m.file + ".part")
            var attempts = 0
            while (true) {
                try {
                    val have = if (tmp.exists()) tmp.length() else 0L
                    val conn = URL(m.url).openConnection() as HttpURLConnection
                    conn.instanceFollowRedirects = true
                    conn.connectTimeout = 20000; conn.readTimeout = 30000
                    if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
                    val code = conn.responseCode
                    if (code == 416) break // already complete
                    val append = code == 206
                    val total = conn.contentLengthLong + if (append) have else 0L
                    java.io.FileOutputStream(tmp, append).use { out ->
                        conn.inputStream.use { inp ->
                            val buf = ByteArray(1 shl 16); var done = if (append) have else 0L; var last = -1
                            while (true) {
                                val n = inp.read(buf); if (n < 0) break
                                out.write(buf, 0, n); done += n
                                val pct = if (total > 0) (done * 100 / total).toInt() else 0
                                if (pct != last) { last = pct; onProgress("${i + 1}/${todo.size} ${m.key} (${m.approxMb} MB)", pct) }
                            }
                        }
                    }
                    break
                } catch (e: java.io.IOException) {
                    if (++attempts > 30) throw e
                    onProgress("Connection lost, retrying ${m.key}...", -2)
                    Thread.sleep(3000)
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
            ModelFile("qwen-conv", "qwen3asr/conv_frontend.onnx", "$HF/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/main/conv_frontend.onnx", 44),
            ModelFile("qwen-enc", "qwen3asr/encoder.int8.onnx", "$HF/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/main/encoder.int8.onnx", 182),
            ModelFile("qwen-dec", "qwen3asr/decoder.int8.onnx", "$HF/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/main/decoder.int8.onnx", 756),
            ModelFile("qwen-merges", "qwen3asr/tokenizer/merges.txt", "$HF/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/main/tokenizer/merges.txt", 2),
            ModelFile("qwen-vocab", "qwen3asr/tokenizer/vocab.json", "$HF/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/main/tokenizer/vocab.json", 3),
            ModelFile("qwen-tokcfg", "qwen3asr/tokenizer/tokenizer_config.json", "$HF/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/main/tokenizer/tokenizer_config.json", 1),
            ModelFile("llm-phi", "phi4-mini-q8.task", "$HF/litert-community/Phi-4-mini-instruct/resolve/main/Phi-4-mini-instruct_multi-prefill-seq_q8_ekv4096.task", 3900),
            ModelFile("llm-qwen", "qwen2.5-1.5b-q8.task", "$HF/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.task", 1600),
        )
    }
}
