package kr.lyricplayer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private val RAINBOW = listOf(0xFFFF6F59, 0xFFF2B22E, 0xFF52C98B, 0xFF4BA8E8, 0xFF9C7BE8, 0xFFFF7EB6, 0xFFFF6F59).map { Color(it) }

/** 배경 · 강조색 · 글자체 · 앨범 그림 모양. 고르는 즉시 앱 전체가 바뀐다 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DecorateScreen(vm: MusicViewModel, onBack: () -> Unit) {
    val look by vm.look.collectAsStateWithLifecycle()
    fun set(change: (Look) -> Look) = vm.setLook(change(look))

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "뒤로", tint = Palette.Text) }
            Text("화면 꾸미기", color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
            Heading("배경")
            SwatchGrid(Backdrop.entries) { b, cell ->
                    val brush = when (b) {
                        Backdrop.SONG -> Brush.sweepGradient(RAINBOW)
                        Backdrop.CUSTOM -> Brush.verticalGradient(listOf(Color(look.customColor), Color(look.customColor)))
                        else -> Brush.verticalGradient(listOf(Color(b.top), Color(b.bottom)))
                    }
                    Swatch(b.label, brush, look.backdrop == b, 52, cell) { set { it.copy(backdrop = b) } }
            }
            if (look.backdrop == Backdrop.SONG) Note("재생 중인 노래의 커버 색을 앱 전체가 따라갑니다.")
            if (look.backdrop == Backdrop.CUSTOM) ColorPicker(look.customColor) { c -> set { it.copy(customColor = c) } }

            Heading("강조색")
            SwatchGrid(Accent.entries) { a, cell ->
                    val brush = if (a == Accent.SONG) Brush.sweepGradient(RAINBOW) else Brush.verticalGradient(listOf(Color(a.color), Color(a.color)))
                    Swatch(a.label, brush, look.accent == a, 42, cell) { set { it.copy(accent = a) } }
            }

            Heading("글자체")
            AppFont.entries.forEach { f ->
                val sel = look.font == f
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(18.dp))
                        .background(if (sel) Palette.SurfaceHigh else Palette.Surface)
                        .clickable { set { it.copy(font = f) } }.semantics { selected = sel }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        // 이미 앱 전체에 걸린 글꼴 크기 보정을 풀고, 이 글꼴의 보정을 건다
                        val k = f.scale / look.font.scale
                        Text("${f.label}  밤하늘을 날아서", fontFamily = f.family, color = if (sel) Palette.Accent else Palette.Text, fontSize = (18 * k).sp, maxLines = 1)
                        Text(f.note, color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                    if (sel) Icon(Icons.Rounded.Check, null, tint = Palette.Accent)
                }
            }

            Heading("재생 화면의 앨범 그림")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ArtShape.entries.forEach { a ->
                    val sel = look.artShape == a
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(if (sel) Palette.SurfaceHigh else Palette.Surface)
                            .clickable { set { it.copy(artShape = a) } }.semantics { selected = sel }.padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        ShapeSketch(a, Modifier.width(52.dp).height(84.dp))
                        Text(a.label, color = if (sel) Palette.Accent else Palette.Text, fontSize = 14.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp).clip(RoundedCornerShape(16.dp)).clickable { set { it.copy(songColors = !it.songColors) } }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("재생 화면을 노래 색으로", color = Palette.Text, fontSize = 16.sp)
                    Text("커버에서 색을 뽑아 노래마다 배경이 바뀝니다", color = Palette.TextDim, fontSize = 13.sp)
                }
                Switch(checked = look.songColors, onCheckedChange = { on -> set { it.copy(songColors = on) } }, colors = appSwitchColors())
            }
            Text(
                "처음 모습으로 되돌리기", color = Palette.TextDim, fontSize = 15.sp,
                modifier = Modifier.padding(top = 12.dp, bottom = 40.dp).clip(RoundedCornerShape(12.dp)).clickable { vm.setLook(Look()) }.padding(vertical = 10.dp, horizontal = 4.dp),
            )
        }
    }
}

/** 한 줄을 고르게 나눠 채우는 색 고르기 칸. 폰 폭이면 5칸, 넓은 화면이면 더 많이 */
@Composable
private fun <T> SwatchGrid(items: List<T>, cell: @Composable (T, Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth.value / 62f).toInt().coerceIn(4, 9)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { cell(it, Modifier.weight(1f)) }
                    if (row.size < columns) Spacer(Modifier.weight((columns - row.size).toFloat()))
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, color = Palette.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 24.dp, bottom = 12.dp))
}

