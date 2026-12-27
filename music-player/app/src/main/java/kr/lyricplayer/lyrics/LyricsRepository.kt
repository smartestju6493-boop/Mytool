package kr.lyricplayer.lyrics

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kr.lyricplayer.data.Prefs
import kr.lyricplayer.data.Song
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * 가사 찾는 순서
 *  1. 이 앱에서 직접 고르거나 붙여넣은 가사
 *  2. 음원 파일 안에 들어 있는 가사 (PC 추출기가 넣어 줌)
 *  3. 음원 옆의 .lrc 파일 (안드로이드 10 이하는 자동, 11 이상은 설정에서 폴더 연결)
 *  4. 전에 LRCLIB 에서 받아 둔 가사
 *  5. LRCLIB 자동 검색 (인터넷)
 */
class LyricsRepository(private val context: Context, private val prefs: Prefs) {

    private val dir = File(context.filesDir, "lyrics").apply { mkdirs() }
    private val offsetPrefs = context.getSharedPreferences("lyric_offsets", Context.MODE_PRIVATE)

    @Volatile
    private var lrcIndex: Map<String, Uri>? = null

    private data class Saved(val lyrics: Lyrics?, val manual: Boolean, val notFoundAt: Long)

    fun keyOf(song: Song): String {
        val md = MessageDigest.getInstance("MD5").digest("${song.title}|${song.durationMs / 1000}".toByteArray())
        return md.joinToString("") { "%02x".format(it) }
    }

    /** IO 스레드에서 호출 */
    fun load(song: Song, allowNetwork: Boolean, force: Boolean = false): Lyrics? {
        val key = keyOf(song)
        val saved = readSaved(key)
        if (!force && saved?.manual == true && saved.lyrics != null) return saved.lyrics
        if (!force) {
            runCatching { readEmbedded(song) }.getOrNull()?.takeIf { !it.isEmpty }?.let { return it }
            runCatching { readSidecar(song) }.getOrNull()?.takeIf { !it.isEmpty }?.let { return it }
            saved?.lyrics?.let { return it }
            if (!allowNetwork) return null
            if (saved != null && saved.notFoundAt > 0 && System.currentTimeMillis() - saved.notFoundAt < 3 * 86_400_000L) return null
        }
        val g = TitleParser.guess(song.title, song.artist)
        val rec = runCatching { LrcLib.findBest(g.artist, g.track, song.durationMs / 1000.0) }.getOrNull()
        val lyrics = when {
            rec == null -> null
            rec.instrumental && !rec.hasSynced && rec.plain.isNullOrBlank() -> Lyrics(false, emptyList(), "♪ 연주곡입니다", "LRCLIB")
            else -> rec.toLyrics("LRCLIB")
        }
        if (lyrics != null) writeSaved(key, lyrics, manual = false) else writeNotFound(key)
        return lyrics
    }

    fun saveManual(song: Song, lyrics: Lyrics) = writeSaved(keyOf(song), lyrics, manual = true)

    fun deleteSaved(song: Song) {
        File(dir, keyOf(song) + ".json").delete()
        clearTiming(song)
    }

    // ───────────────────────── 시간 정보 없는 가사에 시간 붙이기

    private fun timingFile(song: Song) = File(dir, keyOf(song) + ".time.json")
    private fun vocalFile(song: Song) = File(dir, keyOf(song) + ".voc")

    fun clearTiming(song: Song) {
        timingFile(song).delete()
    }

    /** 이 곡은 시간 표시를 끈 상태인지 */
    fun isTimingOff(song: Song): Boolean =
        runCatching { JSONObject(timingFile(song).readText()).optBoolean("off") }.getOrDefault(false)

    fun setTimingOff(song: Song) {
        timingFile(song).writeText(JSONObject().put("off", true).toString())
    }

    /** 전에 붙여 둔 시간. 가사 글이 바뀌었으면 쓰지 않는다 */
    fun storedTiming(song: Song, base: Lyrics): Lyrics? = runCatching {
        val f = timingFile(song)
        if (!f.exists()) return null
        val o = JSONObject(f.readText())
        if (o.optInt("hash") != base.plain.hashCode()) return null
        val arr = o.getJSONArray("times")
        val groups = LyricTimer.groups(base.plain)
        if (arr.length() != groups.size) return null
        val a = o.optJSONObject("anchors") ?: JSONObject()
        val anchors = a.keys().asSequence().associate { it.toInt() to a.getLong(it) }
        timed(base, groups, LongArray(arr.length()) { arr.getLong(it) }, SyncKind.valueOf(o.getString("kind")), anchors)
    }.getOrNull()

