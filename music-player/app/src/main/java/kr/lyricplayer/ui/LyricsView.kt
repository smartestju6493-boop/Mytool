package kr.lyricplayer.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kr.lyricplayer.lyrics.Lrc
import kr.lyricplayer.data.Song
import kr.lyricplayer.lyrics.LyricLine
import kr.lyricplayer.lyrics.SyncKind
import kotlin.math.abs

@Suppress("DEPRECATION")
@Composable
fun LyricsPage(
    vm: MusicViewModel,
    onSearch: () -> Unit,
    onWeb: (WebEngine) -> Unit,
    onEdit: (String) -> Unit,
    onSync: (Song, LyricsState.Found) -> Unit = { _, _ -> },
) {
    val state by vm.lyrics.collectAsStateWithLifecycle()
    val p by vm.player.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    var menuOpen by remember { mutableStateOf(false) }

    fun paste() {
        val text = clipboard.getText()?.text.orEmpty()
        if (text.isBlank()) vm.message("클립보드가 비어 있습니다. 가사를 복사한 뒤 눌러 주세요.") else onEdit(text)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tidyTitle(p.title), color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val found = state as? LyricsState.Found
                val sub = buildString {
                    append(p.artist.takeIf { it != "<unknown>" } ?: "")
                    if (found != null) {
                        append("  ").append(found.lyrics.source)
                        append(
                            when {
                                !found.lyrics.synced -> ""
                                found.lyrics.kind == SyncKind.MATCHED -> "  시간 맞춤"
                                found.lyrics.kind == SyncKind.AUTO -> "  자동 맞춤"
                                found.lyrics.kind == SyncKind.MANUAL -> "  직접 맞춤"
                                else -> ""
                            },
                        )
                        if (found.offsetMs != 0L) append("  싱크 %+.1f초".format(found.offsetMs / 1000f))
                    }
                }
                Text(sub.trim(), color = Palette.TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val found = state as? LyricsState.Found
            if (found?.lyrics?.synced == true) {
                TextButton(onClick = { vm.adjustLyricsOffset(-500) }) { Text("-0.5", color = Palette.TextDim) }
                TextButton(onClick = { vm.adjustLyricsOffset(500) }) { Text("+0.5", color = Palette.TextDim) }
            }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Rounded.MoreVert, "가사 메뉴", tint = Palette.Text) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("다른 가사 찾기 (LRCLIB)") }, onClick = { menuOpen = false; onSearch() })
                    WebEngine.entries.forEach { e ->
                        DropdownMenuItem(text = { Text("${e.label}에서 찾기") }, onClick = { menuOpen = false; onWeb(e) })
                    }
                    DropdownMenuItem(text = { Text("복사한 가사 붙여넣기") }, onClick = { menuOpen = false; paste() })
                    if (found != null) {
                        if (!found.lyrics.synced || found.lyrics.kind != SyncKind.GIVEN) {
                            DropdownMenuItem(text = { Text("노래 들으며 맞추기") }, onClick = { menuOpen = false; p.current?.let { onSync(it, found) } })
                            if (found.timing == null) {
                                DropdownMenuItem(
                                    text = { Text(if (found.lyrics.synced) "자동으로 다시 맞추기" else "자동으로 시간 맞추기") },
                                    onClick = { menuOpen = false; vm.retimeLyrics() },
                                )
                            }
                            if (found.lyrics.synced) {
                                DropdownMenuItem(text = { Text("시간 표시 끄기 (글만 보기)") }, onClick = { menuOpen = false; vm.turnOffTiming() })
                            }
                        }
                        DropdownMenuItem(text = { Text("가사 편집") }, onClick = { menuOpen = false; onEdit(found.lyrics.toText()) })
                        if (found.offsetMs != 0L) {
                            DropdownMenuItem(text = { Text("싱크 되돌리기") }, onClick = { menuOpen = false; vm.adjustLyricsOffset(-found.offsetMs) })
                        }
                        DropdownMenuItem(text = { Text("저장한 가사 지우기") }, onClick = { menuOpen = false; vm.deleteSavedLyrics() })
                    }
                }
            }
        }

        when (val s = state) {
            LyricsState.Idle -> EmptyMessage("재생 중인 곡이 없습니다")
            LyricsState.Loading -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
                Text("가사 찾는 중…", color = Palette.TextDim, modifier = Modifier.padding(top = 12.dp))
            }
            is LyricsState.NotFound -> NotFoundView(
                offline = s.offline,
                onAuto = { vm.requestLyrics(force = true) },
                onSearch = onSearch,
                onWeb = onWeb,
                onPaste = ::paste,
                onType = { onEdit("") },
            )
            is LyricsState.Found -> if (s.lyrics.synced) {
                if (s.lyrics.kind == SyncKind.AUTO) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).clip(RoundedCornerShape(16.dp)).background(Palette.Text.copy(alpha = 0.09f)).padding(start = 14.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "노래를 듣고 자동으로 맞춘 시간이에요. 어긋나면 지금 부르는 줄을 길게 누르세요.",
                            color = Palette.TextDim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f).padding(vertical = 6.dp),
                        )
                        TextButton(onClick = { p.current?.let { onSync(it, s) } }) { Text("직접 맞추기", color = Palette.Accent, fontSize = 13.sp) }
                    }
                }
                SyncedLyrics(vm, s.lyrics.lines, s.offsetMs)
            } else {
                s.timing?.let { t ->
                    Text(
                        "노래를 듣고 시간을 맞추는 중… ${(t * 100).toInt()}%", color = Palette.Accent, fontSize = 13.sp,
                        modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 6.dp),
                    )
                    LinearProgressIndicator(progress = { t }, color = Palette.Accent, trackColor = Palette.Surface, modifier = Modifier.fillMaxWidth())
                }
                Text(
                    s.lyrics.plain, color = Palette.Text, fontSize = 19.sp, lineHeight = 33.sp,
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 26.dp, vertical = 20.dp),
                )
            }
        }
    }
}

