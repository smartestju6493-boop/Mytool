package kr.lyricplayer.ui

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kr.lyricplayer.data.Song
import kr.lyricplayer.lyrics.SyncKind
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** 시간 정보 없는 가사를 저장했을 때의 전체 흐름 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TimingFlowTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var vm: MusicViewModel
    private val song = Song(1, Uri.parse("content://media/external/audio/media/1"), "가수 - 노래", "<unknown>", "<unknown>", 1, 100_000, "", "a.mp3", null, 1, 1, "audio/mpeg")
    private val other = song.copy(id = 2, title = "다른 가수 - 다른 노래")
    private val text = (1..10).joinToString("\n") { "가나다라마바사아 $it" }

    private fun newVm() = MusicViewModel(ctx).also { it.setAutoLyrics(false); it.setSongs(listOf(song, other)); play(it, song) }
    private fun play(vm: MusicViewModel, s: Song) = vm.debugSetPlayer(PlayerState(connected = true, current = s, title = s.title, durationMs = s.durationMs, index = 0, count = 2))
    private val found get() = vm.lyrics.value as LyricsState.Found

    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            Thread.sleep(10)
        }
        fail("시간 초과: $what / ${vm.lyrics.value}")
    }

    @Before fun setup() {
        // 목소리 분석 결과를 미리 넣어 둔다: 10~40초, 60~90초에만 노래
        val v = ByteArray(1000) { i -> if ((i in 100..400 || i in 600..900) && i % 60 < 54) 240.toByte() else 5 }
        vm = newVm()
        File(ctx.filesDir, "lyrics/${vm.lyricsRepo.keyOf(song)}.voc").writeBytes(v)
    }

    @Test fun pastedLyricsGetTimesAndSurviveRestart() {
        vm.saveManualLyrics(text, "직접 입력")
        assertFalse(found.lyrics.synced)               // 붙는 동안은 글만 먼저 보인다
        waitFor("자동 시간") { found.lyrics.synced }
        assertEquals(SyncKind.AUTO, found.lyrics.kind)
        assertEquals(10, found.lyrics.lines.size)
        assertNull(found.timing)
        val times = found.lyrics.lines.map { it.timeMs }
        assertTrue("$times", times.zipWithNext().all { (a, b) -> a < b } && times.first() in 9_000..12_000 && times.none { it in 41_000..58_500 })
        // 편집할 때는 원래 글이 나온다
        assertEquals(text, found.lyrics.toText())

        // 앱을 껐다 켜도 다시 계산하지 않고 그대로
        vm = newVm()
        vm.requestLyrics()
        waitFor("다시 불러오기") { (vm.lyrics.value as? LyricsState.Found)?.lyrics?.synced == true }
        assertEquals(times, found.lyrics.lines.map { it.timeMs })
    }

    @Test fun longPressMovesOnlyNeighbours() {
        vm.saveManualLyrics(text, "직접 입력"); waitFor("자동 시간") { found.lyrics.synced }
        vm.position.value = 70_000
        vm.syncLineNow(5)
        waitFor("다시 맞춤") { found.lyrics.anchors.isNotEmpty() }
        assertEquals(70_000L, found.lyrics.lines[5].timeMs)
        assertTrue(found.lyrics.lines.map { it.timeMs }.zipWithNext().all { (a, b) -> a < b })
        // 오타를 고쳐도 맞춘 줄은 유지
        vm.saveManualLyrics(text.replace("사아 2", "사아 둘"), "직접 입력")
        waitFor("편집 후") { found.lyrics.synced }
        assertEquals(70_000L, found.lyrics.lines[5].timeMs)
        assertEquals("가나다라마바사아 둘", found.lyrics.lines[1].text)
    }

    @Test fun tapSyncKeepsTapsAndFillsRest() {
        vm.saveManualLyrics(text, "직접 입력"); waitFor("자동 시간") { found.lyrics.synced }
        vm.adjustLyricsOffset(500)
        val taps = (0..9).associateWith { 5_000L + it * 7_000L }
        vm.saveSync(song, found.lyrics, found.offsetMs, taps)
        waitFor("직접 맞춤") { found.lyrics.kind == SyncKind.MANUAL }
        assertEquals(taps.values.toList(), found.lyrics.lines.map { it.timeMs })
        assertEquals(0L, found.offsetMs)
        // 이미 직접 맞춘 가사에서 두 줄만 다시 맞추면 나머지는 그대로
        vm.saveSync(song, found.lyrics, 0, mapOf(3 to 27_000L))
        waitFor("부분 수정") { found.lyrics.lines[3].timeMs == 27_000L }
        assertEquals(taps[4], found.lyrics.lines[4].timeMs)
    }

    @Test fun turnOffAndBackOn() {
        vm.saveManualLyrics(text, "직접 입력"); waitFor("자동 시간") { found.lyrics.synced }
        vm.turnOffTiming()
        assertFalse(found.lyrics.synced)
        vm = newVm(); vm.requestLyrics()
        waitFor("꺼진 채") { vm.lyrics.value is LyricsState.Found }
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertFalse(found.lyrics.synced)
        vm.retimeLyrics()
        waitFor("다시 켜기") { found.lyrics.synced }
    }

    @Test fun songChangeWhileTimingDoesNotMixUp() {
        vm.saveManualLyrics(text, "직접 입력")
        play(vm, other)
        vm.requestLyrics()
        waitFor("다른 곡") { vm.lyrics.value is LyricsState.NotFound }
        repeat(30) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertTrue(vm.lyrics.value is LyricsState.NotFound)
    }

    @Test fun unreadableAudioStillGetsRoughTimes() {
        play(vm, other)   // 분석 결과도 없고 파일도 못 여는 곡
        vm.saveManualLyrics(text, "직접 입력")
        waitFor("대략 시간") { found.lyrics.synced }
        assertTrue(found.lyrics.lines.map { it.timeMs }.zipWithNext().all { (a, b) -> a < b })
    }

    @Test fun lrcTextKeepsItsOwnTimes() {
        vm.saveManualLyrics("[00:10.00]하나\n[00:20.00]둘\n[00:30.00]셋", "직접 입력")
        assertEquals(SyncKind.GIVEN, found.lyrics.kind)
        assertEquals(listOf(10_000L, 20_000L, 30_000L), found.lyrics.lines.map { it.timeMs })
        vm.position.value = 21_500
        vm.syncLineNow(1)
        assertEquals(1_500L, found.offsetMs)
    }
}
