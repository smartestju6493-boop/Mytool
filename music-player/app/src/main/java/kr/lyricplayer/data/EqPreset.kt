package kr.lyricplayer.data

import kotlin.math.ln
import kotlin.math.roundToInt

/** 이퀄라이저 소리 모양. 기기마다 조절 가능한 음높이(대역)가 달라서, 곡선으로 정해 두고 기기에 맞춰 옮긴다 */
enum class EqPreset(val label: String, private vararg val db: Int) {
    //                   31  62 125 250 500  1k  2k  4k  8k 16k
    FLAT("기본",          0,  0,  0,  0,  0,  0,  0,  0,  0,  0),
    BASS("저음 강조",      7,  6,  5,  2,  0,  0,  0,  0,  0,  0),
    TREBLE("고음 또렷",    0,  0,  0,  0,  0,  1,  2,  4,  6,  6),
    VOCAL("목소리 또렷",  -3, -2, -1,  0,  3,  5,  5,  3,  1,  0),
    BALLAD("발라드",       2,  2,  1,  1,  2,  3,  2,  2,  3,  2),
    DANCE("댄스",          6,  6,  3,  0, -1,  0,  2,  4,  5,  4),
    HIPHOP("힙합",         7,  6,  4,  1, -1, -1,  0,  2,  3,  3),
    ROCK("록",             5,  4,  2,  0, -1, -1,  1,  3,  5,  5),
    JAZZ("재즈",           4,  3,  1,  2, -1, -1,  0,  2,  3,  4),
    CLASSIC("클래식",      4,  3,  2,  1,  0,  0, -1,  1,  3,  4),
    QUIET("작게 들을 때",  6,  5,  3,  0, -1,  0,  1,  3,  5,  6);

    /** 기기의 대역(Hz)에 맞춘 값 (mB = 1/100 dB) */
    fun levels(freqsHz: List<Int>, min: Int, max: Int): List<Int> = freqsHz.map { (dbAt(it.toDouble()) * 100).roundToInt().coerceIn(min, max) }

    private fun dbAt(hz: Double): Double {
        val x = (ln(hz.coerceIn(31.25, 16000.0) / 31.25) / ln(2.0)).coerceIn(0.0, 9.0)
        val i = x.toInt().coerceAtMost(8)
        return db[i] + (db[i + 1] - db[i]) * (x - i)
    }
}
