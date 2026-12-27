package kr.lyricplayer

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaMetadata
import androidx.test.core.app.ApplicationProvider
import kr.lyricplayer.playback.CoverLoader
import kr.lyricplayer.ui.CoverArt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/** 앨범 그림이 없는 곡도 알림 · 잠금화면에 앱과 같은 커버가 나가는지 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CoverLoaderTest {
    private fun meta(title: String, artist: String?) = MediaMetadata.Builder().setTitle(title).setArtist(artist)
        .setArtworkUri(Uri.parse("content://media/external/audio/media/1/albumart"))   // 실제 앱처럼 주소는 있지만 그림은 없다
        .setExtras(Bundle().apply { putString(CoverLoader.KEY_URI, "content://media/external/audio/media/1") }).build()

    @Test fun drawsTheSameCoverAsTheApp() {
        val loader = CoverLoader(ApplicationProvider.getApplicationContext())
        val f = loader.loadBitmapFromMetadata(meta("아이유 - 밤편지", "아이유"))!!
        val b = f.get(20, TimeUnit.SECONDS)
        assertEquals(512, b.width)
        assertTrue(b.sameAs(CoverArt.bitmap(CoverArt.spec("아이유 - 밤편지", "아이유"), 512)))
        assertSame(f, loader.loadBitmapFromMetadata(meta("아이유 - 밤편지", "아이유")))
        assertNotSame(f, loader.loadBitmapFromMetadata(meta("10CM - 폰서트", "10CM")))
    }

    /** CacheBitmapLoader 로 감싸면 커버가 사라진다 */
    @Test fun serviceUsesTheLoaderDirectly() {
        val src = File("src/main/java/kr/lyricplayer/playback/PlaybackService.kt").readText()
        assertTrue(src.contains(".setBitmapLoader(CoverLoader(this))"))
    }
}
