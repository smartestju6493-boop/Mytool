package kr.lyricplayer.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kr.lyricplayer.data.Song

sealed interface Screen {
    data class AlbumDetail(val albumId: Long) : Screen
    data class ArtistDetail(val name: String) : Screen
    data class FolderDetail(val path: String) : Screen
    data class PlaylistDetail(val id: Long) : Screen
    data object Settings : Screen
    data class WebLyrics(val engine: WebEngine) : Screen
    data class SyncLyrics(val song: Song, val found: LyricsState.Found) : Screen
    data class AddSongs(val playlistId: Long) : Screen
    data object Equalizer : Screen
    data object Decorate : Screen
}

val Screen.overlay: Boolean
    get() = this is Screen.WebLyrics || this is Screen.SyncLyrics || this == Screen.Equalizer

enum class WebEngine(val label: String) { GOOGLE("구글"), YOUTUBE("유튜브"), NAVER("네이버") }

/** 화면 이동과 공용 대화상자 상태 */
@Stable
class AppState {
    var tab by mutableStateOf(0)
    var playerOpen by mutableStateOf(false)
    /** 재생 화면의 페이지 (0 대기열, 1 노래, 2 가사) */
    var playerPage by mutableStateOf(1)
    val stack = mutableStateListOf<Screen>()
    var addToPlaylist by mutableStateOf<List<Song>?>(null)

    val top: Screen? get() = stack.lastOrNull()

    /** 재생 화면 위에 덮어 띄우는 화면을 뺀, 그 아래에 깔리는 화면 */
    val base: Screen? get() = stack.lastOrNull { !it.overlay }

    fun push(s: Screen) {
        stack.add(s)
    }

    fun pop(): Boolean {
        if (stack.isEmpty()) return false
        stack.removeAt(stack.size - 1)
        return true
    }

    fun openWeb(engine: WebEngine) {
        push(Screen.WebLyrics(engine))
    }
}
