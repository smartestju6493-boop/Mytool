package kr.lyricplayer.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kr.lyricplayer.data.Song
import kr.lyricplayer.lyrics.Lrc
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class ScreenshotTest {

    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private lateinit var vm: MusicViewModel
    private val out = File("build/screens").apply { mkdirs() }

    /** 화면 예시용으로 지어낸 노래들. 유튜브에서 받은 파일처럼 군더더기가 붙은 제목을 섞었다 */
    private val titles = listOf(
        "12월의 고양이 - 눈이 오면 [가사/Lyrics]" to 158_000L,
        "12월의 고양이_-_담장 위에서_[가사Lyrics](Audio)" to 197_000L,
        "30년 뒤 우리 동네 지도❄️ (가사)" to 230_000L,
        "0415" to 228_000L,
        "[그냥자막] 모래별 - 여름 방학 [여름 방학]" to 227_000L,
        "[심야라디오🔥🔥] 막차는 떠나지 않아 : 막차는 떠나지 않아" to 251_000L,
        "[최초 공개] 달토끼상점 - 낮잠 자는 섬 M/V" to 228_000L,
        "[한국어 번역, 발음] Aoi Kasa (파란 우산) - 소라이로" to 285_000L,
        "[어느 무사] 꽃비 (달토끼상점) MV" to 270_000L,
        "Kumonoko '雲のこども' feat.Mimi" to 176_000L,
        "모래별 - 파도를 건너서(FEAT 소금빵)" to 215_000L,
        "종이배 - 저녁 산책" to 253_000L,
    )

    private fun songs() = titles.mapIndexed { i, (t, d) ->
        Song(
            id = i + 1L, uri = Uri.parse("content://media/external/audio/media/${i + 1}"), title = t,
            artist = if (i == 11) "종이배" else "<unknown>", album = "<unknown>", albumId = 100L + i, durationMs = d,
            folder = if (i % 2 == 0) "Music/Download/" else "Music/", displayName = "$t.mp3", filePath = null,
            dateAdded = 1_700_000_000L + i, size = 3_000_000, mimeType = "audio/mpeg",
        )
    }

    @Before fun setup() {
        vm = MusicViewModel(ApplicationProvider.getApplicationContext<Application>())
        vm.setAutoLyrics(false)
        vm.setSongs(songs())
        val s = vm.songs.value
        val cur = s[9]
        vm.debugSetPlayer(
            PlayerState(
                connected = true, current = cur, title = cur.title, artist = cur.displayArtist, isPlaying = true,
                durationMs = cur.durationMs, shuffle = true, repeatMode = Player.REPEAT_MODE_ALL, speed = 1f,
                index = 9, count = s.size,
                queue = s.mapIndexed { i, x -> QueueEntry(i, x.id.toString(), x.title, x.displayArtist, x) },
                nextTitle = s[10].title,
            ),
        )
        vm.position.value = 98_000L
        vm.recentIds.value = listOf(10L, 12L, 7L, 1L, 11L, 5L)
        vm.debugSetEq(eq)
        kotlinx.coroutines.runBlocking { s.forEach { listOf(160, 720).forEach { px -> ArtLoader.load(ApplicationProvider.getApplicationContext(), it, px) } } }
    }

    private val freqs = listOf(60, 230, 910, 3600, 14000)
    private val eq = EqState(ok = true, enabled = true, freqsHz = freqs, levels = kr.lyricplayer.data.EqPreset.HIPHOP.levels(freqs, -1500, 1500), preset = kr.lyricplayer.data.EqPreset.HIPHOP, bass = 40, hasBass = true, hasSurround = true, hasLoud = true)

    private fun shot(name: String, look: Look = Look(), content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            LyricPlayerTheme(look, ArtLoader.cached(vm.player.value.current, 160)?.tone ?: SongTone.NEUTRAL) {
                Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Palette.Bg, Palette.BgDeep)))) { content() }
            }
        }
        rule.mainClock.advanceTimeBy(1500)
        save(name)
    }

    private fun save(name: String) {
        rule.mainClock.advanceTimeByFrame()
        val view = rule.activity.window.decorView.rootView
        val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun library() = shot("library") {
        val app = androidx.compose.runtime.remember { AppState() }
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) { LibraryScreen(vm, app) }
            MiniPlayer(vm, app)
        }
    }

    @Test fun albumsAndFolders() {
        val app = AppState().apply { tab = 4 }
        shot("folders") {
            Column(Modifier.fillMaxSize()) { Box(Modifier.weight(1f)) { LibraryScreen(vm, app) }; MiniPlayer(vm, app) }
        }
    }

    @Test fun playerSong() = shot("player_song") {
        PlayerScreen(vm, androidx.compose.runtime.remember { AppState().apply { playerPage = 1 } })
    }

    @Test fun playerQueue() = shot("player_queue") {
        PlayerScreen(vm, androidx.compose.runtime.remember { AppState().apply { playerPage = 0 } })
    }

    @Test fun playerLyrics() {
        vm.debugSetLyrics(
            LyricsState.Found(
                Lrc.fromText(
                    "[00:80.00]\n[01:20.00]雲をひとつ\n[01:24.00]ポケットに入れて\n[01:30.00]今日はゆっくり歩こう\n[01:30.00]오늘은 천천히 걸어가자\n" +
                        "[01:36.00]坂の上まで\n[01:40.00]あと少し\n[01:45.00]\n[01:50.00]숨을 고르고 다시 한 걸음\n[01:55.00]끝",
                    "LRCLIB",
                ),
                500L,
            ),
        )
        shot("player_lyrics") { PlayerScreen(vm, androidx.compose.runtime.remember { AppState().apply { playerPage = 2 } }) }
    }

    private val pasted = "해가 지는 골목 끝에서\n너를 기다리던 저녁\n가로등이 하나둘 켜지고\n그림자만 길어졌네\n\n바람이 불어오면\n네 목소리가 들려와\n아직도 나는 여기에\n그날의 노래를 부르네"

    @Test fun lyricsAuto() {
        val g = kr.lyricplayer.lyrics.LyricTimer.groups(pasted)
        vm.debugSetLyrics(LyricsState.Found(
            kr.lyricplayer.lyrics.Lyrics(true, g.mapIndexed { i, x -> kr.lyricplayer.lyrics.LyricLine(70_000L + i * 7_000, x.text, x.afterBreak) }, pasted, "웹에서 가져옴 (구글)", kr.lyricplayer.lyrics.SyncKind.AUTO), 0))
        shot("lyrics_auto") { PlayerScreen(vm, androidx.compose.runtime.remember { AppState().apply { playerPage = 2 } }) }
    }

    @Test fun lyricsTiming() {
        vm.debugSetLyrics(LyricsState.Found(Lrc.fromText(pasted, "웹에서 가져옴 (구글)"), 0, timing = 0.42f))
        shot("lyrics_timing") { PlayerScreen(vm, androidx.compose.runtime.remember { AppState().apply { playerPage = 2 } }) }
    }

    @Test fun syncScreen() = shot("sync") { SyncLyricsScreen(vm, vm.player.value.current!!, LyricsState.Found(Lrc.fromText(pasted, "x"), 0)) {} }

    @Test fun addSongs() {
        val id = vm.createPlaylist("드라이브", vm.songs.value.take(1))
        shot("add_songs") { AddSongsScreen(vm, id) {} }
    }

    @Test fun emptyPlaylist() {
        val id = vm.createPlaylist("")
        shot("empty_playlist") { DetailScreen(vm, androidx.compose.runtime.remember { AppState() }, Screen.PlaylistDetail(id)) }
    }

    @Test fun playlistsTab() {
        vm.createPlaylist("드라이브", vm.songs.value.take(3))
        shot("playlists") { LibraryScreen(vm, androidx.compose.runtime.remember { AppState().apply { tab = 3 } }) }
    }

    @Test fun playerLyricsNotFound() {
        vm.debugSetLyrics(LyricsState.NotFound(offline = false))
        shot("player_lyrics_notfound") { PlayerScreen(vm, androidx.compose.runtime.remember { AppState().apply { playerPage = 2 } }) }
    }

    @Test fun settings() = shot("settings") { SettingsScreen(vm, onBack = {}) }

    @Test fun detail() = shot("detail") {
        DetailScreen(vm, androidx.compose.runtime.remember { AppState() }, Screen.FolderDetail("Music/Download/"))
    }

    @Test fun appSmoke() {
        org.robolectric.Shadows.shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(android.Manifest.permission.READ_MEDIA_AUDIO, android.Manifest.permission.READ_EXTERNAL_STORAGE)
        shot("app_smoke") { App(vm) }
    }

    @Test fun editDialog() = shot("edit_dialog") {
        LyricsEditDialog("[00:01.00]첫 줄\n[00:02.00]둘째 줄", "가져온 가사 확인", {}, {})
    }

    @Test fun web() = shot("web") { WebLyricsScreen(vm, WebEngine.GOOGLE) {} }

    private fun player(page: Int): @Composable () -> Unit = { PlayerScreen(vm, androidx.compose.runtime.remember { AppState().apply { playerPage = page } }) }
    private fun lib(tab: Int): @Composable () -> Unit = {
        val app = androidx.compose.runtime.remember { AppState().apply { this.tab = tab } }
        Column(Modifier.fillMaxSize()) { Box(Modifier.weight(1f)) { LibraryScreen(vm, app) }; MiniPlayer(vm, app) }
    }
    private fun play(i: Int) = vm.songs.value[i].let { c -> vm.debugSetPlayer(vm.player.value.copy(current = c, title = c.title, artist = c.displayArtist, index = i, durationMs = c.durationMs)) }

    @Test fun n_card() { play(11); shot("n_card", Look(artShape = ArtShape.CARD), player(1)) }
    @Test fun n_vinyl() { play(6); shot("n_vinyl", Look(artShape = ArtShape.VINYL, font = AppFont.JUA), player(1)) }
    @Test fun n_full2() { play(0); shot("n_full2", Look(), player(1)) }
    @Test fun n_light_player() { play(0); shot("n_light_player", Look(backdrop = Backdrop.CLOUD, accent = Accent.CORAL), player(1)) }
    @Test fun n_light_lib() = shot("n_light_lib", Look(backdrop = Backdrop.BLOSSOM, accent = Accent.CORAL, font = AppFont.DODUM), lib(0))
    @Test fun n_black_lib() = shot("n_black_lib", Look(backdrop = Backdrop.BLACK, accent = Accent.LIME, font = AppFont.GAEGU), lib(0))
    @Test fun n_albums() = shot("n_albums", Look(), lib(1))
    @Test fun n_artists() = shot("n_artists", Look(backdrop = Backdrop.FOREST), lib(2))
    @Test fun n_folders() = shot("n_folders", Look(), lib(4))
    @Test fun n_eq() = shot("n_eq") { EqualizerScreen(vm) {} }
    @Test fun n_decorate() = shot("n_decorate") { DecorateScreen(vm) {} }
    @Test fun n_decorate_custom() {
        val l = Look(backdrop = Backdrop.CUSTOM); vm.setLook(l)
        shot("n_decorate_custom", l) { DecorateScreen(vm) {} }
    }

    /** 무늬 10가지 × 색 14가지 모아 보기 */
    @Test fun n_covers() {
        val b = Bitmap.createBitmap(14 * 100, 10 * 100, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        for (p in 0 until CoverArt.PATTERNS) for (k in 0 until 14) c.drawBitmap(CoverArt.bitmap(CoverArt.spec(k, p, "가나다라마바사아자차카타파하"[k].toString()), 96), k * 100f + 2, p * 100f + 2, null)
        File(out, "n_covers.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
