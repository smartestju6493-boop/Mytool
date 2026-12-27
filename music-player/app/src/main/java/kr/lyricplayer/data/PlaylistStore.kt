package kr.lyricplayer.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 사용자 재생목록 (앱 내부 저장소의 playlists.json) */
class PlaylistStore(context: Context) {
    private val file = File(context.filesDir, "playlists.json")

    fun load(): List<Playlist> = runCatching {
        if (!file.exists()) return emptyList()
        val arr = JSONArray(file.readText())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val ids = o.optJSONArray("songs") ?: JSONArray()
            Playlist(
                id = o.getLong("id"),
                name = o.getString("name"),
                songIds = (0 until ids.length()).map { ids.getLong(it) },
            )
        }
    }.getOrDefault(emptyList())

    fun save(list: List<Playlist>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(JSONObject().put("id", p.id).put("name", p.name).put("songs", JSONArray(p.songIds)))
        }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file)
    }

    fun create(name: String): List<Playlist> {
        val list = load()
        val id = (list.maxOfOrNull { it.id } ?: 0L) + 1
        return (list + Playlist(id, name.trim().ifBlank { "새 재생목록" }, emptyList())).also(::save)
    }

    fun rename(id: Long, name: String) = update(id) { it.copy(name = name.trim().ifBlank { it.name }) }
    fun delete(id: Long) = load().filter { it.id != id }.also(::save)
    fun add(id: Long, songIds: List<Long>) = update(id) { p -> p.copy(songIds = p.songIds + songIds.filter { it !in p.songIds }) }
    fun remove(id: Long, songId: Long) = update(id) { p -> p.copy(songIds = p.songIds - songId) }

    private fun update(id: Long, f: (Playlist) -> Playlist): List<Playlist> =
        load().map { if (it.id == id) f(it) else it }.also(::save)
}
