package kr.lyricplayer

import kr.lyricplayer.lyrics.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

class LyricTimerTest {

    private val model by lazy { SileroVad(File("src/main/assets/vad16k.bin").inputStream()) }

    private fun g(text: String, brk: Boolean = false) = LyricGroup(text, LyricTimer.weight(text), brk)

    // ── 줄 묶기

    @Test fun groupsKorean() {
        val r = LyricTimer.groups("첫 줄입니다\n둘째 줄\n\n셋째 줄")
        assertEquals(listOf("첫 줄입니다", "둘째 줄", "셋째 줄"), r.map { it.text })
        assertEquals(listOf(false, false, true), r.map { it.afterBreak })
    }

    @Test fun groupsBlankBetweenEveryLine() {
        val r = LyricTimer.groups("하나\n\n둘\n\n셋\n\n넷\n\n다섯")
        assertEquals(5, r.size); assertTrue(r.none { it.afterBreak })
    }

    @Test fun groupsJapaneseTriple() {
        val r = LyricTimer.groups("そらをみる\n소라오 미루\n하늘을 봐\n\nうみをみる\n우미오 미루\n바다를 봐\nかぜがふく\n카제가 후쿠\n바람이 불어")
        assertEquals(3, r.size)
        assertEquals("そらをみる\n소라오 미루\n하늘을 봐", r[0].text)
        // 줄마다 빈 줄이 끼어 있어도 같은 묶음
        val r2 = LyricTimer.groups("そらをみる\n\n소라오 미루\n\n하늘을 봐\n\nうみをみる\n\n우미오 미루\n\n바다를 봐\n\nかぜがふく\n\n카제가 후쿠\n\n바람이 불어")
        assertEquals(r.map { it.text }, r2.map { it.text })
    }

    // ── 배치

    @Test fun solvePutsLinesOnVocalsAndSkipsInterlude() {
        // 10~30초 노래, 30~50초 간주, 50~70초 노래
        val v = FloatArray(800) { i -> val t = i / 10f; if ((t in 10f..30f || t in 50f..70f) && t % 5f < 4.4f) 0.95f else 0.02f }
        val groups = List(8) { g("가나다라마바사아") }
        val t = LyricTimer.solve(groups, 80_000, v)
        assertTrue(t.toList().zipWithNext().all { (a, b) -> a < b })
        assertTrue("간주에 줄이 놓임: ${t.toList()}", t.none { it in 31_000..48_500 })
        listOf(10, 15, 20, 25, 50, 55, 60, 65).forEachIndexed { i, s -> assertTrue("$i ${t[i]}", abs(t[i] - s * 1000L) < 1500) }
    }

    @Test fun anchorsAreKeptExactly() {
        val groups = List(10) { g("가나다라마바사") }
        val t = LyricTimer.solve(groups, 100_000, null, mapOf(0 to 20_123L, 5 to 60_456L))
        assertEquals(20_123L, t[0]); assertEquals(60_456L, t[5])
        assertTrue(t.toList().zipWithNext().all { (a, b) -> a < b })
        // 촘촘해서 풀 수 없는 기준점이어도 순서대로 나온다
        val t2 = LyricTimer.solve(groups, 100_000, null, mapOf(0 to 20_000L, 9 to 21_000L))
        assertEquals(20_000L, t2[0]); assertEquals(21_000L, t2[9])
        assertTrue(t2.toList().zipWithNext().all { (a, b) -> a <= b })
    }

    @Test fun addAnchorDropsConflicts() {
        val a = LyricTimer.addAnchor(mapOf(1 to 10_000L, 3 to 30_000L, 7 to 50_000L), 5, 20_000L)
        assertEquals(mapOf(1 to 10_000L, 5 to 20_000L, 7 to 50_000L), a)
    }

    @Test fun shortOrOddInputs() {
        assertEquals(0, LyricTimer.solve(emptyList(), 1000, null).size)
        assertEquals(1, LyricTimer.solve(listOf(g("한 줄")), 1000, FloatArray(0)).size)
        assertEquals(60, LyricTimer.solve(List(60) { g("줄") }, 10_000, null).size) // 줄이 너무 많은 짧은 곡
    }

    // ── 시간 옮기기