@Composable
private fun SyncedLyrics(vm: MusicViewModel, lines: List<LyricLine>, offsetMs: Long) {
    val pos by vm.position.collectAsStateWithLifecycle()
    val current = Lrc.currentIndex(lines, pos, offsetMs)
    val listState = rememberLazyListState()
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    var lastUserScroll by remember { mutableLongStateOf(0L) }

    LaunchedEffect(dragged) {
        if (dragged) lastUserScroll = Long.MAX_VALUE else if (lastUserScroll == Long.MAX_VALUE) lastUserScroll = System.currentTimeMillis()
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val padTop = maxHeight * 0.36f
        val padBottom = maxHeight * 0.55f
        val anchor = with(LocalDensity.current) { padTop.toPx() }
        LaunchedEffect(current, lines) {
            if (current < 0) return@LaunchedEffect
            val since = System.currentTimeMillis() - lastUserScroll
            if (lastUserScroll == Long.MAX_VALUE || since in 0..3000) return@LaunchedEffect
            val target = current + 1 // 맨 위 여백 칸
            val info = listState.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.index == target }
            if (item != null) {
                val delta = item.offset - anchor
                if (abs(delta) > 2f) listState.animateScrollBy(delta)
            } else {
                listState.scrollToItem(target)
                listState.scrollBy(-anchor)
            }
        }
        // 위아래 끝은 흐려지게
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                drawContent()
                drawRect(
                    Brush.verticalGradient(0f to Color.Transparent, 0.10f to Color.Black, 0.86f to Color.Black, 1f to Color.Transparent),
                    blendMode = BlendMode.DstIn,
                )
            },
        ) {
            item { Spacer(Modifier.height(padTop)) }
            itemsIndexed(lines) { i, line -> LyricRow(line, i, current, onSeek = { vm.seekTo(line.timeMs + offsetMs) }, onHold = { vm.syncLineNow(i) }) }
            item { Spacer(Modifier.height(padBottom)) }
        }
    }
}

/** 모든 줄이 같은 크기라 줄이 바뀌어도 글이 들썩이지 않는다. 지금 줄만 색이 켜지고 살짝 커진다 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LyricRow(line: LyricLine, i: Int, current: Int, onSeek: () -> Unit, onHold: () -> Unit) {
    val isCur = i == current
    val blank = line.text.isBlank()
    val color by animateColorAsState(
        when {
            isCur -> Palette.Accent
            i < current -> Palette.TextFaint
            else -> Palette.TextDim
        },
        tween(220), label = "lyric",
    )
    val scale by animateFloatAsState(if (isCur) 1f else 0.90f, tween(260), label = "scale")
    val parts = line.text.split('\n')
    Column(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onLongClick = onHold, onClick = onSeek)
            .padding(start = 26.dp, end = 26.dp, top = if (line.gap) 34.dp else if (blank) 2.dp else 9.dp, bottom = if (blank) 2.dp else 9.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, 0.5f) },
    ) {
        Text(if (blank) "♪" else parts[0], color = color, fontSize = 24.sp, lineHeight = 33.sp, fontWeight = FontWeight.Bold)
        // 발음 · 번역 줄은 작게
        parts.drop(1).forEach { Text(it, color = color, fontSize = 17.sp, lineHeight = 25.sp, modifier = Modifier.padding(top = 2.dp)) }
    }
}

@Composable
private fun NotFoundView(
    offline: Boolean,
    onAuto: () -> Unit,
    onSearch: () -> Unit,
    onWeb: (WebEngine) -> Unit,
    onPaste: () -> Unit,
    onType: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(if (offline) "가사 자동 검색이 꺼져 있어요" else "가사를 찾지 못했어요", color = Palette.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "파일 안의 가사 · LRC 파일 · LRCLIB 에서 찾지 못했습니다.\n아래에서 직접 찾아 가져올 수 있어요.",
            color = Palette.TextDim, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp, bottom = 18.dp),
        )
        Button(
            onClick = onAuto,
            colors = ButtonDefaults.buttonColors(containerColor = Palette.Fill, contentColor = Palette.OnFill),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("LRCLIB 에서 다시 찾기") }
        OutlinedButton(onClick = onSearch, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("가수 · 제목 바꿔서 검색", color = Palette.Text) }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WebEngine.entries.forEach { e ->
                OutlinedButton(onClick = { onWeb(e) }, modifier = Modifier.weight(1f)) { Text(e.label, color = Palette.Text, maxLines = 1) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onPaste, modifier = Modifier.weight(1f)) { Text("붙여넣기", color = Palette.Text) }
            OutlinedButton(onClick = onType, modifier = Modifier.weight(1f)) { Text("직접 입력", color = Palette.Text) }
        }
        Spacer(Modifier.size(width = 0.dp, height = 12.dp))
        Text(
            "PC 추출기에서 '.LRC' 를 켜고 받은 mp3 는 가사가 파일 안에 들어 있어 바로 보입니다.",
            color = Palette.TextFaint, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.width(320.dp),
        )
    }
}
