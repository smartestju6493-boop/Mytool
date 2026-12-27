package kr.lyricplayer.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kr.lyricplayer.data.Song
import java.util.Collections

class Art(val image: ImageBitmap, val tone: SongTone)

/** 커버: 파일의 앨범 그림이 있으면 그것, 없으면 [CoverArt] 로 그린 그림. 메모리에 보관한다 */
object ArtLoader {
    private val cache = object : LruCache<String, Art>(56 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Art) = value.image.width * value.image.height * 4
    }
    private val missing = Collections.synchronizedSet(HashSet<Long>())

    @OptIn(ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(4)

    private fun key(song: Song, px: Int) = "${song.id}:${bucket(px)}"
    private fun bucket(px: Int) = if (px <= 200) 200 else 720

    fun cached(song: Song?, px: Int): Art? = song?.let { cache.get(key(it, px)) }

    suspend fun load(context: Context, song: Song, px: Int): Art = withContext(io) {
        val k = key(song, px)
        cache.get(k)?.let { return@withContext it }
        val size = bucket(px)
        val real = if (song.id in missing) null else runCatching { loadFromFile(context, song.uri, size) }.getOrNull()
        val art = if (real != null) {
            Art(real.asImageBitmap(), runCatching { SongTone.of(real) }.getOrDefault(SongTone.NEUTRAL))
        } else {
            missing += song.id
            val spec = CoverArt.spec(song.title, song.displayArtist)
            Art(CoverArt.bitmap(spec, size).asImageBitmap(), CoverArt.tone(spec))
        }
        cache.put(k, art)
        art
    }

    /** 파일에 들어 있는 앨범 그림 */
    fun loadFromFile(context: Context, uri: Uri, size: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { context.contentResolver.loadThumbnail(uri, Size(size, size), null) }.getOrNull()?.let { return it }
        }
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(context, uri)
            mmr.embeddedPicture?.let { decodeSampled(it, size) }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun decodeSampled(bytes: ByteArray, size: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= size && o.outHeight / (sample * 2) >= size) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    fun clearMissing() {
        missing.clear(); cache.evictAll()
    }
}

/** 곡의 커버와 대표 색. 불러오는 동안은 앞 곡 것을 그대로 보여준다 */
@Composable
fun rememberArt(song: Song?, sizePx: Int): State<Art?> {
    val context = LocalContext.current
    return produceState(initialValue = ArtLoader.cached(song, sizePx), song?.id, sizePx) {
        value = song?.let { ArtLoader.load(context, it, sizePx) }
    }
}

@Composable
fun Artwork(song: Song?, modifier: Modifier = Modifier, sizePx: Int = 160, shape: Shape = RectangleShape) {
    val art by rememberArt(song, sizePx)
    Box(modifier.clip(shape).background(Palette.SurfaceHigh)) {
        art?.let { Image(it.image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

/** 재생목록·폴더처럼 여러 곡이 든 묶음: 앞 네 곡의 커버를 모아 붙인다 */
@Composable
fun CoverMosaic(songs: List<Song>, modifier: Modifier = Modifier, shape: Shape = RectangleShape) {
    if (songs.size < 4) return Artwork(songs.firstOrNull(), modifier, 160, shape)
    Box(modifier.clip(shape)) {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
            for (r in 0..1) androidx.compose.foundation.layout.Row(Modifier.weight(1f)) {
                for (c in 0..1) Artwork(songs[r * 2 + c], Modifier.weight(1f).fillMaxSize(), 160)
            }
        }
    }
}