    @Test fun transferFromMisheardCaptions() {
        val ref = Lrc.parse("[00:10.00]오늘은 하느를 바라바\n[00:15.00]바다가 노래하고 있어 그리고\n[00:20.00]나는 천천히 걸어가\n[00:30.00]다시 만날 날을 기다려\n[00:35.00]별빛이 내리는 밤")
        val groups = LyricTimer.groups("오늘은 하늘을 바라봐\n바다가 노래하고 있어\n그리고 나는 천천히 걸어가\n다시 만날 날을 기다려\n별빛이 내리는 밤에")
        val r = LyricTimer.transfer(groups, ref, 60_000)!!
        assertTrue("${r.coverage}", r.coverage > 0.8f)
        listOf(10_000L, 15_000L, 18_500L, 30_000L, 35_000L).forEachIndexed { i, e -> assertTrue("$i ${r.times[i]}", abs(r.times[i] - e) < 1500) }
    }

    @Test fun transferRejectsOtherSong() {
        val ref = Lrc.parse("[00:10.00]커피 한 잔을 마시며\n[00:15.00]창밖에 비가 내리네\n[00:20.00]우산도 없이 나선 길\n[00:25.00]젖은 신발을 말리고")
        val r = LyricTimer.transfer(LyricTimer.groups("오늘은 하늘을 바라봐\n바다가 노래하고 있어\n그리고 나는 천천히 걸어가\n다시 만날 날을 기다려"), ref, 60_000)
        assertTrue(r == null || r.coverage < 0.5f)
    }

    // ── 실제 노래로 재기 (-PsongDir=폴더 를 줄 때만. 노래는 소스에 넣지 않음)
    //    폴더: 이름.pcm (s16le 스테레오), 이름.rate, 이름.gt ("초<탭>음절수")

    @Test fun realSongs() {
        val dir = System.getProperty("songDir")?.let(::File)
        assumeTrue(dir != null && dir.exists())
        for (gt in dir!!.listFiles()!!.filter { it.name.endsWith(".gt") }.sorted()) {
            val base = gt.path.removeSuffix(".gt")
            val rate = File("$base.rate").readText().trim().toInt()
            val bytes = File("$base.pcm").readBytes()
            val sb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val t0 = System.nanoTime()
            val pcm = StereoBuffer()
            val rs = Resampler(rate, 2, pcm)
            val chunk = FloatArray(2304)
            while (sb.hasRemaining()) {
                val n = minOf(chunk.size, sb.remaining()) / 2
                if (n == 0) break
                for (i in 0 until n * 2) chunk[i] = sb.get() / 32768f
                rs.push(chunk, n)
            }
            val v = VocalDetector.detect(pcm, model)
            val t1 = System.nanoTime()
            val rows = gt.readLines().filter { it.isNotBlank() }.map { l -> l.split('\t').let { it[0].toDouble() to it[1].toInt() } }
            val groups = rows.map { (_, w) -> LyricGroup("x", w.toFloat(), false) }
            val dur = pcm.size * 1000L / VocalDetector.RATE
            fun report(name: String, t: LongArray) {
                val e = rows.indices.map { abs(t[it] / 1000.0 - rows[it].first) }.sorted()
                val end = dur / 1000.0 - 5
                var ok = 0; var all = 0; var x = rows[0].first
                while (x < end) { all++; if (t.count { it / 1000.0 <= x } == rows.count { it.first <= x }) ok++; x += .1 }
                println("%s %-10s 평균 %.2f초 중간값 %.2f초 최대 %.1f초 맞는 줄 %.0f%%".format(gt.name, name, e.average(), e[e.size / 2], e.last(), 100.0 * ok / all))
            }
            val s0 = System.nanoTime()
            val auto = LyricTimer.solve(groups, dur, v)
            println("%s 길이 %.0f초 감지 %.1f초 배치 %.2f초 %s".format(gt.name, dur / 1000.0, (t1 - t0) / 1e9, (System.nanoTime() - s0) / 1e9,
                v.toList().chunked(40).joinToString(" ") { "%.1f".format(it.average()) }))
            report("단순배분", LyricTimer.solve(groups, dur, null))
            report("자동", auto)
            // 가장 많이 틀린 줄부터 사용자가 길게 눌러 고친다고 가정
            var anchors = emptyMap<Int, Long>()
            var t = auto
            repeat(3) { k ->
                val w = rows.indices.maxBy { abs(t[it] / 1000.0 - rows[it].first) }
                anchors = LyricTimer.addAnchor(anchors, w, (rows[w].first * 1000).toLong())
                t = LyricTimer.solve(groups, dur, v, anchors)
                report("고침 ${k + 1}번", t)
            }
        }
    }
}
