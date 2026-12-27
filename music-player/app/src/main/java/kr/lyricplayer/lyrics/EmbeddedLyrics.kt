package kr.lyricplayer.lyrics

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.Charset
import java.nio.charset.CharsetDecoder
import java.nio.charset.CodingErrorAction

/**
 * 음원 파일 안에 들어 있는 가사 읽기
 *  - mp3 : ID3v2.2/2.3/2.4  SYLT(싱크) · USLT(일반, LRC 형식이면 싱크로) · TXXX:LYRICS
 *  - m4a : ©lyr
 *  - flac: Vorbis comment LYRICS / UNSYNCEDLYRICS / SYNCEDLYRICS
 * PC 추출기(yt-audio-extractor)가 넣은 가사도 여기서 읽힌다.
 */
object EmbeddedLyrics {

    private const val MAX_TAG = 24 * 1024 * 1024

    fun read(channel: FileChannel): Lyrics? {
        val head = ByteBuffer.allocate(12)
        channel.position(0)
        readFully(channel, head)
        val h = head.array()
        return when {
            h[0] == 'I'.code.toByte() && h[1] == 'D'.code.toByte() && h[2] == '3'.code.toByte() -> readId3(channel)
            h[0] == 'f'.code.toByte() && h[1] == 'L'.code.toByte() && h[2] == 'a'.code.toByte() && h[3] == 'C'.code.toByte() -> readFlac(channel)
            String(h, 4, 4, Charsets.ISO_8859_1) == "ftyp" -> readMp4(channel)
            else -> null
        }
    }

    // ───────────────────────── ID3v2

    fun readId3(channel: FileChannel): Lyrics? {
        channel.position(0)
        val header = ByteBuffer.allocate(10)
        if (readFully(channel, header) < 10) return null
        val hb = header.array()
        val major = hb[3].toInt()
        val flags = hb[5].toInt()
        val size = syncSafe(hb, 6)
        if (size <= 0 || size > MAX_TAG || major !in 2..4) return null
        val body = ByteBuffer.allocate(size)
        readFully(channel, body)
        return parseId3(major, flags, body.array())
    }

    fun readId3(input: InputStream): Lyrics? {
        val hb = ByteArray(10)
        if (input.readNBytesCompat(hb) < 10) return null
        if (hb[0] != 'I'.code.toByte() || hb[1] != 'D'.code.toByte() || hb[2] != '3'.code.toByte()) return null
        val size = syncSafe(hb, 6)
        if (size <= 0 || size > MAX_TAG) return null
        val body = ByteArray(size)
        input.readNBytesCompat(body)
        return parseId3(hb[3].toInt(), hb[5].toInt(), body)
    }

    internal fun parseId3(major: Int, flags: Int, rawBody: ByteArray): Lyrics? {
        var body = rawBody
        // v2.2/2.3: 태그 전체 unsynchronisation
        if (major < 4 && flags and 0x80 != 0) body = deUnsync(body)
        var pos = 0
        if (flags and 0x40 != 0 && major >= 3) {
            // 확장 헤더 건너뛰기
            pos = if (major == 4) syncSafe(body, 0) else (readInt(body, 0) + 4)
        }
        val idLen = if (major == 2) 3 else 4
        val hdrLen = if (major == 2) 6 else 10

        var sylt: List<LyricLine>? = null
        var uslt: String? = null
        var txxx: String? = null

        while (pos + hdrLen <= body.size) {
            val id = String(body, pos, idLen, Charsets.ISO_8859_1)
            if (id[0] == '\u0000') break
            val frameSize = when (major) {
                2 -> ((body[pos + 3].toInt() and 0xFF) shl 16) or ((body[pos + 4].toInt() and 0xFF) shl 8) or (body[pos + 5].toInt() and 0xFF)
                3 -> readInt(body, pos + 4)
                else -> syncSafe(body, pos + 4)
            }
            val fFlags2 = if (major >= 3) body[pos + 9].toInt() else 0
            val start = pos + hdrLen
            if (frameSize <= 0 || start + frameSize > body.size) break
            var data = body.copyOfRange(start, start + frameSize)
            pos = start + frameSize

            if (major == 4) {
                // 압축(0x08)·암호화(0x04)는 건너뜀
                if (fFlags2 and 0x0C != 0) continue
                if (fFlags2 and 0x01 != 0 && data.size > 4) data = data.copyOfRange(4, data.size) // data length indicator
                if (fFlags2 and 0x02 != 0) data = deUnsync(data)
            } else if (major == 3) {
                if (fFlags2 and 0xC0 != 0) continue
            }

            when (id) {
                "SYLT", "SLT" -> if (sylt == null) sylt = parseSylt(data).takeIf { it.isNotEmpty() }
                "USLT", "ULT" -> if (uslt == null) uslt = parseUslt(data)?.takeIf { it.isNotBlank() }
                "TXXX", "TXX" -> if (txxx == null) {
                    val (desc, value) = parseTxxx(data) ?: continue
                    if (desc.uppercase() in setOf("LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS", "LYRICS_SYNCED", "UNSYNCED LYRICS")) {
                        txxx = value.takeIf { it.isNotBlank() }
                    }
                }
            }
        }

        val src = "파일 내장 가사"
        // USLT 에 LRC 형식이 들어 있으면 그걸 우선 (SYLT 보다 줄바꿈 정보가 정확한 경우가 많음)
        uslt?.let { if (Lrc.hasTimestamps(it)) return Lrc.fromText(it, src) }
        sylt?.let { lines -> return Lyrics(true, lines, lines.joinToString("\n") { it.text }, src) }
        uslt?.let { return Lrc.fromText(it, src) }
        txxx?.let { return Lrc.fromText(it, src) }
        return null
    }

