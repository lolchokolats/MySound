@file:OptIn(UnstableApi::class)

package com.vlad.mysound

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.stream.AudioStream
import java.io.File
import java.io.OutputStream
import kotlin.math.roundToInt

const val UA = "Mozilla/5.0 (Windows NT 10.0; rv:128.0) Gecko/20100101 Firefox/128.0"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = getSharedPreferences("s", 0)
        NewPipe.init(OkDownloader(applicationContext) { prefs.getString("proxy", "") ?: "" })
        setContent { App() }
    }
}

// ---------------------------------------------------------------- скачивание

fun streamLabel(s: AudioStream): String {
    val ext = (s.format?.suffix ?: "?").uppercase()
    return if (s.averageBitrate > 0) "$ext · ${s.averageBitrate} кбит/с" else ext
}

/** Качает кусками по ~1 МБ (так надёжнее для YouTube) */
fun downloadFile(client: OkHttpClient, url: String, out: OutputStream) {
    var pos = 0L
    val chunk = 1_000_000L
    while (true) {
        val req = okhttp3.Request.Builder().url(url)
            .header("User-Agent", UA)
            .header("Range", "bytes=$pos-${pos + chunk - 1}")
            .build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            val body = r.body ?: error("пустой ответ")
            val n = body.byteStream().copyTo(out)
            if (r.code == 200) return
            pos += n
            val total = r.header("Content-Range")?.substringAfter("/")?.toLongOrNull()
            if (n == 0L || (total != null && pos >= total)) return
        }
    }
}

suspend fun saveToFolder(ctx: Context, tree: Uri, name: String, stream: AudioStream, proxy: String): String =
    withContext(Dispatchers.IO) {
        val ext = stream.format?.suffix ?: "m4a"
        val mime = stream.format?.mimeType ?: "audio/mpeg"
        val clean = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "track" }
        val fileName = "$clean.$ext"
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val doc = DocumentsContract.createDocument(ctx.contentResolver, parent, mime, fileName)
            ?: error("не удалось создать файл")
        ctx.contentResolver.openOutputStream(doc)!!.use { downloadFile(Net.client(ctx, proxy), stream.content, it) }
        fileName
    }

// ---------------------------------------------------------------- приложение

val themeNames = listOf("Тёмная", "AMOLED")
val genres = listOf("Electronic", "All genres", "Alternative rock", "Drum & bass", "Hip-hop", "Lo-fi", "Phonk", "Rock")

