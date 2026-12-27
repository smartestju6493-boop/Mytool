package kr.lyricplayer.ui

import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalContext
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kr.lyricplayer.data.Hangul
import kr.lyricplayer.data.Song
import kr.lyricplayer.data.formatTime
import kr.lyricplayer.lyrics.TitleParser

/**
 * [on]인 동안 지난 시간(초)을 계속 알려 준다. 노래를 듣는 내내 도는 움직임이라 배터리를 아끼려고 1초에 30번쯤만 그리고,
 * 폰 설정에서 애니메이션을 꺼 두었으면 움직이지 않는다. 화면이 꺼지거나 앱이 가려지면 저절로 멈춘다.
 */
@Composable
fun WhileMoving(on: Boolean, tick: (Float) -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(on) {
        if (!on || Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            delay(24)
            val now = withFrameNanos { it }
            tick(((now - last) / 1e9f).coerceAtMost(0.1f))
            last = now
        }
    }
}

/**
 * 재생 위치 막대. 재생 중에는 지나온 부분이 물결치고, 멈추거나 끌 때는 곧게 펴진다.
 * showTimes: 시간을 막대 아래 양쪽에 적는다
 */
@Composable
fun SeekRow(positionMs: Long, durationMs: Long, onSeek: (Long) -> Unit, modifier: Modifier = Modifier, playing: Boolean = false) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val fraction = dragFraction ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val shownPos = dragFraction?.let { (it * durationMs).toLong() } ?: positionMs
    val accent = Palette.Accent
    val track = Palette.Text.copy(alpha = 0.22f)
    val wave by animateFloatAsState(if (playing && dragFraction == null) 1f else 0f, tween(450), label = "wave")
    val phase = remember { mutableFloatStateOf(0f) }
    WhileMoving(playing) { phase.floatValue = (phase.floatValue + it * 0.55f) % 1f }
    Column(modifier.fillMaxWidth()) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(34.dp)
                .semantics {
                    contentDescription = "재생 위치"
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    setProgress { onSeek((it * durationMs).toLong()); true }
                }
                .pointerInput(durationMs) {
                    detectTapGestures { off -> if (durationMs > 0) onSeek(((off.x / size.width).coerceIn(0f, 1f) * durationMs).toLong()) }
                }
                .pointerInput(durationMs) {
                    fun f(x: Float) = (x / size.width).coerceIn(0f, 1f)
                    detectHorizontalDragGestures(
                        onDragStart = { dragFraction = f(it.x) },
                        onHorizontalDrag = { change, _ -> change.consume(); dragFraction = f(change.position.x) },
                        onDragEnd = {
                            dragFraction?.let { if (durationMs > 0) onSeek((it * durationMs).toLong()) }
                            dragFraction = null
                        },
                        onDragCancel = { dragFraction = null },
                    )
                },
        ) {
            val stroke = 4.dp.toPx()
            val y = size.height / 2
            val x = (size.width * fraction).coerceIn(stroke, size.width - stroke)
            drawLine(track, Offset(x, y), Offset(size.width - stroke / 2, y), stroke, StrokeCap.Round)
            val amp = 3.2.dp.toPx() * wave
            if (amp < 0.2f) {
                drawLine(accent, Offset(stroke / 2, y), Offset(x, y), stroke, StrokeCap.Round)
            } else {
                val len = 30.dp.toPx()
                val path = Path()
                var px = stroke / 2
                val step = 2.dp.toPx()
                path.moveTo(px, y + amp * sin((px / len - phase.floatValue) * 2 * PI).toFloat())
                while (px < x) {
                    px = minOf(px + step, x)
                    val edge = ((x - px) / (len / 2)).coerceIn(0f, 1f)   // 손잡이 앞에서 잦아든다
                    path.lineTo(px, y + amp * edge * sin((px / len - phase.floatValue) * 2 * PI).toFloat())
                }
                drawPath(path, accent, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            val h = (if (dragFraction != null) 13.dp else 9.dp).toPx()
            drawLine(accent, Offset(x, y - h), Offset(x, y + h), 5.dp.toPx(), StrokeCap.Round)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatTime(shownPos), color = Palette.TextDim, fontSize = 13.sp)
            Text(formatTime(durationMs), color = Palette.TextDim, fontSize = 13.sp)
        }
    }
}

/** 재생 중인 곡 표시: 오르내리는 막대 세 개 */
@Composable
fun PlayingBars(playing: Boolean, modifier: Modifier = Modifier, color: Color = Palette.Accent) {
    val t = remember { mutableFloatStateOf(0.6f) }
    WhileMoving(playing) { t.floatValue += it }
    Canvas(modifier.size(18.dp)) {
        val w = size.width / 5
        for (i in 0..2) {
            val h = size.height * (0.30f + 0.62f * abs(sin(t.floatValue * (4.1f + i * 1.3f) + i * 1.9f)))
            drawLine(color, Offset(w * (0.5f + i * 2), size.height - w / 2), Offset(w * (0.5f + i * 2), (size.height - h).coerceAtLeast(w / 2)), w, StrokeCap.Round)
        }
    }
}

