package app.notetaker

data class ActionItem(val owner: String, val task: String, val due: String)

data class Minutes(
    val summary: String,
    val keyPoints: List<String>,
    val decisions: List<String>,
    val actions: List<ActionItem>,
)

private const val NOT_STATED = "not stated"
private val HEADINGS = mapOf(
    "summary" to "S", "key points" to "K", "decisions" to "D", "action items" to "A",
)
private val BULLET = Regex("""^\s*(?:[-*\u2022]|\d+[.)])\s+""")
private val EMPTY_WORDS = setOf("", "none", "not stated", "n/a")

private fun clean(s: String) = s.replace("*", "").replace("#", "").trim()

/** Returns (sectionKey, trailingText) when the line is a heading, else null. */
private fun heading(line: String): Pair<String, String>? {
    if (BULLET.containsMatchIn(line) && !line.trimStart().startsWith("#") && !line.trimStart().startsWith("**")) return null
    val t = clean(line)
    for ((name, key) in HEADINGS) {
        if (t.startsWith(name, ignoreCase = true)) {
            val rest = t.substring(name.length)
            if (rest.isEmpty() || rest.startsWith(":")) return key to rest.removePrefix(":").trim()
        }
    }
    return null
}

private fun isEmpty(s: String) = s.trim().trimEnd('.').lowercase() in EMPTY_WORDS

fun parseMinutes(raw: String): Minutes {
    val summary = StringBuilder()
    val lists = mutableMapOf("K" to mutableListOf<String>(), "D" to mutableListOf(), "A" to mutableListOf())
    var cur: String? = null
    fun add(key: String, text: String) {
        val v = clean(text)
        if (isEmpty(v)) return
        if (key == "S") { if (summary.isNotEmpty()) summary.append(' '); summary.append(v) }
        else lists.getValue(key).add(v)
    }
    for (line in raw.lines()) {
        if (line.isBlank()) continue
        val h = heading(line)
        if (h != null) { cur = h.first; if (h.second.isNotEmpty()) add(cur, h.second); continue }
        val key = cur ?: continue
        add(key, line.replace(BULLET, ""))
    }
    val actions = lists.getValue("A").map { item ->
        val parts = item.split(Regex("""\s+[-\u2013\u2014]\s+""")).map { it.trim() }.filter { it.isNotEmpty() }
        when (parts.size) {
            0 -> ActionItem(NOT_STATED, item, NOT_STATED)
            1 -> ActionItem(NOT_STATED, parts[0], NOT_STATED)
            2 -> ActionItem(parts[0].orStated(), parts[1], NOT_STATED)
            else -> ActionItem(parts[0].orStated(), parts.subList(1, parts.size - 1).joinToString(" - "), parts.last().orStated())
        }
    }
    return Minutes(summary.toString(), lists.getValue("K"), lists.getValue("D"), actions)
}

private fun String.orStated() = if (isEmpty(this)) NOT_STATED else this
