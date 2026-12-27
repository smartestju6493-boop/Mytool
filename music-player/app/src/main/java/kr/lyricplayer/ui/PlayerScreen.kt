package kr.lyricplayer.ui

import android.content.Context
import android.media.AudioManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kr.lyricplayer.data.formatTime
import kotlin.math.abs

// ───────────────────────── 미니 플레이어 (목록 아래에 떠 있는 막대)

@Composable
fun MiniPlayer(vm: MusicViewModel, app: AppState) {
    val p by vm.player.collectAsStateWithLifecycle()
    val pos by vm.position.collectAsStateWithLifecycle()
    if (!p.hasMedia) return
    val art by rememberArt(p.current, 160)
    val look = LocalLook.current
    val tone = art?.tone ?: SongTone.NEUTRAL
    ProvideColors(remember(look, tone) { look.playerColors(tone) }) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)
                .shadow(10.dp, RoundedCornerShape(22.dp))
                .clip(RoundedCornerShape(22.dp))
                .background(if (look.songColors) Palette.Bg else Palette.SurfaceHigh)
                .clickable { app.playerPage = 1; app.playerOpen = true },
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(p.current, Modifier.size(50.dp), sizePx = 160, shape = RoundedCornerShape(14.dp))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(tidyTitle(p.title), color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        p.artist.takeIf { it != "<unknown>" } ?: p.nextTitle?.let { "다음 $it" } ?: "", color = Palette.TextDim, fontSize = 13.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp),
                    )
                }
                IconButton(onClick = vm::previous) { Icon(Icons.Rounded.SkipPrevious, "이전", tint = Palette.Text, modifier = Modifier.size(30.dp)) }
                PlayButton(p.isPlaying, size = 44.dp, onClick = vm::togglePlay)
                IconButton(onClick = vm::next) { Icon(Icons.Rounded.SkipNext, "다음", tint = Palette.Text, modifier = Modifier.size(30.dp)) }
            }
            val frac = if (p.durationMs > 0) (pos.toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f
            val accent = Palette.Accent
            val track = Palette.Text.copy(alpha = 0.16f)
            Canvas(Modifier.fillMaxWidth().height(3.dp)) {
                drawRect(track)
                drawRect(accent, size = size.copy(width = size.width * frac))
            }
        }
    }
}

/** 재생 중에는 둥근 네모, 멈추면 동그라미로 바뀐다 */
@Composable
fun PlayButton(playing: Boolean, size: Dp, onClick: () -> Unit) {
    val corner by animateDpAsState(if (playing) size * 0.32f else size / 2, tween(260), label = "corner")
    Box(
        Modifier.size(size).clip(RoundedCornerShape(corner)).background(Palette.Fill).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (playing) "일시정지" else "재생",
            tint = Palette.OnFill, modifier = Modifier.size(size * 0.56f),
        )
    }
}

// ───────────────────────── 재생 화면

private enum class PlayerDialog { NONE, SPEED, SLEEP, LYRICS_SEARCH, LYRICS_EDIT }

@Composable
fun PlayerScreen(vm: MusicViewModel, app: AppState) {
    val p by vm.player.collectAsStateWithLifecycle()
    val art by rememberArt(p.current, 720)
    val look = LocalLook.current
    val tone = art?.tone ?: SongTone.NEUTRAL
    ProvideColors(remember(look, tone) { look.playerColors(tone) }) { PlayerContent(vm, app, p, art) }
}

