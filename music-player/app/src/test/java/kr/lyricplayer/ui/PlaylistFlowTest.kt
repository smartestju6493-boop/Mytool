package kr.lyricplayer.ui

import android.app.Application
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kr.lyricplayer.data.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class PlaylistFlowTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private lateinit var vm: MusicViewModel

    private fun song(i: Long) = Song(
        i, Uri.parse("content://media/external/audio/media/$i"), "노래 $i", "가수", "앨범", 1, 200_000, "Music/", "a$i.mp3", null, i, 1, "audio/mpeg",
    )

    @Before fun setup() {
        vm = MusicViewModel(ApplicationProvider.getApplicationContext<Application>())
        vm.setSongs((1L..5L).map(::song))
        // 대화상자 안 입력칸의 커서 때문에 Robolectric 이 '멈춤'을 판단하지 못해 시계를 직접 돌린다
        rule.mainClock.autoAdvance = false
    }

    // 입력칸에 커서가 있으면 Compose 테스트 도구의 '멈출 때까지 기다리기'가 Robolectric 에서 끝나지 않는다.
    // 그래서 떠 있는 창들의 화면 트리를 직접 훑어 버튼을 찾고 누른다.
    private fun nodes(): List<SemanticsNode> {
        val out = ArrayList<SemanticsNode>()
        fun roots(v: View) {
            if (v is RootForTest) {
                fun walk(n: SemanticsNode) { out += n; n.children.forEach(::walk) }
                walk(v.semanticsOwner.rootSemanticsNode)
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) roots(v.getChildAt(i))
        }
        WindowInspector.getGlobalWindowViews().forEach(::roots)
        return out
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text)?.map { it.text } ?: emptyList()
    private fun shown(text: String) = nodes().any { text in it.texts() }

    private fun tap(text: String) {
        val n = nodes().lastOrNull { text in it.texts() && it.config.contains(SemanticsActions.OnClick) }
            ?: error("'$text' 버튼 없음: ${nodes().flatMap { it.texts() }}")
        n.config[SemanticsActions.OnClick].action!!()
        step()
    }

    private fun type(text: String) {
        nodes().last { it.config.contains(SemanticsActions.SetText) }.config[SemanticsActions.SetText].action!!(AnnotatedString(text))
        step()
    }

    private fun step() = repeat(6) {
        rule.mainClock.advanceTimeBy(150)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150))
    }

    /** 앱 전체를 띄워 재생 목록 탭에서 시작 */
    private fun openPlaylists() {
        org.robolectric.Shadows.shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(android.Manifest.permission.READ_MEDIA_AUDIO)
        rule.setContent { LyricPlayerTheme { App(vm) } }; step()
        // 앱이 폰의 음악(여기서는 빈 목록)을 다 읽은 뒤에 넣어야 시험용 노래가 덮이지 않는다
        val until = System.currentTimeMillis() + 10_000
        while (!vm.libraryLoaded.value && System.currentTimeMillis() < until) { Thread.sleep(20); step() }
        assertTrue("음악 목록을 읽지 못함", vm.libraryLoaded.value)
        vm.setSongs((1L..5L).map(::song)); step()
        tap("재생 목록")
        tap("새 재생목록 만들기")
    }

    @Test fun createWithNameThenPickSongs() {
        openPlaylists()
        type("드라이브"); tap("만들기")
        assertEquals(listOf("드라이브"), vm.playlists.value.map { it.name })
        // 만들자마자 곡 고르기 화면
        assertTrue(shown("'드라이브'에 곡 추가"))
        tap("노래 4")
        tap("노래 2")
        tap("2곡 추가")
        assertEquals(listOf(2L, 4L), vm.playlists.value.single().songIds)
        // 추가하면 그 재생목록 화면으로
        assertTrue(shown("드라이브"))
        assertTrue("${nodes().flatMap { it.texts() }}", shown("노래 2"))
        // 다시 읽어도 남아 있음 (파일 저장)
        assertEquals(listOf(2L, 4L), kr.lyricplayer.data.PlaylistStore(ApplicationProvider.getApplicationContext()).load().single().songIds)
    }

    @Test fun createWithoutNameUsesDefault() {
        openPlaylists()
        tap("만들기")
        assertEquals(listOf("새 재생목록"), vm.playlists.value.map { it.name })
        assertEquals("새 재생목록 2", vm.defaultPlaylistName())
    }

    @Test fun createFromSongMenu() {
        rule.setContent { LyricPlayerTheme { PlaylistPickerDialog(vm, listOf(song(1), song(2))) {} } }; step()
        tap("새 재생목록 만들기")
        type("운동"); tap("만들고 추가")
        assertEquals(listOf(1L, 2L), vm.playlists.value.single().songIds)
    }

    /** 입력칸이 있는 대화상자가 계속 다시 그려지며 헛돌지 않는지 */
    @Test fun dialogDoesNotSpin() {
        var composed = 0
        var measured = 0
        var open by androidx.compose.runtime.mutableStateOf(false)
        rule.setContent {
            LyricPlayerTheme {
                if (open) androidx.compose.material3.AlertDialog(
                    onDismissRequest = {}, confirmButton = {},
                    text = {
                        androidx.compose.foundation.layout.Column(
                            androidx.compose.ui.Modifier.layout { m, c -> measured++; val p = m.measure(c); layout(p.width, p.height) { p.place(0, 0) } },
                        ) {
                            var t by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
                            androidx.compose.runtime.SideEffect { composed++ }
                            androidx.compose.material3.OutlinedTextField(t, { t = it }, singleLine = true)
                        }
                    },
                )
            }
        }
        step(); open = true; step(); type("안녕"); step()
        val c0 = composed
        val m0 = measured
        repeat(20) { step() }          // 약 18초
        println("SPIN composed $c0 -> $composed, measured $m0 -> $measured")
        assertTrue("다시 구성 ${composed - c0}번, 다시 배치 ${measured - m0}번", composed - c0 < 5 && measured - m0 < 5)
    }
}
