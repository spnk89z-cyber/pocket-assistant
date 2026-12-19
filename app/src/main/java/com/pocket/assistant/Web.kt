package com.pocket.assistant

import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Free, key-less live information: Google News headlines, Open-Meteo weather and Wikipedia.
 * Returns plain text (with source links) for Gemini to answer from.
 */
object Web {

    fun lookup(kind: String, query: String): String = try {
        when (kind) {
            "weather" -> weather(query)
            "wiki" -> wiki(query)
            else -> news(query)
        }
    } catch (e: Exception) {
        "(Couldn't fetch $kind results: ${e.javaClass.simpleName}.)"
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 12_000
            c.readTimeout = 15_000
            c.setRequestProperty("User-Agent", "PocketAssistant/1.0 (Android personal assistant)")
            if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun strip(s: String) = s.replace("<![CDATA[", "").replace("]]>", "")
        .replace(Regex("<[^>]+>"), "").replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").trim()

    private fun news(q: String): String {
        val xml = get("https://news.google.com/rss/search?q=${Uri.encode(q)}&hl=en-IN&gl=IN&ceid=IN:en")
        val items = Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(xml).take(8).toList()
        if (items.isEmpty()) return "No news results for \"$q\"."
        val sb = StringBuilder("Google News results for \"$q\":\n")
        for (m in items) {
            val body = m.groupValues[1]
            fun tag(t: String) = Regex("<$t[^>]*>(.*?)</$t>", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1)?.let { strip(it) } ?: ""
            sb.append("- ${tag("title")} (${tag("pubDate")}) ${tag("link")}\n")
        }
        return sb.toString()
    }

    /** Set by the app: the phone's approximate location, used when the place is "here". */
    @Volatile var here: Triple<Double, Double, String>? = null

    private fun weather(place: String): String {
        val p = place.trim().lowercase()
        val h = here
        if (h != null && (p.isEmpty() || p in setOf("here", "my location", "current location", "near me", "my city"))) {
            return weatherAt(h.first, h.second, h.third.ifBlank { "your location" })
        }
        val geo = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?name=${Uri.encode(place.substringBefore(","))}&count=1&language=en"))
        val r = geo.optJSONArray("results")?.optJSONObject(0) ?: return "Couldn't find a place called \"$place\"."
        val name = listOf(r.optString("name"), r.optString("admin1"), r.optString("country")).filter { it.isNotBlank() }.joinToString(", ")
        return weatherAt(r.optDouble("latitude"), r.optDouble("longitude"), name)
    }

    fun weatherAt(lat: Double, lon: Double, name: String): String {
        val w = JSONObject(get(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=3"))
        val cur = w.optJSONObject("current")
        val d = w.optJSONObject("daily")
        val sb = StringBuilder("Weather for $name (Open-Meteo, https://open-meteo.com):\n")
        if (cur != null) sb.append("Now: ${cur.optDouble("temperature_2m")}°C (feels ${cur.optDouble("apparent_temperature")}°C), " +
            "${code(cur.optInt("weather_code"))}, humidity ${cur.optInt("relative_humidity_2m")}%, wind ${cur.optDouble("wind_speed_10m")} km/h\n")
        if (d != null) {
            val days = d.optJSONArray("time")
            for (i in 0 until (days?.length() ?: 0)) {
                sb.append("${days!!.optString(i)}: ${code(d.optJSONArray("weather_code")!!.optInt(i))}, " +
                    "${d.optJSONArray("temperature_2m_min")!!.optDouble(i)}–${d.optJSONArray("temperature_2m_max")!!.optDouble(i)}°C, " +
                    "rain chance ${d.optJSONArray("precipitation_probability_max")!!.optInt(i)}%\n")
            }
        }
        return sb.toString()
    }

    /** Reads a web page as plain text (title + main text), for summaries. */
    fun page(url: String): String = try {
        val u = if (url.startsWith("http")) url else "https://$url"
        val html = get(u)
        val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(html)?.groupValues?.get(1)?.let { strip(it) } ?: ""
        val body = html
            .replace(Regex("<(script|style|noscript|svg|nav|footer|header|form)[^>]*>.*?</\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<br\\s*/?>|</p>|</h[1-6]>|</li>", RegexOption.IGNORE_CASE), "\n")
            .let { strip(it) }
            .replace(Regex("&nbsp;|&#160;"), " ")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n\\s*\\n+"), "\n")
            .trim()
        "Page: $title ($u)\n\n" + body.take(14_000)
    } catch (e: Exception) { "(Couldn't open $url: ${e.javaClass.simpleName}. It may need a login or block apps.)" }

    private fun code(c: Int) = when (c) {
        0 -> "clear sky"; 1, 2 -> "partly cloudy"; 3 -> "overcast"; 45, 48 -> "fog"
        in 51..57 -> "drizzle"; in 61..67 -> "rain"; in 71..77 -> "snow"; in 80..82 -> "rain showers"
        in 95..99 -> "thunderstorm"; else -> "mixed"
    }

    private fun wiki(q: String): String {
        val search = JSONObject(get("https://en.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=2&srsearch=${Uri.encode(q)}"))
        val hits = search.optJSONObject("query")?.optJSONArray("search") ?: return "No Wikipedia results."
        val sb = StringBuilder("Wikipedia results for \"$q\":\n")
        for (i in 0 until hits.length()) {
            val title = hits.getJSONObject(i).optString("title")
            try {
                val s = JSONObject(get("https://en.wikipedia.org/api/rest_v1/page/summary/${Uri.encode(title.replace(' ', '_'))}"))
                sb.append("- $title: ${s.optString("extract").take(700)} https://en.wikipedia.org/wiki/${Uri.encode(title.replace(' ', '_'))}\n")
            } catch (e: Exception) { }
        }
        return sb.toString()
    }
}
