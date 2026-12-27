package kr.lyricplayer.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import kr.lyricplayer.data.EqPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class LookTest {

    private fun check(name: String, c: AppColors) {
        for ((where, bg) in listOf("위" to c.bg, "아래" to c.bgDeep, "칸" to c.surface)) {
            assertTrue("$name $where 본문 ${contrast(c.text, bg)}", contrast(c.text, bg) >= 4.5f)
            assertTrue("$name $where 흐린 글 ${contrast(c.textDim, bg)}", contrast(c.textDim, bg) >= 4.4f)
            assertTrue("$name $where 강조 ${contrast(c.accent, bg)}", contrast(c.accent, bg) >= 2.95f)
        }
        assertTrue("$name 버튼 글", contrast(c.onFill, c.fill) >= 3.8f)
    }

    /** 어떤 배경 · 강조색 · 노래 색을 골라도 글씨가 읽힌다 */
    @Test fun everyCombinationIsReadable() {
        val tones = (0 until 14).map { CoverArt.tone(CoverArt.spec(it, 0, "가")) } + SongTone.NEUTRAL + SongTone(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt()) + SongTone(0xFF000000.toInt(), 0xFF000000.toInt())
        for (b in Backdrop.entries) for (a in Accent.entries) for (t in tones) {
            val l = Look(backdrop = b, accent = a)
            check("${b.label}/${a.label}/${Color(t.main).hex()}", l.colors(t))
            check("재생 ${b.label}/${a.label}/${Color(t.main).hex()}", l.playerColors(t))
        }
        // 직접 고른 색: 색상 · 진하기 · 밝기 전 범위
        for (h in 0..330 step 30) for (s in 0..4) for (v in 0..5) {
            val c = Color.hsv(h.toFloat(), s / 4f, v / 5f)
            check("직접 ${c.hex()}", Look(backdrop = Backdrop.CUSTOM, customColor = android.graphics.Color.rgb((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt())).colors(SongTone.NEUTRAL))
        }
    }

    @Test fun coversAreStableAndVaried() {
        val a = CoverArt.spec("10CM - 너에게 닿기를 [가사/Lyrics]", null)
        val again = CoverArt.spec("10CM - 너에게 닿기를", "10CM")
        assertEquals(a.pattern, again.pattern)                       // 제목 군더더기가 달라도 같은 그림
        assertTrue(a.palette.contentEquals(again.palette))
        val other = CoverArt.spec("10CM - 폰서트", null)
        assertTrue(a.palette.contentEquals(other.palette))           // 같은 가수는 같은 색
        val kinds = (1..150).map { CoverArt.spec("가수$it - 노래$it", null) }.map { it.pattern to it.palette[0] }.toSet().size
        assertTrue("서로 다른 커버 $kinds", kinds > 85)
        for (p in 0 until CoverArt.PATTERNS) assertNotEquals(0, CoverArt.bitmap(CoverArt.spec(p, p, "가"), 64).getPixel(32, 32))
    }

    @Test fun toneFromPicture() {
        val b = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        for (y in 0 until 64) for (x in 0 until 64) b.setPixel(x, y, if (x < 44) 0xFF2060C0.toInt() else 0xFFF0A020.toInt())
        val t = SongTone.of(b)
        assertTrue(Color(t.main).blue > Color(t.main).red); assertTrue(Color(t.pop).red > Color(t.pop).blue)
        b.eraseColor(0xFF808080.toInt()); SongTone.of(b)             // 흑백 그림도 죽지 않는다
    }

    @Test fun presetsFitAnyDevice() {
        val five = listOf(60, 230, 910, 3600, 14000)
        for (p in EqPreset.entries) {
            for (f in listOf(five, listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000), listOf(20, 22000))) {
                val l = p.levels(f, -600, 600)
                assertEquals(f.size, l.size); assertTrue(l.all { it in -600..600 })
            }
        }
        assertTrue(EqPreset.FLAT.levels(five, -1500, 1500).all { it == 0 })
        assertTrue(EqPreset.BASS.levels(five, -1500, 1500).let { it.first() > 400 && it.last() == 0 })
        assertEquals(400, EqPreset.TREBLE.levels(listOf(4000), -1500, 1500)[0])
    }
}
