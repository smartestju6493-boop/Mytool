package kr.lyricplayer.lyrics

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 노래에서 '목소리가 나오는 구간' 찾기. (안드로이드 의존 없음 → PC 에서 테스트 가능)
 *
 *  스테레오 PCM → 16kHz 로 변환 → 가운데 소리(보컬)만 남김 → Silero VAD 로 32ms 마다 목소리 확률
 *
 * 반주가 큰 후렴에서는 원본 그대로 넣으면 목소리를 놓치므로, 좌우에 퍼진 악기를 줄이는 '가운데 추출'이 꼭 필요하다.
 */
object VocalDetector {
    const val RATE = 16_000
    /** 결과 한 칸의 길이 (ms) */
    const val STEP_MS = 100

    /** 100ms 칸마다의 목소리 확률 (0~1) */
    fun detect(pcm: StereoBuffer, model: SileroVad, onProgress: (Float) -> Unit = {}): FloatArray {
        val voice = extractCenter(pcm.left, pcm.right, pcm.size) { onProgress(it * 0.3f) }
        val probs = model.run(voice) { onProgress(0.3f + it * 0.7f) }
        // 32ms → 100ms
        val hop = SileroVad.CHUNK.toDouble() / RATE
        val n = (probs.size * hop * 1000 / STEP_MS).toInt()
        return FloatArray(n) { i ->
            val a = (i * STEP_MS / 1000.0 / hop).toInt()
            val b = min(probs.size - 1, ((i + 1) * STEP_MS / 1000.0 / hop).toInt())
            var s = 0f
            for (k in a..max(a, b)) s += probs[min(k, probs.size - 1)]
            s / (max(a, b) - a + 1)
        }
    }

    /** 좌우 소리가 거의 같은 성분(대개 보컬)만 남긴다. 모노 파일이면 대역만 자른다. */
    internal fun extractCenter(l: FloatArray, r: FloatArray, len: Int, onProgress: (Float) -> Unit = {}): FloatArray {
        val n = 512
        val hop = n / 2
        val win = FloatArray(n) { sin(PI * (it + 0.5) / n).toFloat() }
        val out = FloatArray(len)
        val fft = Fft(n)
        val mr = FloatArray(n)
        val mi = FloatArray(n)
        val lo = (120.0 * n / RATE).toInt()
        val hi = (6000.0 * n / RATE).toInt()
        var pos = -hop
        var count = 0
        while (pos < len) {
            // 가운데(M)를 실수부, 좌우차(S)를 허수부에 넣어 FFT 한 번으로 둘 다 구한다
            for (i in 0 until n) {
                val p = pos + i
                if (p in 0 until len) {
                    mr[i] = (l[p] + r[p]) * 0.5f * win[i]
                    mi[i] = (l[p] - r[p]) * 0.5f * win[i]
                } else {
                    mr[i] = 0f; mi[i] = 0f
                }
            }
            fft.run(mr, mi, false)
            var k = 0
            while (k <= n / 2) {
                val j = (n - k) % n
                val aR = (mr[k] + mr[j]) * 0.5f
                val aI = (mi[k] - mi[j]) * 0.5f
                val bR = (mi[k] + mi[j]) * 0.5f
                val bI = (mr[j] - mr[k]) * 0.5f
                var g = 0f
                if (k in lo..hi) {
                    val am = sqrt(aR * aR + aI * aI)
                    val bm = sqrt(bR * bR + bI * bI)
                    g = (1f - bm / (am + 1e-7f)).coerceIn(0f, 1f)
                    g *= g
                }
                mr[k] = aR * g; mi[k] = aI * g
                mr[j] = aR * g; mi[j] = -aI * g
                if (k == 0 || k == n / 2) mi[k] = 0f
                k++
            }
            fft.run(mr, mi, true)
            for (i in 0 until n) {
                val p = pos + i
                if (p in 0 until len) out[p] += mr[i] * win[i]
            }
            pos += hop
            if (++count % 512 == 0) onProgress(pos.toFloat() / len)
        }
        return out
    }
}

/** 16kHz 좌/우 소리 모음 */
class StereoBuffer(initial: Int = VocalDetector.RATE * 60) {
    var left = FloatArray(initial); private set
    var right = FloatArray(initial); private set
    var size = 0; private set

    fun add(l: Float, r: Float) {
        if (size == left.size) {
            left = left.copyOf(size * 2); right = right.copyOf(size * 2)
        }
        left[size] = l; right[size] = r; size++
    }
}

