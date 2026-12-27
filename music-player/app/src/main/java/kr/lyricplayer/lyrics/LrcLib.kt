package kr.lyricplayer.lyrics

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * LRCLIB (https://lrclib.net) 공개 가사 API. 키 없이 쓸 수 있고 싱크 가사(LRC)를 준다.
 *  GET /api/get?track_name&artist_name&duration   (길이 ±2초 일치)
 *  GET /api/search?q=  또는  track_name&artist_name  (최대 20개)
 */
object LrcLib {
    private const val BASE = "https://lrclib.net/api"
    private const val UA = "LyricPlayer/1.0 (Android personal music player)"

    data class Record(
        val id: Long,
        val track: String,
        val artist: String,
        val album: String,
        val durationSec: Double,
        val instrumental: Boolean,
        val plain: String?,
        val synced: String?,
    ) {
        val hasSynced get() = !synced.isNullOrBlank()

        fun toLyrics(source: String = "LRCLIB"): Lyrics? = when {
            hasSynced -> Lrc.fromText(synced!!, source)
            !plain.isNullOrBlank() -> Lyrics(false, emptyList(), plain.trim(), source)
            else -> null
        }
    }

    fun search(query: String? = null, track: String? = null, artist: String? = null): List<Record> {
        val params = buildMap {
            if (!query.isNullOrBlank()) put("q", query)
            if (!track.isNullOrBlank()) put("track_name", track)
            if (!artist.isNullOrBlank()) put("artist_name", artist)
        }
        if (params.isEmpty()) return emptyList()
        val body = get("search", params) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(body)
            (0 until arr.length()).mapNotNull { parse(arr.optJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    fun getExact(track: String, artist: String, durationSec: Int?): Record? {
        val params = buildMap {
            put("track_name", track)
            put("artist_name", artist)
            if (durationSec != null && durationSec in 1..3600) put("duration", durationSec.toString())
        }
        val body = get("get", params) ?: return null
        return runCatching { parse(JSONObject(body)) }.getOrNull()
    }

    private fun parse(o: JSONObject?): Record? {
        if (o == null || !o.has("id")) return null
        fun str(k: String) = if (o.isNull(k)) null else o.optString(k)
        return Record(
            id = o.optLong("id"),
            track = str("trackName") ?: str("name") ?: "",
            artist = str("artistName") ?: "",
            album = str("albumName") ?: "",
            durationSec = o.optDouble("duration", 0.0),
            instrumental = o.optBoolean("instrumental", false),
            plain = str("plainLyrics"),
            synced = str("syncedLyrics"),
        )
    }

    private fun get(path: String, params: Map<String, String>): String? {
        val qs = params.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        val conn = URL("$BASE/$path?$qs").openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 8000
            conn.readTimeout = 10000
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Lrclib-Client", UA)
            when (conn.responseCode) {
                200 -> conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                else -> null
            }
        } finally {
            conn.disconnect()
        }
    }

    // ───────────────────────── 고르기 (PC 추출기와 같은 점수 방식)

    fun score(rec: Record, artist: String?, track: String, durationSec: Double?): Double {
        val tv = TitleParser.variants(track).ifEmpty { listOf(track) }
        val av = TitleParser.variants(artist)
        fun best(names: List<String>, target: String) = names.maxOfOrNull { TitleParser.similarity(it, target) } ?: 0.0
        var s = if (av.isNotEmpty()) {
            val straight = 0.62 * best(tv, rec.track) + 0.38 * best(av, rec.artist)
            val swapped = 0.62 * best(av, rec.track) + 0.38 * best(tv, rec.artist)
            maxOf(straight, swapped)
        } else {
            maxOf(best(tv, rec.track), best(tv, "${rec.artist} ${rec.track}"), best(tv, "${rec.track} ${rec.artist}"))
        }
        if (durationSec != null && durationSec > 0 && rec.durationSec > 0) {
            val diff = abs(rec.durationSec - durationSec)
            if (diff > 4) return -1.0
            s -= diff * 0.02
        }
        return s
    }

    /** 자동 검색: 확실한 것만 고른다. 애매하면 null (화면에서 직접 고르게) */
    fun findBest(artist: String?, track: String, durationSec: Double?): Record? {
        if (track.isBlank()) return null
        val candidates = LinkedHashMap<Long, Record>()
        val tv = TitleParser.variants(track).ifEmpty { listOf(track) }
        val av = TitleParser.variants(artist)
        val a0 = if (av.size > 1) av[1] else av.firstOrNull()
        val t0 = if (tv.size > 1) tv[1] else tv[0]

        if (a0 != null && durationSec != null && durationSec > 0) {
            getExact(t0, a0, durationSec.roundToInt())?.let { candidates[it.id] = it }
        }
        if (candidates.values.none { it.hasSynced }) {
            val searches = buildList<Triple<String?, String?, String?>> {
                if (a0 != null) {
                    add(Triple(null, t0, a0))
                    add(Triple("$a0 $t0", null, null))
                    if (av.size > 2) add(Triple("${av[2]} $t0", null, null))
                }
                add(Triple(t0, null, null))
                if (tv.size > 2) add(Triple(tv[2], null, null))
            }
            for ((q, t, a) in searches) {
                search(q, t, a).forEach { candidates.putIfAbsent(it.id, it) }
                if (candidates.values.any { it.hasSynced && score(it, artist, track, durationSec) >= 0.8 }) break
            }
        }
        return pick(candidates.values.toList(), artist, track, durationSec)
    }

    fun pick(list: List<Record>, artist: String?, track: String, durationSec: Double?): Record? {
        if (list.isEmpty()) return null
        val need = if (durationSec != null && durationSec > 0) 0.55 else 0.75
        val good = list.map { score(it, artist, track, durationSec) to it }
            .filter { it.first >= need }
            .sortedByDescending { it.first }
        if (good.isEmpty()) return null
        val bestSynced = good.firstOrNull { it.second.hasSynced }
        if (bestSynced != null && bestSynced.first >= good[0].first - 0.12) return bestSynced.second
        return good[0].second.takeIf { !it.plain.isNullOrBlank() || it.instrumental }
    }

    /** 직접 고르기 화면용: 점수 순 정렬 */
    fun rank(list: List<Record>, artist: String?, track: String, durationSec: Double?): List<Record> =
        list.sortedWith(
            compareByDescending<Record> { r ->
                val s = score(r, artist, track, durationSec)
                if (s < 0) -10.0 + TitleParser.similarity(track, r.track) else s
            }.thenByDescending { it.hasSynced },
        )
}