@Composable
fun App() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("s", 0) }
    val lib = remember { Library(ctx) }
    val snack = remember { SnackbarHostState() }

    var theme by remember { mutableIntStateOf(prefs.getInt("theme2", 0)) }
    var proxy by remember { mutableStateOf(prefs.getString("proxy", "") ?: "") }
    var folder by remember { mutableStateOf(prefs.getString("folder", null)) }
    var tab by remember { mutableStateOf(Tab.Home) }

    var likes by remember { mutableStateOf(lib.likes()) }
    var history by remember { mutableStateOf(lib.history()) }
    val likedUrls = remember(likes) { likes.map { it.url }.toSet() }

    // треки с ограничениями: прячем отовсюду
    val bad = remember { mutableStateMapOf<String, Boolean>() }
    fun vis(l: List<Track>) = l.filter { bad[it.url] != true }

    // разделы главной и ленты (ключ -> треки), чтобы не грузить заново при смене вкладок
    val sections = remember { mutableStateMapOf<String, List<Track>>() }
    val loadingKeys = remember { mutableStateMapOf<String, Boolean>() }
    fun load(key: String, force: Boolean = false, verifyLimit: Int = 12, block: suspend () -> List<Track>) {
        if (!force && (sections.containsKey(key) || loadingKeys[key] == true)) return
        loadingKeys[key] = true
        scope.launch {
            try {
                val l = block()
                sections[key] = l
                sections[key] = Validator.verify(l, verifyLimit) // в фоне выкидываем недоступное
            } catch (e: Exception) {
                if (!sections.containsKey(key)) sections[key] = emptyList()
            }
            loadingKeys[key] = false
        }
    }

    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Track>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var libTab by remember { mutableIntStateOf(0) }
    var genre by remember { mutableIntStateOf(0) }

    // очередь воспроизведения
    var queue by remember { mutableStateOf<List<Track>>(emptyList()) }
    var index by remember { mutableIntStateOf(-1) }
    var loadingTrack by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    val current = queue.getOrNull(index)
    var playJob by remember { mutableStateOf<Job?>(null) }
    var retried by remember { mutableStateOf<String?>(null) }

    // диалог скачивания
    var dlItem by remember { mutableStateOf<Track?>(null) }
    var dlStreams by remember { mutableStateOf<List<AudioStream>>(emptyList()) }
    var dlName by remember { mutableStateOf("") }
    var dlChoice by remember { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf<Track?>(null) }

    // свой шрифт
    val fontFile = remember { File(ctx.filesDir, "font.bin") }
    var fontVer by remember { mutableIntStateOf(0) }
    val family: FontFamily? = remember(fontVer) {
        if (fontFile.exists()) runCatching { FontFamily(Font(fontFile)) }.getOrNull() else null
    }
    val pickFont = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            ctx.contentResolver.openInputStream(uri)?.use { i -> fontFile.outputStream().use { o -> i.copyTo(o) } }
            fontVer++
        }
    }

    // плеер (пересоздаётся при смене прокси)
    val player = remember(proxy) {
        val factory = OkHttpDataSource.Factory(Net.client(ctx, proxy)).setUserAgent(UA)
        ExoPlayer.Builder(ctx).setMediaSourceFactory(DefaultMediaSourceFactory(factory)).build()
    }

    /**
     * Играет трек i. Если трек с ограничениями (права, регион, возраст, Go+, превью…),
     * молча убирает его из очереди и берёт следующий.
     */
    fun playAt(i: Int) {
        playJob?.cancel()
        playJob = scope.launch {
            var k = i
            loadingTrack = true
            while (k in queue.indices) {
                val t = queue[k]
                index = k
                try {
                    val url = Validator.streamUrl(t)
                    player.setMediaItem(MediaItem.fromUri(url))
                    player.prepare(); player.play()
                    history = lib.addHistory(t)
                    // заранее проверяем следующие пару треков
                    queue.drop(k + 1).take(2).forEach { n -> launch { runCatching { Validator.info(n) } } }
                    break
                } catch (e: RestrictedException) {
                    queue = queue.filterNot { it.url == t.url } // k теперь указывает на следующий
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.message ?: e.toString(); break
                }
            }
            if (k !in queue.indices) { index = queue.lastIndex.coerceAtLeast(-1); player.stop() }
            loadingTrack = false
        }
    }
    fun playList(l: List<Track>, i: Int) {
        val v = vis(l)
        val start = v.indexOfFirst { it.url == l.getOrNull(i)?.url }.coerceAtLeast(0)
        if (v.isEmpty()) return
        queue = v; playAt(start)
    }
    fun next() { if (index + 1 < queue.size) playAt(index + 1) }
    fun prev() { if (player.currentPosition > 3000 || index <= 0) player.seekTo(0) else playAt(index - 1) }
    fun toggle() { if (playing) player.pause() else player.play() }
    fun like(t: Track) { likes = lib.toggleLike(t) }

    DisposableEffect(Unit) {
        Validator.onBad = { url -> bad[url] = true }
        onDispose { Validator.onBad = null }
    }

    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) next() }
            override fun onPlayerError(e: PlaybackException) {
                val t = queue.getOrNull(index) ?: return
                val net = e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                if (net) { error = "Нет сети"; return }
                if (e.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS && retried != t.url) {
                    // ссылка могла протухнуть — пробуем один раз заново
                    retried = t.url; Validator.forget(t.url); playAt(index); return
                }
                // не играет (права/DRM/регион/битый поток) — молча пропускаем
                Validator.markBad(t.url)
                queue = queue.filterNot { it.url == t.url }
                playAt(index)
            }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release() }
    }
    LaunchedEffect(player) {
        while (true) {
            pos = player.currentPosition
            dur = player.duration.takeIf { it > 0 } ?: 0L
            delay(400)
        }
    }

    fun doSearch() {
        if (query.isBlank()) return
        val q = query
        scope.launch {
            searching = true; error = null
            try {
                results = Repo.search(q)
                searching = false
                results = Validator.verify(results, 20)
            } catch (e: Exception) { error = e.message ?: e.toString() }
            searching = false
        }
    }

    // скачивание: открыть диалог (грузим список форматов)
    fun openDialog(t: Track) {
        scope.launch {
            busy = true
            try {
                val list = Validator.savable(t)
                if (list.isEmpty()) snack.showSnackbar("Для этого трека нет файла для скачивания")
                else { dlStreams = list; dlName = "${t.artist} - ${t.title}"; dlChoice = 0; dlItem = t }
            } catch (e: RestrictedException) {
                snack.showSnackbar("Трек недоступен")
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            }
            busy = false
        }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            ctx.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            folder = uri.toString()
            prefs.edit().putString("folder", folder).apply()
            pending?.let { openDialog(it) }
        }
        pending = null
    }
    fun onDownloadClick(t: Track) {
        if (folder == null) {
            pending = t
            scope.launch {
                launch { snack.showSnackbar("Выберите папку для сохранения") }
                delay(900)
                pickFolder.launch(null)
            }
        } else openDialog(t)
    }

    // тема и шрифт: тёмная как в SoundCloud (#121212) с оранжевым акцентом
    val bg = if (theme == 1) Color.Black else ScBg
    val scheme = darkColorScheme(
        primary = ScOrange, onPrimary = Color.White, background = bg, surface = bg,
        surfaceVariant = ScCard2, onSurfaceVariant = ScGrey, onBackground = Color.White, onSurface = Color.White
    )
    val t0 = Typography()
    val typo = if (family == null) t0 else t0.copy(
        bodyLarge = t0.bodyLarge.copy(fontFamily = family),
        bodyMedium = t0.bodyMedium.copy(fontFamily = family),
        bodySmall = t0.bodySmall.copy(fontFamily = family),
        titleLarge = t0.titleLarge.copy(fontFamily = family),
        titleMedium = t0.titleMedium.copy(fontFamily = family),
        titleSmall = t0.titleSmall.copy(fontFamily = family),
        labelLarge = t0.labelLarge.copy(fontFamily = family),
        labelMedium = t0.labelMedium.copy(fontFamily = family),
    )

    // данные для главной: от чего отталкиваться в рекомендациях
    val seeds = remember(likes, history) {
        (likes + history).map { it.artist }.filter { it.isNotBlank() }.distinct().take(5)
    }
    // раздел «миксы»: по любимым артистам, а если их нет — по жанрам
    val mixSeeds = seeds.ifEmpty { listOf("Toby Fox", "Lo-fi", "Phonk", "Synthwave") }

    LaunchedEffect(tab, seeds) {
        when (tab) {
            Tab.Home -> {
                load("feed") { Repo.feed() }
                seeds.firstOrNull()?.let { s -> load("more:$s") { Repo.search(s) } }
                load("genre:${genres[genre]}") { Repo.search(if (genre == 1) "top music" else genres[genre]) }
            }
            Tab.Feed -> load("feed") { Repo.feed() }
            else -> {}
        }
    }

    val sheet = remember { Animatable(0f) } // 0 = свёрнут, 1 = плеер на весь экран

    MaterialTheme(colorScheme = scheme, typography = typo) {
        BoxWithConstraints(Modifier.fillMaxSize().background(bg)) {
            val hPx = constraints.maxHeight.toFloat()
            fun dragSheet(dy: Float) { scope.launch { sheet.snapTo((sheet.value - dy / hPx).coerceIn(0f, 1f)) } }
            fun settle(wasOpen: Boolean) {
                scope.launch {
                    val open = if (wasOpen) sheet.value > 0.7f else sheet.value > 0.2f
                    sheet.animateTo(if (open) 1f else 0f)
                }
            }

            Scaffold(
                containerColor = bg,
                snackbarHost = { SnackbarHost(snack) },
                bottomBar = {
                    Column {
                        current?.let {
                            MiniPlayer(
                                t = it, playing = playing, loading = loadingTrack,
                                progress = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f,
                                liked = it.url in likedUrls,
                                onToggle = { toggle() }, onLike = { like(it) }, onDownload = { onDownloadClick(it) },
                                onOpen = { scope.launch { sheet.animateTo(1f) } },
                                onDrag = { dy -> dragSheet(dy) }, onDragEnd = { settle(false) }
                            )
                        }
                        BottomNav(tab) { tab = it }
                    }
                }
            ) { pad ->
                Column(Modifier.fillMaxSize().padding(pad).statusBarsPadding()) {
                    if (loadingTrack || busy || searching) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = ScOrange)
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp,
                            modifier = Modifier.fillMaxWidth().clickable { error = null }.padding(horizontal = 16.dp, vertical = 4.dp))
                    }
                    when (tab) {
                        Tab.Home -> LazyColumn(Modifier.fillMaxSize()) {
                            item { TopBar(onAvatar = { showSettings = true }, onSearch = { tab = Tab.Search }, onSettings = { showSettings = true }) }
                            item {
                                LikesBanner(likes.size, likes.take(1).map { it.cover },
                                    onOpen = { libTab = 0; tab = Tab.Library },
                                    onShuffle = { playList(likes.shuffled(), 0) })
                                Spacer(Modifier.height(12.dp))
                            }
                            item {
                                val quick = vis(history).take(6).ifEmpty { vis(sections["feed"] ?: emptyList()).take(6) }
                                QuickGrid(quick) { i -> playList(quick, i) }
                            }
                            seeds.firstOrNull()?.let { s ->
                                item {
                                    SectionTitle("Ещё из того, что тебе нравится")
                                    val l = vis(sections["more:$s"] ?: emptyList())
                                    Carousel(l, loadingKeys["more:$s"] == true) { i -> playList(l, i) }
                                }
                            }
                            item {
                                SectionTitle("Миксы для тебя")
                                androidx.compose.foundation.lazy.LazyRow(
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    items(mixSeeds.size) { i ->
                                        val s = mixSeeds[i]
                                        val cover = (likes + history).firstOrNull { it.artist == s }?.cover
                                        MixCard(i + 1, s, cover) {
                                            scope.launch {
                                                busy = true
                                                runCatching { Repo.search(s) }.onSuccess { playList(it.shuffled(), 0) }
                                                    .onFailure { error = it.message }
                                                busy = false
                                            }
                                        }
                                    }
                                }
                            }
                            item {
                                SectionTitle("Тренды по жанрам")
                                GenreChips(genres, genre) { i ->
                                    genre = i
                                    load("genre:${genres[i]}") { Repo.search(if (i == 1) "top music" else genres[i]) }
                                }
                                Spacer(Modifier.height(12.dp))
                                val key = "genre:${genres[genre]}"
                                val l = vis(sections[key] ?: emptyList())
                                Carousel(l, loadingKeys[key] == true) { i -> playList(l, i) }
                            }
                            item {
                                SectionTitle("Новое и популярное")
                                val l = vis(sections["feed"] ?: emptyList())
                                Carousel(l, loadingKeys["feed"] == true) { i -> playList(l, i) }
                                Spacer(Modifier.height(16.dp))
                            }
                        }

                        Tab.Feed -> {
                            Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Лента", fontWeight = FontWeight.Bold, fontSize = 24.sp, modifier = Modifier.weight(1f))
                                IconButton(onClick = { load("feed", force = true) { Repo.feed() } }) { Icon(IcRefresh, "Обновить") }
                            }
                            Text("SoundCloud и YT Music вместе", color = ScGrey, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp))
                            val l = vis(sections["feed"] ?: emptyList())
                            TrackList(l, loadingKeys["feed"] == true, "Лента пуста — проверь сеть", current, likedUrls,
                                onPlay = { i -> playList(l, i) }, onLike = { like(it) }, onDownload = { onDownloadClick(it) })
                        }

                        Tab.Search -> {
                            Text("Поиск", fontWeight = FontWeight.Bold, fontSize = 24.sp, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
                            TextField(
                                value = query, onValueChange = { query = it },
                                modifier = Modifier.fillMaxWidth().padding(16.dp), singleLine = true,
                                shape = RoundedCornerShape(8.dp),
                                placeholder = { Text("Треки в SoundCloud и YT Music") },
                                leadingIcon = { Icon(IcSearch, null) },
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = ScCard2, unfocusedContainerColor = ScCard2,
                                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                                    cursorColor = ScOrange
                                ),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { doSearch() })
                            )
                            val l = vis(results)
                            TrackList(l, searching, "Найди любой трек", current, likedUrls,
                                onPlay = { i -> playList(l, i) }, onLike = { like(it) }, onDownload = { onDownloadClick(it) })
                        }

                        Tab.Library -> {
                            Text("Медиатека", fontWeight = FontWeight.Bold, fontSize = 24.sp, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
                            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("Лайки", "История").forEachIndexed { i, n ->
                                    FilterChip(libTab == i, { libTab = i }, { Text(n) },
                                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = ScOrange, selectedLabelColor = Color.White))
                                }
                            }
                            val l = vis(if (libTab == 0) likes else history)
                            TrackList(l, false, if (libTab == 0) "Пока нет лайков" else "Ты ещё ничего не слушал", current, likedUrls,
                                onPlay = { i -> playList(l, i) }, onLike = { like(it) }, onDownload = { onDownloadClick(it) })
                        }
                    }
                }
            }

            // полноэкранный плеер выезжает снизу
            if (sheet.value > 0.001f) {
                BackHandler { scope.launch { sheet.animateTo(0f) } }
                Box(
                    modifier = Modifier.fillMaxSize()
                        .offset { IntOffset(0, ((1f - sheet.value) * hPx).roundToInt()) }
                        .pointerInput(Unit) {
                            detectVerticalDragGestures(onDragEnd = { settle(true) }, onDragCancel = { settle(true) }) { c, dy ->
                                c.consume(); dragSheet(dy)
                            }
                        }
                ) {
                    current?.let {
                        FullPlayer(
                            t = it, playing = playing, loading = loadingTrack, pos = pos, dur = dur,
                            liked = it.url in likedUrls,
                            onClose = { scope.launch { sheet.animateTo(0f) } },
                            onToggle = { toggle() }, onPrev = { prev() }, onNext = { next() },
                            onSeek = { p -> player.seekTo(p) },
                            onDownload = { onDownloadClick(it) }, onLike = { like(it) }
                        )
                    }
                }
            }
        }

        // диалог: название + формат
        dlItem?.let {
            AlertDialog(
                onDismissRequest = { dlItem = null },
                title = { Text("Скачать") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(dlName, { dlName = it }, singleLine = true, label = { Text("Название файла") })
                        Text("Формат")
                        dlStreams.forEachIndexed { i, s ->
                            Row(Modifier.fillMaxWidth().clickable { dlChoice = i }, verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(dlChoice == i, { dlChoice = i })
                                Text(streamLabel(s))
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val s = dlStreams[dlChoice]
                        val tree = Uri.parse(folder ?: "")
                        val name = dlName
                        dlItem = null
                        scope.launch {
                            busy = true
                            val msg = try { "Сохранено: " + saveToFolder(ctx, tree, name, s, proxy) }
                            catch (e: Exception) { "Ошибка: " + (e.message ?: e.toString()) }
                            busy = false
                            snack.showSnackbar(msg)
                        }
                    }) { Text("Скачать") }
                },
                dismissButton = { TextButton(onClick = { dlItem = null }) { Text("Отмена") } }
            )
        }

        if (showSettings) AlertDialog(
            onDismissRequest = { showSettings = false },
            confirmButton = { TextButton(onClick = { showSettings = false }) { Text("Готово") } },
            title = { Text("Настройки") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Тема")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        themeNames.forEachIndexed { i, n ->
                            FilterChip(theme == i, { theme = i; prefs.edit().putInt("theme2", i).apply() }, { Text(n) })
                        }
                    }
                    Text("Шрифт")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { pickFont.launch(arrayOf("*/*")) }) { Text("Выбрать .ttf/.otf") }
                        TextButton(onClick = { fontFile.delete(); fontVer++ }) { Text("Сбросить") }
                    }
                    Text("Папка для скачивания")
                    Button(onClick = { pending = null; pickFolder.launch(null) }) {
                        Text(if (folder == null) "Выбрать папку" else "Сменить папку")
                    }
                    OutlinedTextField(proxy, { proxy = it; prefs.edit().putString("proxy", it).apply() },
                        singleLine = true, label = { Text("Прокси (необязательно)") },
                        placeholder = { Text("host:port или socks5://host:port") },
                        supportingText = { Text("При включённом VPN прокси не используется") })
                }
            }
        )
    }
}

@Composable
fun ColumnScope.TrackList(
    l: List<Track>, loading: Boolean, empty: String, current: Track?, likedUrls: Set<String>,
    onPlay: (Int) -> Unit, onLike: (Track) -> Unit, onDownload: (Track) -> Unit
) {
    if (l.isEmpty()) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            if (loading) CircularProgressIndicator(color = ScOrange) else Text(empty, color = ScGrey)
        }
    } else LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
        itemsIndexed(l, key = { _, t -> t.url }) { i, t ->
            TrackRow(t, current?.url == t.url, t.url in likedUrls,
                onPlay = { onPlay(i) }, onLike = { onLike(t) }, onDownload = { onDownload(t) })
        }
    }
}