/** 임의 샘플레이트 → 16kHz (조각조각 들어오는 PCM 을 이어서 처리) */
class Resampler(private val inRate: Int, private val channels: Int, private val out: StereoBuffer) {
    private val g = gcd(VocalDetector.RATE, inRate)
    private val up = VocalDetector.RATE / g
    private val down = inRate / g
    private val half: Int
    private val taps: Int
    private val table: Array<FloatArray>
    private var hl = FloatArray(1 shl 15)
    private var hr = FloatArray(1 shl 15)
    private var have = 0          // 버퍼에 든 입력 수
    private var base = 0L         // 버퍼 0번의 입력 번호
    private var nextOut = 0L      // 다음에 만들 출력 번호

    init {
        val fc = 0.46 * min(1.0, VocalDetector.RATE.toDouble() / inRate)   // 입력 샘플레이트 기준 차단 주파수
        half = (8 / (2 * fc)).toInt() + 1
        taps = 2 * half
        table = Array(up) { phase ->
            val frac = phase.toDouble() / up
            val t = FloatArray(taps)
            var sum = 0.0
            for (i in 0 until taps) {
                val x = (i - half + 1) - frac
                val s = if (abs(x) < 1e-9) 2 * fc else sin(2 * PI * fc * x) / (PI * x)
                val w = 0.5 + 0.5 * cos(PI * (x / half).coerceIn(-1.0, 1.0))
                t[i] = (s * w).toFloat(); sum += s * w
            }
            for (i in 0 until taps) t[i] = (t[i] / sum).toFloat()
            t
        }
    }

    /** interleaved PCM (−1..1) */
    fun push(data: FloatArray, frames: Int) {
        if (have + frames > hl.size) {
            val n = max(hl.size * 2, have + frames)
            hl = hl.copyOf(n); hr = hr.copyOf(n)
        }
        for (i in 0 until frames) {
            val l = data[i * channels]
            hl[have + i] = l
            hr[have + i] = if (channels >= 2) data[i * channels + 1] else l
        }
        have += frames
        while (true) {
            val num = nextOut * down
            val center = num / up
            val phase = (num % up).toInt()
            val first = center - half + 1
            if (first + taps > base + have) break
            val t = table[phase]
            var l = 0f
            var r = 0f
            val o = (first - base).toInt()
            for (i in 0 until taps) {
                val p = o + i
                if (p >= 0) {
                    l += hl[p] * t[i]; r += hr[p] * t[i]
                }
            }
            out.add(l, r)
            nextOut++
        }
        // 다 쓴 앞부분 버리기
        val keepFrom = (nextOut * down / up - half - 1 - base).toInt()
        if (keepFrom > hl.size / 2) {
            System.arraycopy(hl, keepFrom, hl, 0, have - keepFrom)
            System.arraycopy(hr, keepFrom, hr, 0, have - keepFrom)
            have -= keepFrom; base += keepFrom
        }
    }

    private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
}

/** 2의 거듭제곱 크기 복소 FFT */
internal class Fft(private val n: Int) {
    private val cosT = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { sin(2 * PI * it / n).toFloat() }
    private val rev = IntArray(n)

    init {
        val bits = Integer.numberOfTrailingZeros(n)
        for (i in 0 until n) rev[i] = Integer.reverse(i) ushr (32 - bits)
    }

    fun run(re: FloatArray, im: FloatArray, inverse: Boolean) {
        for (i in 0 until n) {
            val j = rev[i]
            if (j > i) {
                val a = re[i]; re[i] = re[j]; re[j] = a
                val b = im[i]; im[i] = im[j]; im[j] = b
            }
        }
        var size = 2
        while (size <= n) {
            val h = size / 2
            val step = n / size
            var s = 0
            while (s < n) {
                var t = 0
                for (k in s until s + h) {
                    val c = cosT[t]
                    val d = if (inverse) sinT[t] else -sinT[t]
                    val xr = re[k + h] * c - im[k + h] * d
                    val xi = re[k + h] * d + im[k + h] * c
                    re[k + h] = re[k] - xr; im[k + h] = im[k] - xi
                    re[k] += xr; im[k] += xi
                    t += step
                }
                s += size
            }
            size *= 2
        }
        if (inverse) for (i in 0 until n) {
            re[i] /= n; im[i] /= n
        }
    }
}

/** 내적. 네 갈래로 나눠 더하면 폰(ART)에서도 빠르다 */
private fun dot(a: FloatArray, ao: Int, b: FloatArray, bo: Int, n: Int): Float {
    var s0 = 0f
    var s1 = 0f
    var s2 = 0f
    var s3 = 0f
    var i = 0
    while (i + 3 < n) {
        s0 += a[ao + i] * b[bo + i]
        s1 += a[ao + i + 1] * b[bo + i + 1]
        s2 += a[ao + i + 2] * b[bo + i + 2]
        s3 += a[ao + i + 3] * b[bo + i + 3]
        i += 4
    }
    while (i < n) {
        s0 += a[ao + i] * b[bo + i]; i++
    }
    return s0 + s1 + s2 + s3
}

