package kr.lyricplayer.lyrics

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** 시간 정보 없는 가사의 한 묶음 (보통 한 줄, 일본 노래면 원문+발음+번역) */
data class LyricGroup(val text: String, val weight: Float, val afterBreak: Boolean)

/**
 * 시간 정보가 없는 가사에 시간을 붙인다.
 *  1. [transfer]  같은 노래의 '시간이 있는 가사'(LRCLIB, 유튜브 자막 등)와 글자를 맞춰 시간을 옮겨 온다
 *  2. [solve]     목소리 구간(VocalDetector)에 글자 수 비율로 줄을 배치한다
 *  사용자가 맞춘 줄(anchors)은 항상 그대로 지키고, 나머지 줄만 다시 계산한다.
 */
object LyricTimer {

    // ───────────────────────── 줄 묶기

    private val KANA = Regex("[\\u3040-\\u30ff]")
    private val JP = Regex("[\\u3040-\\u30ff\\u4e00-\\u9fff]")
    private val HANGUL = Regex("[가-힣]")

    fun groups(plain: String): List<LyricGroup> {
        val rows = plain.replace("\r\n", "\n").split('\n').map { it.trim() }
        val texts = rows.filter { it.isNotEmpty() }
        if (texts.isEmpty()) return emptyList()
        // 블로그에서 복사하면 줄마다 빈 줄이 끼는 경우가 많다 → 그때는 빈 줄을 문단 구분으로 보지 않는다
        var breaks = 0
        for (i in 1 until rows.size) if (rows[i].isEmpty() && rows[i - 1].isNotEmpty()) breaks++
        val ignoreBreaks = texts.size >= 4 && breaks > texts.size * 0.6

        // 가나가 들어간 줄 바로 다음이 한글 줄인 경우가 많으면 '원문 / 발음 / 번역' 가사
        var kana = 0
        var pair = 0
        for (i in texts.indices) if (KANA.containsMatchIn(texts[i])) {
            kana++
            val nx = texts.getOrNull(i + 1)
            if (nx != null && !JP.containsMatchIn(nx) && HANGUL.containsMatchIn(nx)) pair++
        }
        val japanese = kana >= 3 && pair >= kana * 0.6

        val out = ArrayList<LyricGroup>()
        var cur = ArrayList<String>()
        var brk = false
        var pendingBreak = false
        fun flush() {
            if (cur.isNotEmpty()) out += LyricGroup(cur.joinToString("\n"), weight(cur[0]), brk && out.isNotEmpty())
            cur = ArrayList()
        }
        for (row in rows) {
            if (row.isEmpty()) {
                if (!ignoreBreaks) pendingBreak = true
                continue
            }
            val attach = japanese && cur.isNotEmpty() && cur.size < 3 && !pendingBreak &&
                JP.containsMatchIn(cur[0]) && !JP.containsMatchIn(row) && HANGUL.containsMatchIn(row)
            if (attach) {
                cur += row
            } else {
                flush()
                brk = pendingBreak
                cur += row
            }
            pendingBreak = false
        }
        flush()
        return out
    }

    /** 부르는 데 걸리는 길이의 대략적인 비율 (음절 수) */
    fun weight(line: String): Float {
        val t = line.replace(Regex("\\[[^]]*]|\\([^)]*\\)"), "").ifBlank { line }
        var n = 0f
        for (c in t) n += when (c) {
            in '가'..'힣', in '\u3040'..'\u30ff' -> 1f
            in '\u4e00'..'\u9fff' -> 2f
            in '0'..'9' -> 1.5f
            else -> 0f
        }
        for (w in Regex("[A-Za-z']+").findAll(t)) n += max(1, Regex("[aeiouy]+").findAll(w.value.lowercase()).count())
        return max(2f, n)
    }

    // ───────────────────────── 소리에 맞춰 배치

    private const val S = VocalDetector.STEP_MS / 1000f

    /** 사용자가 맞춘 줄과 어긋나는(순서가 뒤집히는) 예전 기준점은 뺀다 */
    fun addAnchor(anchors: Map<Int, Long>, index: Int, timeMs: Long): Map<Int, Long> =
        anchors.filter { (i, t) -> (i < index && t < timeMs) || (i > index && t > timeMs) } + (index to timeMs)

