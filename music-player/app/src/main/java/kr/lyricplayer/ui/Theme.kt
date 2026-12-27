package kr.lyricplayer.ui

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import kr.lyricplayer.R

// ───────────────────────── 고를 수 있는 것들

/** 배경. top → bottom 으로 은은하게 이어진다 */
enum class Backdrop(val label: String, val top: Long, val bottom: Long) {
    SONG("노래 색", 0xFF3A4570, 0xFF161A30),
    NAVY("밤바다", 0xFF262A4D, 0xFF15172E),
    BLACK("칠흑", 0xFF000000, 0xFF000000),
    INK("먹색", 0xFF2B2D33, 0xFF17181C),
    PLUM("자두", 0xFF46203F, 0xFF1E0D1D),
    FOREST("숲", 0xFF17402F, 0xFF0A1D16),
    BRICK("벽돌", 0xFF5A2420, 0xFF260E0C),
    LAKE("호수", 0xFF124353, 0xFF081E27),
    CLOUD("구름", 0xFFF5F6F9, 0xFFE4E7EE),
    BLOSSOM("벚꽃", 0xFFFDEDF2, 0xFFF6D9E3),
    MINT("민트", 0xFFE6F6EF, 0xFFCDE9DD),
    SKY("하늘", 0xFFE7F2FD, 0xFFCBE1F7),
    CUSTOM("직접", 0xFF44366B, 0xFF1C1530),
}

enum class Accent(val label: String, val color: Long) {
    MARIGOLD("금잔화", 0xFFF2B22E),
    CORAL("산호", 0xFFFF6F59),
    PINK("분홍", 0xFFFF7EB6),
    LAVENDER("라벤더", 0xFFB79CFF),
    SKY("하늘", 0xFF5BC0FF),
    MINT("민트", 0xFF3FDDB0),
    LIME("연두", 0xFFB9E34B),
    SONG("노래 색", 0xFFF2B22E),
}

/** scale: 글꼴마다 다른 실제 크기를 비슷하게 맞추는 값 */
enum class AppFont(val label: String, val note: String, val scale: Float, private vararg val files: Pair<Int, FontWeight>) {
    PRETENDARD("프리텐다드", "깔끔하고 또렷한 고딕", 1f, R.font.pretendard to FontWeight.Normal, R.font.pretendard_bold to FontWeight.Bold),
    DODUM("고운돋움", "부드러운 고딕", 1f, R.font.gowun_dodum to FontWeight.Normal),
    BATANG("고운바탕", "책 같은 명조", 1f, R.font.gowun_batang to FontWeight.Normal, R.font.gowun_batang_bold to FontWeight.Bold),
    JUA("주아", "동글동글한 글씨", 1.05f, R.font.jua to FontWeight.Normal),
    DOHYEON("도현", "각진 간판 글씨", 1.08f, R.font.do_hyeon to FontWeight.Normal),
    GAEGU("개구", "연필로 쓴 손글씨", 1.14f, R.font.gaegu to FontWeight.Normal, R.font.gaegu_bold to FontWeight.Bold),
    SYSTEM("폰 글꼴", "폰 설정에서 고른 글꼴", 1f);

    val family: FontFamily by lazy {
        if (files.isEmpty()) FontFamily.Default else FontFamily(files.map { (id, w) -> Font(id, w) })
    }
}

enum class ArtShape(val label: String) { FULL("꽉 찬 그림"), CARD("카드"), VINYL("LP판") }

/** 꾸미기 설정 모음 */
@Immutable
data class Look(
    val backdrop: Backdrop = Backdrop.NAVY,
    val customColor: Int = 0xFF44366B.toInt(),
    val accent: Accent = Accent.MARIGOLD,
    val font: AppFont = AppFont.PRETENDARD,
    val artShape: ArtShape = ArtShape.FULL,
    /** 재생 화면과 아래 재생 막대를 노래 색으로 */
    val songColors: Boolean = true,
)

// ───────────────────────── 색 계산

@Immutable
data class AppColors(
    val bg: Color, val bgDeep: Color, val surface: Color, val surfaceHigh: Color, val divider: Color,
    val accent: Color, val fill: Color, val onFill: Color, val text: Color, val textDim: Color, val textFaint: Color, val dark: Boolean,
)

fun contrast(a: Color, b: Color): Float {
    val x = a.luminance() + 0.05f
    val y = b.luminance() + 0.05f
    return if (x > y) x / y else y / x
}