/**
 * Silero VAD v6 (16kHz) 를 그대로 옮긴 것. 가중치는 assets/vad16k.bin (MIT 라이선스, vad16k-LICENSE.txt)
 * STFT(합성곱) → Conv 4층 → LSTM → 확률
 */
class SileroVad(input: InputStream) {
    private val hann = FloatArray(256) { (0.5 - 0.5 * cos(2 * PI * it / 256)).toFloat() }
    private val fft = Fft(256)
    private val re = FloatArray(256)
    private val im = FloatArray(256)
    private val c1: Conv
    private val c2: Conv
    private val c3: Conv
    private val c4: Conv
    private val wih: FloatArray
    private val bih: FloatArray
    private val whh: FloatArray
    private val bhh: FloatArray
    private val fw: FloatArray
    private val fb: FloatArray

    private class Conv(val cin: Int, val cout: Int, val stride: Int, val w: FloatArray, val b: FloatArray) {
        /** x: [cin][tin] 을 t*cin+c 순서로 담은 배열 (kernel 3, padding 1, relu) */
        fun run(x: FloatArray, tin: Int): FloatArray {
            val tout = (tin + 2 - 3) / stride + 1
            val y = FloatArray(tout * cout)
            for (t in 0 until tout) for (o in 0 until cout) {
                var s = b[o]
                for (k in 0 until 3) {
                    val ti = t * stride + k - 1
                    if (ti < 0 || ti >= tin) continue
                    s += dot(w, k * cin + o * cin * 3, x, ti * cin, cin)
                }
                y[t * cout + o] = if (s > 0f) s else 0f
            }
            return y
        }
    }

    init {
        val bytes = input.use { it.readBytes() }
        val fbuf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        fun take(n: Int) = FloatArray(n).also { fbuf.get(it) }
        fun conv(cin: Int, cout: Int, stride: Int): Conv {
            val raw = take(cout * cin * 3)
            // [out][in][k] → [out][k][in] (안쪽 반복이 연속 메모리가 되도록)
            val w = FloatArray(raw.size)
            for (o in 0 until cout) for (c in 0 until cin) for (k in 0 until 3) w[o * cin * 3 + k * cin + c] = raw[(o * cin + c) * 3 + k]
            return Conv(cin, cout, stride, w, take(cout))
        }
        take(258 * 256)   // 원본의 STFT 합성곱 가중치 = 한 창(hann) × 푸리에 변환이라 FFT 로 대신한다 (훨씬 빠름)
        c1 = conv(129, 128, 1)
        c2 = conv(128, 64, 2)
        c3 = conv(64, 64, 2)
        c4 = conv(64, 128, 1)
        wih = take(512 * 128); bih = take(512)
        whh = take(512 * 128); bhh = take(512)
        fw = take(128); fb = take(1)
    }

    fun run(audio: FloatArray, onProgress: (Float) -> Unit = {}): FloatArray {
        val n = audio.size / CHUNK
        val out = FloatArray(n)
        val x = FloatArray(CONTEXT + CHUNK + CONTEXT)
        val h = FloatArray(128)
        val c = FloatArray(128)
        val gates = FloatArray(512)
        val mag = FloatArray(4 * 129)
        for (i in 0 until n) {
            for (k in 0 until CONTEXT + CHUNK) {
                val p = i * CHUNK - CONTEXT + k
                x[k] = if (p >= 0) audio[p] else 0f
            }
            val end = CONTEXT + CHUNK
            for (k in 0 until CONTEXT) x[end + k] = x[end - 2 - k]    // reflect
            for (t in 0 until 4) {
                val o = t * 128
                for (k in 0 until 256) {
                    re[k] = x[o + k] * hann[k]; im[k] = 0f
                }
                fft.run(re, im, false)
                for (b in 0 until 129) mag[t * 129 + b] = sqrt(re[b] * re[b] + im[b] * im[b])
            }
            val y = c4.run(c3.run(c2.run(c1.run(mag, 4), 4), 2), 1)
            for (g in 0 until 512) {
                gates[g] = bih[g] + bhh[g] + dot(wih, g * 128, y, 0, 128) + dot(whh, g * 128, h, 0, 128)
            }
            var s = fb[0]
            for (k in 0 until 128) {
                val ig = sig(gates[k])
                val fg = sig(gates[128 + k])
                val cg = tanh(gates[256 + k])
                val og = sig(gates[384 + k])
                c[k] = fg * c[k] + ig * cg
                h[k] = og * tanh(c[k])
                if (h[k] > 0f) s += fw[k] * h[k]
            }
            out[i] = sig(s)
            if (i % 128 == 0) onProgress(i.toFloat() / n)
        }
        return out
    }

    private fun sig(v: Float) = 1f / (1f + exp(-v))

    companion object {
        const val CHUNK = 512
        private const val CONTEXT = 64
    }
}