    private fun timed(base: Lyrics, groups: List<LyricGroup>, times: LongArray, kind: SyncKind, anchors: Map<Int, Long>) = Lyrics(
        synced = true,
        lines = groups.mapIndexed { i, g -> LyricLine(times[i], g.text, g.afterBreak) },
        plain = base.plain, source = base.source, kind = kind, anchors = anchors,
    )

    /**
     * 시간을 붙여서 저장하고 돌려준다. 줄이 너무 적으면 null. (오래 걸림 → 작업 스레드에서)
     * onProgress 안에서 취소 예외를 던지면 그대로 멈춘다.
     */
    fun computeTiming(song: Song, base: Lyrics, anchors: Map<Int, Long>, allowNetwork: Boolean, onProgress: (Float) -> Unit): Lyrics? {
        val groups = LyricTimer.groups(base.plain)
        if (groups.size < 3) return null
        val matched = if (anchors.isEmpty()) findReference(song, groups, allowNetwork) else null
        onProgress(0.05f)
        val result = if (matched != null) {
            timed(base, groups, matched.times, SyncKind.MATCHED, emptyMap())
        } else {
            val all = anchors.size >= groups.size
            val vocal = if (all) null else vocalActivity(song) { onProgress(0.05f + it * 0.9f) }
            val times = LyricTimer.solve(groups, song.durationMs, vocal, anchors)
            timed(base, groups, times, if (anchors.size >= groups.size * 0.8) SyncKind.MANUAL else SyncKind.AUTO, anchors)
        }
        val o = JSONObject()
            .put("hash", base.plain.hashCode())
            .put("kind", result.kind.name)
            .put("times", org.json.JSONArray(result.lines.map { it.timeMs }))
            .put("anchors", JSONObject().apply { result.anchors.forEach { (i, t) -> put(i.toString(), t) } })
        timingFile(song).writeText(o.toString())
        return result
    }

    /** 같은 노래의 시간 있는 가사: 파일 안(유튜브 자막 등) → LRC 파일 → LRCLIB 검색 결과 */
    private fun findReference(song: Song, groups: List<LyricGroup>, allowNetwork: Boolean): LyricTimer.Transfer? {
        fun match(l: Lyrics?): LyricTimer.Transfer? =
            if (l == null || !l.synced) null else LyricTimer.transfer(groups, l.lines, song.durationMs)?.takeIf { it.coverage >= 0.55f }
        match(runCatching { readEmbedded(song) }.getOrNull())?.let { return it }
        match(runCatching { readSidecar(song) }.getOrNull())?.let { return it }
        if (!allowNetwork) return null
        return runCatching {
            val g = TitleParser.guess(song.title, song.artist)
            val found = LinkedHashMap<Long, LrcLib.Record>()
            if (g.artist != null) LrcLib.search(track = g.track, artist = g.artist).forEach { found[it.id] = it }
            LrcLib.search(query = g.query).forEach { found.putIfAbsent(it.id, it) }
            found.values.asSequence()
                .filter { it.hasSynced && kotlin.math.abs(it.durationSec - song.durationMs / 1000.0) <= 6 }
                .take(8).mapNotNull { match(it.toLyrics()) }.maxByOrNull { it.coverage }
        }.getOrNull()
    }

    /** 100ms 마다의 목소리 확률. 한 번 분석하면 저장해 두고 다시 쓴다. 분석할 수 없으면 null */
    private fun vocalActivity(song: Song, onProgress: (Float) -> Unit): FloatArray? {
        val f = vocalFile(song)
        if (f.exists()) return f.readBytes().let { b -> FloatArray(b.size) { (b[it].toInt() and 0xFF) / 255f } }
        if (song.durationMs !in 20_000..AudioDecoder.MAX_MS) return null
        return try {
            val pcm = AudioDecoder.decode(context, song.uri, song.durationMs) { onProgress(it * 0.4f) }
            val model = SileroVad(context.assets.open("vad16k.bin"))
            val v = VocalDetector.detect(pcm, model) { onProgress(0.4f + it * 0.6f) }
            f.writeBytes(ByteArray(v.size) { (v[it] * 255).toInt().coerceIn(0, 255).toByte() })
            v
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: Throwable) {   // 디코더가 못 여는 파일, 메모리 부족 → 글자 수 비율로만 배치
            android.util.Log.w("LyricsRepository", "목소리 분석 실패: ${song.displayName}", e)
            null
        }
    }

