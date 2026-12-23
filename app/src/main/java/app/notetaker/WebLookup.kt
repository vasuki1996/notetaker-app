package app.notetaker

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

data class WebResult(val title: String, val text: String, val url: String)

/**
 * Opt-in lookup. Sends only the search query (the typed question, or a query the user approved) to DuckDuckGo,
 * Wikipedia, Open-Meteo, and then reads the top result pages. No keys, no account, no meeting text beyond the approved query.
 */
object WebLookup {
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"

    private fun get(u: String, post: String? = null, cap: Int = 400_000, ua: String = UA): String? = try {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 7000; c.readTimeout = 7000; c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", ua)
        if (post != null) { c.requestMethod = "POST"; c.doOutput = true; c.outputStream.use { it.write(post.toByteArray()) } }
        val ct = c.contentType ?: ""
        if (c.responseCode == 200 && (ct.isEmpty() || ct.contains("html") || ct.contains("json") || ct.contains("text"))) {
            c.inputStream.use { ins -> val b = ByteArray(cap); var n = 0; while (n < cap) { val r = ins.read(b, n, cap - n); if (r < 0) break; n += r }; String(b, 0, n) }
        } else null
    } catch (e: Exception) { null }

    private val stop = setOf("what", "whats", "how", "the", "this", "that", "for", "with", "from", "about", "next", "week", "today", "tomorrow", "tell", "please", "give", "does", "have", "will", "are", "was", "were", "and", "who", "when", "where", "why", "which", "looking", "like", "can", "you", "your", "get", "know")
    private fun keywords(q: String) = q.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length > 3 && it !in stop }.toSet()
    private fun relevant(q: String, r: WebResult): Boolean {
        val k = keywords(q); if (k.isEmpty()) return true
        val title = r.title.lowercase(); val text = r.text.lowercase()
        return k.any { it in title } || k.count { it in text } >= 2
    }

    private fun clean(h: String) = h.replace(Regex("<[^>]+>"), " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'")
        .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace(Regex("\\s+"), " ").trim()

    private fun weatherWord(code: Int) = when (code) {
        0 -> "clear"; 1, 2 -> "partly cloudy"; 3 -> "overcast"; 45, 48 -> "fog"; in 51..57 -> "drizzle"; in 61..67 -> "rain"
        in 71..77 -> "snow"; in 80..82 -> "rain showers"; 85, 86 -> "snow showers"; in 95..99 -> "thunderstorm"; else -> "mixed"
    }

    /** Live forecast from Open-Meteo. Only the place name is sent. */
    private fun weatherPlaces(q: String): List<String> {
        val stop = setOf("next","week","weeks","days","day","today","tomorrow","this","weekend","the","weather","forecast","looking","how","what","is","and","for","in","at","of","on","now","please","like","be","will","going","to","a","my","me","tell","give","check","temperature","rain","it","same","time","also","over","coming","few","two","2","3","5","7")
        val m = Regex("\\b(?:in|at|for|of)\\s+(.+)$", RegexOption.IGNORE_CASE).find(q.replace(Regex("[?.!]"), " "))
        val tail = m?.groupValues?.get(1) ?: return emptyList()
        val chunks = Regex("[A-Za-z][A-Za-z'-]*").findAll(tail).map { it.value }.toList()
        val places = ArrayList<String>(); val cur = ArrayList<String>()
        for (w in chunks) {
            if (w.lowercase() in stop) { if (cur.isNotEmpty()) { places.add(cur.joinToString(" ")); cur.clear() } } else cur.add(w)
        }
        if (cur.isNotEmpty()) places.add(cur.joinToString(" "))
        // also catch "weather for Mussoorie next week and what the weather in Haridwar": look at every in/for phrase
        val extra = Regex("\\b(?:in|at|for)\\s+([A-Z][A-Za-z'-]+(?:\\s+[A-Z][A-Za-z'-]+)?)", RegexOption.IGNORE_CASE).findAll(q).map { it.groupValues[1] }
        return (places + extra).map { it.trim() }.filter { it.length > 2 && it.lowercase() !in stop }.distinctBy { it.lowercase() }.take(4)
    }

    private fun oneCity(place: String): String? {
        val g = get("https://geocoding-api.open-meteo.com/v1/search?count=1&name=" + URLEncoder.encode(place, "UTF-8")) ?: return null
        val loc = JSONObject(g).optJSONArray("results")?.optJSONObject(0) ?: return null
        val f = get("https://api.open-meteo.com/v1/forecast?latitude=${loc.getDouble("latitude")}&longitude=${loc.getDouble("longitude")}" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum&timezone=auto&forecast_days=7") ?: return null
        val d = JSONObject(f).optJSONObject("daily") ?: return null
        val days = d.getJSONArray("time")
        val sb = StringBuilder("7-day forecast for ${loc.optString("name")}, ${loc.optString("admin1")} (today is ${days.getString(0)}):\n")
        for (i in 0 until days.length()) sb.append("${days.getString(i)}: ${weatherWord(d.getJSONArray("weather_code").getInt(i))}, " +
            "${d.getJSONArray("temperature_2m_min").getDouble(i).toInt()} to ${d.getJSONArray("temperature_2m_max").getDouble(i).toInt()} C, " +
            "rain ${d.getJSONArray("precipitation_sum").getDouble(i)} mm\n")
        return sb.toString()
    }

    private fun weather(q: String): WebResult? {
        if (!Regex("weather|forecast|temperature|rain", RegexOption.IGNORE_CASE).containsMatchIn(q)) return null
        val parts = weatherPlaces(q).mapNotNull { oneCity(it) }
        if (parts.isEmpty()) return null
        return WebResult("Open-Meteo weather", parts.joinToString("\n"), "https://open-meteo.com")
    }

    private fun unwrap(href: String): String {
        val h = if (href.startsWith("//")) "https:$href" else href
        val m = Regex("[?&]uddg=([^&]+)").find(h)
        return if (m != null) URLDecoder.decode(m.groupValues[1], "UTF-8") else h
    }

    /** DuckDuckGo results (HTML endpoint, then lite). Returns title, snippet, url. */
    private fun ddg(q: String): List<WebResult> {
        val enc = URLEncoder.encode(q, "UTF-8")
        val out = ArrayList<WebResult>()
        get("https://html.duckduckgo.com/html/?q=$enc")?.let { h ->
            val links = Regex("<a[^>]*class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).findAll(h).toList()
            val snips = Regex("class=\"result__snippet\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).findAll(h).map { clean(it.groupValues[1]) }.toList()
            links.forEachIndexed { i, m -> out.add(WebResult(clean(m.groupValues[2]), snips.getOrElse(i) { "" }, unwrap(m.groupValues[1]))) }
        }
        if (out.isEmpty()) get("https://lite.duckduckgo.com/lite/", post = "q=$enc")?.let { h ->
            val links = Regex("<a[^>]*href=\"([^\"]+)\"[^>]*class=['\"]result-link['\"][^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).findAll(h).toList()
            val snips = Regex("class=['\"]result-snippet['\"][^>]*>(.*?)</td>", RegexOption.DOT_MATCHES_ALL).findAll(h).map { clean(it.groupValues[1]) }.toList()
            links.forEachIndexed { i, m -> out.add(WebResult(clean(m.groupValues[2]), snips.getOrElse(i) { "" }, unwrap(m.groupValues[1]))) }
        }
        return out.filter { it.url.startsWith("http") && !it.url.contains("duckduckgo.com/y.js") }.take(6)
    }

    /** Reads a page and returns the few paragraphs that best match the question. */
    private fun readPage(url: String, q: String): String? {
        val html = get(url) ?: return null
        val body = html.replace(Regex("(?is)<(script|style|nav|footer|header|aside|form)[^>]*>.*?</\\1>"), " ")
        val paras = Regex("(?is)<p[^>]*>(.*?)</p>").findAll(body).map { clean(it.groupValues[1]) }.filter { it.length >= 60 }.toList()
        if (paras.isEmpty()) return null
        val k = keywords(q)
        val ranked = paras.withIndex().sortedByDescending { (i, p) -> k.count { it in p.lowercase() } * 10 - i.coerceAtMost(9) }.take(3).sortedBy { it.index }
        val text = ranked.joinToString(" ") { it.value }.take(900)
        return text.takeIf { k.isEmpty() || k.any { w -> w in text.lowercase() } }
    }

    private fun stamp(epochSec: Long): String =
        java.text.SimpleDateFormat("d MMM yyyy, HH:mm z", java.util.Locale.ENGLISH).apply { timeZone = java.util.TimeZone.getTimeZone("Asia/Kolkata") }.format(java.util.Date(epochSec * 1000))

    private val coins = mapOf("bitcoin" to "bitcoin", "btc" to "bitcoin", "ethereum" to "ethereum", "eth" to "ethereum", "solana" to "solana",
        "dogecoin" to "dogecoin", "xrp" to "ripple", "ripple" to "ripple", "bnb" to "binancecoin", "cardano" to "cardano")

    private fun crypto(q: String): WebResult? {
        val t = q.lowercase()
        val id = coins.entries.firstOrNull { Regex("\\b${it.key}\\b").containsMatchIn(t) }?.value ?: return null
        val j = get("https://api.coingecko.com/api/v3/simple/price?ids=$id&vs_currencies=inr,usd&include_last_updated_at=true") ?: return null
        val o = JSONObject(j).optJSONObject(id) ?: return null
        return WebResult("CoinGecko price", "$id: INR ${o.optDouble("inr")} and USD ${o.optDouble("usd")} (as of ${stamp(o.optLong("last_updated_at"))}). Crypto prices move every second.", "https://www.coingecko.com")
    }

    private val ccy = mapOf("dollar" to "USD", "usd" to "USD", "euro" to "EUR", "eur" to "EUR", "pound" to "GBP", "gbp" to "GBP", "yen" to "JPY", "jpy" to "JPY",
        "rupee" to "INR", "inr" to "INR", "dirham" to "AED", "aed" to "AED", "yuan" to "CNY", "cny" to "CNY", "franc" to "CHF", "chf" to "CHF", "aud" to "AUD", "cad" to "CAD", "sgd" to "SGD")

    private fun fx(q: String): WebResult? {
        val t = q.lowercase()
        if (!Regex("exchange|convert|rate|\\bto\\b|price of (a |the )?(dollar|euro|pound)|dollar|euro|pound sterling|\\bgbp\\b|\\busd\\b|\\beur\\b").containsMatchIn(t)) return null
        val found = Regex("[a-z]+").findAll(t).mapNotNull { ccy[it.value] }.distinct().toList()
        if (found.isEmpty()) return null
        val from = found[0]; val to = if (found.size > 1) found[1] else "INR"
        if (from == to) return null
        val j = get("https://open.er-api.com/v6/latest/$from") ?: return null
        val o = JSONObject(j); val r = o.optJSONObject("rates")?.optDouble(to) ?: return null
        return WebResult("Exchange rate", "1 $from = $r $to (as of ${stamp(o.optLong("time_last_update_unix"))}; reference rate, banks add a margin).", "https://www.exchangerate-api.com")
    }

    private val tickers = mapOf("nifty" to "^NSEI", "nifty 50" to "^NSEI", "sensex" to "^BSESN", "nasdaq" to "^IXIC", "s&p 500" to "^GSPC", "dow jones" to "^DJI",
        "gold" to "GC=F", "silver" to "SI=F", "crude oil" to "CL=F", "oil price" to "CL=F", "reliance" to "RELIANCE.NS", "tcs" to "TCS.NS", "infosys" to "INFY.NS",
        "hdfc bank" to "HDFCBANK.NS", "tata motors" to "TATAMOTORS.NS", "apple" to "AAPL", "tesla" to "TSLA", "nvidia" to "NVDA", "microsoft" to "MSFT", "google" to "GOOGL", "amazon" to "AMZN")

    private fun quote(q: String): WebResult? {
        val t = q.lowercase()
        val e = tickers.entries.filter { Regex("\\b${Regex.escape(it.key)}\\b").containsMatchIn(t) }.maxByOrNull { it.key.length } ?: return null
        if (!Regex("price|rate|stock|share|index|trading|worth|cost|value|level|close|how much|today|now").containsMatchIn(t)) return null
        val j = get("https://query1.finance.yahoo.com/v8/finance/chart/" + URLEncoder.encode(e.value, "UTF-8") + "?interval=1d&range=1d") ?: return null
        val m = JSONObject(j).optJSONObject("chart")?.optJSONArray("result")?.optJSONObject(0)?.optJSONObject("meta") ?: return null
        val prev = m.optDouble("chartPreviousClose", Double.NaN)
        return WebResult("Yahoo Finance ${e.value}", "${e.key}: ${m.optDouble("regularMarketPrice")} ${m.optString("currency")} (as of ${stamp(m.optLong("regularMarketTime"))}" +
            (if (!prev.isNaN()) ", previous close $prev" else "") + "). Quotes may be delayed.", "https://finance.yahoo.com/quote/${e.value}")
    }

    private fun news(q: String): List<WebResult>? {
        if (!Regex("news|headline|latest|breaking|happened|announce|update on", RegexOption.IGNORE_CASE).containsMatchIn(q)) return null
        val topic = q.replace(Regex("(?i)\\b(what'?s|what|the|latest|top|breaking|news|headlines?|about|on|today|tell me|give me|any|is|are|there|any|recent|updates?|of|for|me)\\b"), " ").replace(Regex("[?.!]"), " ").replace(Regex("\\s+"), " ").trim()
        if (topic.length < 3) return null
        val x = get("https://news.google.com/rss/search?q=" + URLEncoder.encode(topic, "UTF-8") + "&hl=en-IN&gl=IN&ceid=IN:en") ?: return null
        val items = Regex("(?s)<item>(.*?)</item>").findAll(x).take(6).map { it.groupValues[1] }.toList()
        if (items.isEmpty()) return null
        val sb = StringBuilder("Latest headlines for \"$topic\" (Google News):\n")
        items.forEach { i ->
            val title = clean(Regex("(?s)<title>(.*?)</title>").find(i)?.groupValues?.get(1) ?: "")
            val date = Regex("(?s)<pubDate>(.*?)</pubDate>").find(i)?.groupValues?.get(1) ?: ""
            val src = clean(Regex("(?s)<source[^>]*>(.*?)</source>").find(i)?.groupValues?.get(1) ?: "")
            sb.append("- $title ($src, $date)\n")
        }
        return listOf(WebResult("Google News", sb.toString(), "https://news.google.com/search?q=" + URLEncoder.encode(topic, "UTF-8")))
    }

    fun search(q: String, onStep: (String) -> Unit = {}): List<WebResult> {
        onStep("Checking live data...")
        weather(q)?.let { return listOf(it) }
        crypto(q)?.let { return listOf(it) }
        quote(q)?.let { return listOf(it) }
        fx(q)?.let { return listOf(it) }
        news(q)?.let { return it }
        val out = ArrayList<WebResult>()
        onStep("Searching DuckDuckGo...")
        val hits = ddg(q)
        if (hits.isNotEmpty()) {
            hits.take(3).forEachIndexed { i, h ->
                onStep("Reading ${java.net.URI(h.url).host ?: h.url}...")
                val page = readPage(h.url, q)
                out.add(WebResult(h.title, (page ?: h.text).ifBlank { h.text }, h.url))
            }
            hits.drop(3).take(2).forEach { out.add(it) }
        }
        if (out.none { it.text.isNotBlank() }) {
            onStep("Checking Wikipedia...")
            val enc = URLEncoder.encode(q.take(200), "UTF-8")
            get("https://en.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch=$enc&gsrlimit=3&prop=extracts%7Cinfo&inprop=url&exintro=1&explaintext=1&exchars=600&format=json", ua = "OfflineNotetaker/0.15 (hackathon prototype)")?.let {
                try {
                    val pages = JSONObject(it).optJSONObject("query")?.optJSONObject("pages")
                    if (pages != null) pages.keys().asSequence().map { k -> pages.getJSONObject(k) }.sortedBy { p -> p.optInt("index", 99) }.forEach { p ->
                        val t = p.optString("extract"); if (t.isNotBlank()) out.add(WebResult("Wikipedia: " + p.optString("title"), t, p.optString("fullurl")))
                    }
                } catch (_: Exception) {}
            }
        }
        return out.filter { it.text.isNotBlank() && relevant(q, it) }.take(4)
    }
}
