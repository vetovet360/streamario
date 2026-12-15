@file:OptIn(ExperimentalMaterial3Api::class)

package com.openiptv.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.compose.SubcomposeAsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.UUID

class MainActivity : ComponentActivity() {
    private lateinit var st: AppState
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        st = AppState(applicationContext)
        st.reload()
        setContent { App(st) }
    }
}

@Composable
fun App(st: AppState) {
    var hour by remember { mutableStateOf(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) } }
    val dark = when (st.theme) {
        "light" -> false; "dark" -> true; "system" -> isSystemInDarkTheme(); else -> hour >= 19 || hour < 7
    }
    val scheme = if (dark) darkColorScheme(primary = Color(0xFF8E7CFF), background = Color(0xFF0F1117), surface = Color(0xFF171A23))
    else lightColorScheme(primary = Color(0xFF5B4BD6), background = Color(0xFFF6F7FB), surface = Color.White)
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalLayoutDirection provides if (st.lang == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Root(st) }
        }
    }
}

@Composable
fun Root(st: AppState) {
    var tab by remember { mutableStateOf(0) }
    var playing by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pinReq by remember { mutableStateOf<(() -> Unit)?>(null) }
    var episodes by remember { mutableStateOf<Pair<String, List<Pair<String, String>>>?>(null) }
    val scope = rememberCoroutineScope()
    val askPin: (() -> Unit) -> Unit = { pinReq = it }

    if (!st.picked) {
        Picker(st) { i ->
            val go = { st.active = i; st.save(); st.unlocked.clear(); tab = 0; st.picked = true }
            if (st.profile.kid && st.pin.isNotEmpty() && i != st.active) askPin(go) else go()
        }
    } else {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("OpenIPTV", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.weight(1f))
                TextButton({ st.picked = false }) { Text("👤 ${st.profile.name}" + if (st.profile.kid) " 🧒" else "") }
            }
            if (st.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            st.msg?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp)) }
            Box(Modifier.weight(1f)) {
                if (tab == 4) SettingsScreen(st, askPin)
                else Browse(st, tab) { c ->
                    val doPlay = {
                        if (c.seriesId != null) scope.launch {
                            val eps = withContext(Dispatchers.IO) { runCatching { Xtream.episodes(c) }.getOrDefault(emptyList()) }
                            episodes = c.name to eps
                        } else playing = c.name to c.url
                    }
                    val lg = st.lockedGroupsOf(c)
                    if (lg.isEmpty()) doPlay() else askPin { st.unlocked.addAll(lg); doPlay() }
                }
            }
            NavigationBar {
                val items = listOf(
                    "📺" to st.t("Channels", "Chaînes", "القنوات"), "🎬" to st.t("Movies", "Films", "أفلام"),
                    "📚" to st.t("Series", "Séries", "مسلسلات"), "⭐" to st.t("Favorites", "Favoris", "المفضلة"),
                    "⚙️" to st.t("Settings", "Réglages", "الإعدادات")
                )
                items.forEachIndexed { i, (ic, lb) ->
                    NavigationBarItem(selected = tab == i, icon = { Text(ic) }, label = { Text(lb, maxLines = 1, fontSize = 11.sp) },
                        onClick = { if (i == 4 && st.profile.kid && st.pin.isNotEmpty()) askPin { tab = 4 } else tab = i })
                }
            }
        }
    }
    episodes?.let { (title, eps) ->
        AlertDialog(onDismissRequest = { episodes = null }, title = { Text(title, maxLines = 2) },
            text = {
                if (eps.isEmpty()) Text("—") else LazyColumn {
                    itemsIndexed(eps) { _, e ->
                        Text(e.first, Modifier.fillMaxWidth().clickable { playing = title + " · " + e.first to e.second; episodes = null }.padding(vertical = 10.dp))
                    }
                }
            }, confirmButton = { TextButton({ episodes = null }) { Text("OK") } })
    }
    pinReq?.let { cb -> PinDialog(st, { pinReq = null; cb() }, { pinReq = null }) }
    playing?.let { (n, u) -> PlayerScreen(n, u) { playing = null } }
}