    fun hasManual(song: Song): Boolean = readSaved(keyOf(song))?.manual == true

    fun offset(song: Song): Long = offsetPrefs.getLong(keyOf(song), 0L)
    fun setOffset(song: Song, ms: Long) = offsetPrefs.edit().putLong(keyOf(song), ms).apply()

    // ───────────────────────── 저장

    private fun readSaved(key: String): Saved? = runCatching {
        val f = File(dir, "$key.json")
        if (!f.exists()) return null
        val o = JSONObject(f.readText())
        val text = o.optString("text", "")
        val source = o.optString("source", "LRCLIB")
        val lyrics = if (text.isNotEmpty()) {
            if (o.optBoolean("synced")) Lrc.fromText(text, source) else Lyrics(false, emptyList(), text, source)
        } else null
        Saved(lyrics, o.optBoolean("manual"), o.optLong("notFoundAt", 0L))
    }.getOrNull()

    private fun writeSaved(key: String, lyrics: Lyrics, manual: Boolean) {
        val o = JSONObject()
            .put("source", lyrics.source)
            .put("synced", lyrics.synced)
            .put("text", lyrics.toText())
            .put("manual", manual)
        File(dir, "$key.json").writeText(o.toString())
    }

    private fun writeNotFound(key: String) {
        File(dir, "$key.json").writeText(JSONObject().put("notFoundAt", System.currentTimeMillis()).toString())
    }

    // ───────────────────────── 파일 안 / 옆

    fun readEmbedded(song: Song): Lyrics? =
        context.contentResolver.openFileDescriptor(song.uri, "r")?.use { pfd ->
            FileInputStream(pfd.fileDescriptor).channel.use { ch -> EmbeddedLyrics.read(ch) }
        }

    fun readSidecar(song: Song): Lyrics? {
        // 1) 같은 폴더의 .lrc 를 직접 읽기 (안드로이드 10 이하, 또는 읽기가 허용된 경우)
        song.filePath?.let { path ->
            val base = path.substringBeforeLast('.')
            for (cand in listOf("$base.lrc", "$base.ko.lrc", "$base.LRC")) {
                val f = File(cand)
                if (runCatching { f.canRead() }.getOrDefault(false)) {
                    return Lrc.fromText(f.readText(), "LRC 파일")
                }
            }
        }
        // 2) 설정에서 연결한 폴더
        val index = lrcIndex ?: rebuildLrcIndex().let { lrcIndex } ?: return null
        val uri = index[normName(song.fileBaseName)] ?: index[normName(song.title)] ?: return null
        val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: return null
        return Lrc.fromText(text.removePrefix("﻿"), "LRC 파일")
    }

    /** 연결된 폴더의 .lrc 목록을 다시 읽는다. 반환: 찾은 개수 */
    fun rebuildLrcIndex(): Int {
        val tree = prefs.lrcFolderUri?.let(Uri::parse)
        if (tree == null) {
            lrcIndex = emptyMap(); return 0
        }
        val map = HashMap<String, Uri>()
        runCatching {
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            walk(tree, rootId, 0, map)
        }
        lrcIndex = map
        return map.size
    }

    private fun walk(tree: Uri, docId: String, depth: Int, out: MutableMap<String, Uri>) {
        if (depth > 5 || out.size > 20_000) return
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val dirs = ArrayList<String>()
        context.contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val name = c.getString(1) ?: continue
                val mime = c.getString(2)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    dirs += id
                } else if (name.endsWith(".lrc", ignoreCase = true)) {
                    val base = name.dropLast(4)
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    out.putIfAbsent(normName(base), uri)
                    // "노래.ko.lrc" 도 "노래" 로 찾을 수 있게
                    Regex("""\.[a-z]{2}(-[A-Za-z]+)?$""").find(base)?.let { out.putIfAbsent(normName(base.removeSuffix(it.value)), uri) }
                }
            }
        }
        dirs.forEach { walk(tree, it, depth + 1, out) }
    }

    fun invalidateLrcIndex() {
        lrcIndex = null
    }

    companion object {
        fun normName(s: String): String = TitleParser.norm(s)
    }
}