    private fun parseUslt(d: ByteArray): String? {
        if (d.size < 5) return null
        val enc = d[0].toInt()
        var p = 4 // encoding(1) + language(3)
        val descEnd = findTerminator(d, p, enc)
        p = descEnd + termLen(enc)
        if (p > d.size) return null
        return decode(d, p, d.size, enc).trimEnd('\u0000')
    }

    private fun parseSylt(d: ByteArray): List<LyricLine> {
        if (d.size < 7) return emptyList()
        val enc = d[0].toInt()
        val tsFormat = d[4].toInt()
        var p = 6
        p = findTerminator(d, p, enc) + termLen(enc)   // content descriptor
        val out = ArrayList<LyricLine>()
        // 일부 프로그램은 각 줄 앞에 BOM 을 붙이므로 줄마다 따로 디코딩
        while (p < d.size) {
            val end = findTerminator(d, p, enc)
            val text = decode(d, p, end, enc)
            p = end + termLen(enc)
            if (p + 4 > d.size) break
            val ts = readInt(d, p).toLong() and 0xFFFFFFFFL
            p += 4
            val ms = if (tsFormat == 1) ts * 26 else ts   // 1 = MPEG 프레임 (대략 26ms)
            out += LyricLine(ms, text.trim('\n', '\r'))
        }
        return out.sortedBy { it.timeMs }
    }

    private fun parseTxxx(d: ByteArray): Pair<String, String>? {
        if (d.size < 2) return null
        val enc = d[0].toInt()
        val descEnd = findTerminator(d, 1, enc)
        val desc = decode(d, 1, descEnd, enc)
        val p = descEnd + termLen(enc)
        if (p > d.size) return null
        return desc to decode(d, p, d.size, enc).trimEnd('\u0000')
    }

    private fun termLen(enc: Int) = if (enc == 1 || enc == 2) 2 else 1

    private fun findTerminator(d: ByteArray, from: Int, enc: Int): Int {
        if (enc == 1 || enc == 2) {
            var i = from
            while (i + 1 < d.size) {
                if (d[i].toInt() == 0 && d[i + 1].toInt() == 0) return i
                i += 2
            }
            return d.size
        }
        var i = from
        while (i < d.size) {
            if (d[i].toInt() == 0) return i
            i++
        }
        return d.size
    }

    private fun decode(d: ByteArray, from: Int, to: Int, enc: Int): String {
        if (to <= from) return ""
        val bytes = d.copyOfRange(from, to.coerceAtMost(d.size))
        return when (enc) {
            1 -> decodeUtf16WithBom(bytes)
            2 -> String(bytes, Charsets.UTF_16BE)
            3 -> String(bytes, Charsets.UTF_8)
            else -> decodeLatin1OrKorean(bytes)
        }
    }