@Composable
private fun Note(text: String) {
    Text(text, color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
}

@Composable
private fun Swatch(label: String, brush: Brush, sel: Boolean, size: Int, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).semantics { selected = sel; contentDescription = label }.padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size((size + 10).dp).border(if (sel) 3.dp else 0.dp, if (sel) Palette.Accent else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
            Box(Modifier.size(size.dp).clip(CircleShape).background(brush).border(1.dp, Palette.TextFaint.copy(alpha = 0.6f), CircleShape))
        }
        Text(label, color = if (sel) Palette.Text else Palette.TextDim, fontSize = 13.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, maxLines = 1, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
    }
}

/** 색상 · 진하기 · 밝기 막대로 배경색 직접 만들기 */
@Composable
private fun ColorPicker(color: Int, onChange: (Int) -> Unit) {
    val start = remember {
        FloatArray(3).also { val c = Color(color); SongTone.rgbToHsv(c.red, c.green, c.blue, it) }
    }
    var h by remember { mutableStateOf(start[0]) }
    var s by remember { mutableStateOf(start[1]) }
    var v by remember { mutableStateOf(start[2]) }
    fun push() = onChange(Color.hsv(h.coerceIn(0f, 359.9f), s, v).toArgb())
    Column(Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(20.dp)).background(Palette.Surface).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Channel("색상", h / 360f, Brush.horizontalGradient((0..6).map { Color.hsv((it * 60f).coerceAtMost(359.9f), 0.8f, 0.95f) })) { h = it * 360f; push() }
        Channel("진하기", s, Brush.horizontalGradient(listOf(Color.hsv(h.coerceAtMost(359.9f), 0f, v.coerceAtLeast(0.3f)), Color.hsv(h.coerceAtMost(359.9f), 1f, v.coerceAtLeast(0.3f))))) { s = it; push() }
        Channel("밝기", v, Brush.horizontalGradient(listOf(Color.Black, Color.hsv(h.coerceAtMost(359.9f), s, 1f)))) { v = it; push() }
    }
}

@Composable
private fun Channel(label: String, value: Float, brush: Brush, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Palette.Text, fontSize = 14.sp, modifier = Modifier.width(56.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(brush))
            Slider(
                value = value, onValueChange = onChange, modifier = Modifier.semantics { contentDescription = label },
                colors = SliderDefaults.colors(thumbColor = Palette.Text, activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent),
            )
        }
    }
}

/** 앨범 그림 모양 세 가지의 작은 그림 */
@Composable
private fun ShapeSketch(shape: ArtShape, modifier: Modifier) {
    val bg = Palette.Bg
    val art = Palette.Fill
    val ink = Palette.TextDim
    Canvas(modifier.clip(RoundedCornerShape(9.dp)).background(bg)) {
        val w = size.width
        when (shape) {
            ArtShape.FULL -> drawRect(Brush.verticalGradient(0f to art, 0.6f to art, 1f to art.copy(alpha = 0f), endY = size.height * 0.62f), size = Size(w, size.height * 0.62f))
            ArtShape.CARD -> drawRoundRect(art, Offset(w * 0.14f, w * 0.22f), Size(w * 0.72f, w * 0.72f), CornerRadius(w * 0.13f))
            ArtShape.VINYL -> {
                val c = Offset(w / 2, w * 0.58f)
                drawCircle(Color(0xFF141416), w * 0.38f, c); drawCircle(ink, w * 0.38f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f))
                drawCircle(art, w * 0.18f, c); drawCircle(Color(0xFF141416), w * 0.03f, c)
            }
        }
        drawRoundRect(ink, Offset(w * 0.14f, size.height * 0.70f), Size(w * 0.5f, w * 0.07f), CornerRadius(w))
        drawRoundRect(ink.copy(alpha = 0.6f), Offset(w * 0.14f, size.height * 0.79f), Size(w * 0.32f, w * 0.05f), CornerRadius(w))
        drawCircle(art, w * 0.09f, Offset(w / 2, size.height * 0.91f))
    }
}