@Composable
private fun PlayerContent(vm: MusicViewModel, app: AppState, p: PlayerState, art: Art?) {
    val pos by vm.position.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(initialPage = app.playerPage) { 3 }
    var dialog by remember { mutableStateOf(PlayerDialog.NONE) }
    var menuOpen by remember { mutableStateOf(false) }
    var editInitial by remember { mutableStateOf("") }
    val shape = LocalLook.current.artShape

    LaunchedEffect(pager.currentPage) {
        app.playerPage = pager.currentPage
        vm.setLyricsVisible(pager.currentPage == 2)
    }
    LaunchedEffect(app.playerPage) {
        if (pager.currentPage != app.playerPage) pager.scrollToPage(app.playerPage)
    }
    DisposableEffect(Unit) { onDispose { vm.setLyricsVisible(false) } }

    // 곡이 바뀌면 배경색이 부드럽게 넘어간다
    val top by animateColorAsState(Palette.Bg, tween(700), label = "top")
    val bottom by animateColorAsState(Palette.BgDeep, tween(700), label = "bottom")
    Box(Modifier.fillMaxSize().drawBehind { drawRect(Brush.verticalGradient(listOf(top, bottom))) }.blockTouches()) {
        if (shape == ArtShape.FULL) FullArt(art, pager, top, bottom)

        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundIcon(Icons.Rounded.KeyboardArrowDown, "닫기", 30.dp) { app.playerOpen = false }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center) {
                    Row(Modifier.clip(CircleShape).background(Palette.Bg.copy(alpha = 0.72f)).padding(4.dp)) {
                        listOf("#${p.index + 1}/${p.count}", "노래", "가사").forEachIndexed { i, label ->
                            val sel = pager.currentPage == i
                            Text(
                                label, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                                color = if (sel) Palette.Bg else Palette.Text,
                                modifier = Modifier.clip(CircleShape).background(if (sel) Palette.Text else Color.Transparent)
                                    .clickable { scope.launch { pager.animateScrollToPage(i) } }
                                    .padding(horizontal = 18.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                Box {
                    RoundIcon(Icons.Rounded.MoreVert, "메뉴", 24.dp) { menuOpen = true }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("가사 검색 (LRCLIB)") }, onClick = { menuOpen = false; dialog = PlayerDialog.LYRICS_SEARCH })
                        WebEngine.entries.forEach { e ->
                            DropdownMenuItem(text = { Text("${e.label}에서 가사 찾기") }, onClick = { menuOpen = false; app.openWeb(e) })
                        }
                        p.current?.let { s ->
                            DropdownMenuItem(text = { Text("재생목록에 추가") }, onClick = { menuOpen = false; app.addToPlaylist = listOf(s) })
                        }
                        DropdownMenuItem(text = { Text("이퀄라이저") }, onClick = { menuOpen = false; app.push(Screen.Equalizer) })
                    }
                }
            }

            HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth(), beyondViewportPageCount = 1) { page ->
                when (page) {
                    0 -> QueuePage(vm)
                    1 -> SongPage(vm, p, art, shape)
                    else -> LyricsPage(
                        vm = vm,
                        onSearch = { dialog = PlayerDialog.LYRICS_SEARCH },
                        onWeb = { app.openWeb(it) },
                        onEdit = { text -> editInitial = text; dialog = PlayerDialog.LYRICS_EDIT },
                        onSync = { song, found -> app.push(Screen.SyncLyrics(song, found)) },
                    )
                }
            }

            SeekRow(pos, p.durationMs, onSeek = vm::seekTo, modifier = Modifier.padding(horizontal = 24.dp), playing = p.isPlaying)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = vm::toggleShuffle, modifier = Modifier.size(52.dp)) {
                    Icon(Icons.Rounded.Shuffle, if (p.shuffle) "섞기 켜짐" else "섞기 꺼짐", tint = if (p.shuffle) Palette.Accent else Palette.TextDim, modifier = Modifier.size(26.dp))
                }
                IconButton(onClick = vm::previous, modifier = Modifier.size(60.dp)) { Icon(Icons.Rounded.SkipPrevious, "이전", tint = Palette.Text, modifier = Modifier.size(46.dp)) }
                PlayButton(p.isPlaying, size = 80.dp, onClick = vm::togglePlay)
                IconButton(onClick = vm::next, modifier = Modifier.size(60.dp)) { Icon(Icons.Rounded.SkipNext, "다음", tint = Palette.Text, modifier = Modifier.size(46.dp)) }
                IconButton(onClick = vm::cycleRepeat, modifier = Modifier.size(52.dp)) {
                    Icon(
                        if (p.repeatMode == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "반복",
                        tint = if (p.repeatMode == Player.REPEAT_MODE_OFF) Palette.TextDim else Palette.Accent, modifier = Modifier.size(26.dp),
                    )
                }
            }
            // 기능 버튼은 '노래' 화면에서만. 가사·대기열은 글이 넓게 보이도록 비운다
            if (pager.currentPage == 1) ToolRow(vm, app, p) { dialog = it } else Spacer(Modifier.height(10.dp))
        }
    }

    when (dialog) {
        PlayerDialog.SPEED -> SpeedDialog(p.speed, onPick = { vm.setSpeed(it) }, onDismiss = { dialog = PlayerDialog.NONE })
        PlayerDialog.SLEEP -> {
            val sleepAt by vm.sleepAt.collectAsStateWithLifecycle()
            SleepDialog(sleepAt, onPick = { vm.setSleepTimer(it); dialog = PlayerDialog.NONE }, onDismiss = { dialog = PlayerDialog.NONE })
        }
        PlayerDialog.LYRICS_SEARCH -> LyricsSearchDialog(vm, onDismiss = { dialog = PlayerDialog.NONE }) {
            vm.applyRecord(it); dialog = PlayerDialog.NONE
            scope.launch { pager.animateScrollToPage(2) }
        }
        PlayerDialog.LYRICS_EDIT -> LyricsEditDialog(
            initial = editInitial, title = "가사 편집",
            onDismiss = { dialog = PlayerDialog.NONE },
        ) { vm.saveManualLyrics(it, "직접 입력"); dialog = PlayerDialog.NONE }
        PlayerDialog.NONE -> Unit
    }
}

