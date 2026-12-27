package kr.lyricplayer.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/** 앱 설정 · 즐겨찾기 · 마지막 대기열 (서비스와 화면이 같이 씀) */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("lyric_player", Context.MODE_PRIVATE)

    // ── 즐겨찾기
    var favorites: Set<Long>
        get() = sp.getStringSet("favorites", emptySet())!!.mapNotNull { it.toLongOrNull() }.toSet()
        set(v) = sp.edit { putStringSet("favorites", v.map { it.toString() }.toSet()) }

    // ── 목록
    var sortMode: SortMode
        get() = runCatching { SortMode.valueOf(sp.getString("sort", SortMode.TITLE.name)!!) }.getOrDefault(SortMode.TITLE)
        set(v) = sp.edit { putString("sort", v.name) }

    var minDurationSec: Int
        get() = sp.getInt("min_duration", 10)
        set(v) = sp.edit { putInt("min_duration", v) }

    // ── 가사
    var autoLyrics: Boolean
        get() = sp.getBoolean("auto_lyrics", true)
        set(v) = sp.edit { putBoolean("auto_lyrics", v) }

    var lrcFolderUri: String?
        get() = sp.getString("lrc_folder", null)
        set(v) = sp.edit { putString("lrc_folder", v) }

    // ── 재생 상태 (서비스가 저장, 앱 시작 시 복원)
    var queueIds: List<Long>
        get() = sp.getString("queue", "")!!.split(',').mapNotNull { it.toLongOrNull() }
        set(v) = sp.edit { putString("queue", v.joinToString(",")) }

    var queueIndex: Int
        get() = sp.getInt("queue_index", 0)
        set(v) = sp.edit { putInt("queue_index", v) }

    var queuePositionMs: Long
        get() = sp.getLong("queue_pos", 0L)
        set(v) = sp.edit { putLong("queue_pos", v) }

    var speed: Float
        get() = sp.getFloat("speed", 1f)
        set(v) = sp.edit { putFloat("speed", v) }

    var shuffle: Boolean
        get() = sp.getBoolean("shuffle", false)
        set(v) = sp.edit { putBoolean("shuffle", v) }

    var repeatMode: Int
        get() = sp.getInt("repeat", 2) // Player.REPEAT_MODE_ALL
        set(v) = sp.edit { putInt("repeat", v) }

    var recentIds: List<Long>
        get() = sp.getString("recent", "")!!.split(',').mapNotNull { it.toLongOrNull() }
        set(v) = sp.edit { putString("recent", v.take(100).joinToString(",")) }

    fun addRecent(id: Long) {
        recentIds = listOf(id) + recentIds.filter { it != id }
    }

    // ── 이퀄라이저
    var eqEnabled: Boolean
        get() = sp.getBoolean("eq_on", false)
        set(v) = sp.edit { putBoolean("eq_on", v) }

    /** EqPreset 이름. 빈 값 = 직접 조절 */
    var eqPresetName: String
        get() = sp.getString("eq_preset_name", null) ?: if (eqLevels.any { it != 0 }) "" else EqPreset.FLAT.name
        set(v) = sp.edit { putString("eq_preset_name", v) }

    /** 대역별 값 (mB) */
    var eqLevels: List<Int>
        get() = sp.getString("eq_levels", "")!!.split(',').mapNotNull { it.toIntOrNull() }
        set(v) = sp.edit { putString("eq_levels", v.joinToString(",")) }

    /** 저음 강조 · 입체감 (0~100), 음량 키우기 (0~100 → 최대 +9dB) */
    var eqBass: Int
        get() = sp.getInt("eq_bass", 0)
        set(v) = sp.edit { putInt("eq_bass", v) }
    var eqSurround: Int
        get() = sp.getInt("eq_surround", 0)
        set(v) = sp.edit { putInt("eq_surround", v) }
    var eqLoud: Int
        get() = sp.getInt("eq_loud", 0)
        set(v) = sp.edit { putInt("eq_loud", v) }

    // ── 꾸미기 (값 해석은 화면 쪽 Look 이 한다)
    fun lookValue(key: String): String? = sp.getString("look_$key", null)
    fun setLookValues(values: Map<String, String>) = sp.edit { values.forEach { (k, v) -> putString("look_$k", v) } }
}
