package kr.lyricplayer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kr.lyricplayer.data.Song
import kr.lyricplayer.data.formatTime
import kr.lyricplayer.lyrics.LyricTimer

/** 버튼을 누르기까지 걸리는 시간만큼 앞당긴다 */
private const val REACTION_MS = 120L

/** 노래를 들으면서, 줄이 시작될 때마다 버튼을 눌러 시간을 맞추는 화면 */
@Composable
fun SyncLyricsScreen(vm: MusicViewModel, song: Song, found: LyricsState.Found, onBack: () -> Unit) {
    val p by vm.player.collectAsStateWithLifecycle()
    val pos by vm.position.collectAsStateWithLifecycle()
    val groups = remember { LyricTimer.groups(found.lyrics.plain) }
    val old = remember { if (found.lyrics.synced) found.lyrics.lines.map { it.timeMs + found.offsetMs } else null }
    val taps = remember { mutableStateMapOf<Int, Long>() }
    var next by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    val sameSong = p.current?.id == song.id

    // 노래가 끝나 다음 곡으로 넘어가면 멈춘다
    LaunchedEffect(sameSong) { if (!sameSong) vm.pause() }
    LaunchedEffect(next) { listState.animateScrollToItem((next - 3).coerceAtLeast(0)) }
    BackHandler(onBack = onBack)

    fun tap() {
        if (!sameSong || next >= groups.size) return
        val t = (vm.currentPositionMs() - REACTION_MS).coerceAtLeast(0)
        // 앞으로 돌아가 다시 맞추면, 순서가 뒤집히는 예전 기록은 지운다
        taps.keys.filter { (it < next && taps.getValue(it) >= t) || (it > next && taps.getValue(it) <= t) }.forEach(taps::remove)
        taps[next] = t
        next++
    }

    fun undo() {
        val last = (next - 1).takeIf { it >= 0 } ?: return
        val t = taps.remove(last)
        next = last
        vm.seekTo(((t ?: old?.getOrNull(last) ?: vm.currentPositionMs()) - 3000).coerceAtLeast(0))
    }

    Column(Modifier.fillMaxSize().background(Palette.Bg).blockTouches().windowInsetsPadding(WindowInsets.systemBars)) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "닫기", tint = Palette.Text) }
            Column(Modifier.weight(1f)) {
                Text("노래 들으며 맞추기", color = Palette.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(song.title, color = Palette.TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = { vm.saveSync(song, found.lyrics, found.offsetMs, taps.toMap()); onBack() }, enabled = taps.isNotEmpty()) {
                Text("저장", color = if (taps.isNotEmpty()) Palette.Accent else Palette.TextFaint, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text(
            "노란 줄을 부르기 시작할 때 아래 버튼을 누르세요. 일부만 맞춰도 나머지는 자동으로 채워집니다. 줄을 누르면 그 줄부터 다시 맞출 수 있어요.",
            color = Palette.TextDim, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        HorizontalDivider(color = Palette.Divider, modifier = Modifier.padding(top = 4.dp))

        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
            itemsIndexed(groups) { i, g ->
                val cur = i == next
                val t = taps[i]
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (cur) Palette.SurfaceHigh else Palette.Bg)
                        .clickable {
                            next = i
                            (taps[i] ?: old?.getOrNull(i))?.let { vm.seekTo((it - 3000).coerceAtLeast(0)) }
                        }
                        .padding(start = 16.dp, end = 16.dp, top = if (g.afterBreak) 20.dp else 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        (t ?: old?.getOrNull(i))?.let { formatTime(it) } ?: "--:--",
                        color = if (t != null) Palette.Accent else Palette.TextFaint, fontSize = 13.sp, modifier = Modifier.width(52.dp),
                    )
                    Text(
                        g.text, color = if (cur) Palette.Accent else if (t != null) Palette.Text else Palette.TextDim,
                        fontSize = if (cur) 19.sp else 16.sp, fontWeight = if (cur) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Column(Modifier.fillMaxWidth().background(Palette.BgDeep).padding(horizontal = 16.dp, vertical = 8.dp)) {
            SeekRow(pos, song.durationMs, onSeek = { if (sameSong) vm.seekTo(it) }, playing = p.isPlaying)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { taps.clear(); next = 0; vm.seekTo(0); vm.play() }) {
                    Icon(Icons.Rounded.RestartAlt, "처음부터", tint = Palette.Text, modifier = Modifier.size(28.dp))
                }
                IconButton(onClick = { vm.seekTo(vm.currentPositionMs() - 5000) }) {
                    Icon(Icons.Rounded.Replay5, "5초 뒤로", tint = Palette.Text, modifier = Modifier.size(28.dp))
                }
                PlayButton(p.isPlaying, size = 48.dp, onClick = vm::togglePlay)
                IconButton(onClick = ::undo) {
                    Icon(Icons.AutoMirrored.Rounded.Undo, "한 줄 되돌리기", tint = Palette.Text, modifier = Modifier.size(28.dp))
                }
            }
            val done = next >= groups.size
            Box(
                Modifier.fillMaxWidth().padding(top = 8.dp).height(92.dp)
                    .background(if (done || !sameSong) Palette.Surface else Palette.Fill, RoundedCornerShape(16.dp))
                    .clickable(enabled = !done && sameSong, onClick = ::tap),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    when {
                        !sameSong -> "노래가 끝났어요. 위의 '저장'을 눌러 주세요"
                        done -> "다 맞췄어요. 위의 '저장'을 눌러 주세요"
                        else -> "지금 이 줄 시작  (${next + 1}/${groups.size})"
                    },
                    color = if (done || !sameSong) Palette.Text else Palette.OnFill, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