/** from 을 to 쪽으로 옮기며, 두 배경 모두에서 대비가 min 이상이 되는 첫 색 */
private fun readable(from: Color, to: Color, min: Float, on: List<Color>): Color {
    var t = 0f
    while (t < 1f) {
        val c = lerp(from, to, t)
        if (on.all { contrast(c, it) >= min }) return c
        t += 0.04f
    }
    return to
}

/** 배경 두 색과 강조색만으로 나머지 색을 모두 만든다. 어떤 배경에서도 글씨가 읽히도록 대비를 지킨다. */
fun deriveColors(top: Color, bottom: Color, accent: Color): AppColors {
    val dark = contrast(top, Color.White) >= contrast(top, Color.Black)
    val ink = if (dark) lerp(Color.White, top, 0.04f) else lerp(Color.Black, top, 0.10f)
    // 칸 색은 글자색 쪽으로 살짝. 배경이 어중간한 밝기라 대비에 여유가 없으면 반대쪽으로 보낸다
    val roomy = contrast(top, if (dark) Color.White else Color.Black) > 8f
    val toward = if (roomy) ink else if (dark) Color.Black else Color.White
    val surface = lerp(top, toward, if (dark) 0.08f else if (roomy) 0.05f else 0.16f)
    val high = lerp(top, toward, if (dark) 0.15f else if (roomy) 0.10f else 0.30f)
    val acc = readable(accent, if (dark) Color.White else Color.Black, 3f, listOf(top, bottom, surface))
    // 글자 · 선은 대비를 맞춘 색(acc), 버튼처럼 면을 채우는 곳은 고른 색 그대로. 배경에 묻힐 만큼 비슷할 때만 조금 옮긴다
    val fill = readable(accent, if (dark) Color.White else Color.Black, 1.35f, listOf(top, bottom, surface))
    return AppColors(
        bg = top, bgDeep = bottom, surface = surface, surfaceHigh = high, divider = lerp(top, ink, 0.16f),
        accent = acc, fill = fill, onFill = if (contrast(fill, Color(0xFF17181C)) >= 4.5f) Color(0xFF17181C) else Color.White,
        text = readable(ink, if (dark) Color.White else Color.Black, 7f, listOf(top, bottom, surface)),
        textDim = readable(lerp(top, ink, 0.62f), if (dark) Color.White else Color.Black, 4.5f, listOf(top, bottom, surface)),
        textFaint = readable(lerp(top, ink, 0.42f), ink, 3f, listOf(top, bottom)),
        dark = dark,
    )
}

/** 곡 색으로 물든 배경. 어두운 배경을 쓰는 중이면 진하게, 밝은 배경이면 연하게 */
fun songBackdrop(tone: SongTone, dark: Boolean): Pair<Color, Color> {
    val hsv = FloatArray(3)
    val c = Color(tone.main)
    SongTone.rgbToHsv(c.red, c.green, c.blue, hsv)
    val s = hsv[1]
    return if (dark) {
        Color.hsv(hsv[0], (s * 0.95f).coerceAtMost(0.72f), 0.40f) to Color.hsv(hsv[0], (s * 0.95f).coerceAtMost(0.72f), 0.14f)
    } else {
        Color.hsv(hsv[0], (s * 0.16f).coerceAtMost(0.12f), 0.985f) to Color.hsv(hsv[0], (s * 0.26f).coerceAtMost(0.19f), 0.94f)
    }
}

/** 직접 고른 색의 아래쪽 색: 글자색에서 멀어지는 쪽으로 이어 준다 */
private fun lowerEnd(c: Color): Color =
    if (contrast(c, Color.White) >= contrast(c, Color.Black)) lerp(c, Color.Black, 0.5f) else lerp(c, Color.White, 0.3f)

/** 목록·설정 화면의 색 */
fun Look.colors(tone: SongTone): AppColors {
    val acc = if (accent == Accent.SONG) Color(tone.pop) else Color(accent.color)
    val (a, b) = when (backdrop) {
        Backdrop.SONG -> songBackdrop(tone, true)
        Backdrop.CUSTOM -> Color(customColor).let { it to lowerEnd(it) }
        else -> Color(backdrop.top) to Color(backdrop.bottom)
    }
    return deriveColors(a, b, acc)
}

/** 재생 화면의 색 */
fun Look.playerColors(tone: SongTone): AppColors {
    if (!songColors) return colors(tone)
    val (a, b) = songBackdrop(tone, colors(tone).dark)
    return deriveColors(a, b, if (accent == Accent.SONG) Color(tone.pop) else Color(accent.color))
}