    fun solve(groups: List<LyricGroup>, durationMs: Long, vocal: FloatArray?, anchors: Map<Int, Long> = emptyMap()): LongArray {
        val count = groups.size
        if (count == 0) return LongArray(0)
        val n = max(1, (durationMs / VocalDetector.STEP_MS).toInt())
        val active = activity(vocal, n)
        val onset = if (active.second) onset(vocal!!, n) else FloatArray(n)
        val on = active.first
        val cum = IntArray(n + 1)
        for (i in 0 until n) cum[i + 1] = cum[i] + if (on[i]) 1 else 0
        val total = max(1, cum[n])

        val weightSum = groups.sumOf { it.weight.toDouble() }.toFloat()
        val expect = FloatArray(count) { groups[it].weight / weightSum * total }   // 단위: 칸
        val fixed = IntArray(count) { i -> anchors[i]?.let { (it / VocalDetector.STEP_MS).toInt().coerceIn(0, n - 1) } ?: -1 }

        val inf = 1e9f
        val maxLen = (70 / S).toInt()
        val best = Array(count) { FloatArray(n) { inf } }
        val back = Array(count) { IntArray(n) }
        fun allowed(l: Int, j: Int) = if (fixed[l] >= 0) fixed[l] == j else on[j]
        fun bonus(l: Int, j: Int) = if (fixed[l] >= 0) 0f else LAMBDA * onset[j] * (if (groups[l].afterBreak) 1.5f else 1f)

        for (j in 0 until n) if (allowed(0, j)) best[0][j] = EDGE * cum[j] / expect[0] - bonus(0, j)
        val cost = FloatArray(n + 1)
        for (l in 1 until count) {
            for (d in 0..n) {
                val x = ln(max(d.toFloat(), 0.5f) / expect[l - 1])
                cost[d] = KAPPA * x * x
            }
            val prev = best[l - 1]
            val cur = best[l]
            for (j in 0 until n) {
                if (!allowed(l, j)) continue
                var b = inf
                var bi = 0
                for (i in max(0, j - maxLen)..(j - MIN_GAP)) {
                    val p = prev[i]
                    if (p >= inf) continue
                    val c = p + cost[cum[j] - cum[i]]
                    if (c < b) { b = c; bi = i }
                }
                if (b < inf) { cur[j] = b - bonus(l, j); back[l][j] = bi }
            }
        }
        var j = -1
        var b = inf
        for (k in 0 until n) {
            val p = best[count - 1][k]
            if (p >= inf) continue
            val x = ln(max((total - cum[k]).toFloat(), 0.5f) / expect[count - 1])
            val c = p + EDGE * x * x
            if (c < b) { b = c; j = k }
        }
        if (j < 0) return fallback(groups, durationMs, anchors)
        val out = LongArray(count)
        for (l in count - 1 downTo 0) {
            out[l] = anchors[l] ?: (j.toLong() * VocalDetector.STEP_MS)
            if (l > 0) j = back[l][j]
        }
        return out
    }

    // 정답 시간이 있는 두 곡 + 일부러 흔든 입력 27가지에서, 평균이 아니라 '가장 나쁜 경우'가 덜 나쁜 값으로 골랐다.
    private const val LAMBDA = 0.6f
    private const val KAPPA = 5f
    private const val EDGE = 0.5f
    private const val THRESHOLD = 0.25f
    private const val MIN_GAP = 4

    /** 칸마다 '노래 부르는 중인지'. 두 번째 값: 목소리 감지를 믿을 수 있는지 */
    private fun activity(vocal: FloatArray?, n: Int): Pair<BooleanArray, Boolean> {
        if (vocal != null && vocal.isNotEmpty()) {
            val sm = smooth(vocal, 10)
            val g = BooleanArray(n) { it < sm.size && sm[it] > THRESHOLD }
            runs(g, false) { a, b -> if ((b - a) * S < 2.5f && a > 0 && b < n) java.util.Arrays.fill(g, a, b, true) }  // 숨 쉬는 틈
            runs(g, true) { a, b -> if ((b - a) * S < 1.2f) java.util.Arrays.fill(g, a, b, false) }                    // 잡음 조각
            if (g.count { it } * S >= max(15f, n * S * 0.15f)) return g to true
        }
        val a = (n * 0.07f).toInt()
        val b = (n * 0.95f).toInt()
        return BooleanArray(n) { it in a..max(a, b) } to false
    }

    private inline fun runs(g: BooleanArray, value: Boolean, f: (Int, Int) -> Unit) {
        var i = 0
        while (i < g.size) {
            if (g[i] == value) {
                var j = i
                while (j < g.size && g[j] == value) j++
                f(i, j)
                i = j
            } else i++
        }
    }

    private fun smooth(x: FloatArray, w: Int): FloatArray {
        val c = DoubleArray(x.size + 1)
        for (i in x.indices) c[i + 1] = c[i] + x[i]
        return FloatArray(x.size) {
            val a = max(0, it - w / 2)
            val b = min(x.size, it + (w + 1) / 2)
            ((c[b] - c[a]) / w).toFloat()
        }
    }

    /** 조용하다가 목소리가 시작되는 정도 (0~1) */
    private fun onset(vocal: FloatArray, n: Int): FloatArray {
        val s = smooth(vocal, 3)
        val c = DoubleArray(s.size + 1)
        for (i in s.indices) c[i + 1] = c[i] + s[i]
        fun avg(a: Int, b: Int): Double {
            val x = a.coerceIn(0, s.size)
            val y = b.coerceIn(0, s.size)
            return if (y > x) (c[y] - c[x]) / (y - x) else 0.0
        }
        return FloatArray(n) { (avg(it, it + 6) - avg(it - 5, it)).toFloat().coerceIn(0f, 1f) }
    }

