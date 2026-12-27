package kr.lyricplayer.lyrics

import java.text.Normalizer

/**
 * 유튜브식 제목에서 가수 / 곡명을 추정한다. (PC 추출기 lyrics_service.py 와 같은 규칙)
 *  "10CM - 너에게 닿기를 [가사/Lyrics]"     → 10CM / 너에게 닿기를
 *  "Chinozo 'グッバイ宣言' feat.FloweR"      → Chinozo / グッバイ宣言
 *  "[최초 공개] 안예은 - 낮에 뜨는 달 M/V"    → 안예은 / 낮에 뜨는 달
 */
object TitleParser {

    data class Guess(val artist: String?, val track: String) {
        val query: String get() = listOfNotNull(artist, track).joinToString(" ")
    }

    private val NOISE = listOf(
        "가사", "lyrics", "lyric", "audio", "official", "m/v", "mv", "music video", "video", "공식",
        "최초 공개", "최초공개", "번역", "발음", "자막", "color coded", "han/rom/eng", "eng sub", "kor sub",
        "sub", "1시간", "1 hour", "hour", "반복", "visualizer", "teaser", "live", "clip", "hd", "hq",
        "4k", "full", "ver.", "version", "remaster", "prod", "feat", "ft.", "cover", "직키픽",
        "그냥자막", "karaoke", "inst", "mr", "performance", "special", "playlist", "플레이리스트",
    )
    private const val Q_OPEN = "'‘\"“「『"
    private const val Q_CLOSE = "'’\"”」』"
    private val SEP = Regex("""\s+[-–—_]\s+|\s*[|｜]\s*""")
    private val BRACKETS = Regex("""\[[^\]]*]|【[^】]*】|〔[^〕]*〕""")
    private val PARENS = Regex("""[(（]([^)）]*)[)）]""")
    private val FEAT_TAIL = Regex("""\s(feat\.?|ft\.?|featuring)\s.*$""", RegexOption.IGNORE_CASE)
    private val FEAT_PAREN = Regex("""\s*[(（][^)）]*\b(feat|ft|with|prod)\b[^)）]*[)）]""", RegexOption.IGNORE_CASE)
    private val TAIL_NOISE = Regex("""(\s|^)(official\s+)?(m/v|mv|lyrics?|audio|가사|official\s+video)\s*$""", RegexOption.IGNORE_CASE)
    private val QUOTED = Regex("""^([^$Q_OPEN]+?)\s*[$Q_OPEN]([^$Q_CLOSE]+)[$Q_CLOSE]""")

    private fun stripSymbols(s: String): String = buildString {
        for (ch in s) {
            val type = Character.getType(ch)
            if (type == Character.OTHER_SYMBOL.toInt() || type == Character.MODIFIER_SYMBOL.toInt() ||
                type == Character.SURROGATE.toInt() || type == Character.PRIVATE_USE.toInt() ||
                ch.code in 0xFE00..0xFE0F || ch.code == 0x200D
            ) continue
            append(ch)
        }
    }

    private fun hasNoise(seg: String): Boolean {
        val s = seg.lowercase()
        return NOISE.any { s.contains(it) }
    }

    private fun trimEdges(s: String) = s.trim(' ', '-', '–', '—', '|', '·', ',', '.', '~')

    fun clean(raw: String): String {
        var t = Normalizer.normalize(raw, Normalizer.Form.NFC)
        if ("_-_" in t || (t.count { it == '_' } >= 2 && ' ' !in t)) t = t.replace('_', ' ')
        t = stripSymbols(t)
        t = BRACKETS.replace(t, " ")
        t = PARENS.replace(t) { m -> if (hasNoise(m.groupValues[1])) " " else m.value }
        t = FEAT_TAIL.replace(t, " ")
        t = TAIL_NOISE.replace(t, " ")
        t = t.replace(Regex("\\s+"), " ")
        return trimEdges(t)
    }

    fun stripFeat(s: String): String {
        var t = FEAT_PAREN.replace(s, "")
        t = FEAT_TAIL.replace(t, "")
        return t.trim(' ', '-', '–', '—', '|', '·', ',', '.', '~', '\'', '"')
    }

    fun guess(title: String, artistTag: String? = null): Guess {
        val cleaned = clean(title)
        var artist: String? = null
        var track = cleaned
        val q = QUOTED.find(cleaned)
        if (q != null && q.groupValues[1].isNotBlank()) {
            artist = q.groupValues[1].trim()
            track = q.groupValues[2].trim()
        } else {
            val parts = cleaned.split(SEP).map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size >= 2) {
                artist = parts[0]; track = parts[1]
            }
        }
        val tag = artistTag?.takeIf { it.isNotBlank() && it != "<unknown>" }
        if (tag != null) {
            // 태그에 가수가 있으면 태그를 믿고, 제목이 '가수 - 곡'이면 곡 부분만 쓴다
            if (artist != null && !similar(artist, tag) && similar(track, tag)) track = artist
            artist = tag
        }
        track = stripFeat(track).ifBlank { cleaned }
        artist = artist?.let { stripFeat(it) }?.ifBlank { null }
        return Guess(artist, track)
    }

    /** "NewJeans (뉴진스)" → [원래, "NewJeans", "뉴진스"] */
    fun variants(name: String?): List<String> {
        if (name.isNullOrBlank()) return emptyList()
        val out = mutableListOf(name.trim())
        val m = Regex("""^(.*?)\s*[(（]([^)）]+)[)）]\s*(.*)$""").find(name)
        if (m != null) {
            val outer = (m.groupValues[1] + " " + m.groupValues[3]).trim()
            val inner = m.groupValues[2].trim()
            listOf(outer, inner).filter { it.isNotEmpty() && it !in out }.forEach { out += it }
        }
        return out
    }

    fun norm(s: String?): String =
        Normalizer.normalize(s ?: "", Normalizer.Form.NFKC).lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "")

    fun similarity(a: String?, b: String?): Double {
        val na = norm(a)
        val nb = norm(b)
        if (na.isEmpty() || nb.isEmpty()) return 0.0
        if (na == nb) return 1.0
        var r = ratio(na, nb)
        if (na.length >= 2 && nb.length >= 2 && (na in nb || nb in na)) r = maxOf(r, 0.88)
        return r
    }

    private fun similar(a: String, b: String) = similarity(a, b) >= 0.8

    /** difflib.SequenceMatcher.ratio 와 비슷한 값 (2*LCS/전체길이) */
    private fun ratio(a: String, b: String): Double {
        val dp = IntArray(b.length + 1)
        for (i in 1..a.length) {
            var prev = 0
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = if (a[i - 1] == b[j - 1]) prev + 1 else maxOf(dp[j], dp[j - 1])
                prev = tmp
            }
        }
        return 2.0 * dp[b.length] / (a.length + b.length)
    }
}
