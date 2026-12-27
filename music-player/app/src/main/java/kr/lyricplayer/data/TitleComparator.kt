package kr.lyricplayer.data

import java.text.Collator
import java.util.Locale

/**
 * 목록 정렬: 숫자로 시작 → 기호([ 등)로 시작 → 글자 순서.
 * 숫자는 크기대로 (10 < 50 < 140), 글자는 한국어 사전 순서.
 */
class TitleComparator(private val collator: Collator = Collator.getInstance(Locale.KOREAN)) : Comparator<String> {

    private fun group(s: String): Int {
        val c = s.firstOrNull() ?: return 3
        return when {
            c.isDigit() -> 0
            Character.isLetter(c) -> 2
            else -> 1
        }
    }

    private fun chunks(s: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < s.length) {
            val digit = s[i].isDigit()
            var j = i
            while (j < s.length && s[j].isDigit() == digit) j++
            out += s.substring(i, j)
            i = j
        }
        return out
    }

    override fun compare(a: String, b: String): Int {
        val ta = a.trim().replace('_', ' ')
        val tb = b.trim().replace('_', ' ')
        val g = group(ta).compareTo(group(tb))
        if (g != 0) return g
        val ca = chunks(ta)
        val cb = chunks(tb)
        for (k in 0 until minOf(ca.size, cb.size)) {
            val x = ca[k]
            val y = cb[k]
            val r = if (x[0].isDigit() && y[0].isDigit()) {
                val nx = x.trimStart('0')
                val ny = y.trimStart('0')
                if (nx.length != ny.length) nx.length.compareTo(ny.length) else nx.compareTo(ny)
            } else {
                collator.compare(x, y)
            }
            if (r != 0) return r
        }
        return ca.size.compareTo(cb.size).takeIf { it != 0 } ?: collator.compare(ta, tb)
    }
}
