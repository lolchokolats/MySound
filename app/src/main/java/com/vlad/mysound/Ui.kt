package com.vlad.mysound

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

// ---------------------------------------------------------------- цвета в стиле SoundCloud

val ScOrange = Color(0xFFFF5500)
val ScBg = Color(0xFF121212)
val ScCard = Color(0xFF1E1E1E)
val ScCard2 = Color(0xFF2A2A2A)
val ScGrey = Color(0xFF999999)
val YtRed = Color(0xFFFF0033)
val MixColors = listOf(Color(0xFF7B61FF), Color(0xFF00B894), Color(0xFFE84393), Color(0xFFFDCB6E), Color(0xFF0984E3), Color(0xFFE17055))

fun fmt(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

// ---------------------------------------------------------------- иконки (Material, пути)

private fun vec(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.Black))
        .build()

val IcPlay = vec("play", "M8,5v14l11,-7z")
val IcPause = vec("pause", "M6,19h4V5H6v14zM14,5v14h4V5h-4z")
val IcNext = vec("next", "M6,18l8.5,-6L6,6v12zM16,6v12h2V6h-2z")
val IcPrev = vec("prev", "M6,6h2v12H6zM9.5,12l8.5,6V6z")
val IcDownload = vec("download", "M19,9h-4V3H9v6H5l7,7 7,-7zM5,18v2h14v-2H5z")
val IcDown = vec("down", "M7.41,8.59L12,13.17l4.59,-4.58L18,10l-6,6 -6,-6 1.41,-1.41z")
val IcSearch = vec("search", "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z")
val IcHeart = vec("heart", "M12,21.35l-1.45,-1.32C5.4,15.36 2,12.28 2,8.5 2,5.42 4.42,3 7.5,3c1.74,0 3.41,0.81 4.5,2.09C13.09,3.81 14.76,3 16.5,3 19.58,3 22,5.42 22,8.5c0,3.78 -3.4,6.86 -8.55,11.54L12,21.35z")
val IcHeartO = vec("heartO", "M16.5,3c-1.74,0 -3.41,0.81 -4.5,2.09C10.91,3.81 9.24,3 7.5,3 4.42,3 2,5.42 2,8.5c0,3.78 3.4,6.86 8.55,11.54L12,21.35l1.45,-1.32C18.6,15.36 22,12.28 22,8.5 22,5.42 19.58,3 16.5,3zM12.1,18.55l-0.1,0.1 -0.1,-0.1C7.14,14.24 4,11.39 4,8.5 4,6.5 5.5,5 7.5,5c1.54,0 3.04,0.99 3.57,2.36h1.87C13.46,5.99 14.96,5 16.5,5c2,0 3.5,1.5 3.5,3.5 0,2.89 -3.14,5.74 -7.9,10.05z")
val IcShuffle = vec("shuffle", "M10.59,9.17L5.41,4 4,5.41l5.17,5.17 1.42,-1.41zM14.5,4l2.04,2.04L4,18.59 5.41,20 17.96,7.46 20,9.5V4h-5.5zM14.83,13.41l-1.41,1.41 3.13,3.13L14.5,20H20v-5.5l-2.04,2.04 -3.13,-3.13z")
val IcHome = vec("home", "M10,20v-6h4v6h5v-8h3L12,3 2,12h3v8z")
val IcFeed = vec("feed", "M3,13h2v-2H3v2zM3,17h2v-2H3v2zM3,9h2V7H3v2zM7,13h14v-2H7v2zM7,17h14v-2H7v2zM7,7v2h14V7H7z")
val IcLibrary = vec("library", "M20,2H8C6.9,2 6,2.9 6,4v12c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V4C22,2.9 21.1,2 20,2zM18,7h-3v5.5c0,1.38 -1.12,2.5 -2.5,2.5S10,13.88 10,12.5s1.12,-2.5 2.5,-2.5c0.57,0 1.08,0.19 1.5,0.51V5h4v2zM4,6H2v14c0,1.1 0.9,2 2,2h14v-2H4V6z")
val IcTune = vec("tune", "M3,17v2h6v-2H3zM3,5v2h10V5H3zM13,21v-2h8v-2h-8v-2h-2v6h2zM7,9v2H3v2h4v2h2V9H7zM21,13v-2H11v2h10zM15,9h2V7h4V5h-4V3h-2v6z")
val IcRefresh = vec("refresh", "M17.65,6.35C16.2,4.9 14.21,4 12,4c-4.42,0 -7.99,3.58 -7.99,8s3.57,8 7.99,8c3.73,0 6.84,-2.55 7.73,-6h-2.08c-0.82,2.33 -3.04,4 -5.65,4 -3.31,0 -6,-2.69 -6,-6s2.69,-6 6,-6c1.66,0 3.14,0.69 4.22,1.78L13,11h7V4l-2.35,2.35z")

