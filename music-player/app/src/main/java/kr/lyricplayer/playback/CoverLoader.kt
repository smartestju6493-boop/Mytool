package kr.lyricplayer.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kr.lyricplayer.ui.ArtLoader
import kr.lyricplayer.ui.CoverArt
import kr.lyricplayer.ui.softwareCopy
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * 알림 · 잠금화면 · 자동차에 보낼 커버. 앨범 그림이 없으면 앱과 똑같이 그린 커버를 준다.
 * media3 의 CacheBitmapLoader 로 감싸면 loadBitmapFromMetadata 를 건너뛰고 앨범 그림 주소만 읽으므로, 감싸지 말고 그대로 쓴다.
 */
@UnstableApi
class CoverLoader(private val context: Context) : BitmapLoader {
    private val executor = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())

    override fun supportsMimeType(mimeType: String) = mimeType.startsWith("image/")

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = executor.submit(
        Callable { BitmapFactory.decodeByteArray(data, 0, data.size) ?: throw IOException("그림을 읽을 수 없음") },
    )

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = executor.submit(
        Callable { context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: throw IOException("그림 없음") },
    )

    private var lastKey: String? = null
    private var last: ListenableFuture<Bitmap>? = null

    /** 알림과 잠금화면이 같은 곡을 여러 번 물어보므로 마지막 곡의 그림을 들고 있는다 */
    @Synchronized
    override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap>? {
        val title = metadata.title?.toString() ?: return null
        val artist = metadata.artist?.toString()
        val uri = metadata.extras?.getString(KEY_URI)
        val key = "$uri|$title|$artist"
        last?.takeIf { lastKey == key }?.let { return it }
        return executor.submit(
            Callable {
                uri?.let { u -> runCatching { ArtLoader.loadFromFile(context, Uri.parse(u), SIZE) }.getOrNull()?.softwareCopy() }
                    ?: CoverArt.bitmap(CoverArt.spec(title, artist), SIZE)
            },
        ).also { lastKey = key; last = it }
    }

    companion object {
        const val KEY_URI = "song_uri"
        private const val SIZE = 512
    }
}
