package kr.lyricplayer.data

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import kr.lyricplayer.lyrics.TitleParser

data class Song(
    val id: Long,
    val uri: Uri,
    val title: String,
    /** MediaStore 의 가수 값. 태그가 없으면 "<unknown>" */
    val artist: String,
    val album: String,
    val albumId: Long,
    val durationMs: Long,
    /** "Music/Download/" 같은 폴더 경로 */
    val folder: String,
    /** 파일 이름 (확장자 포함) */
    val displayName: String,
    /** 파일 전체 경로 (안드로이드 10 이하에서만 직접 읽기 가능) */
    val filePath: String?,
    val dateAdded: Long,
    val size: Long,
    val mimeType: String?,
) {
    val artistKnown: Boolean
        get() = artist.isNotBlank() && artist != MediaStore.UNKNOWN_STRING

    /** 화면에 보여줄 가수: 태그가 없으면 제목 "가수 - 곡" 에서 추정 */
    val displayArtist: String by lazy {
        if (artistKnown) artist else TitleParser.guess(title).artist ?: "<unknown>"
    }

    val albumKnown: Boolean
        get() = album.isNotBlank() && album != MediaStore.UNKNOWN_STRING

    val albumArtUri: Uri
        get() = ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), albumId)

    val fileBaseName: String
        get() = displayName.substringBeforeLast('.', displayName)

    /** 검색용: 소문자 + 공백 제거 */
    val searchText: String by lazy { (title + " " + displayArtist + " " + album).lowercase().replace(" ", "") }

    /** 초성 검색용 */
    val chosung: String by lazy { Hangul.chosungString(title + displayArtist) }
}

data class Album(val id: Long, val name: String, val artist: String, val songs: List<Song>)
data class Artist(val name: String, val songs: List<Song>)
data class Folder(val path: String, val songs: List<Song>) {
    val name: String get() = path.trimEnd('/').substringAfterLast('/').ifBlank { path.ifBlank { "/" } }
}

data class Playlist(val id: Long, val name: String, val songIds: List<Long>)

enum class SortMode(val label: String) {
    TITLE("제목"),
    ARTIST("가수"),
    DATE_ADDED("추가한 날짜 (최신)"),
    DURATION("재생 시간"),
    FOLDER("폴더"),
}

fun formatTime(ms: Long): String {
    val total = (ms.coerceAtLeast(0) / 1000)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
