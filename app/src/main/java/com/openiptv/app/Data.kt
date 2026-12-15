package com.openiptv.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

data class Xt(val host: String, val port: String, val user: String, val pass: String) {
    val base: String
        get() {
            val h = host.trim().trimEnd('/')
            val b = if (h.startsWith("http")) h else "http://$h"
            return if (port.isNotBlank()) "$b:${port.trim()}" else b
        }
}

data class Source(
    val id: String, val kind: String, val name: String, val url: String = "",
    val host: String = "", val port: String = "", val user: String = "", val pass: String = ""
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("kind", kind).put("name", name).put("url", url)
        .put("host", host).put("port", port).put("user", user).put("pass", pass)

    companion object {
        fun from(o: JSONObject) = Source(
            o.getString("id"), o.getString("kind"), o.getString("name"), o.optString("url"),
            o.optString("host"), o.optString("port"), o.optString("user"), o.optString("pass")
        )
    }
}

/** tab: 0 = live channels, 1 = movies, 2 = series */
data class Ch(
    val id: String, val name: String, val url: String, val groups: List<String>, val logo: String?,
    val lang: String, val country: String, val tab: Int, val seriesId: String? = null, val xt: Xt? = null
)

data class Profile(val id: String, val name: String, val kid: Boolean, val favs: Set<String> = emptySet())

object Net {
    fun get(url: String, max: Int = 3_000_000): String {
        var u = url
        repeat(6) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 25000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) OpenIPTV")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw Exception("Bad redirect")
                u = URL(URL(u), loc).toString(); c.disconnect(); return@repeat
            }
            c.inputStream.use { ins ->
                val buf = ByteArrayOutputStream(); val b = ByteArray(16384); var tot = 0
                while (tot < max) {
                    val n = ins.read(b); if (n <= 0) break
                    buf.write(b, 0, n); tot += n
                }
                return buf.toString("UTF-8")
            }
        }
        throw Exception("Too many redirects")
    }
}

object Parse {
    private val rx = Regex("""([\w-]+)="([^"]*)"""")
    private val tld = mapOf(
        "fr" to "France", "de" to "Germany", "es" to "Spain", "it" to "Italy", "pt" to "Portugal", "br" to "Brazil",
        "ru" to "Russia", "tr" to "Turkey", "dz" to "Algeria", "ma" to "Morocco", "tn" to "Tunisia", "eg" to "Egypt",
        "sa" to "Saudi Arabia", "ae" to "UAE", "uk" to "UK", "in" to "India", "pl" to "Poland", "nl" to "Netherlands",
        "gr" to "Greece", "ro" to "Romania", "ua" to "Ukraine", "us" to "USA", "ca" to "Canada", "mx" to "Mexico",
        "ar" to "Argentina", "be" to "Belgium", "ch" to "Switzerland", "at" to "Austria", "se" to "Sweden",
        "no" to "Norway", "jp" to "Japan", "kr" to "Korea", "cn" to "China", "lb" to "Lebanon", "qa" to "Qatar",
        "iq" to "Iraq", "ir" to "Iran"
    )

    fun id(n: String, u: String) = (n + "|" + u).hashCode().toString()

    private fun script(c: Int): String? = when (c) {
        in 0x0600..0x077F -> "Arabic"
        in 0x0400..0x04FF -> "Cyrillic"
        in 0x0370..0x03FF -> "Greek"
        in 0x0590..0x05FF -> "Hebrew"
        in 0x0900..0x097F -> "Hindi"
        in 0x0E00..0x0E7F -> "Thai"
        in 0xAC00..0xD7AF -> "Korean"
        in 0x3040..0x30FF, in 0x4E00..0x9FFF -> "CJK"
        else -> null
    }

    fun lang(n: String): String {
        for (ch in n) script(ch.code)?.let { return it }
        return "Latin/Other"
    }

    fun country(url: String): String =
        runCatching { tld[URI(url).host.substringAfterLast('.').lowercase()] }.getOrNull() ?: ""

    fun builtin(ctx: Context): List<Ch> {
        val out = ArrayList<Ch>(11000)
        var g = listOf("Other")
        ctx.assets.open("playlist.txt").bufferedReader().useLines { ls ->
            for (raw in ls) {
                val l = raw.trim()
                if (l.endsWith(",#genre#")) { g = l.removeSuffix(",#genre#").split(';').map { it.trim() }; continue }
                val i = l.indexOf(',')
                if (i > 0 && l.startsWith("http", i + 1)) {
                    val n = l.substring(0, i).replace('_', ' ').trim()
                    val u = l.substring(i + 1).trim()
                    val tab = if ("Movies" in g) 1 else if ("Series" in g) 2 else 0
                    out.add(Ch(id(n, u), n, u, g, null, lang(n), country(u), tab))
                }
            }
        }
        return out
    }

    fun m3u(text: String): List<Ch> {
        val out = ArrayList<Ch>()
        var name = ""; var a: Map<String, String> = emptyMap(); var have = false
        for (raw in text.lineSequence()) {
            val l = raw.trim()
            if (l.startsWith("#EXTINF")) {
                have = true
                a = rx.findAll(l).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                name = l.substringAfterLast(',').trim().ifEmpty { a["tvg-name"] ?: "?" }
            } else if (have && l.isNotEmpty() && !l.startsWith("#")) {
                have = false
                val g = (a["group-title"] ?: "Other").split(';', '|').map { it.trim() }.filter { it.isNotEmpty() }
                    .ifEmpty { listOf("Other") }
                val gl = g.joinToString(" ").lowercase()
                val tab = if ("series" in gl || "séries" in gl) 2
                else if ("movie" in gl || "film" in gl || "vod" in gl || "cine" in gl) 1 else 0
                val lang = a["tvg-language"]?.ifBlank { null } ?: lang(name)
                val ctry = a["tvg-country"]?.ifBlank { null } ?: country(l)
                out.add(Ch(id(name, l), name, l, g, a["tvg-logo"]?.ifBlank { null }, lang, ctry, tab))
            }
        }
        return out
    }
}

object Xtream {
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun api(x: Xt, action: String, extra: String = ""): String =
        Net.get("${x.base}/player_api.php?username=${enc(x.user)}&password=${enc(x.pass)}&action=$action$extra", 60_000_000)

