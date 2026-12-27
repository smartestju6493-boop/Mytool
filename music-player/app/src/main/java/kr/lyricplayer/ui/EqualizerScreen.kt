package kr.lyricplayer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kr.lyricplayer.data.EqPreset
import kotlin.math.roundToInt

@Composable
fun EqualizerScreen(vm: MusicViewModel, onBack: () -> Unit) {
    val eq by vm.eq.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadEq() }
    BackHandler(onBack = onBack)

    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Palette.Bg, Palette.BgDeep))).blockTouches().windowInsetsPadding(WindowInsets.systemBars)) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 18.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "뒤로", tint = Palette.Text) }
            Text("이퀄라이저", color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (eq.ok) Switch(
                checked = eq.enabled, onCheckedChange = { on -> vm.changeEq(turnOn = false) { it.copy(enabled = on) } }, colors = appSwitchColors(),
                modifier = Modifier.semantics { contentDescription = "이퀄라이저 켜기" },
            )
        }
        if (!eq.ok) {
            EmptyMessage("이 폰에서는 이퀄라이저를 쓸 수 없거나 아직 준비 중입니다.\n노래를 한 번 재생한 뒤 다시 열어 주세요.")
            return
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            val chips = rememberLazyListState(((eq.preset?.ordinal ?: 0) - 1).coerceAtLeast(0))
            LazyRow(state = chips, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (eq.preset == null) item(key = "own") { EqChip("직접 조절", true) {} }
                items(EqPreset.entries, key = { it.name }) { p -> EqChip(p.label, eq.preset == p) { vm.setEqPreset(p) } }
            }
            LaunchedEffect(eq.preset == null) { if (eq.preset == null) chips.animateScrollToItem(0) }
            Bands(eq) { band, level ->
                vm.changeEq { s -> s.copy(preset = null, levels = s.levels.mapIndexed { i, v -> if (i == band) level else v }) }
            }
            Spacer(Modifier.height(18.dp))
            if (eq.hasBass) Knob("저음 강조", "둥둥거리는 낮은 소리를 키웁니다", eq.bass, eq.enabled) { v -> vm.changeEq { it.copy(bass = v) } }
            if (eq.hasSurround) Knob("입체감", "이어폰에서 소리가 넓게 퍼집니다", eq.surround, eq.enabled) { v -> vm.changeEq { it.copy(surround = v) } }
            if (eq.hasLoud) Knob("음량 키우기", "작게 녹음된 노래에 쓰세요. 많이 키우면 갈라져요", eq.loud, eq.enabled) { v -> vm.changeEq { it.copy(loud = v) } }
            Text(
                "처음 상태로 되돌리기", color = Palette.TextDim, fontSize = 15.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp).clip(RoundedCornerShape(12.dp))
                    .clickable { vm.changeEq(turnOn = false) { it.copy(preset = EqPreset.FLAT, levels = it.levels.map { 0 }, bass = 0, surround = 0, loud = 0) } }
                    .padding(12.dp),
            )
        }
    }
}

@Composable
private fun EqChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label, fontSize = 15.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        color = if (selected) Palette.OnFill else Palette.Text,
        modifier = Modifier.clip(CircleShape).background(if (selected) Palette.Fill else Palette.Surface).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

private fun hzLabel(hz: Int) = if (hz >= 1000) "%.1f".format(hz / 1000f).removeSuffix(".0") + "k" else "$hz"