@Composable
fun Picker(st: AppState, onPick: (Int) -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(st.t("Who's watching?", "Qui regarde ?", "من يشاهد؟"), fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(24.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            st.profiles.forEachIndexed { i, p ->
                Column(Modifier.clickable { onPick(i) }.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(80.dp).clip(CircleShape).background(if (p.kid) Color(0xFF00B894) else Color(0xFF6C5CE7)), contentAlignment = Alignment.Center) {
                        Text(p.name.take(1).uppercase(), fontSize = 32.sp, color = Color.White)
                    }
                    Text(p.name); if (p.kid) Text(st.t("Kids", "Enfants", "أطفال"), fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
fun Drop(label: String, sel: String?, opts: List<String>, allLabel: String, onSel: (String?) -> Unit) {
    var o by remember { mutableStateOf(false) }
    Box {
        FilterChip(selected = sel != null, onClick = { o = true }, label = { Text((sel ?: label) + " ▾", maxLines = 1) })
        DropdownMenu(o, { o = false }) {
            DropdownMenuItem(text = { Text(allLabel) }, onClick = { onSel(null); o = false })
            opts.take(400).forEach { x -> DropdownMenuItem(text = { Text(x) }, onClick = { onSel(x); o = false }) }
        }
    }
}

@Composable
fun Browse(st: AppState, tab: Int, onPlay: (Ch) -> Unit) {
    val prof = st.profile
    var q by remember(tab) { mutableStateOf("") }
    var group by remember(tab) { mutableStateOf<String?>(null) }
    var lang by remember(tab) { mutableStateOf<String?>(null) }
    var country by remember(tab) { mutableStateOf<String?>(null) }
    var sort by remember { mutableStateOf(0) }
    val base = remember(st.channels, tab, prof) {
        st.channels.filter { (if (tab == 3) it.id in prof.favs else it.tab == tab) && (!prof.kid || st.kidOk(it)) }
    }
    val groups = remember(base) { base.flatMap { it.groups }.distinct().sorted() }
    val langs = remember(base) { base.map { it.lang }.distinct().sorted() }
    val countries = remember(base) { base.map { it.country }.filter { it.isNotEmpty() }.distinct().sorted() }
    val list = remember(base, q, group, lang, country, sort) {
        val f = base.filter {
            (q.isBlank() || it.name.contains(q, true)) && (group == null || group in it.groups) &&
                    (lang == null || it.lang == lang) && (country == null || it.country == country)
        }
        val cmp: Comparator<Ch>? = when (sort) {
            1 -> compareBy<Ch> { it.name.lowercase() }
            2 -> compareBy<Ch>({ it.groups.first() }, { it.name.lowercase() })
            3 -> compareBy<Ch>({ it.lang }, { it.name.lowercase() })
            4 -> compareBy<Ch>({ it.country }, { it.name.lowercase() })
            else -> null
        }
        if (cmp != null) f.sortedWith(cmp) else f
    }
    val all = st.t("All", "Tous", "الكل")
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(q, { q = it }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            placeholder = { Text("🔍 " + st.t("Search", "Rechercher", "بحث")) })
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Drop(st.t("Category", "Catégorie", "الفئة"), group, groups, all) { group = it }
            Drop(st.t("Language", "Langue", "اللغة"), lang, langs, all) { lang = it }
            if (countries.isNotEmpty()) Drop(st.t("Country", "Pays", "البلد"), country, countries, all) { country = it }
            val sorts = listOf(st.t("Original", "Original", "الأصلي"), "A–Z", st.t("Category", "Catégorie", "الفئة"),
                st.t("Language", "Langue", "اللغة"), st.t("Country", "Pays", "البلد"))
            Drop(st.t("Sort", "Tri", "ترتيب"), sorts[sort].takeIf { sort != 0 }, sorts, sorts[0]) { x -> sort = sorts.indexOf(x).coerceAtLeast(0) }
        }
        Text("${list.size}", fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(list, key = { i, _ -> i }) { _, c ->
                val fav = c.id in prof.favs
                Row(Modifier.fillMaxWidth().clickable { onPlay(c) }.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Logo(c)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        Text((c.groups + listOf(c.lang, c.country)).filter { it.isNotEmpty() }.joinToString(" · "), maxLines = 1,
                            overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (c.groups.any { st.isLocked(it) }) Text("🔒")
                    Text(if (fav) "★" else "☆", fontSize = 24.sp, color = Color(0xFFFFB300),
                        modifier = Modifier.clickable { st.toggleFav(c.id) }.padding(8.dp))
                }
            }
        }
    }
}

@Composable
fun Logo(c: Ch) {
    val col = Color.hsv((c.name.hashCode() and 0x7fffffff) % 360f, 0.45f, 0.55f)
    val fallback: @Composable () -> Unit = {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(col), contentAlignment = Alignment.Center) {
            Text(c.name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "•", color = Color.White, fontWeight = FontWeight.Bold)
        }
    }
    if (c.logo == null) fallback()
    else SubcomposeAsyncImage(model = c.logo, contentDescription = null, contentScale = ContentScale.Fit,
        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)), error = { fallback() }, loading = { fallback() })
}

@Composable
fun PlayerScreen(title: String, url: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var err by remember { mutableStateOf<String?>(null) }
    val exo = remember(url) {
        val df = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setUserAgent("Mozilla/5.0 (Linux; Android) OpenIPTV")
        ExoPlayer.Builder(ctx).setMediaSourceFactory(DefaultMediaSourceFactory(df)).build().apply {
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) { err = error.errorCodeName }
            })
            setMediaItem(MediaItem.fromUri(url)); prepare(); playWhenReady = true
        }
    }
    DisposableEffect(exo) { onDispose { exo.release() } }
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { c -> PlayerView(c).apply { setPlayer(exo); keepScreenOn = true } }, modifier = Modifier.fillMaxSize())
        Row(Modifier.fillMaxWidth().statusBarsPadding().background(Color(0x66000000)), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClose) { Text("←", color = Color.White, fontSize = 22.sp) }
            Text(title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        err?.let { Text("⚠ $it", color = Color.White, modifier = Modifier.align(Alignment.Center).background(Color(0xAA000000)).padding(12.dp)) }
    }
}

