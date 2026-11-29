package com.vlad.mysound

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.util.Collections

// ---------------------------------------------------------------- модель

enum class Source(val short: String, val title: String) {
    SC("SC", "SoundCloud"), YT("YT", "YT Music");
}

/** Трек из любого источника — то, что показываем в списках и храним в лайках/истории. */
@androidx.compose.runtime.Immutable
data class Track(
    val url: String,
    val title: String,
    val artist: String,
    val cover: String?,
    val durationSec: Long,
    val source: Source,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("u", url).put("t", title).put("a", artist).put("c", cover ?: "")
        .put("d", durationSec).put("s", source.name)

    companion object {
        fun fromJson(o: JSONObject) = Track(
            o.getString("u"), o.optString("t"), o.optString("a"),
            o.optString("c").ifEmpty { null }, o.optLong("d"),
            runCatching { Source.valueOf(o.optString("s")) }.getOrDefault(Source.SC)
        )
    }
}

private fun sourceOf(serviceId: Int) =
    if (serviceId == ServiceList.YouTube.serviceId) Source.YT else Source.SC

/**
 * Отсекает то, что заведомо не сыграет: платное/для спонсоров/премьеры, трансляции,
 * пустые элементы. Остальное (права, регион, возраст, SNIP/BLOCK у SoundCloud)
 * проверяется через [Validator].
 */
fun StreamInfoItem.toTrackOrNull(): Track? {
    if (url.isNullOrBlank() || name.isNullOrBlank()) return null
    val ca = runCatching { contentAvailability }.getOrNull()
    if (ca == ContentAvailability.PAID || ca == ContentAvailability.MEMBERSHIP ||
        ca == ContentAvailability.UPCOMING) return null
    if (streamType == StreamType.LIVE_STREAM || streamType == StreamType.AUDIO_LIVE_STREAM ||
        streamType == StreamType.POST_LIVE_STREAM || streamType == StreamType.POST_LIVE_AUDIO_STREAM) return null
    if (isShortFormContent) return null
    return Track(
        url = url, title = name, artist = uploaderName ?: "",
        cover = pickThumb(thumbnails.map { it.height to it.url }),
        durationSec = duration, source = sourceOf(serviceId),
    )
}

/** Обложка ~300px: меньше памяти и трафика, чем самая большая картинка. */
fun pickThumb(list: List<Pair<Int, String>>): String? {
    if (list.isEmpty()) return null
    val ok = list.filter { it.first >= 280 }.minByOrNull { it.first }
    return (ok ?: list.maxByOrNull { it.first })?.second
}

private fun List<InfoItem>.tracks() = filterIsInstance<StreamInfoItem>().mapNotNull { it.toTrackOrNull() }

/** a1, b1, a2, b2, ... без дублей */
fun interleave(a: List<Track>, b: List<Track>): List<Track> {
    val out = ArrayList<Track>(a.size + b.size)
    val seen = HashSet<String>()
    for (i in 0 until maxOf(a.size, b.size)) {
        a.getOrNull(i)?.let { if (seen.add(it.url)) out += it }
        b.getOrNull(i)?.let { if (seen.add(it.url)) out += it }
    }
    return out
}

// ---------------------------------------------------------------- запросы

object Repo {
    private suspend fun searchOne(service: StreamingService, filter: String, q: String): List<Track> =
        withContext(Dispatchers.IO) {
            runCatching {
                withRetry { SearchInfo.getInfo(service, service.searchQHFactory.fromQuery(q, listOf(filter), "")) }.relatedItems.tracks()
            }.getOrDefault(emptyList())
        }

    /** Общий поиск: SoundCloud и YT Music параллельно, результаты вперемешку. */
    suspend fun search(q: String): List<Track> = coroutineScope {
        val sc = async { searchOne(ServiceList.SoundCloud, "tracks", q) }
        val yt = async { searchOne(ServiceList.YouTube, "music_songs", q) }
        Validator.clean(interleave(sc.await(), yt.await()))
    }

    private suspend fun kiosk(service: StreamingService, id: String): List<Track> = withContext(Dispatchers.IO) {
        runCatching {
            val url = service.kioskList.getListLinkHandlerFactoryByType(id).fromId(id).url
            withRetry { KioskInfo.getInfo(service, url) }.relatedItems.tracks()
        }.getOrDefault(emptyList())
    }

    /** Лента: «New & hot» SoundCloud + тренды музыки YouTube, вперемешку. */
    suspend fun feed(): List<Track> = coroutineScope {
        val sc = async { kiosk(ServiceList.SoundCloud, "New & hot").ifEmpty { searchOne(ServiceList.SoundCloud, "tracks", "new music") } }
        val yt = async { kiosk(ServiceList.YouTube, "trending_music").ifEmpty { searchOne(ServiceList.YouTube, "music_songs", "new music") } }
        Validator.clean(interleave(sc.await(), yt.await()))
    }
}