    /** 기준점이 너무 촘촘해서 풀 수 없을 때: 기준점 사이를 글자 수 비율로 채운다 */
    private fun fallback(groups: List<LyricGroup>, durationMs: Long, anchors: Map<Int, Long>): LongArray {
        val pos = DoubleArray(groups.size + 1)
        for (i in groups.indices) pos[i + 1] = pos[i] + groups[i].weight
        val keys = sortedMapOf<Int, Long>()
        keys.putAll(anchors.filterKeys { it in groups.indices })
        if (0 !in keys) keys[0] = min(durationMs * 7 / 100, keys.values.minOrNull() ?: Long.MAX_VALUE)
        keys[groups.size] = max(durationMs * 95 / 100, keys.values.max())
        val ks = keys.keys.toList()
        val out = LongArray(groups.size)
        for (k in 0 until ks.size - 1) {
            val a = ks[k]
            val b = ks[k + 1]
            val ta = keys.getValue(a)
            val tb = keys.getValue(b)
            for (i in a until b) out[i] = ta + ((pos[i] - pos[a]) / (pos[b] - pos[a]) * (tb - ta)).toLong()
        }
        return out
    }

    // ───────────────────────── 시간이 있는 가사에서 시간 옮겨 오기

    class Transfer(val times: LongArray, /** 글자가 맞은 비율 0~1 */ val coverage: Float)

    /**
     * 두 가사의 글자를 순서대로 맞춰(LCS) 시간을 옮긴다.
     * 줄 나누기가 다르거나 자동 자막처럼 글자가 조금 틀려도 된다.
     */
    fun transfer(groups: List<LyricGroup>, ref: List<LyricLine>, durationMs: Long): Transfer? {
        if (groups.isEmpty() || ref.size < 3) return null
        val a = StringBuilder()
        val aGroup = ArrayList<Int>()
        groups.forEachIndexed { gi, g -> for (c in TitleParser.norm(g.text.substringBefore('\n'))) { a.append(c); aGroup += gi } }
        val b = StringBuilder()
        val bTime = ArrayList<Long>()
        ref.forEachIndexed { i, l ->
            val t = TitleParser.norm(l.text.substringBefore('\n'))
            val next = ref.getOrNull(i + 1)?.timeMs ?: durationMs
            val len = min(max(0L, next - l.timeMs), t.length * 350L)
            t.forEachIndexed { k, c -> b.append(c); bTime += l.timeMs + if (t.isEmpty()) 0 else len * k / t.length }
        }
        val n = a.length
        val m = b.length
        if (n < 20 || m < 20 || n > 6000 || m > 6000) return null
        // LCS (방향만 저장)
        val dir = Array(n + 1) { ByteArray(m + 1) }
        var prev = IntArray(m + 1)
        for (i in 1..n) {
            val cur = IntArray(m + 1)
            for (j in 1..m) {
                if (a[i - 1] == b[j - 1]) { cur[j] = prev[j - 1] + 1; dir[i][j] = 1 }
                else if (prev[j] >= cur[j - 1]) { cur[j] = prev[j]; dir[i][j] = 2 }
                else { cur[j] = cur[j - 1]; dir[i][j] = 3 }
            }
            prev = cur
        }
        val matched = LongArray(n) { -1 }
        var i = n
        var j = m
        while (i > 0 && j > 0) when (dir[i][j].toInt()) {
            1 -> { matched[i - 1] = bTime[j - 1]; i--; j-- }
            2 -> i--
            else -> j--
        }
        val coverage = matched.count { it >= 0 }.toFloat() / n

        val anchors = LinkedHashMap<Int, Long>()
        var s = 0
        while (s < n) {
            var e = s
            while (e < n && aGroup[e] == aGroup[s]) e++
            val len = e - s
            val hits = (s until e).filter { matched[it] >= 0 }
            if (hits.size >= max(2, len * 4 / 10)) {
                // 첫 맞은 글자에서 줄 처음까지 되짚기. 멀리 떨어진 우연한 한 글자는 다음 글자와의 간격으로 걸러낸다
                val k = hits.indices.firstOrNull { h -> h + 1 >= hits.size || matched[hits[h + 1]] - matched[hits[h]] < 3000 } ?: 0
                val t = max(0L, matched[hits[k]] - (hits[k] - s) * 200L)
                val last = anchors.values.lastOrNull()
                if (last == null || t > last) anchors[aGroup[s]] = t
            }
            s = e
        }
        if (anchors.size < 3) return Transfer(LongArray(groups.size), 0f)
        return Transfer(fallback(groups, durationMs, anchors), coverage)
    }
}
