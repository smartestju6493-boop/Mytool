package kr.lyricplayer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import kr.lyricplayer.lyrics.TitleParser
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 앨범 그림이 없는 곡의 커버를 직접 그린다.
 * 같은 가수는 같은 색, 곡마다 다른 무늬. 제목에서 정해지므로 언제 그려도 같은 그림이 나온다.
 */
object CoverArt {

    /** 바탕, 무늬 1, 무늬 2, 무늬 3 */
    private val PALETTES = listOf(
        ints(0xFFF4A024, 0xFF1D3557, 0xFFF7E9D0, 0xFFD94A2B), // 감귤
        ints(0xFFE5446D, 0xFF1B4332, 0xFFFFD6E0, 0xFF52B788), // 수박
        ints(0xFF1763B6, 0xFFF9C846, 0xFFEAF4FF, 0xFF0B2545), // 바다
        ints(0xFF5B2A86, 0xFFF7B2CF, 0xFFFFD23F, 0xFF2A1245), // 포도
        ints(0xFF2F5D50, 0xFFE9C46A, 0xFFF1FAEE, 0xFFE76F51), // 이끼
        ints(0xFFB23A2E, 0xFFF3D9B1, 0xFF2B2D42, 0xFFF08A5D), // 벽돌
        ints(0xFF8ECAE6, 0xFF023047, 0xFFFFB703, 0xFFFFFFFF), // 하늘
        ints(0xFFB8A1E3, 0xFF3D2C8D, 0xFFFFF1C1, 0xFFFF7A8A), // 라일락
        ints(0xFF3A3F4B, 0xFFE8E6E1, 0xFFF25F4C, 0xFF8D99AE), // 먹
        ints(0xFFF7DC3B, 0xFF222E50, 0xFFEF5B5B, 0xFFFFFFFF), // 레몬
        ints(0xFF118A8B, 0xFFFDEBD0, 0xFFF95738, 0xFF073B3A), // 청록
        ints(0xFFFFB4A2, 0xFF6D2E46, 0xFFFFE8D6, 0xFFB5446E), // 살구
        ints(0xFF1F2A52, 0xFFF26CA7, 0xFF8FE3FF, 0xFFF2E94E), // 밤
        ints(0xFFD9C5A0, 0xFF3A5A40, 0xFFA3492F, 0xFFF7F3E8), // 모래
    )

    /** 재생 화면 배경에 쓸 색의 번호. 노랑·모래처럼 어둡게 하면 칙칙해지는 바탕은 대신 짙은 무늬 색을 쓴다 */
    private val FIELD = intArrayOf(1, 0, 0, 0, 0, 0, 1, 1, 0, 1, 0, 1, 0, 1)

    private fun ints(vararg v: Long) = IntArray(v.size) { v[it].toInt() }

    const val PATTERNS = 10

    class Spec(val palette: IntArray, val field: Int, val pattern: Int, val seed: Int, val letter: String)

    fun spec(title: String, artist: String?): Spec {
        val g = TitleParser.guess(title, artist)
        val track = g.track.ifBlank { title }
        val th = mix(track.hashCode())
        val who = g.artist?.takeIf { it.isNotBlank() && it != "<unknown>" }
        val ph = if (who != null) mix(TitleParser.norm(who).hashCode() * 31 + 7) else mix(th + 99)
        val letter = track.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "♪"
        val k = Math.floorMod(ph, PALETTES.size)
        return Spec(PALETTES[k], FIELD[k], Math.floorMod(th, PATTERNS), th, letter)
    }

    /** 한 가지 무늬를 억지로 골라 그려 볼 때 (테스트) */
    internal fun spec(palette: Int, pattern: Int, letter: String) = Spec(PALETTES[palette % PALETTES.size], FIELD[palette % PALETTES.size], pattern, palette * 7919 + pattern, letter)

    fun tone(spec: Spec): SongTone = SongTone(spec.palette[spec.field], spec.palette.filterIndexed { i, _ -> i != spec.field }.maxBy { saturation(it) * 0.7f + brightness(it) * 0.3f })

