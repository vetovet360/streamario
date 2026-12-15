package com.openiptv.app

import android.content.Context
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

class AppState(val ctx: Context) {
    private val sp = ctx.getSharedPreferences("p", 0)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var lang by mutableStateOf(sp.getString("lang", null)
        ?: Locale.getDefault().language.let { if (it == "fr" || it == "ar") it else "en" })
    var theme by mutableStateOf(sp.getString("theme", "auto")!!)
    var pin by mutableStateOf(sp.getString("pin", "")!!)
    val locked = mutableStateListOf<String>().apply { addAll(sp.getStringSet("locked", emptySet())!!) }
    val unlocked = mutableStateListOf<String>()
    val profiles = mutableStateListOf<Profile>()
    val sources = mutableStateListOf<Source>()
    var active by mutableStateOf(sp.getInt("active", 0))
    var picked by mutableStateOf(true)
    var channels by mutableStateOf<List<Ch>>(emptyList())
    var loading by mutableStateOf(false)
    var msg by mutableStateOf<String?>(null)

    init {
        val pa = JSONArray(sp.getString("profiles", "[]"))
        for (i in 0 until pa.length()) {
            val o = pa.getJSONObject(i); val f = o.optJSONArray("favs") ?: JSONArray()
            profiles.add(Profile(o.getString("id"), o.getString("name"), o.optBoolean("kid"),
                (0 until f.length()).map { f.getString(it) }.toSet()))
        }
        if (profiles.isEmpty()) profiles.add(Profile(UUID.randomUUID().toString(), "Main", false))
        val sa = JSONArray(sp.getString("sources", "[]"))
        for (i in 0 until sa.length()) sources.add(Source.from(sa.getJSONObject(i)))
        if (active !in profiles.indices) active = 0
        picked = profiles.size <= 1
    }

    val profile: Profile get() = profiles[active.coerceIn(0, profiles.lastIndex)]

    fun t(en: String, fr: String, ar: String) = when (lang) { "fr" -> fr; "ar" -> ar; else -> en }

    fun save() {
        val pa = JSONArray()
        profiles.forEach { pa.put(JSONObject().put("id", it.id).put("name", it.name).put("kid", it.kid).put("favs", JSONArray(it.favs.toList()))) }
        val sa = JSONArray(); sources.forEach { sa.put(it.toJson()) }
        sp.edit().putString("lang", lang).putString("theme", theme).putString("pin", pin)
            .putStringSet("locked", locked.toSet()).putString("profiles", pa.toString())
            .putString("sources", sa.toString()).putInt("active", active).apply()
    }

    fun toggleFav(id: String) {
        val p = profile
        profiles[active] = p.copy(favs = if (id in p.favs) p.favs - id else p.favs + id); save()
    }

    private val adult = Regex("(?i)\\b(adult|xxx|porn|18\\+|erotic|sex)\\b")
    fun isLocked(g: String) = g in locked || adult.containsMatchIn(g)
    fun lockedGroupsOf(c: Ch) = c.groups.filter { isLocked(it) && it !in unlocked }

    private val kidWords = listOf("kid", "anim", "family", "famil", "educat", "cartoon", "child", "junior", "enfant")
    fun kidOk(c: Ch) = c.groups.any { g -> kidWords.any { g.lowercase().contains(it) } } && c.groups.none { isLocked(it) }

    fun reload() {
        loading = true; msg = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                val all = ArrayList<Ch>(); val errs = ArrayList<String>()
                all.addAll(Parse.builtin(ctx))
                for (s in sources) {
                    try {
                        if (s.kind == "xtream") all.addAll(Xtream.load(Xt(s.host, s.port, s.user, s.pass)))
                        else {
                            val txt = runCatching { Net.get(s.url) }.getOrNull()
                            if (txt != null && "#EXTINF" in txt && "#EXT-X-" !in txt) all.addAll(Parse.m3u(txt))
                            else all.add(Ch(Parse.id(s.name, s.url), s.name, s.url, listOf("My links"), null,
                                Parse.lang(s.name), Parse.country(s.url), 0))
                        }
                    } catch (e: Exception) { errs.add("${s.name}: ${e.message}") }
                }
                all to errs
            }
            channels = res.first; msg = res.second.firstOrNull(); loading = false
        }
    }
}
