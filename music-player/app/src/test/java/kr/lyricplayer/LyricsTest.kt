package kr.lyricplayer

import kr.lyricplayer.data.Hangul
import kr.lyricplayer.lyrics.EmbeddedLyrics
import kr.lyricplayer.lyrics.Lrc
import kr.lyricplayer.lyrics.LrcLib
import kr.lyricplayer.lyrics.TitleParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

class LyricsTest {

    private fun res(name: String): File = File(javaClass.classLoader!!.getResource(name)!!.toURI())
    private fun embedded(name: String) = RandomAccessFile(res(name), "r").channel.use { EmbeddedLyrics.read(it) }

    // ── LRC

    @Test fun lrcParseAndGroup() {
        val l = Lrc.parse("[ti:곡]\n[00:01.00]a\n[00:02.5]b\n[00:02.50]B\n[00:03.123]c\n[01:00]d\n[00:04.00]\n")
        assertEquals(listOf(1000L, 2500L, 3123L, 4000L, 60000L), l.map { it.timeMs })
        assertEquals("b\nB", l[1].text)
        assertEquals("", l[3].text)
    }

    @Test fun lrcOffsetAndMultiStamp() {
        val l = Lrc.parse("[offset:500]\n[00:10.00][00:20.00]후렴")
        assertEquals(listOf(9500L, 19500L), l.map { it.timeMs })
    }

    @Test fun lrcWordTimestampsStripped() {
        val l = Lrc.parse("[00:01.00]<00:01.00>안녕 <00:01.50>하세요")
        assertEquals("안녕 하세요", l[0].text)
    }

    @Test fun currentIndex() {
        val l = Lrc.parse("[00:01.00]a\n[00:02.00]b\n[00:03.00]c")
        assertEquals(-1, Lrc.currentIndex(l, 500))
        assertEquals(0, Lrc.currentIndex(l, 1000))
        assertEquals(1, Lrc.currentIndex(l, 2999))
        assertEquals(2, Lrc.currentIndex(l, 99999))
        assertEquals(0, Lrc.currentIndex(l, 2400, offsetMs = 500)) // 가사를 0.5초 늦게
    }

    @Test fun plainVsSynced() {
        assertFalse(Lrc.fromText("[ti:곡]\n그냥 가사\n둘째", "x").synced)
        assertEquals("그냥 가사\n둘째", Lrc.fromText("[ti:곡]\n그냥 가사\n둘째", "x").plain)
        assertTrue(Lrc.fromText("[00:01.00]a\n[00:02.00]b", "x").synced)
    }

    @Test fun formatRoundTrip() {
        val l = Lrc.parse("[00:01.00]a\n[00:02.50]b\n[00:02.50]B")
        assertEquals(l, Lrc.parse(Lrc.format(l)))
    }

    // ── 제목 정리

    @Test fun titleGuess() {
        fun g(t: String) = TitleParser.guess(t).let { it.artist to it.track }
        assertEquals("10CM" to "너에게 닿기를", g("10CM - 너에게 닿기를 [가사/Lyrics]"))
        assertEquals("10CM" to "폰서트", g("10CM_-_폰서트_[가사Lyrics](Audio)"))
        assertEquals("배치기" to "두 마리", g("[그냥자막] 배치기 - 두 마리 [두 마리]"))
        assertEquals("안예은" to "낮에 뜨는 달", g("[최초 공개] 안예은 - 낮에 뜨는 달 M/V"))
        assertEquals("Chinozo" to "グッバイ宣言", g("Chinozo 'グッバイ宣言' feat.FloweR"))
        assertEquals("이무진" to "깊은 밤을 날아서", g("이무진 - 깊은 밤을 날아서(FEAT 아이브 리즈)"))
        assertEquals("IU(아이유)" to "Blueming(블루밍)", g("[MV] IU(아이유) _ Blueming(블루밍)"))
        assertEquals(null to "50년 뒤의 미래에도 내가 있을거야", g("50년 뒤의 미래에도 내가 있을거야❄️ (가사)"))
    }