@Composable
fun PinDialog(st: AppState, onOk: () -> Unit, onDismiss: () -> Unit) {
    var v by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    val create = st.pin.isEmpty()
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(if (create) st.t("Create a parental PIN (4+ digits)", "Créer un code parental (4+ chiffres)", "إنشاء رمز الحماية (4 أرقام+)") else st.t("Enter PIN", "Entrer le code", "أدخل الرمز")) },
        text = {
            OutlinedTextField(v, { if (it.length <= 8 && it.all(Char::isDigit)) { v = it; bad = false } }, singleLine = true, isError = bad,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
        },
        confirmButton = {
            TextButton({
                if (create) { if (v.length >= 4) { st.pin = v; st.save(); onOk() } else bad = true }
                else if (v == st.pin) onOk() else bad = true
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onDismiss) { Text(st.t("Cancel", "Annuler", "إلغاء")) } })
}

@Composable
fun F(v: String, l: String, pw: Boolean = false, o: (String) -> Unit) = OutlinedTextField(v, o, label = { Text(l) }, singleLine = true,
    modifier = Modifier.fillMaxWidth(), visualTransformation = if (pw) PasswordVisualTransformation() else VisualTransformation.None)

@Composable
fun Sec(t: String) = Text(t, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp))

@Composable
fun SettingsScreen(st: AppState, askPin: (() -> Unit) -> Unit) {
    var dlg by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Sec(st.t("Language", "Langue", "اللغة"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("en" to "English", "fr" to "Français", "ar" to "العربية").forEach { (k, n) ->
                FilterChip(st.lang == k, { st.lang = k; st.save() }, label = { Text(n) })
            }
        }
        Sec(st.t("Theme", "Thème", "المظهر"))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("auto" to st.t("Auto day/night", "Auto jour/nuit", "تلقائي"), "system" to st.t("System", "Système", "النظام"),
                "light" to st.t("Light", "Clair", "فاتح"), "dark" to st.t("Dark", "Sombre", "داكن")).forEach { (k, n) ->
                FilterChip(st.theme == k, { st.theme = k; st.save() }, label = { Text(n) })
            }
        }
        Sec(st.t("Profiles (max 5)", "Profils (max 5)", "الملفات (5 كحد أقصى)"))
        st.profiles.forEachIndexed { i, p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.name + if (i == st.active) " ✓" else "", Modifier.weight(1f))
                Text(st.t("Kid", "Enfant", "طفل")); Spacer(Modifier.width(6.dp))
                Switch(p.kid, { st.profiles[i] = p.copy(kid = it); st.save() })
                if (st.profiles.size > 1) TextButton({
                    st.profiles.removeAt(i); if (st.active >= st.profiles.size) st.active = 0; st.save()
                }) { Text("✕") }
            }
        }
        if (st.profiles.size < 5) Button({ dlg = "profile" }) { Text("+ " + st.t("Add profile", "Ajouter un profil", "إضافة ملف")) }
        Sec(st.t("Parental control", "Contrôle parental", "الرقابة الأبوية"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ if (st.pin.isEmpty()) askPin { } else askPin { dlg = "newpin" } }) {
                Text(if (st.pin.isEmpty()) st.t("Create PIN", "Créer un code", "إنشاء رمز") else st.t("Change PIN", "Changer le code", "تغيير الرمز"))
            }
            OutlinedButton({ askPin { dlg = "lock" } }) { Text("🔒 " + st.t("Locked categories", "Catégories verrouillées", "الفئات المقفلة")) }
        }
        Sec(st.t("Sources (M3U / Xtream)", "Sources (M3U / Xtream)", "المصادر (M3U / Xtream)"))
        st.sources.forEachIndexed { i, s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${if (s.kind == "xtream") "Xtream" else "URL"} · ${s.name}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton({ st.sources.removeAt(i); st.save(); st.reload() }) { Text("✕") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ dlg = "url" }) { Text("+ " + st.t("Link / M3U", "Lien / M3U", "رابط / M3U")) }
            Button({ dlg = "xtream" }) { Text("+ Xtream") }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton({ st.reload() }) { Text("↻ " + st.t("Reload", "Recharger", "إعادة تحميل")) }
        Sec("About")
        Text("OpenIPTV · Media3 ExoPlayer (Apache 2.0)", fontSize = 12.sp)
    }
    when (dlg) {
        "profile" -> {
            var n by remember { mutableStateOf("") }; var kid by remember { mutableStateOf(false) }
            AlertDialog({ dlg = "" }, title = { Text(st.t("New profile", "Nouveau profil", "ملف جديد")) },
                text = { Column { F(n, st.t("Name", "Nom", "الاسم")) { n = it }
                    Row(verticalAlignment = Alignment.CenterVertically) { Switch(kid, { kid = it }); Spacer(Modifier.width(8.dp)); Text(st.t("Kid mode", "Mode enfant", "وضع الطفل")) } } },
                confirmButton = { TextButton({ if (n.isNotBlank()) { st.profiles.add(Profile(UUID.randomUUID().toString(), n.trim(), kid)); st.save(); dlg = "" } }) { Text("OK") } },
                dismissButton = { TextButton({ dlg = "" }) { Text(st.t("Cancel", "Annuler", "إلغاء")) } })
        }
        "newpin" -> {
            var v by remember { mutableStateOf("") }
            AlertDialog({ dlg = "" }, title = { Text(st.t("New PIN", "Nouveau code", "رمز جديد")) },
                text = { OutlinedTextField(v, { if (it.length <= 8 && it.all(Char::isDigit)) v = it }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)) },
                confirmButton = { TextButton({ if (v.length >= 4) { st.pin = v; st.save(); dlg = "" } }) { Text("OK") } },
                dismissButton = { TextButton({ dlg = "" }) { Text(st.t("Cancel", "Annuler", "إلغاء")) } })
        }
        "lock" -> {
            val gs = remember { st.channels.flatMap { it.groups }.distinct().sorted() }
            AlertDialog({ dlg = "" }, title = { Text(st.t("Locked categories", "Catégories verrouillées", "الفئات المقفلة")) },
                text = { LazyColumn { itemsIndexed(gs) { _, g ->
                    Row(Modifier.fillMaxWidth().clickable { if (g in st.locked) st.locked.remove(g) else st.locked.add(g); st.save() }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(st.isLocked(g), { if (g in st.locked) st.locked.remove(g) else st.locked.add(g); st.save() }); Text(g)
                    } } } },
                confirmButton = { TextButton({ dlg = "" }) { Text("OK") } })
        }
        "url", "xtream" -> {
            val x = dlg == "xtream"
            var name by remember { mutableStateOf("") }; var url by remember { mutableStateOf("") }
            var host by remember { mutableStateOf("") }; var port by remember { mutableStateOf("") }
            var user by remember { mutableStateOf("") }; var pw by remember { mutableStateOf("") }
            AlertDialog({ dlg = "" }, title = { Text(if (x) "Xtream" else st.t("Add link / M3U", "Ajouter lien / M3U", "إضافة رابط / M3U")) },
                text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    F(name, st.t("Name", "Nom", "الاسم")) { name = it }
                    if (x) {
                        F(host, st.t("Address", "Adresse", "العنوان")) { host = it }; F(port, "Port") { port = it }
                        F(user, st.t("Username", "Utilisateur", "اسم المستخدم")) { user = it }
                        F(pw, st.t("Password", "Mot de passe", "كلمة المرور"), true) { pw = it }
                    } else F(url, "URL") { url = it }
                } },
                confirmButton = { TextButton({
                    val id = UUID.randomUUID().toString()
                    st.sources.add(if (x) Source(id, "xtream", name.ifBlank { host }, host = host.trim(), port = port.trim(), user = user.trim(), pass = pw)
                    else Source(id, "url", name.ifBlank { "Link" }, url = url.trim()))
                    st.save(); st.reload(); dlg = ""
                }, enabled = if (x) host.isNotBlank() && user.isNotBlank() else url.isNotBlank()) { Text("OK") } },
                dismissButton = { TextButton({ dlg = "" }) { Text(st.t("Cancel", "Annuler", "إلغاء")) } })
        }
    }
}