    fun bitmap(spec: Spec, size: Int): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        draw(Canvas(b), size.toFloat(), spec)
        return b
    }

    /** 해시를 고르게 흩뜨린다 (제목 한 글자 차이도 다른 무늬가 되도록) */
    private fun mix(h: Int): Int {
        var x = h
        x = (x xor (x ushr 16)) * 0x45d9f3b
        x = (x xor (x ushr 16)) * 0x45d9f3b
        return x xor (x ushr 16)
    }

    private fun draw(c: Canvas, size: Float, s: Spec) {
        c.scale(size / 100f, size / 100f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val (bg, a, b, d) = s.palette
        c.drawColor(bg)
        fun bit(n: Int) = (s.seed ushr n) and 1 == 1
        fun num(n: Int, mod: Int) = Math.floorMod(s.seed ushr n, mod)
        if (bit(3) && s.pattern != 7) c.rotate(90f * num(5, 4), 50f, 50f)
        when (s.pattern) {
            0 -> { // 쌓인 반원
                val col = intArrayOf(a, b, d)
                for (i in 0 until 4) {
                    p.color = col[(i + num(8, 3)) % 3]
                    val y = 100f - i * 25f
                    val x = if (i % 2 == 0) 0f else 50f
                    c.drawArc(RectF(x - 25f, y - 25f, x + 25f + 50f, y + 75f - 25f), 180f, 180f, true, p)
                    p.color = col[(i + 1 + num(8, 3)) % 3]
                    c.drawCircle(if (i % 2 == 0) 87f else 12f, y - 12f, 8f, p)
                }
            }
            1 -> { // 모서리에서 퍼지는 고리
                val col = intArrayOf(a, b, d, bg)
                for (i in 0 until 7) { p.color = col[i % 4]; c.drawCircle(18f, 88f, 98f - i * 14f, p) }
            }
            2 -> { // 물결
                val col = intArrayOf(b, a, d, a)
                for (i in 0 until 4) {
                    p.color = col[i]
                    val y = 34f + i * 18f
                    val path = Path().apply {
                        moveTo(-5f, 105f); lineTo(-5f, y)
                        for (x in -5..105) lineTo(x.toFloat(), y + sin((x / 100f * 2.2f + i * 0.31f + num(9, 7) / 7f) * 2 * PI).toFloat() * 7f)
                        lineTo(105f, 105f); close()
                    }
                    c.drawPath(path, p)
                }
                p.color = d; c.drawCircle(74f, 19f, 9f, p)
            }
            3 -> { // 사분원 타일
                val col = intArrayOf(a, b, d)
                for (r in 0 until 3) for (k in 0 until 3) {
                    val i = r * 3 + k
                    val q = 100f / 3
                    val x = k * q
                    val y = r * q
                    if (Math.floorMod(s.seed ushr i, 3) == 0) { p.color = col[(i + 1) % 3]; c.drawRect(x, y, x + q + .2f, y + q + .2f, p) }
                    p.color = col[i % 3]
                    val cx = if ((s.seed ushr (i + 2)) and 1 == 0) x else x + q
                    val cy = if ((s.seed ushr (i + 5)) and 1 == 0) y else y + q
                    c.save(); c.clipRect(x, y, x + q + .2f, y + q + .2f); c.drawCircle(cx, cy, q, p); c.restore()
                }
            }
            4 -> { // 해와 수평선
                p.color = b; c.drawCircle(50f, 48f, 32f, p)
                p.color = bg; for (i in 0 until 5) c.drawRect(0f, 52f + i * 7f, 100f, 53.4f + i * 7.9f, p)
                p.color = a; c.drawRect(0f, 80f, 100f, 100f, p)
                p.color = d; c.drawRect(0f, 80f, 100f, 83f, p)
            }
            5 -> { // 꽃잎
                val n = 6 + num(8, 4)
                p.color = a
                c.save(); c.translate(50f, 50f)
                repeat(n) { c.drawOval(RectF(-11f, -47f, 11f, -8f), p); c.rotate(360f / n) }
                c.restore()
                p.color = b; c.drawCircle(50f, 50f, 15f, p)
                p.color = d; c.drawCircle(50f, 50f, 6f, p)
            }
            6 -> { // 사선 줄무늬와 원
                p.color = a
                c.save(); c.rotate(-35f, 50f, 50f)
                for (i in -3..8) c.drawRect(-60f, i * 18f, 160f, i * 18f + 8f, p)
                c.restore()
                p.color = b; c.drawCircle(62f, 40f, 27f, p)
                p.color = d; c.drawCircle(62f, 40f, 10f, p)
            }
            7 -> { // 첫 글자를 크게
                p.color = if (bit(6)) a else d
                c.drawCircle(if (bit(4)) 22f else 80f, 26f, 40f, p)
                p.color = b; c.drawRect(0f, 86f, 100f, 100f, p)
                p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                p.textSize = 92f; p.textAlign = Paint.Align.CENTER
                p.color = if (bit(6)) b else a
                val r = android.graphics.Rect()
                p.getTextBounds(s.letter, 0, s.letter.length, r)
                c.drawText(s.letter, 50f, 50f - r.exactCenterY(), p)
            }
            8 -> { // 겹친 아치
                val col = intArrayOf(a, b, d, bg, a)
                for (i in 0 until 5) {
                    p.color = col[i]
                    val w = 43f - i * 8.6f
                    c.drawRoundRect(RectF(50f - w, 14f + i * 9f, 50f + w, 160f), w, w, p)
                }
            }
            else -> { // 음량 막대
                val col = intArrayOf(a, b, d)
                for (i in 0 until 7) {
                    p.color = col[(i + num(4, 3)) % 3]
                    val h = 22f + 62f * (0.5f + 0.5f * sin((i * 1.7f + num(8, 11)).toDouble()).toFloat())
                    val x = 5f + i * 13.2f
                    c.drawRoundRect(RectF(x, 100f - h, x + 10.4f, 112f), 5.2f, 5.2f, p)
                }
                p.color = col[num(9, 3)]
                c.drawCircle(50f + 34f * cos(num(7, 9).toDouble()).toFloat(), 14f, 7f, p)
            }
        }
    }

    private fun saturation(c: Int): Float {
        val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255
        val mx = maxOf(r, g, b)
        return if (mx == 0) 0f else (mx - minOf(r, g, b)) / mx.toFloat()
    }

    private fun brightness(c: Int) = maxOf(c shr 16 and 255, c shr 8 and 255, c and 255) / 255f
}