/** 대역별 막대. 칸 어디를 누르거나 끌어도 그 높이로 맞춰지고, 가운데 근처에서는 0 에 붙는다 */
@Composable
private fun Bands(eq: EqState, onChange: (Int, Int) -> Unit) {
    val range = (eq.max - eq.min).toFloat().coerceAtLeast(1f)
    val shown = eq.levels.mapIndexed { i, v -> animateFloatAsState((v - eq.min) / range, spring(dampingRatio = 0.8f, stiffness = 500f), label = "band$i") }
    val line = if (eq.enabled) Palette.Accent else Palette.TextFaint
    val grid = Palette.Text.copy(alpha = 0.10f)
    val knob = Palette.Text
    val change by rememberUpdatedState(onChange)
    val levels by rememberUpdatedState(eq.levels)

    Column(Modifier.padding(horizontal = 18.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Palette.Surface).padding(vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth()) {
            eq.levels.forEach { v ->
                Text(
                    (v / 100f).roundToInt().let { if (it > 0) "+$it" else "$it" }, color = if (eq.enabled) Palette.Text else Palette.TextDim,
                    fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(230.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val n = shown.size.coerceAtLeast(1)
                val pad = 18.dp.toPx()
                val h = size.height - 2 * pad
                val cw = size.width / n
                val pts = shown.mapIndexed { i, s -> Offset(cw * (i + 0.5f), pad + h * (1f - s.value)) }
                drawLine(grid, Offset(0f, pad + h / 2), Offset(size.width, pad + h / 2), 1.dp.toPx())
                pts.forEach { drawLine(grid, Offset(it.x, pad), Offset(it.x, pad + h), 3.dp.toPx(), StrokeCap.Round) }
                if (pts.isEmpty()) return@Canvas
                val curve = Path().apply {
                    moveTo(0f, pts[0].y)
                    lineTo(pts[0].x, pts[0].y)
                    for (i in 0 until pts.size - 1) {
                        val a = pts[i]
                        val b = pts[i + 1]
                        val mx = (a.x + b.x) / 2
                        cubicTo(mx, a.y, mx, b.y, b.x, b.y)
                    }
                    lineTo(size.width, pts.last().y)
                }
                val fill = Path().apply { addPath(curve); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
                drawPath(fill, Brush.verticalGradient(listOf(line.copy(alpha = 0.34f), line.copy(alpha = 0f))))
                drawPath(curve, line, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
                pts.forEach { drawCircle(line, 11.dp.toPx(), it); drawCircle(knob, 5.dp.toPx(), it) }
            }
            Row(Modifier.fillMaxSize()) {
                eq.levels.indices.forEach { i ->
                    Box(
                        Modifier.weight(1f).fillMaxSize()
                            .semantics {
                                contentDescription = "${hzLabel(eq.freqsHz.getOrElse(i) { 0 })}헤르츠"
                                progressBarRangeInfo = ProgressBarRangeInfo(levels.getOrElse(i) { 0 }.toFloat(), eq.min.toFloat()..eq.max.toFloat())
                                setProgress { change(i, it.toInt()); true }
                            }
                            .pointerInput(i, eq.min, eq.max) {
                                val pad = 18.dp.toPx()
                                fun set(y: Float) {
                                    val f = 1f - ((y - pad) / (size.height - 2 * pad)).coerceIn(0f, 1f)
                                    var v = ((eq.min + f * range) / 50f).roundToInt() * 50
                                    if (v in -100..100) v = 0
                                    if (levels.getOrNull(i) != v) change(i, v)
                                }
                                awaitEachGesture {
                                    val down = awaitFirstDown()
                                    down.consume(); set(down.position.y)
                                    while (true) {
                                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                        if (!c.pressed) break
                                        c.consume(); set(c.position.y)
                                    }
                                }
                            },
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            eq.freqsHz.forEach { Text(hzLabel(it), color = Palette.TextDim, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f)) }
        }
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("낮은 소리", color = Palette.TextFaint, fontSize = 12.sp)
            Text("높은 소리", color = Palette.TextFaint, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Knob(title: String, desc: String, value: Int, on: Boolean, onChange: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Palette.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(if (value == 0) "끔" else "$value", color = if (value > 0 && on) Palette.Accent else Palette.TextDim, fontSize = 15.sp)
        }
        Text(desc, color = Palette.TextDim, fontSize = 13.sp)
        Slider(
            value = value.toFloat(), onValueChange = { onChange((it / 5).roundToInt() * 5) }, valueRange = 0f..100f,
            colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent, inactiveTrackColor = Palette.SurfaceHigh),
            modifier = Modifier.semantics { contentDescription = title },
        )
    }
}
