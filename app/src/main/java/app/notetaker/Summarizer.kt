package app.notetaker

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference

/** On-device LLM that turns a speaker-labelled transcript into minutes of meeting + action points. */
class Summarizer(private val ctx: Context, private val store: ModelStore) {
    private val modelPath get() = store.path("llm")
    private val qwen get() = store.llmKey == "llm-qwen"
    private var llm: LlmInference? = null

    private fun engine(): LlmInference {
        llm?.let { return it }
        val opts = LlmInference.LlmInferenceOptions.builder()
            .setModelPath(modelPath).setMaxTokens(4096).build()
        return LlmInference.createFromOptions(ctx, opts).also { llm = it }
    }

    private fun ask(system: String, user: String): String {
        val prompt = if (qwen) "<|im_start|>system\n$system<|im_end|>\n<|im_start|>user\n$user<|im_end|>\n<|im_start|>assistant\n"
            else "<|system|>$system<|end|><|user|>$user<|end|><|assistant|>"
        return engine().generateResponse(prompt).trim()
    }

    fun summarize(transcript: String, onStatus: (String) -> Unit): String {
        val chunks = transcript.lines().fold(mutableListOf(StringBuilder())) { acc, line ->
            if (acc.last().length + line.length > 5000) acc.add(StringBuilder())
            acc.last().appendLine(line); acc
        }.map { it.toString() }
        val notes = chunks.mapIndexed { i, c ->
            onStatus("Reading part ${i + 1} of ${chunks.size}...")
            if (chunks.size == 1) c else ask(
                "You take careful notes of conversations. Be factual; never invent details.",
                "Part ${i + 1} of a conversation transcript. List the key points, decisions, and tasks with owner and deadline if said.\n\n$c")
        }.joinToString("\n\n")
        onStatus("Writing minutes of meeting...")
        return ask(
            "You write minutes of meeting from a transcript. Only use facts present in it. If something is unknown write 'not stated'.",
            "Using the conversation below, write:\nSUMMARY: 3-5 sentences.\nKEY POINTS: bullet list.\nDECISIONS: bullet list.\nACTION ITEMS: bullet list, each as 'Owner - task - due date'.\n\nConversation:\n$notes")
    }

    fun close() { llm?.close(); llm = null }
}