// ---------------------------------------------------------------- мелкие виджеты

@Composable
fun SourceBadge(s: Source, modifier: Modifier = Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(4.dp))
            .background(if (s == Source.SC) ScOrange else YtRed)
            .padding(horizontal = 4.dp, vertical = 1.dp)
    ) { Text(s.short, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, lineHeight = 10.sp) }
}

@Composable
fun Cover(url: String?, modifier: Modifier, radius: Int = 4) {
    Box(modifier.clip(RoundedCornerShape(radius.dp)).background(ScCard2)) {
        if (url != null) AsyncImage(model = url, contentDescription = null,
            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 12.dp),
        fontWeight = FontWeight.Bold, fontSize = 20.sp, color = MaterialTheme.colorScheme.onBackground)
}

/** Кружок-аватар: фото аккаунта или буква. */
@Composable
fun Avatar(url: String?, letter: String, size: Int, ring: Color? = null) {
    Box(
        Modifier.size(size.dp).clip(CircleShape)
            .then(if (ring != null) Modifier.border(2.dp, ring, CircleShape) else Modifier)
            .background(Brush.linearGradient(listOf(ScOrange, Color(0xFFFF2A6D)))),
        contentAlignment = Alignment.Center
    ) {
        Text(letter.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
        if (url != null) AsyncImage(url, null, Modifier.fillMaxSize().clip(CircleShape), contentScale = ContentScale.Crop)
    }
}

@Composable
fun TopBar(yt: YtAccount?, sc: ScAccount?, onAvatar: () -> Unit, onSearch: () -> Unit, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onAvatar), verticalAlignment = Alignment.CenterVertically) {
            when {
                yt != null && sc != null -> Box(Modifier.width(52.dp)) {
                    Avatar(sc.avatar, sc.name, 32, ScBg)
                    Box(Modifier.padding(start = 20.dp)) { Avatar(yt.avatar, yt.name, 32, ScBg) }
                }
                yt != null -> Avatar(yt.avatar, yt.name, 32)
                sc != null -> Avatar(sc.avatar, sc.name, 32)
                else -> Avatar(null, "M", 32)
            }
            val name = yt?.name ?: sc?.name
            if (name != null) Text(name, Modifier.padding(start = 8.dp, end = 4.dp), color = Color.White,
                fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onSearch) { Icon(IcSearch, "Поиск") }
        IconButton(onClick = onSettings) { Icon(IcTune, "Настройки") }
    }
}

