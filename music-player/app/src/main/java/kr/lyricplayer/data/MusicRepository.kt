package kr.lyricplayer.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File

object MusicRepository {

    val audioCollection: Uri
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

    /** 기기의 음악 파일 목록. minDurationSec 보다 짧은 파일(알림음 등)은 뺀다. */
    fun loadSongs(context: Context, minDurationSec: Int): List<Song> =
        query(context, buildSelection(), arrayOf((minDurationSec * 1000L).toString()))

    fun loadByIds(context: Context, ids: List<Long>): List<Song> {
        if (ids.isEmpty()) return emptyList()
        val found = ids.chunked(400).flatMap { chunk ->
            val sel = "${MediaStore.Audio.Media._ID} IN (${chunk.joinToString(",")})"
            query(context, sel, null)
        }.associateBy { it.id }
        return ids.mapNotNull { found[it] }
    }

    private fun buildSelection(): String {
        val parts = listOf(
            "(${MediaStore.Audio.Media.IS_RINGTONE} = 0 OR ${MediaStore.Audio.Media.IS_RINGTONE} IS NULL)",
            "(${MediaStore.Audio.Media.IS_NOTIFICATION} = 0 OR ${MediaStore.Audio.Media.IS_NOTIFICATION} IS NULL)",
            "(${MediaStore.Audio.Media.IS_ALARM} = 0 OR ${MediaStore.Audio.Media.IS_ALARM} IS NULL)",
            "${MediaStore.Audio.Media.DURATION} >= ?",
        )
        return parts.joinToString(" AND ")
    }

    @Suppress("DEPRECATION")
    private fun query(context: Context, selection: String?, args: Array<String>?): List<Song> {
        val hasRelative = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val projection = buildList {
            add(MediaStore.Audio.Media._ID)
            add(MediaStore.Audio.Media.TITLE)
            add(MediaStore.Audio.Media.ARTIST)
            add(MediaStore.Audio.Media.ALBUM)
            add(MediaStore.Audio.Media.ALBUM_ID)
            add(MediaStore.Audio.Media.DURATION)
            add(MediaStore.Audio.Media.DISPLAY_NAME)
            add(MediaStore.Audio.Media.DATE_ADDED)
            add(MediaStore.Audio.Media.SIZE)
            add(MediaStore.Audio.Media.MIME_TYPE)
            add(MediaStore.Audio.Media.DATA)
            if (hasRelative) add(MediaStore.Audio.Media.RELATIVE_PATH)
        }.toTypedArray()

        val out = ArrayList<Song>()
        val collection = audioCollection
        context.contentResolver.query(collection, projection, selection, args, null)?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val iTitle = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val iArtist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val iAlbum = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val iAlbumId = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val iDur = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val iName = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val iDate = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val iSize = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val iMime = c.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            val iData = c.getColumnIndex(MediaStore.Audio.Media.DATA)
            val iRel = if (hasRelative) c.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH) else -1
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                val name = c.getString(iName) ?: ""
                val data = if (iData >= 0) c.getString(iData) else null
                val folder = when {
                    iRel >= 0 && !c.getString(iRel).isNullOrBlank() -> c.getString(iRel)
                    data != null -> relativeFolderOf(data)
                    else -> ""
                }
                val rawTitle = c.getString(iTitle)
                out += Song(
                    id = id,
                    uri = ContentUris.withAppendedId(collection, id),
                    title = if (rawTitle.isNullOrBlank()) name.substringBeforeLast('.') else rawTitle,
                    artist = c.getString(iArtist) ?: MediaStore.UNKNOWN_STRING,
                    album = c.getString(iAlbum) ?: MediaStore.UNKNOWN_STRING,
                    albumId = c.getLong(iAlbumId),
                    durationMs = c.getLong(iDur),
                    folder = folder,
                    displayName = name,
                    filePath = data,
                    dateAdded = c.getLong(iDate),
                    size = c.getLong(iSize),
                    mimeType = c.getString(iMime),
                )
            }
        }
        return out
    }

    /** "/storage/emulated/0/Music/Download/a.mp3" → "Music/Download/" */
    fun relativeFolderOf(path: String): String {
        val parent = File(path).parent ?: return ""
        val marker = Regex("^/storage/(emulated/\\d+|[^/]+)/?")
        val rel = parent.replace(marker, "")
        return if (rel.isBlank()) "" else "$rel/"
    }
}
