package com.vlad.mysound

import android.content.Context
import android.content.SharedPreferences
import android.webkit.CookieManager
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.services.soundcloud.SoundcloudParsingHelper
import java.security.MessageDigest

// ---------------------------------------------------------------- хранение (зашифровано)

data class YtAccount(val cookie: String, val name: String, val avatar: String?)
data class YtPlaylist(val id: String, val title: String, val subtitle: String, val cover: String?)
data class YtShelf(val title: String, val tracks: List<Track>, val playlists: List<YtPlaylist>)
data class ScAccount(val token: String, val id: Long, val name: String, val avatar: String?)

object Accounts {
    private var prefs: SharedPreferences? = null

    fun init(ctx: Context) {
        if (prefs != null) return
        prefs = runCatching {
            val key = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            EncryptedSharedPreferences.create(
                ctx, "accounts", key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrElse { ctx.getSharedPreferences("accounts_fallback", 0) }
    }

    private val p get() = prefs!!

    fun yt(): YtAccount? = p.getString("yt_cookie", null)?.let {
        YtAccount(it, p.getString("yt_name", null) ?: "YouTube Music", p.getString("yt_avatar", null))
    }

    fun sc(): ScAccount? = p.getString("sc_token", null)?.let {
        ScAccount(it, p.getLong("sc_id", 0), p.getString("sc_name", null) ?: "SoundCloud", p.getString("sc_avatar", null))
    }

    fun saveYt(a: YtAccount) = p.edit().putString("yt_cookie", a.cookie).putString("yt_name", a.name)
        .putString("yt_avatar", a.avatar).apply()

    fun saveSc(a: ScAccount) = p.edit().putString("sc_token", a.token).putLong("sc_id", a.id)
        .putString("sc_name", a.name).putString("sc_avatar", a.avatar).apply()

    fun logoutYt() {
        p.edit().remove("yt_cookie").remove("yt_name").remove("yt_avatar").apply()
        expireCookies(listOf("https://music.youtube.com", "https://www.youtube.com", "https://accounts.google.com", "https://www.google.com"),
            listOf(".youtube.com", ".google.com"))
    }

    fun logoutSc() {
        p.edit().remove("sc_token").remove("sc_id").remove("sc_name").remove("sc_avatar").apply()
        expireCookies(listOf("https://soundcloud.com", "https://secure.soundcloud.com", "https://api-auth.soundcloud.com"),
            listOf(".soundcloud.com"))
    }

    /** Выход только из одного сервиса: гасим куки его доменов, остальные не трогаем. */
    private fun expireCookies(urls: List<String>, domains: List<String>) {
        val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return
        for (u in urls) {
            val names = cm.getCookie(u)?.split(";")?.map { it.substringBefore("=").trim() }?.filter { it.isNotEmpty() } ?: continue
            for (n in names) {
                cm.setCookie(u, "$n=; Max-Age=0; Path=/")
                domains.forEach { d -> cm.setCookie(u, "$n=; Max-Age=0; Path=/; Domain=$d") }
            }
        }
        cm.flush()
    }
}

private fun cookieMap(cookie: String) = cookie.split(";").mapNotNull {
    val k = it.substringBefore("=").trim(); if (k.isEmpty()) null else k to it.substringAfter("=").trim()
}.toMap()

/** для тестов на JVM можно подставить свой клиент */
internal var testClient: OkHttpClient? = null
private val http: OkHttpClient
    get() = testClient ?: MySoundApp.ctx.let { Net.client(it, it.getSharedPreferences("s", 0).getString("proxy", "") ?: "") }
private val JSON = "application/json".toMediaType()

// ---------------------------------------------------------------- YouTube Music (InnerTube + куки)

object YtMusic {
    const val ORIGIN = "https://music.youtube.com"
    const val LOGIN_URL = "https://accounts.google.com/ServiceLogin?service=youtube&passive=true&continue=https%3A%2F%2Fmusic.youtube.com%2F"

    fun hasAuthCookie(cookie: String?): Boolean {
        if (cookie == null) return false
        val m = cookieMap(cookie)
        return m["SAPISID"] != null || m["__Secure-3PAPISID"] != null
    }

    private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun authHeader(cookie: String): String? {
        val m = cookieMap(cookie)
        val sapisid = m["SAPISID"] ?: m["__Secure-3PAPISID"] ?: return null
        val ts = System.currentTimeMillis() / 1000
        return "SAPISIDHASH ${ts}_${sha1("$ts $sapisid $ORIGIN")}"
    }

    private fun context() = JSONObject().put("client", JSONObject()
        .put("clientName", "WEB_REMIX").put("clientVersion", "1.20241127.01.00")
        .put("hl", "ru").put("gl", "RU"))

    fun post(endpoint: String, body: JSONObject, cookie: String?): JSONObject {
        body.put("context", context())
        val rb = okhttp3.Request.Builder()
            .url("$ORIGIN/youtubei/v1/$endpoint${if ('?' in endpoint) '&' else '?'}prettyPrint=false")
            .post(body.toString().toRequestBody(JSON))
            .header("User-Agent", UA)
            .header("Origin", ORIGIN).header("X-Origin", ORIGIN).header("Referer", "$ORIGIN/")
            .header("X-YouTube-Client-Name", "67").header("X-YouTube-Client-Version", "1.20241127.01.00")
        if (cookie != null) {
            rb.header("Cookie", cookie).header("X-Goog-AuthUser", "0")
            authHeader(cookie)?.let { rb.header("Authorization", it) }
        }
        return withRetry {
            http.newCall(rb.build()).execute().use { r ->
                if (!r.isSuccessful) error("YT Music HTTP ${r.code}")
                JSONObject(r.body!!.string())
            }
        }
    }

    // --- разбор ответа: обходим JSON и собираем треки (структура у YouTube часто меняется)

    private fun walk(v: Any?, f: (String, JSONObject) -> Boolean) {
        when (v) {
            is JSONObject -> for (k in v.keys()) {
                val c = v.opt(k)
                if (c is JSONObject && f(k, c)) continue
                walk(c, f)
            }
            is JSONArray -> for (i in 0 until v.length()) walk(v.opt(i), f)
        }
    }

    private fun runsText(o: JSONObject?): String {
        val runs = o?.optJSONArray("runs") ?: return o?.optString("simpleText") ?: ""
        return (0 until runs.length()).joinToString("") { runs.getJSONObject(it).optString("text") }
    }

    private fun artistOf(o: JSONObject?): String {
        val runs = o?.optJSONArray("runs") ?: return ""
        val linked = (0 until runs.length()).map { runs.getJSONObject(it) }
            .filter { r ->
                r.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
                    ?.optJSONObject("browseEndpointContextSupportedConfigs")
                    ?.optJSONObject("browseEndpointContextMusicConfig")
                    ?.optString("pageType") == "MUSIC_PAGE_TYPE_ARTIST"
            }.map { it.optString("text") }
        if (linked.isNotEmpty()) return linked.joinToString(", ")
        val parts = runsText(o).split(" • ").map { it.trim() }
        return parts.firstOrNull { it.isNotEmpty() && it !in setOf("Песня", "Song", "Видео", "Video", "Трек") } ?: ""
    }

    private fun thumb(o: JSONObject): String? {
        var found: JSONArray? = null
        walk(o) { k, c -> if (found == null && k == "thumbnail" && c.has("thumbnails")) { found = c.getJSONArray("thumbnails"); true } else false }
        val a = found ?: return null
        val u = pickThumb((0 until a.length()).map { a.getJSONObject(it).let { t -> t.optInt("height") to t.optString("url") } }) ?: return null
        // у googleusercontent размер задаётся в ссылке — просим ~320px вместо 60-120px
        return u.replace(Regex("=w\\d+-h\\d+"), "=w320-h320")
    }

    private fun parseDuration(s: String): Long {
        val p = s.trim().split(":").mapNotNull { it.toLongOrNull() }
        return if (p.isEmpty() || p.size > 3) 0 else p.fold(0L) { a, b -> a * 60 + b }
    }

    private fun toTrack(kind: String, r: JSONObject): Track? {
        if (r.optString("musicItemRendererDisplayPolicy").contains("GREY_OUT")) return null // недоступно
        val (videoId, title, artist, dur) = when (kind) {
            "musicTwoRowItemRenderer" -> {
                val id = r.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId")
                listOf(id, runsText(r.optJSONObject("title")), artistOf(r.optJSONObject("subtitle")), "")
            }
            else -> {
                val cols = r.optJSONArray("flexColumns") ?: return null
                fun col(i: Int) = cols.optJSONObject(i)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text")
                var id = r.optJSONObject("playlistItemData")?.optString("videoId")
                if (id.isNullOrEmpty()) id = col(0)?.optJSONArray("runs")?.optJSONObject(0)
                    ?.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId")
                val fixed = r.optJSONArray("fixedColumns")?.optJSONObject(0)
                    ?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")?.optJSONObject("text")
                if (id.isNullOrEmpty()) {
                    // запасной вариант: кнопка «играть» на обложке
                    walk(r) { k, c -> if (id.isNullOrEmpty() && k == "watchEndpoint" && c.has("videoId")) { id = c.optString("videoId"); true } else false }
                }
                listOf(id, runsText(col(0)), artistOf(col(1)), runsText(fixed))
            }
        }
        if (videoId.isNullOrEmpty() || title.isNullOrEmpty()) return null
        return Track("https://www.youtube.com/watch?v=$videoId", title, artist ?: "", thumb(r),
            parseDuration(dur ?: ""), Source.YT)
    }

    fun tracksIn(root: Any?): List<Track> {
        val out = ArrayList<Track>()
        walk(root) { k, c ->
            if (k == "musicTwoRowItemRenderer" || k == "musicResponsiveListItemRenderer") { toTrack(k, c)?.let { out += it }; true } else false
        }
        return out.distinctBy { it.url }
    }

    private fun playlistOf(r: JSONObject): YtPlaylist? {
        val be = r.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint") ?: return null
        val type = be.optJSONObject("browseEndpointContextSupportedConfigs")
            ?.optJSONObject("browseEndpointContextMusicConfig")?.optString("pageType") ?: ""
        if (type != "MUSIC_PAGE_TYPE_PLAYLIST" && type != "MUSIC_PAGE_TYPE_ALBUM") return null
        val id = be.optString("browseId").ifEmpty { return null }
        return YtPlaylist(id, runsText(r.optJSONObject("title")), runsText(r.optJSONObject("subtitle")), thumb(r))
    }

    private fun parseShelves(res: JSONObject, out: MutableList<YtShelf>) {
        walk(res) { k, c ->
            if (k == "musicCarouselShelfRenderer") {
                val title = runsText(c.optJSONObject("header")?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")?.optJSONObject("title"))
                val contents = c.optJSONArray("contents")
                val tracks = tracksIn(contents)
                val lists = ArrayList<YtPlaylist>()
                walk(contents) { kk, cc -> if (kk == "musicTwoRowItemRenderer") { playlistOf(cc)?.let { lists += it }; true } else false }
                if (title.isNotBlank() && (tracks.size >= 3 || lists.size >= 3)) out += YtShelf(title, tracks, lists)
                true
            } else false
        }
    }

    private fun continuationOf(res: JSONObject): String? {
        var token: String? = null
        walk(res) { k, c ->
            if (token == null && k == "nextContinuationData") { token = c.optString("continuation").ifEmpty { null }; true } else false
        }
        return token
    }

    /** Полки главной YT Music (для аккаунта — персональные): треки и плейлисты/миксы. */
    suspend fun home(cookie: String?, pages: Int = 3): List<YtShelf> = withContext(Dispatchers.IO) {
        val shelves = ArrayList<YtShelf>()
        var res = post("browse", JSONObject().put("browseId", "FEmusic_home"), cookie)
        parseShelves(res, shelves)
        repeat(pages - 1) {
            val token = continuationOf(res) ?: return@repeat
            res = runCatching { post("browse?ctoken=$token&continuation=$token&type=next", JSONObject(), cookie) }.getOrNull() ?: return@repeat
            parseShelves(res, shelves)
        }
        shelves
    }

    /** Треки плейлиста/альбома/микса. */
    suspend fun playlist(browseId: String, cookie: String?): List<Track> = withContext(Dispatchers.IO) {
        tracksIn(post("browse", JSONObject().put("browseId", browseId), cookie))
    }

    /** «Понравившиеся» из аккаунта. */
    suspend fun likes(cookie: String): List<Track> = withContext(Dispatchers.IO) {
        tracksIn(post("browse", JSONObject().put("browseId", "VLLM"), cookie))
    }

    /** Имя и аватар аккаунта. */
    suspend fun profile(cookie: String): Pair<String, String?> = withContext(Dispatchers.IO) {
        val res = post("account/account_menu", JSONObject(), cookie)
        var name = "YouTube Music"; var avatar: String? = null
        walk(res) { k, c ->
            if (k == "activeAccountHeaderRenderer") {
                name = runsText(c.optJSONObject("accountName")).ifBlank { name }
                avatar = c.optJSONObject("accountPhoto")?.optJSONArray("thumbnails")?.let { a ->
                    if (a.length() > 0) a.getJSONObject(a.length() - 1).optString("url") else null
                }
                true
            } else false
        }
        name to avatar
    }
}

// ---------------------------------------------------------------- SoundCloud (api-v2 + OAuth-токен)

object ScApi {
    const val LOGIN_URL = "https://soundcloud.com/signin"
    private const val BASE = "https://api-v2.soundcloud.com"

    fun tokenFrom(cookie: String?): String? =
        cookie?.let { cookieMap(it)["oauth_token"] }?.takeIf { it.isNotBlank() }

    private fun get(path: String, token: String?): JSONObject {
        val cid = SoundcloudParsingHelper.clientId()
        val sep = if ('?' in path) '&' else '?'
        val rb = okhttp3.Request.Builder().url("$BASE$path${sep}client_id=$cid").header("User-Agent", UA)
            .header("Origin", "https://soundcloud.com").header("Referer", "https://soundcloud.com/")
        if (token != null) rb.header("Authorization", "OAuth $token")
        return withRetry {
            http.newCall(rb.build()).execute().use { r ->
                if (!r.isSuccessful) error("SoundCloud HTTP ${r.code}")
                JSONObject(r.body!!.string())
            }
        }
    }

    /** Трек из api-v2; null, если только превью/заблокирован (policy SNIP/BLOCK). */
    fun parseTrack(o: JSONObject?): Track? {
        o ?: return null
        val policy = o.optString("policy", "ALLOW")
        if (policy != "ALLOW" && policy != "MONETIZE") return null
        if (o.optBoolean("streamable", true).not()) return null
        val url = o.optString("permalink_url").ifEmpty { return null }
        val user = o.optJSONObject("user")
        val art = o.optString("artwork_url").takeIf { it.isNotEmpty() && it != "null" }
            ?: user?.optString("avatar_url")?.takeIf { it.isNotEmpty() && it != "null" }
        return Track(url, o.optString("title"), user?.optString("username") ?: "",
            art?.replace("-large.", "-t300x300."), o.optLong("duration") / 1000, Source.SC)
    }

    suspend fun me(token: String): ScAccount = withContext(Dispatchers.IO) {
        val m = get("/me", token)
        ScAccount(token, m.optLong("id"), m.optString("username", "SoundCloud"),
            m.optString("avatar_url").takeIf { it.isNotEmpty() && it != "null" })
    }

    suspend fun likes(a: ScAccount, userId: Long = a.id): List<Track> = withContext(Dispatchers.IO) {
        val c = get("/users/$userId/track_likes?limit=60", a.token).optJSONArray("collection") ?: JSONArray()
        (0 until c.length()).mapNotNull { parseTrack(c.optJSONObject(it)?.optJSONObject("track")) }.distinctBy { it.url }
    }

    /** Лента подписок (треки и репосты). */
    suspend fun stream(a: ScAccount): List<Track> = withContext(Dispatchers.IO) {
        val c = get("/stream?limit=60", a.token).optJSONArray("collection") ?: JSONArray()
        (0 until c.length()).mapNotNull { parseTrack(c.optJSONObject(it)?.optJSONObject("track")) }.distinctBy { it.url }
    }

    /** Публичные лайки любого пользователя (для проверки разбора без входа). */
    fun publicLikes(userId: Long): List<Track> {
        val c = get("/users/$userId/track_likes?limit=30", null).optJSONArray("collection") ?: JSONArray()
        return (0 until c.length()).mapNotNull { parseTrack(c.optJSONObject(it)?.optJSONObject("track")) }
    }
}