/** Широкая карточка «Твои лайки» с сердцем и кнопкой «перемешать». */
@Composable
fun LikesBanner(count: Int, covers: List<String?>, onOpen: () -> Unit, onShuffle: () -> Unit) {
    Row(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .background(Brush.horizontalGradient(listOf(Color(0xFF3A1C0E), ScCard)))
            .clickable(onClick = onOpen).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(4.dp)).background(ScOrange), contentAlignment = Alignment.Center) {
            covers.firstOrNull()?.let { Cover(it, Modifier.fillMaxSize()) }
            Icon(IcHeart, null, tint = Color.White, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Твои лайки", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color.White)
            Text(if (count == 0) "Ставь ♥ трекам — они появятся здесь" else "$count трек(ов)",
                color = ScGrey, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (count > 0) Box(
            Modifier.size(40.dp).clip(CircleShape).background(Color.White).clickable(onClick = onShuffle),
            contentAlignment = Alignment.Center
        ) { Icon(IcShuffle, "Перемешать", tint = Color.Black, modifier = Modifier.size(22.dp)) }
    }
}

/** Компактная плитка: маленькая обложка + жирное название + серый артист. */
@Composable
fun QuickTile(t: Track, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.clip(RoundedCornerShape(4.dp)).background(ScCard).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Cover(t.cover, Modifier.size(52.dp), 0)
        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            Text(t.title, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onBackground)
            Row(verticalAlignment = Alignment.CenterVertically) {
                SourceBadge(t.source)
                Spacer(Modifier.width(4.dp))
                Text(t.artist, color = ScGrey, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun QuickGrid(list: List<Track>, onPlay: (Int) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        list.chunked(2).forEachIndexed { r, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEachIndexed { c, t -> QuickTile(t, Modifier.weight(1f)) { onPlay(r * 2 + c) } }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Большая квадратная обложка + 2 строки подписи. */
@Composable
fun BigCard(t: Track, onClick: () -> Unit) {
    Column(Modifier.width(150.dp).clickable(onClick = onClick)) {
        Box {
            Cover(t.cover, Modifier.size(150.dp))
            SourceBadge(t.source, Modifier.padding(6.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(t.title, fontSize = 13.sp, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(t.artist, fontSize = 12.sp, color = ScGrey, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun PlaylistCard(p: YtPlaylist, onClick: () -> Unit) {
    Column(Modifier.width(150.dp).clickable(onClick = onClick)) {
        Box {
            Cover(p.cover, Modifier.size(150.dp))
            SourceBadge(Source.YT, Modifier.padding(6.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(p.title, fontSize = 13.sp, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(p.subtitle, fontSize = 12.sp, color = ScGrey, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Carousel(list: List<Track>, loading: Boolean, onPlay: (Int) -> Unit) {
    if (list.isEmpty()) {
        Box(Modifier.fillMaxWidth().height(60.dp), contentAlignment = Alignment.Center) {
            if (loading) CircularProgressIndicator(Modifier.size(24.dp), color = ScOrange, strokeWidth = 2.dp)
            else Text("Пока пусто", color = ScGrey, fontSize = 13.sp)
        }
        return
    }
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(list.size, key = { list[it].url }) { i -> BigCard(list[i]) { onPlay(i) } }
    }
}

/** Обложка микса с цветной полоской «MIX n». */
@Composable
fun MixCard(n: Int, title: String, cover: String?, onClick: () -> Unit) {
    val col = MixColors[(n - 1) % MixColors.size]
    Column(Modifier.width(150.dp).clickable(onClick = onClick)) {
        Box(Modifier.size(150.dp).clip(RoundedCornerShape(4.dp)).background(col.copy(alpha = 0.35f))) {
            if (cover != null) AsyncImage(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(col).padding(horizontal = 8.dp, vertical = 4.dp)) {
                Text("MIX $n", color = Color.White, fontWeight = FontWeight.Black, fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text("Микс: $title", fontSize = 13.sp, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("$title и похожее", fontSize = 12.sp, color = ScGrey, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun GenreChips(genres: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(genres.size) { i ->
            val sel = i == selected
            Box(
                Modifier.clip(RoundedCornerShape(50))
                    .then(if (sel) Modifier.border(BorderStroke(1.5.dp, ScOrange), RoundedCornerShape(50)) else Modifier)
                    .background(if (sel) Color.Transparent else ScCard2)
                    .clickable { onSelect(i) }.padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(genres[i].uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    color = if (sel) ScOrange else MaterialTheme.colorScheme.onBackground)
            }
        }
    }
}

@Composable
fun TrackRow(t: Track, active: Boolean, liked: Boolean, onPlay: () -> Unit, onLike: () -> Unit, onDownload: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onPlay).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            Cover(t.cover, Modifier.size(56.dp))
            SourceBadge(t.source, Modifier.padding(3.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = ScGrey)
            Text(t.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium,
                color = if (active) ScOrange else MaterialTheme.colorScheme.onBackground)
            if (t.durationSec > 0) Text(fmt(t.durationSec * 1000), fontSize = 12.sp, color = ScGrey)
        }
        IconButton(onClick = onLike) {
            Icon(if (liked) IcHeart else IcHeartO, "Лайк", tint = if (liked) ScOrange else ScGrey)
        }
        IconButton(onClick = onDownload) { Icon(IcDownload, "Скачать", tint = ScGrey) }
    }
}

/** Плавающий скруглённый мини-плеер над нижней навигацией. */
@Composable
fun MiniPlayer(
    t: Track, playing: Boolean, loading: Boolean, progress: () -> Float, liked: Boolean,
    onToggle: () -> Unit, onLike: () -> Unit, onDownload: () -> Unit, onOpen: () -> Unit,
    onDrag: (Float) -> Unit, onDragEnd: () -> Unit
) {
    Column(
        Modifier.padding(horizontal = 8.dp, vertical = 4.dp).fillMaxWidth()
            .clip(RoundedCornerShape(10.dp)).background(ScCard2)
            .pointerInput(Unit) {
                detectVerticalDragGestures(onDragEnd = onDragEnd, onDragCancel = onDragEnd) { c, dy -> c.consume(); onDrag(dy) }
            }
            .clickable(onClick = onOpen)
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(t.cover, Modifier.size(40.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold,
                    fontSize = 14.sp, color = Color.White)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SourceBadge(t.source); Spacer(Modifier.width(4.dp))
                    Text(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = ScGrey)
                }
            }
            IconButton(onClick = onDownload) { Icon(IcDownload, "Скачать", tint = Color.White) }
            IconButton(onClick = onLike) { Icon(if (liked) IcHeart else IcHeartO, "Лайк", tint = if (liked) ScOrange else Color.White) }
            Box(Modifier.size(40.dp).clip(CircleShape).background(Color.White).clickable(onClick = onToggle),
                contentAlignment = Alignment.Center) {
                if (loading) CircularProgressIndicator(Modifier.size(20.dp), color = Color.Black, strokeWidth = 2.dp)
                else Icon(if (playing) IcPause else IcPlay, "Играть/пауза", tint = Color.Black)
            }
        }
        // полоска прогресса рисуется без перекомпоновки всего плеера
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(2.dp)) {
            drawRect(Color(0x33FFFFFF))
            drawRect(Color.White, size = size.copy(width = size.width * progress().coerceIn(0f, 1f)))
        }
    }
}

enum class Tab(val title: String) { Home("Главная"), Feed("Лента"), Search("Поиск"), Library("Медиатека") }

@Composable
fun BottomNav(tab: Tab, onTab: (Tab) -> Unit) {
    Row(Modifier.fillMaxWidth().background(Color(0xFF0A0A0A)).navigationBarsPadding().padding(vertical = 6.dp)) {
        Tab.entries.forEach { t ->
            val sel = t == tab
            val col = if (sel) Color.White else ScGrey
            Column(Modifier.weight(1f).clickable { onTab(t) }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(when (t) { Tab.Home -> IcHome; Tab.Feed -> IcFeed; Tab.Search -> IcSearch; Tab.Library -> IcLibrary },
                    t.title, tint = col, modifier = Modifier.size(24.dp))
                Text(t.title, fontSize = 11.sp, color = col, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
fun FullPlayer(
    t: Track, playing: Boolean, loading: Boolean, posOf: () -> Long, durOf: () -> Long, liked: Boolean,
    onClose: () -> Unit, onToggle: () -> Unit, onPrev: () -> Unit, onNext: () -> Unit,
    onSeek: (Long) -> Unit, onDownload: () -> Unit, onLike: () -> Unit
) {
    Box(Modifier.fillMaxSize().background(ScBg)) {
        if (t.cover != null) AsyncImage(t.cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = 0.25f)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x66000000), ScBg))))
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(IcDown, "Свернуть", tint = Color.White) }
                Spacer(Modifier.weight(1f))
                SourceBadge(t.source)
            }
            Spacer(Modifier.height(16.dp))
            Cover(t.cover, Modifier.fillMaxWidth(0.88f).aspectRatio(1f), 6)
            Spacer(Modifier.height(24.dp))
            Text(t.title, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = Color.White, maxLines = 2,
                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            Text(t.artist, color = ScGrey)
            Spacer(Modifier.weight(1f))
            SeekBar(posOf, durOf, onSeek)
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onLike) { Icon(if (liked) IcHeart else IcHeartO, "Лайк", tint = if (liked) ScOrange else Color.White) }
                IconButton(onClick = onPrev, modifier = Modifier.size(56.dp)) { Icon(IcPrev, "Назад", Modifier.size(32.dp), tint = Color.White) }
                Box(Modifier.size(72.dp).clip(CircleShape).background(Color.White).clickable(onClick = onToggle),
                    contentAlignment = Alignment.Center) {
                    if (loading) CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp, color = Color.Black)
                    else Icon(if (playing) IcPause else IcPlay, "Играть/пауза", Modifier.size(40.dp), tint = Color.Black)
                }
                IconButton(onClick = onNext, modifier = Modifier.size(56.dp)) { Icon(IcNext, "Дальше", Modifier.size(32.dp), tint = Color.White) }
                IconButton(onClick = onDownload) { Icon(IcDownload, "Скачать", tint = Color.White) }
            }
        }
    }
}

/** Ползунок перемотки — отдельный блок, чтобы каждые 0.4 с перерисовывался только он. */
@Composable
fun SeekBar(posOf: () -> Long, durOf: () -> Long, onSeek: (Long) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val max = durOf().coerceAtLeast(1L).toFloat()
    val shown = (drag ?: posOf().toFloat()).coerceIn(0f, max)
    Column {
        Slider(
            value = shown, onValueChange = { drag = it },
            onValueChangeFinished = { drag?.let { onSeek(it.toLong()) }; drag = null },
            valueRange = 0f..max,
            colors = SliderDefaults.colors(thumbColor = ScOrange, activeTrackColor = ScOrange, inactiveTrackColor = ScCard2)
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Text(fmt(shown.toLong()), fontSize = 12.sp, color = ScGrey)
            Spacer(Modifier.weight(1f))
            Text(fmt(durOf()), fontSize = 12.sp, color = ScGrey)
        }
    }
}