    private fun decodeUtf16WithBom(b: ByteArray): String {
        if (b.size >= 2) {
            if (b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
            if (b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        }
        return String(b, Charsets.UTF_16LE)
    }

    /** 인코딩 0 은 원래 ISO-8859-1 이지만, 국내 파일은 UTF-8 이나 CP949 로 들어 있는 경우가 많다. */
    internal fun decodeLatin1OrKorean(b: ByteArray): String {
        if (b.none { it < 0 }) return String(b, Charsets.ISO_8859_1)
        strict(Charsets.UTF_8)?.let { dec -> runCatching { return dec.decode(ByteBuffer.wrap(b)).toString() } }
        for (name in listOf("x-windows-949", "MS949", "EUC-KR")) {
            val cs = runCatching { Charset.forName(name) }.getOrNull() ?: continue
            val dec = strict(cs) ?: continue
            runCatching { return dec.decode(ByteBuffer.wrap(b)).toString() }
        }
        return String(b, Charsets.ISO_8859_1)
    }

    private fun strict(cs: Charset): CharsetDecoder? = runCatching {
        cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
    }.getOrNull()

    private fun deUnsync(b: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(b.size)
        var i = 0
        while (i < b.size) {
            out.write(b[i].toInt())
            if (b[i] == 0xFF.toByte() && i + 1 < b.size && b[i + 1].toInt() == 0) i += 2 else i++
        }
        return out.toByteArray()
    }

    private fun syncSafe(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0x7F) shl 21) or ((b[o + 1].toInt() and 0x7F) shl 14) or
            ((b[o + 2].toInt() and 0x7F) shl 7) or (b[o + 3].toInt() and 0x7F)

    private fun readInt(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)

    // ───────────────────────── MP4 (m4a)

    fun readMp4(channel: FileChannel): Lyrics? {
        val size = channel.size()
        val moov = findBox(channel, 0, size, "moov") ?: return null
        val udta = findBox(channel, moov.first, moov.second, "udta")
        val metaParent = udta ?: moov
        val meta = findBox(channel, metaParent.first, metaParent.second, "meta") ?: return null
        // meta 는 full box: 버전/플래그 4바이트 뒤에 자식이 온다 (일부 파일은 없음 → 둘 다 시도)
        val ilst = findBox(channel, meta.first + 4, meta.second, "ilst")
            ?: findBox(channel, meta.first, meta.second, "ilst") ?: return null
        val lyr = findBox(channel, ilst.first, ilst.second, "©lyr") ?: return null
        val data = findBox(channel, lyr.first, lyr.second, "data") ?: return null
        val len = (data.second - data.first - 8).toInt()
        if (len <= 0 || len > MAX_TAG) return null
        val buf = ByteBuffer.allocate(len)
        channel.position(data.first + 8)   // type(4) + locale(4)
        readFully(channel, buf)
        val text = String(buf.array(), Charsets.UTF_8)
        return if (text.isBlank()) null else Lrc.fromText(text, "파일 내장 가사")
    }

    /** [start, end) 범위에서 type 상자를 찾아 (내용 시작, 끝) 을 돌려준다 */
    private fun findBox(ch: FileChannel, start: Long, end: Long, type: String): Pair<Long, Long>? {
        var pos = start
        val hdr = ByteBuffer.allocate(16)
        val want = type.toByteArray(Charsets.ISO_8859_1)
        while (pos + 8 <= end) {
            hdr.clear(); hdr.limit(8)
            ch.position(pos)
            if (readFully(ch, hdr) < 8) return null
            val a = hdr.array()
            var boxSize = (readInt(a, 0).toLong() and 0xFFFFFFFFL)
            var headerLen = 8
            if (boxSize == 1L) {
                hdr.clear(); hdr.limit(8)
                if (readFully(ch, hdr) < 8) return null
                boxSize = ByteBuffer.wrap(hdr.array(), 0, 8).long
                headerLen = 16
            } else if (boxSize == 0L) {
                boxSize = end - pos
            }
            if (boxSize < headerLen) return null
            val match = a[4] == want[0] && a[5] == want[1] && a[6] == want[2] && a[7] == want[3]
            if (match) return Pair(pos + headerLen, minOf(pos + boxSize, end))
            pos += boxSize
        }
        return null
    }

    // ───────────────────────── FLAC

    fun readFlac(channel: FileChannel): Lyrics? {
        var pos = 4L
        val hdr = ByteBuffer.allocate(4)
        while (true) {
            hdr.clear()
            channel.position(pos)
            if (readFully(channel, hdr) < 4) return null
            val b = hdr.array()
            val last = b[0].toInt() and 0x80 != 0
            val type = b[0].toInt() and 0x7F
            val len = ((b[1].toInt() and 0xFF) shl 16) or ((b[2].toInt() and 0xFF) shl 8) or (b[3].toInt() and 0xFF)
            if (type == 4 && len in 8..MAX_TAG) {
                val buf = ByteBuffer.allocate(len)
                readFully(channel, buf)
                return parseVorbis(buf.array())
            }
            pos += 4 + len
            if (last || pos >= channel.size()) return null
        }
    }

    internal fun parseVorbis(d: ByteArray): Lyrics? {
        val bb = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
        val vendorLen = bb.int
        if (vendorLen < 0 || vendorLen > d.size - 8) return null
        bb.position(4 + vendorLen)
        val count = bb.int
        var synced: String? = null
        var plain: String? = null
        repeat(count.coerceAtMost(10_000)) {
            if (bb.remaining() < 4) return@repeat
            val l = bb.int
            if (l < 0 || l > bb.remaining()) return@repeat
            val bytes = ByteArray(l)
            bb.get(bytes)
            val s = String(bytes, Charsets.UTF_8)
            val eq = s.indexOf('=')
            if (eq > 0) {
                when (s.substring(0, eq).uppercase()) {
                    "SYNCEDLYRICS", "LYRICS_SYNCED" -> synced = s.substring(eq + 1)
                    "LYRICS", "UNSYNCEDLYRICS", "UNSYNCED LYRICS" -> plain = plain ?: s.substring(eq + 1)
                }
            }
        }
        val text = synced ?: plain ?: return null
        return if (text.isBlank()) null else Lrc.fromText(text, "파일 내장 가사")
    }

    // ───────────────────────── 공통

    private fun readFully(ch: FileChannel, buf: ByteBuffer): Int {
        var total = 0
        while (buf.hasRemaining()) {
            val n = ch.read(buf)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun InputStream.readNBytesCompat(b: ByteArray): Int {
        var off = 0
        while (off < b.size) {
            val n = read(b, off, b.size - off)
            if (n <= 0) break
            off += n
        }
        return off
    }
}