/** 곡의 대표 색 (ARGB). main: 화면 바탕, pop: 강조 */
data class SongTone(val main: Int, val pop: Int) {
    companion object {
        val NEUTRAL = SongTone(0xFF3A4570.toInt(), 0xFFF2B22E.toInt())

        /** 앨범 그림에서 대표 색 두 가지를 고른다 */
        fun of(bmp: Bitmap): SongTone {
            val n = 32
            val small = Bitmap.createScaledBitmap(bmp.softwareCopy(), n, n, true)
            val px = IntArray(n * n).also { small.getPixels(it, 0, n, 0, 0, n, n) }
            return of(px)
        }

        internal fun of(px: IntArray): SongTone {
            val bins = 24
            val w = FloatArray(bins)
            val sum = Array(bins) { FloatArray(3) }
            val hsv = FloatArray(3)
            var ar = 0f; var ag = 0f; var ab = 0f
            for (c in px) {
                val r = (c shr 16 and 255) / 255f; val g = (c shr 8 and 255) / 255f; val b = (c and 255) / 255f
                ar += r; ag += g; ab += b
                rgbToHsv(r, g, b, hsv)
                if (hsv[1] < 0.18f || hsv[2] < 0.15f) continue
                val k = (hsv[0] / 360f * bins).toInt().coerceIn(0, bins - 1)
                val q = hsv[1] * hsv[1] * hsv[2]
                w[k] += q; sum[k][0] += r * q; sum[k][1] += g * q; sum[k][2] += b * q
            }
            val total = w.sum()
            if (total < px.size * 0.012f) {   // 거의 흑백 그림
                val c = argb(ar / px.size, ag / px.size, ab / px.size)
                return SongTone(c, NEUTRAL.pop)
            }
            fun color(k: Int) = argb(sum[k][0] / w[k], sum[k][1] / w[k], sum[k][2] / w[k])
            val m = w.indices.maxBy { w[it] }
            val second = w.indices.filter { minOf(Math.floorMod(it - m, bins), Math.floorMod(m - it, bins)) >= 3 && w[it] > total * 0.06f }.maxByOrNull { w[it] }
            // 노란 그림은 어둡게 하면 올리브색이 되므로, 다른 색이 충분히 있으면 그쪽을 바탕으로
            val yellow = (m + 0.5f) * 360f / bins in 40f..75f
            return if (yellow && second != null && w[second] > total * 0.15f) SongTone(color(second), color(m)) else SongTone(color(m), color(second ?: m))
        }

        private fun argb(r: Float, g: Float, b: Float) =
            (255 shl 24) or ((r * 255).toInt().coerceIn(0, 255) shl 16) or ((g * 255).toInt().coerceIn(0, 255) shl 8) or (b * 255).toInt().coerceIn(0, 255)

        internal fun rgbToHsv(r: Float, g: Float, b: Float, out: FloatArray) {
            val mx = maxOf(r, g, b); val mn = minOf(r, g, b); val d = mx - mn
            out[2] = mx; out[1] = if (mx == 0f) 0f else d / mx
            out[0] = when {
                d == 0f -> 0f
                mx == r -> 60f * (((g - b) / d) % 6f)
                mx == g -> 60f * ((b - r) / d + 2f)
                else -> 60f * ((r - g) / d + 4f)
            }.let { if (it < 0) it + 360f else it }
        }
    }
}

/** 안드로이드가 준 HARDWARE 비트맵은 픽셀을 못 읽으므로 옮겨 담는다 */
fun Bitmap.softwareCopy(): Bitmap = if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) else this