// ───────────────────────── 화면에서 쓰기

private val LocalColors = compositionLocalOf { Look().colors(SongTone.NEUTRAL) }
val LocalLook = staticCompositionLocalOf { Look() }

object Palette {
    val colors: AppColors @Composable @ReadOnlyComposable get() = LocalColors.current
    val Bg: Color @Composable @ReadOnlyComposable get() = LocalColors.current.bg
    val BgDeep: Color @Composable @ReadOnlyComposable get() = LocalColors.current.bgDeep
    val Surface: Color @Composable @ReadOnlyComposable get() = LocalColors.current.surface
    val SurfaceHigh: Color @Composable @ReadOnlyComposable get() = LocalColors.current.surfaceHigh
    val Divider: Color @Composable @ReadOnlyComposable get() = LocalColors.current.divider
    val Accent: Color @Composable @ReadOnlyComposable get() = LocalColors.current.accent
    /** 버튼 · 고른 칸처럼 강조색으로 채우는 면과 그 위 글자 */
    val Fill: Color @Composable @ReadOnlyComposable get() = LocalColors.current.fill
    val OnFill: Color @Composable @ReadOnlyComposable get() = LocalColors.current.onFill
    val Text: Color @Composable @ReadOnlyComposable get() = LocalColors.current.text
    val TextDim: Color @Composable @ReadOnlyComposable get() = LocalColors.current.textDim
    val TextFaint: Color @Composable @ReadOnlyComposable get() = LocalColors.current.textFaint
}

private fun typography(f: FontFamily): Typography {
    val d = Typography()
    fun TextStyle.f() = copy(fontFamily = f)
    return Typography(
        d.displayLarge.f(), d.displayMedium.f(), d.displaySmall.f(), d.headlineLarge.f(), d.headlineMedium.f(), d.headlineSmall.f(),
        d.titleLarge.f(), d.titleMedium.f(), d.titleSmall.f(), d.bodyLarge.f(), d.bodyMedium.f(), d.bodySmall.f(),
        d.labelLarge.f(), d.labelMedium.f(), d.labelSmall.f(),
    )
}

/** 이 안쪽 화면을 [colors] 색으로 칠한다 (재생 화면은 곡 색, 목록은 고른 배경색) */
@Composable
fun ProvideColors(colors: AppColors, look: Look = LocalLook.current, content: @Composable () -> Unit) {
    val scheme = remember(colors) {
        (if (colors.dark) darkColorScheme() else lightColorScheme()).copy(
            primary = colors.accent, onPrimary = if (contrast(colors.accent, Color(0xFF17181C)) >= 4.5f) Color(0xFF17181C) else Color.White, secondary = colors.fill, onSecondary = colors.onFill,
            background = colors.bg, onBackground = colors.text, surface = colors.bg, onSurface = colors.text,
            surfaceVariant = colors.surface, onSurfaceVariant = colors.textDim,
            surfaceContainer = colors.surfaceHigh, surfaceContainerHigh = colors.surfaceHigh, surfaceContainerHighest = colors.surfaceHigh,
            surfaceContainerLow = colors.surface, outline = colors.textDim, outlineVariant = colors.textFaint,
        )
    }
    val type = remember(look.font) { typography(look.font.family) }
    CompositionLocalProvider(LocalColors provides colors, LocalLook provides look) {
        MaterialTheme(colorScheme = scheme, typography = type, content = content)
    }
}

@Composable
fun LyricPlayerTheme(look: Look = Look(), tone: SongTone = SongTone.NEUTRAL, content: @Composable () -> Unit) {
    val d = LocalDensity.current
    val density = remember(d, look.font) { Density(d.density, d.fontScale * look.font.scale) }
    CompositionLocalProvider(LocalDensity provides density) {
        ProvideColors(remember(look, tone) { look.colors(tone) }, look, content)
    }
}

/** 상태 표시줄 아이콘을 배경에 맞춰 밝게/어둡게 */
@Composable
fun SystemBarIcons(dark: Boolean) {
    val view = LocalView.current
    SideEffect {
        val w = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(w, view).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
    }
}

@Composable
fun appSwitchColors() = SwitchDefaults.colors(
    checkedTrackColor = Palette.Fill, checkedThumbColor = Palette.OnFill,
    uncheckedTrackColor = Palette.Surface, uncheckedThumbColor = Palette.TextDim, uncheckedBorderColor = Palette.TextFaint,
)

internal fun Color.hex() = "#%06X".format(toArgb() and 0xFFFFFF)
