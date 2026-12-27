package kr.lyricplayer.lyrics

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.IOException
import java.nio.ByteOrder

/** 음원 파일 → 16kHz 좌/우 소리 (목소리 구간 찾기용). 재생과 별개로 빠르게 푼다. */
object AudioDecoder {
    /** 이보다 긴 파일(1시간 모음 등)은 메모리를 너무 많이 써서 분석하지 않는다 */
    const val MAX_MS = 8 * 60_000L

    fun decode(context: Context, uri: Uri, durationMs: Long, onProgress: (Float) -> Unit): StereoBuffer {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("오디오 트랙 없음")
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            val dec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = dec
            dec.configure(format, null, null, 0)
            dec.start()

            val out = StereoBuffer(((durationMs / 1000 + 5) * VocalDetector.RATE).toInt())
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            var resampler: Resampler? = null
            var tmp = FloatArray(8192)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var idle = 0
            while (true) {
                if (!inputDone) {
                    val i = dec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = extractor.readSampleData(dec.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = dec.dequeueOutputBuffer(info, 10_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = dec.outputFormat
                        val r = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        val c = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        if (r != rate || c != channels) resampler = null
                        rate = r; channels = c
                    }
                    o >= 0 -> {
                        idle = 0
                        if (info.size > 0) {
                            val buf = dec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            val samples = if (isFloat) info.size / 4 else info.size / 2
                            if (tmp.size < samples) tmp = FloatArray(samples)
                            if (isFloat) buf.asFloatBuffer().get(tmp, 0, samples)
                            else {
                                val sb = buf.asShortBuffer()
                                for (k in 0 until samples) tmp[k] = sb.get() / 32768f
                            }
                            val rs = resampler ?: Resampler(rate, channels, out).also { resampler = it }
                            rs.push(tmp, samples / channels)
                            onProgress((info.presentationTimeUs / 1000f / durationMs).coerceIn(0f, 1f))
                        }
                        dec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                    else -> if (++idle > 500) throw IOException("디코더 응답 없음")
                }
                if (out.size > (MAX_MS / 1000 + 10) * VocalDetector.RATE) break
            }
            return out
        } finally {
            codec?.let { c -> runCatching { c.stop() }; c.release() }
            extractor.release()
        }
    }
}
