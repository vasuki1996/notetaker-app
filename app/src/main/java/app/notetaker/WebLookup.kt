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

    private val stop = setOf("what", "whats", "how", "the", "this", "that", "for", "with", "from", "about", "next", "week", "today", "tomorrow", "tell", "please", "give", "does", "have", "will", "are", "was", "were", "and", "who", "when", "where", "why", "which", "looking", "like", "can", "you", "your", "get", "know")
    private fun keywords(q: String) = q.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length > 3 && it !in stop }.toSet()
    private fun relevant(q: String, r: WebResult): Boolean {
        val k = keywords(q); if (k.isEmpty()) return true
        val title = r.title.lowercase(); val text = r.text.lowercase()
        return k.any { it in title } || k.count { it in text } >= 2
    }

    private fun weatherWord(code: Int) = when (code) {
        0 -> "clear"; 1, 2 -> "partly cloudy"; 3 -> "overcast"; 45, 48 -> "fog"; in 51..57 -> "drizzle"; in 61..67 -> "rain"
        in 71..77 -> "snow"; in 80..82 -> "rain showers"; 85, 86 -> "snow showers"; in 95..99 -> "thunderstorm"; else -> "mixed"
    }

    /** Live forecast from Open-Meteo (no key). Only the place name is sent. */
    private fun weather(q: String): WebResult? {
        if (!Regex("weather|forecast|temperature|rain", RegexOption.IGNORE_CASE).containsMatchIn(q)) return null
        val place = Regex("\\b(?:in|at|for|of)\\s+([A-Za-z][A-Za-z .'-]{2,40}?)(?:\\s+(?:for|next|today|tomorrow|this|on|right|now|please)\\b|[?.!]|$)", RegexOption.IGNORE_CASE)
            .findAll(q).lastOrNull()?.groupValues?.get(1)?.trim() ?: return null
        val g = get("https://geocoding-api.open-meteo.com/v1/search?count=1&name=" + URLEncoder.encode(place, "UTF-8")) ?: return null
        val loc = JSONObject(g).optJSONArray("results")?.optJSONObject(0) ?: return null
        val f = get("https://api.open-meteo.com/v1/forecast?latitude=${loc.getDouble("latitude")}&longitude=${loc.getDouble("longitude")}" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum&timezone=auto&forecast_days=7") ?: return null
        val d = JSONObject(f).optJSONObject("daily") ?: return null
        val days = d.getJSONArray("time")
        val sb = StringBuilder("7-day forecast for ${loc.optString("name")}, ${loc.optString("admin1")}:\n")
        for (i in 0 until days.length()) sb.append("${days.getString(i)}: ${weatherWord(d.getJSONArray("weather_code").getInt(i))}, " +
            "${d.getJSONArray("temperature_2m_min").getDouble(i).toInt()} to ${d.getJSONArray("temperature_2m_max").getDouble(i).toInt()} C, " +
            "rain ${d.getJSONArray("precipitation_sum").getDouble(i)} mm\n")
        return WebResult("Open-Meteo weather", sb.toString(), "https://open-meteo.com")
    }

    fun search(q: String): List<WebResult> {
        weather(q)?.let { return listOf(it) }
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
        return out.filter { relevant(q, it) }.take(4)
    }
}
