package app.notetaker

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class WebResult(val title: String, val text: String, val url: String)

/** Opt-in lookup. Only the typed question is sent, to DuckDuckGo's instant-answer API and Wikipedia. No keys, no account. */
object WebLookup {
    private fun get(u: String): String? = try {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "OfflineNotetaker/0.9 (hackathon prototype)")
        if (c.responseCode == 200) c.inputStream.bufferedReader().readText() else null
    } catch (e: Exception) { null }

    fun search(q: String): List<WebResult> {
        val out = ArrayList<WebResult>()
        val enc = URLEncoder.encode(q.take(200), "UTF-8")
        get("https://api.duckduckgo.com/?q=$enc&format=json&no_html=1&skip_disambig=1")?.let {
            try {
                val o = JSONObject(it)
                val a = o.optString("AbstractText")
                if (a.isNotBlank()) out.add(WebResult(o.optString("Heading", "DuckDuckGo"), a.take(700), o.optString("AbstractURL")))
                val rel = o.optJSONArray("RelatedTopics")
                if (rel != null) for (i in 0 until minOf(rel.length(), 3)) {
                    val r = rel.optJSONObject(i) ?: continue
                    val t = r.optString("Text"); if (t.isNotBlank()) out.add(WebResult("DuckDuckGo", t.take(300), r.optString("FirstURL")))
                }
            } catch (_: Exception) {}
        }
        get("https://en.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch=$enc&gsrlimit=3&prop=extracts%7Cinfo&inprop=url&exintro=1&explaintext=1&exchars=600&format=json")?.let {
            try {
                val pages = JSONObject(it).optJSONObject("query")?.optJSONObject("pages")
                if (pages != null) pages.keys().asSequence().map { k -> pages.getJSONObject(k) }
                    .sortedBy { p -> p.optInt("index", 99) }.forEach { p ->
                        val t = p.optString("extract"); if (t.isNotBlank()) out.add(WebResult("Wikipedia: " + p.optString("title"), t, p.optString("fullurl")))
                    }
            } catch (_: Exception) {}
        }
        return out.take(5)
    }
}