/** 겹쳐 띄운 화면의 빈 곳을 눌렀을 때 아래에 깔린 목록이 눌리지 않게 막는다 */
fun Modifier.blockTouches(): Modifier = pointerInput(Unit) { detectTapGestures { } }

class MenuItem(val label: String, val onClick: () -> Unit)

@Composable
fun SongRow(
    song: Song,
    isCurrent: Boolean,
    onClick: () -> Unit,
    menu: List<MenuItem>,
    modifier: Modifier = Modifier,
    playing: Boolean = false,
    /** 오른쪽 ㄱㄴㄷ 막대 자리 */
    endGap: Dp = 0.dp,
) {
    var open by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp + endGap, top = 1.dp, bottom = 1.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (isCurrent) Palette.SurfaceHigh else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 8.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(song, Modifier.size(54.dp), sizePx = 160, shape = RoundedCornerShape(12.dp))
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(
                song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp,
                color = if (isCurrent) Palette.Accent else Palette.Text,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
            )
            Text(
                listOfNotNull(song.shownArtist, formatTime(song.durationMs)).joinToString("  "), maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontSize = 13.sp, color = Palette.TextDim, modifier = Modifier.padding(top = 3.dp),
            )
        }
        if (isCurrent) PlayingBars(playing, Modifier.padding(start = 8.dp))
        Box {
            IconButton(onClick = { open = true }) {
                Icon(Icons.Rounded.MoreVert, contentDescription = "메뉴", tint = Palette.TextDim)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                menu.forEach { m ->
                    DropdownMenuItem(text = { Text(m.label) }, onClick = { open = false; m.onClick() })
                }
            }
        }
    }
}

/** 큰 글씨로 보여줄 제목: "[최초 공개] 안예은 - 낮에 뜨는 달 M/V" → "안예은 - 낮에 뜨는 달" */
fun tidyTitle(title: String): String = TitleParser.clean(title).ifBlank { title }

/** 태그도 없고 제목에서도 못 찾은 가수는 "<unknown>" 대신 비워 둔다 */
val Song.shownArtist: String? get() = displayArtist.takeIf { it != "<unknown>" }

/** 오른쪽 ㄱㄴㄷ / A-Z 빠른 이동 막대 */
@Composable
fun FastScroller(
    sections: Map<String, Int>,
    listState: LazyListState,
    headerCount: Int,
    modifier: Modifier = Modifier,
) {
    var korean by remember { mutableStateOf(true) }
    var active by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val letters = listOf("#") + if (korean) Hangul.KOREAN_INDEX else Hangul.ALPHA_INDEX
    val order = listOf("#") + Hangul.KOREAN_INDEX + Hangul.ALPHA_INDEX

    fun jump(letter: String) {
        active = letter
        val target = sections[letter] ?: run {
            // 그 글자가 없으면 그 다음 글자로
            val start = order.indexOf(letter)
            order.drop(start + 1).firstNotNullOfOrNull { sections[it] }
                ?: sections.values.maxOrNull()
        } ?: return
        scope.launch { listState.scrollToItem(target + headerCount) }
    }

    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        active?.let {
            Box(
                Modifier.size(56.dp).background(Palette.Fill, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) { Text(it, color = Palette.OnFill, fontSize = 26.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(8.dp))
        }
        Column(
            Modifier
                .width(26.dp)
                .fillMaxHeight()
                .background(Palette.Surface.copy(alpha = 0.9f), RoundedCornerShape(13.dp))
                .padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(korean, sections) {
                        detectTapGestures(
                            onPress = { off ->
                                val i = (off.y / (size.height / letters.size.toFloat())).toInt().coerceIn(0, letters.size - 1)
                                jump(letters[i])
                                tryAwaitRelease()
                                active = null
                            },
                        )
                    }
                    .pointerInput(korean, sections) {
                        detectVerticalDragGestures(
                            onDragEnd = { active = null },
                            onDragCancel = { active = null },
                        ) { change, _ ->
                            val i = (change.position.y / (size.height / letters.size.toFloat())).toInt().coerceIn(0, letters.size - 1)
                            if (letters[i] != active) jump(letters[i])
                        }
                    },
                verticalArrangement = Arrangement.SpaceEvenly,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                letters.forEach { l ->
                    Text(
                        l, fontSize = 12.sp, maxLines = 1,
                        color = if (sections.containsKey(l)) Palette.Text else Palette.TextFaint.copy(alpha = 0.6f),
                    )
                }
            }
            Text(
                if (korean) "AZ" else "가",
                fontSize = 13.sp, color = Palette.Accent, fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { korean = !korean }.padding(vertical = 6.dp),
            )
        }
    }
}

@Composable
fun EmptyMessage(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
        Text(text, color = Palette.TextDim, textAlign = TextAlign.Center, fontSize = 15.sp)
    }
}