// ---------------------------------------------------------------- проверка ограничений

class RestrictedException(cause: Throwable) : Exception(cause)

/**
 * Получает поток и запоминает «битые» треки (права, регион, возраст, приватные,
 * SoundCloud Go+/SNIP/BLOCK, без аудио, превью на 30 секунд). Такие треки
 * просто выкидываются из списков и пропускаются в очереди.
 */
object Validator {
    private val bad: MutableSet<String> = Collections.synchronizedSet(HashSet())
    private val infos = Collections.synchronizedMap(object : LinkedHashMap<String, StreamInfo>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, StreamInfo>?) = size > 150
    })
    /** Проверки идут в 2 фоновых потока с низким приоритетом, чтобы не мешать интерфейсу. */
    private val bg = java.util.concurrent.Executors.newFixedThreadPool(2) { r ->
        Thread(r, "mysound-check").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }.asCoroutineDispatcher()
    private val gate = Semaphore(2)

    /** вызывается (с главного потока), когда трек оказался с ограничениями */
    @Volatile var onBad: ((String) -> Unit)? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private fun addBad(url: String) {
        if (bad.add(url)) main.post { onBad?.invoke(url) }
        infos.remove(url)
    }

    fun isBad(url: String) = url in bad
    fun clean(list: List<Track>) = list.filterNot { it.url in bad }

    private fun isRestriction(e: Throwable): Boolean {
        var c: Throwable? = e
        while (c != null) {
            if (c is ContentNotAvailableException || c is ContentNotSupportedException || c is RestrictedException) return true
            val m = c.message?.lowercase() ?: ""
            if ("not available" in m || "unavailable" in m || "copyright" in m || "blocked" in m ||
                "age" in m && "restrict" in m || "drm" in m || "sign in to confirm your age" in m) return true
            c = c.cause
        }
        return false
    }

    /** Полная информация о треке; бросает [RestrictedException], если трек с ограничениями. */
    suspend fun info(t: Track): StreamInfo = withContext(Dispatchers.IO) { infoBlocking(t) }

    private fun infoBlocking(t: Track): StreamInfo {
        infos[t.url]?.let { return it }
        if (t.url in bad) throw RestrictedException(IllegalStateException("restricted"))
        try {
            val i = withRetry { StreamInfo.getInfo(t.url) }
            if (i.audioStreams.isEmpty()) throw RestrictedException(IllegalStateException("no audio"))
            // SoundCloud иногда отдаёт только 30-секундное превью
            if (t.source == Source.SC && t.durationSec > 45 && i.duration in 1..35)
                throw RestrictedException(IllegalStateException("preview only"))
            infos[t.url] = i
            return i
        } catch (e: Exception) {
            if (isRestriction(e)) { addBad(t.url); throw RestrictedException(e) }
            throw e
        }
    }

    fun markBad(url: String) = addBad(url)
    fun forget(url: String) { infos.remove(url) }

    /**
     * Прогоняет начало списка в фоне и возвращает только то, что реально играет.
     * SoundCloud проверяется дёшево, YouTube дороже — для него лимит меньше.
     */
    suspend fun verify(list: List<Track>, limit: Int = 20, ytLimit: Int = 6): List<Track> = withContext(bg) {
        var yt = 0
        val check = list.take(limit).filter { it.source == Source.SC || yt++ < ytLimit }
        coroutineScope {
            check.map { t -> async { gate.withPermit { runCatching { infoBlocking(t) } } } }.awaitAll()
        }
        clean(list)
    }

    /** Подготовить трек заранее (в фоне, без ошибок). */
    suspend fun prefetch(t: Track) = withContext(bg) { gate.withPermit { runCatching { infoBlocking(t) } } }

    suspend fun streamUrl(t: Track): String {
        val a = info(t).audioStreams
        return (a.firstOrNull { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP } ?: a.first()).content
    }

    suspend fun savable(t: Track): List<AudioStream> =
        info(t).audioStreams.filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
}

// ---------------------------------------------------------------- локальная библиотека

class Library(ctx: Context) {
    private val p = ctx.getSharedPreferences("lib", 0)

    private fun load(key: String): List<Track> = runCatching {
        val a = JSONArray(p.getString(key, "[]"))
        (0 until a.length()).map { Track.fromJson(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    private fun save(key: String, l: List<Track>) =
        p.edit().putString(key, JSONArray().apply { l.forEach { put(it.toJson()) } }.toString()).apply()

    fun likes() = load("likes")
    fun history() = load("history")

    fun toggleLike(t: Track): List<Track> {
        val cur = likes()
        val next = if (cur.any { it.url == t.url }) cur.filterNot { it.url == t.url } else listOf(t) + cur
        save("likes", next); return next
    }

    fun addHistory(t: Track): List<Track> {
        val next = (listOf(t) + history().filterNot { it.url == t.url }).take(50)
        save("history", next); return next
    }
}
