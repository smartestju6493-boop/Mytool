package kr.lyricplayer.lyrics

/** gap: 문단이 바뀌는 줄 (화면에서 위에 여백을 둔다) */
data class LyricLine(val timeMs: Long, val text: String, val gap: Boolean = false)

/** 줄 시간이 어디서 왔는지 */
enum class SyncKind {
    /** 가사 자체에 시간이 들어 있음 (LRC) */
    GIVEN,
    /** 같은 노래의 시간 있는 가사에서 옮겨 옴 */
    MATCHED,
    /** 노래 소리를 듣고 자동으로 붙임 */
    AUTO,
    /** 사용자가 직접 맞춤 */
    MANUAL,
}

data class Lyrics(
    val synced: Boolean,
    val lines: List<LyricLine>,
    val plain: String,
    /** 화면에 보여줄 출처 (예: "LRCLIB", "파일 내장 가사", "직접 입력") */
    val source: String,
    val kind: SyncKind = SyncKind.GIVEN,
    /** 사용자가 맞춘 줄 번호 → 시간 */
    val anchors: Map<Int, Long> = emptyMap(),
) {
    val isEmpty: Boolean
        get() = if (synced) lines.none { it.text.isNotBlank() } else plain.isBlank()

    /** 저장·편집용 텍스트. 시간이 들어 있던 가사면 LRC 형식, 우리가 시간을 붙인 가사면 원래 글 그대로 */
    fun toText(): String = if (synced && kind == SyncKind.GIVEN) Lrc.format(lines) else plain

    /** 우리가 붙인 시간을 뗀 원래 가사 */
    fun untimed(): Lyrics = if (synced && kind != SyncKind.GIVEN) Lyrics(false, emptyList(), plain, source) else this
}

object Lrc {
    private val TIME = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val WORD_TIME = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")
    private val OFFSET = Regex("""^\[offset:\s*([+-]?\d+)]""", RegexOption.IGNORE_CASE)

    fun hasTimestamps(text: String): Boolean =
        text.lineSequence().count { TIME.containsMatchIn(it) } >= 2

    /**
     * LRC → 시간순 줄 목록.
     * 같은 시간에 여러 줄(원문 + 번역)이 있으면 한 칸에 줄바꿈으로 묶는다.
     * 빈 줄(간주 구간)은 그대로 둔다.
     */
    fun parse(text: String): List<LyricLine> {
        var offset = 0L
        val raw = ArrayList<LyricLine>()
        for (line in text.lineSequence()) {
            val t = line.trim()
            OFFSET.find(t)?.let { offset = it.groupValues[1].toLongOrNull() ?: 0L; return@let }
            val stamps = TIME.findAll(t).toList()
            if (stamps.isEmpty()) continue
            val body = TIME.replace(t, "").let { WORD_TIME.replace(it, "") }.trim()
            for (m in stamps) {
                val min = m.groupValues[1].toLong()
                val sec = m.groupValues[2].toLong()
                val frac = m.groupValues[3]
                val fracMs = when (frac.length) {
                    0 -> 0L
                    1 -> frac.toLong() * 100
                    2 -> frac.toLong() * 10
                    else -> frac.take(3).toLong()
                }
                val ms = (min * 60 + sec) * 1000 + fracMs - offset
                raw += LyricLine(ms.coerceAtLeast(0), body)
            }
        }
        raw.sortBy { it.timeMs }
        // 같은 시간 묶기
        val out = ArrayList<LyricLine>()
        for (l in raw) {
            val last = out.lastOrNull()
            if (last != null && last.timeMs == l.timeMs && l.text.isNotBlank() && last.text.isNotBlank()) {
                out[out.size - 1] = last.copy(text = last.text + "\n" + l.text)
            } else if (last != null && last.timeMs == l.timeMs && l.text.isBlank()) {
                continue
            } else {
                out += l
            }
        }
        // 맨 끝의 빈 줄 정리
        while (out.isNotEmpty() && out.last().text.isBlank()) out.removeAt(out.size - 1)
        return out
    }

    fun fromText(text: String, source: String): Lyrics {
        val clean = text.replace("\r\n", "\n").replace('\r', '\n').trim('\n', ' ')
        return if (hasTimestamps(clean)) {
            val lines = parse(clean)
            Lyrics(true, lines, lines.joinToString("\n") { it.text }, source)
        } else {
            // [ti:..] 같은 머리 태그만 있는 일반 가사면 태그 줄은 뺀다
            val plain = clean.lineSequence()
                .filterNot { Regex("""^\[(ti|ar|al|by|length|re|ve|offset):.*]$""", RegexOption.IGNORE_CASE).matches(it.trim()) }
                .joinToString("\n").trim('\n')
            Lyrics(false, emptyList(), plain, source)
        }
    }

    fun format(lines: List<LyricLine>): String = buildString {
        for (l in lines) {
            val parts = if (l.text.isEmpty()) listOf("") else l.text.split('\n')
            for (p in parts) {
                append(stamp(l.timeMs)).append(p).append('\n')
            }
        }
    }

    fun stamp(ms: Long): String {
        val cs = (ms.coerceAtLeast(0) + 5) / 10
        val m = cs / 6000
        val s = (cs % 6000) / 100
        val c = cs % 100
        return "[%02d:%02d.%02d]".format(m, s, c)
    }

    /** position 에 해당하는 줄 (첫 줄 전이면 -1). offsetMs 만큼 가사를 늦게 보여준다. */
    fun currentIndex(lines: List<LyricLine>, positionMs: Long, offsetMs: Long = 0): Int {
        if (lines.isEmpty()) return -1
        val p = positionMs - offsetMs
        var lo = 0
        var hi = lines.size - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= p) {
                ans = mid; lo = mid + 1
            } else hi = mid - 1
        }
        return ans
    }
}