    fun load(x: Xt): List<Ch> {
        val out = ArrayList<Ch>()
        var lastErr: Exception? = null
        for ((t, act) in listOf(0 to "live", 1 to "vod", 2 to "series")) {
            try {
                val ca = JSONArray(api(x, "get_${act}_categories"))
                val cats = HashMap<String, String>()
                for (i in 0 until ca.length()) { val o = ca.getJSONObject(i); cats[o.optString("category_id")] = o.optString("category_name") }
                val arr = JSONArray(api(x, if (act == "series") "get_series" else "get_${act}_streams"))
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = if (t == 2) o.optString("series_id") else o.optString("stream_id")
                    val name = o.optString("name").trim()
                    val g = cats[o.optString("category_id")] ?: "Other"
                    val logo = o.optString(if (t == 2) "cover" else "stream_icon").ifBlank { null }
                    val url = when (t) {
                        0 -> "${x.base}/live/${x.user}/${x.pass}/$id.m3u8"
                        1 -> "${x.base}/movie/${x.user}/${x.pass}/$id.${o.optString("container_extension").ifBlank { "mp4" }}"
                        else -> ""
                    }
                    out.add(Ch(Parse.id(name, "$id$t${x.host}"), name, url, listOf(g), logo, Parse.lang(name),
                        Parse.country(x.base), t, if (t == 2) id else null, x))
                }
            } catch (e: Exception) { lastErr = e }
        }
        if (out.isEmpty() && lastErr != null) throw lastErr
        return out
    }

    fun episodes(c: Ch): List<Pair<String, String>> {
        val x = c.xt ?: return emptyList()
        val o = JSONObject(api(x, "get_series_info", "&series_id=${c.seriesId}"))
        val eps = o.optJSONObject("episodes") ?: return emptyList()
        val out = ArrayList<Pair<String, String>>()
        for (s in eps.keys().asSequence().toList().sortedBy { it.toIntOrNull() ?: 0 }) {
            val a = eps.getJSONArray(s)
            for (i in 0 until a.length()) {
                val e = a.getJSONObject(i)
                val ext = e.optString("container_extension").ifBlank { "mp4" }
                out.add("S$s E${e.optString("episode_num")} · ${e.optString("title")}" to
                        "${x.base}/series/${x.user}/${x.pass}/${e.optString("id")}.$ext")
            }
        }
        return out
    }
}
