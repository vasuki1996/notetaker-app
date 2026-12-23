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

    @Synchronized private fun ask(system: String, user: String): String {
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
            "You write minutes of meeting from a speech-to-text transcript. Rules: use only facts that are in the transcript. " +
                "Never invent decisions, owners, tasks or dates. The transcript can contain recognition errors, so do not treat a strange or " +
                "garbled word as a fact. If an action item has no owner or no date in the transcript, write 'not stated' for it. " +
                "If there are no decisions or no action items, write 'None stated'.",
            "Write these sections for the conversation below:\nSUMMARY: 2-4 sentences.\nKEY POINTS: bullets.\nDECISIONS: bullets of things explicitly decided.\n" +
                "ACTION ITEMS: bullets as 'Owner - task - due date', only for tasks someone clearly agreed to do.\n\nConversation:\n$notes")
    }

    /** Answers a question using only the given notes. */
    fun answer(question: String, notes: String, history: List<Pair<String, String>>): String {
        val hist = history.takeLast(3).joinToString("\n") { "Q: ${it.first}\nA: ${it.second}" }
        return ask(
            "You are a private assistant for the user's meeting notes. Answer only from the notes given. " +
                "If the answer is not in the notes, say you do not find it. Keep answers short and concrete.",
            "Notes:\n$notes\n\n" + (if (hist.isNotEmpty()) "Earlier in this chat:\n$hist\n\n" else "") + "Question: $question")
    }

    fun close() { llm?.close(); llm = null }
}
