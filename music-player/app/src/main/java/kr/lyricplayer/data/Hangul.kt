package kr.lyricplayer.data

object Hangul {
    private const val CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
    private const val BASE = 0xAC00
    private const val LAST = 0xD7A3

    /** 빠른 이동 막대에 보여줄 한글 자음 */
    val KOREAN_INDEX = listOf("ㄱ", "ㄴ", "ㄷ", "ㄹ", "ㅁ", "ㅂ", "ㅅ", "ㅇ", "ㅈ", "ㅊ", "ㅋ", "ㅌ", "ㅍ", "ㅎ")
    val ALPHA_INDEX = ('A'..'Z').map { it.toString() }

    private val DOUBLE_TO_BASE = mapOf('ㄲ' to 'ㄱ', 'ㄸ' to 'ㄷ', 'ㅃ' to 'ㅂ', 'ㅆ' to 'ㅅ', 'ㅉ' to 'ㅈ')

    fun chosungOf(c: Char): Char? {
        val code = c.code
        if (code in BASE..LAST) return CHO[(code - BASE) / 588]
        if (c in CHO) return c
        return null
    }

    fun chosungString(text: String): String {
        val sb = StringBuilder()
        for (c in text) {
            chosungOf(c)?.let { sb.append(it) }
        }
        return sb.toString()
    }

    fun isChosungQuery(q: String): Boolean = q.isNotEmpty() && q.all { it in CHO }

    /** 정렬된 목록의 구역 이름: 한글은 자음(쌍자음은 기본 자음), 영문은 대문자, 나머지는 # */
    fun sectionOf(text: String): String {
        val c = text.trimStart().firstOrNull() ?: return "#"
        chosungOf(c)?.let { return (DOUBLE_TO_BASE[it] ?: it).toString() }
        val u = c.uppercaseChar()
        if (u in 'A'..'Z') return u.toString()
        return "#"
    }
}