/** 화면 위쪽을 꽉 채운 커버. 아래로 갈수록 배경색에 녹아들고, 가사·대기열로 넘기면 사라진다 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FullArt(art: Art?, pager: PagerState, top: Color, bottom: Color) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val h = minOf(maxWidth * 1.12f, maxHeight * 0.60f)
        val ratio = h / maxHeight
        art?.let {
            Image(
                it.image, null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxWidth().height(h).graphicsLayer {
                    val off = abs((pager.currentPage - 1) + pager.currentPageOffsetFraction)
                    alpha = (1f - off * 1.4f).coerceIn(0f, 1f)
                    translationX = -((pager.currentPage - 1) + pager.currentPageOffsetFraction) * size.width * 0.35f
                },
            )
            Box(
                Modifier.fillMaxWidth().height(h + 1.dp).drawBehind {
                    // 화면 전체의 그러데이션과 이어지도록, 그림이 끝나는 높이의 색으로 녹인다
                    val end = androidx.compose.ui.graphics.lerp(top, bottom, ratio)
                    drawRect(Brush.verticalGradient(0f to top.copy(alpha = 0.42f), 0.24f to top.copy(alpha = 0f), 0.55f to end.copy(alpha = 0f), 0.98f to end, 1f to end))
                },
            )
        }
    }
}

@Composable
private fun RoundIcon(icon: ImageVector, desc: String, size: Dp, onClick: () -> Unit) {
    Box(
        Modifier.padding(2.dp).size(44.dp).clip(CircleShape).background(Palette.Bg.copy(alpha = 0.72f)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, desc, tint = Palette.Text, modifier = Modifier.size(size)) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SongPage(vm: MusicViewModel, p: PlayerState, art: Art?, shape: ArtShape) {
    val favs by vm.favorites.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val side = minOf(maxWidth, maxHeight) * 0.96f
            when (shape) {
                ArtShape.FULL -> Unit
                ArtShape.CARD -> Box(Modifier.size(side).shadow(24.dp, RoundedCornerShape(32.dp)).clip(RoundedCornerShape(32.dp)).background(Palette.SurfaceHigh)) {
                    art?.let { Image(it.image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                }
                ArtShape.VINYL -> Vinyl(art, p.isPlaying, Modifier.size(side))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    tidyTitle(p.title).ifBlank { "재생 중인 곡이 없습니다" }, color = Palette.Text, fontSize = 25.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, modifier = Modifier.fillMaxWidth().basicMarquee(),
                )
                if (p.artist.isNotBlank() && p.artist != "<unknown>") {
                    Text(p.artist, color = Palette.TextDim, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                }
            }
            p.current?.let { s ->
                val fav = s.id in favs
                IconButton(onClick = { vm.toggleFavorite(s) }, modifier = Modifier.padding(start = 8.dp).size(52.dp)) {
                    Icon(
                        if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (fav) "즐겨찾기 해제" else "즐겨찾기",
                        tint = if (fav) Palette.Accent else Palette.Text, modifier = Modifier.size(30.dp),
                    )
                }
            }
        }
        Text(
            p.nextTitle?.let { "다음 곡  ${tidyTitle(it)}" } ?: "", color = Palette.TextFaint, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
        )
    }
}

/** 재생하면 도는 LP판. 멈추면 그 자리에 선다 */
@Composable
private fun Vinyl(art: Art?, playing: Boolean, modifier: Modifier) {
    val angle = remember { mutableFloatStateOf(0f) }
    WhileMoving(playing) { angle.floatValue = (angle.floatValue + it * 200f / 6f) % 360f }   // 33⅓ 회전의 1/6 빠르기
    Box(modifier.shadow(24.dp, CircleShape), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            drawCircle(Color(0xFF141416), r)
            for (i in 0 until 16) drawCircle(Color.White.copy(alpha = if (i % 4 == 0) 0.10f else 0.045f), r * (0.52f + i * 0.029f), style = Stroke(1.dp.toPx()))
            // 빛이 비친 자리 (판이 돌아도 움직이지 않는다)
            drawCircle(
                Brush.sweepGradient(
                    0f to Color.Transparent, 0.06f to Color.White.copy(alpha = 0.13f), 0.14f to Color.Transparent,
                    0.5f to Color.Transparent, 0.56f to Color.White.copy(alpha = 0.13f), 0.64f to Color.Transparent, 1f to Color.Transparent,
                ),
                r,
            )
        }
        Box(Modifier.fillMaxSize(0.48f).graphicsLayer { rotationZ = angle.floatValue }.clip(CircleShape)) {
            art?.let { Image(it.image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        }
        Canvas(Modifier.fillMaxSize()) { drawCircle(Color(0xFF141416), size.minDimension * 0.021f, Offset(size.width / 2, size.height / 2)) }
    }
}

@Composable
private fun ToolRow(vm: MusicViewModel, app: AppState, p: PlayerState, open: (PlayerDialog) -> Unit) {
    val sleepAt by vm.sleepAt.collectAsStateWithLifecycle()
    val eq by vm.eq.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sleepAt) {
        while (sleepAt > 0) {
            now = System.currentTimeMillis(); delay(1000)
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 14.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ToolChip(Icons.Rounded.Tune, "이퀄라이저", eq.enabled) { app.push(Screen.Equalizer) }
        val speed = "%.2f".format(p.speed).trimEnd('0').trimEnd('.')
        ToolChip(Icons.Rounded.Speed, if (p.speed == 1f) "속도" else "${speed}배", p.speed != 1f) { open(PlayerDialog.SPEED) }
        ToolChip(Icons.AutoMirrored.Rounded.PlaylistAdd, "담기", false) { p.current?.let { app.addToPlaylist = listOf(it) } }
        ToolChip(Icons.Rounded.Timer, if (sleepAt > now) formatTime(sleepAt - now) else "타이머", sleepAt > now) { open(PlayerDialog.SLEEP) }
        ToolChip(Icons.AutoMirrored.Rounded.VolumeUp, "볼륨", false) {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
        }
    }
}

@Composable
private fun ToolChip(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val c = if (on) Palette.Accent else Palette.Text
    Row(
        Modifier.clip(CircleShape).background(Palette.Text.copy(alpha = 0.10f)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = c, modifier = Modifier.size(19.dp))
        Text(label, color = c, fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.padding(start = 7.dp))
    }
}

@Composable
private fun QueuePage(vm: MusicViewModel) {
    val p by vm.player.collectAsStateWithLifecycle()
    val state = rememberLazyListState()
    LaunchedEffect(p.count) {
        if (p.index > 2) state.scrollToItem((p.index - 2).coerceAtLeast(0))
    }
    if (p.queue.isEmpty()) return EmptyMessage("대기열이 비어 있습니다")
    LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
        itemsIndexed(p.queue, key = { i, e -> "${e.mediaId}-$i" }) { i, e ->
            val cur = i == p.index
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 1.dp).clip(RoundedCornerShape(16.dp))
                    .background(if (cur) Palette.Text.copy(alpha = 0.12f) else Color.Transparent)
                    .clickable { vm.jumpTo(i) }.padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(e.song, Modifier.size(48.dp), sizePx = 160, shape = RoundedCornerShape(11.dp))
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(
                        e.title, color = if (cur) Palette.Accent else Palette.Text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (cur) FontWeight.Bold else FontWeight.Normal,
                    )
                    if (e.artist != "<unknown>") Text(e.artist, color = Palette.TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (cur) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { PlayingBars(p.isPlaying) }
                else IconButton(onClick = { vm.removeFromQueue(i) }) { Icon(Icons.Rounded.Close, "대기열에서 빼기", tint = Palette.TextDim) }
            }
        }
        item { Spacer(Modifier.width(1.dp).height(12.dp)) }
    }
}