    @Test fun titleWithArtistTag() {
        val g = TitleParser.guess("밤편지", "아이유")
        assertEquals("아이유", g.artist); assertEquals("밤편지", g.track)
        val g2 = TitleParser.guess("아이유 - 밤편지 (Live)", "IU")
        assertEquals("IU", g2.artist); assertEquals("밤편지", g2.track)
        val g3 = TitleParser.guess("10CM - 너에게 닿기를", "<unknown>")
        assertEquals("10CM", g3.artist)
    }

    @Test fun variants() {
        assertEquals(listOf("NewJeans (뉴진스)", "NewJeans", "뉴진스"), TitleParser.variants("NewJeans (뉴진스)"))
    }

    // ── LRCLIB 고르기

    private fun rec(id: Long, t: String, a: String, d: Double, synced: Boolean = true) =
        LrcLib.Record(id, t, a, "", d, false, "plain", if (synced) "[00:01.00]x\n[00:02.00]y" else null)

    @Test fun pickPrefersMatchingDurationAndSynced() {
        val list = listOf(
            rec(1, "Ditto (250 Remix)", "NewJeans", 200.0),
            rec(2, "Ditto", "NewJeans", 186.0, synced = false),
            rec(3, "Ditto", "NewJeans", 185.0),
        )
        assertEquals(3L, LrcLib.pick(list, "NewJeans (뉴진스)", "Ditto", 186.0)?.id)
        assertNull(LrcLib.pick(listOf(rec(9, "다른 노래", "다른 가수", 186.0)), "NewJeans", "Ditto", 186.0))
        // 가수 이름이 다른 글자(IU / 아이유)여도 곡명과 길이가 맞으면 고른다
        assertEquals(5L, LrcLib.pick(listOf(rec(5, "밤편지", "IU", 253.0)), "아이유", "밤편지", 254.0)?.id)
    }

    // ── 파일 내장 가사

    @Test fun id3v23UsltLrcFromExtractor() {
        val l = embedded("id3v23_sylt.mp3")
        assertNotNull(l); l!!
        assertTrue(l.synced)
        assertEquals(listOf(12000L, 15500L), l.lines.map { it.timeMs })
        assertEquals("작은 불을 켜고", l.lines[0].text)
    }

    @Test fun id3v24Utf8() {
        val l = embedded("v24.mp3")!!
        assertTrue(l.synced)
        assertEquals("둘째 줄\nSecond line", l.lines[1].text)
    }

    @Test fun id3PlainUtf16() {
        val l = embedded("plain.mp3")!!
        assertFalse(l.synced)
        assertEquals("그냥 가사\n둘째 줄", l.plain)
    }

    @Test fun id3Encoding0Cp949() {
        val l = embedded("cp949.mp3")!!
        assertTrue(l.synced)
        assertEquals("한글 가사", l.lines[0].text)
    }

    @Test fun mp4Lyrics() {
        val l = embedded("mp4_lyr.m4a")!!
        assertTrue(l.synced)
        assertEquals("골목길을 지나서", l.lines[1].text)
    }

    @Test fun flacLyrics() {
        val l = embedded("t.flac")!!
        assertEquals("플락 가사", l.lines[0].text)
    }

    @Test fun naturalTitleSort() {
        val list = listOf("[그냥자막] 배치기", "140", "아이유 - 밤편지", "50년 뒤의", "10CM - 너에게", "Chinozo", "10CM_-_폰서트", "가나다")
        val sorted = list.sortedWith(kr.lyricplayer.data.TitleComparator())
        assertEquals(listOf("10CM - 너에게", "10CM_-_폰서트", "50년 뒤의", "140", "[그냥자막] 배치기"), sorted.take(5))
        assertTrue(sorted.indexOf("가나다") < sorted.indexOf("아이유 - 밤편지"))
    }

    // ── 초성

    @Test fun hangul() {
        assertEquals("ㄴㅇㄱㄷㄱㄹ", Hangul.chosungString("너에게 닿기를"))
        assertEquals("ㄱ", Hangul.sectionOf("까치"))
        assertEquals("A", Hangul.sectionOf("abc"))
        assertEquals("#", Hangul.sectionOf("[그냥자막]"))
        assertTrue(Hangul.isChosungQuery("ㄴㅇㄱ"))
    }
}
