package kr.lyricplayer.playback

import android.app.PendingIntent
import android.content.ContentUris
import android.content.Intent
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kr.lyricplayer.MainActivity
import kr.lyricplayer.R
import kr.lyricplayer.data.MusicRepository
import kr.lyricplayer.data.Prefs
import kr.lyricplayer.data.Song

object Commands {
    const val SLEEP = "kr.lyricplayer.SLEEP"          // args: minutes (0 = 끄기) → result: sleepAt
    const val SLEEP_QUERY = "kr.lyricplayer.SLEEP_QUERY"
    const val EQ_INFO = "kr.lyricplayer.EQ_INFO"      // result: 아래 키들
    const val EQ_APPLY = "kr.lyricplayer.EQ_APPLY"    // Prefs 의 EQ 값을 적용

    const val KEY_MINUTES = "minutes"
    const val KEY_SLEEP_AT = "sleep_at"
    const val KEY_EQ_OK = "eq_ok"
    const val KEY_EQ_FREQS = "eq_freqs"
    const val KEY_EQ_MIN = "eq_min"
    const val KEY_EQ_MAX = "eq_max"
    const val KEY_EQ_BASS = "eq_has_bass"
    const val KEY_EQ_SURROUND = "eq_has_surround"
    const val KEY_EQ_LOUD = "eq_has_loud"
    const val KEY_EQ_LEVELS = "eq_levels"
}

fun Song.toMediaItem(): MediaItem =
    MediaItem.Builder()
        .setMediaId(id.toString())
        .setUri(uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(displayArtist)
                .setAlbumTitle(if (albumKnown) album else null)
                .setArtworkUri(albumArtUri)
                .setIsPlayable(true)
                .setExtras(Bundle().apply { putString(CoverLoader.KEY_URI, uri.toString()) })
                .setIsBrowsable(false)
                .build(),
        )
        .build()

@UnstableApi
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private lateinit var prefs: Prefs
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    @Suppress("DEPRECATION")
    private var virtualizer: Virtualizer? = null
    private var loudness: LoudnessEnhancer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var sleepAt = 0L
    private val sleepRunnable = Runnable {
        sleepAt = 0L
        player.pause()
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player.playbackParameters = PlaybackParameters(prefs.speed)
        player.shuffleModeEnabled = prefs.shuffle
        player.repeatMode = prefs.repeatMode
        player.addListener(listener)

        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setCallback(SessionCallback())
            .setBitmapLoader(CoverLoader(this))
            .build()

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notification) },
        )
        setupEqualizer(player.audioSessionId)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        saveState()
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        saveState()
        handler.removeCallbacks(sleepRunnable)
        releaseEffects()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            mediaItem?.mediaId?.toLongOrNull()?.let { prefs.addRecent(it) }
            saveState()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) saveState()
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) saveState()
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            prefs.shuffle = shuffleModeEnabled
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            prefs.repeatMode = repeatMode
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            prefs.speed = playbackParameters.speed
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            setupEqualizer(audioSessionId)
        }
    }

    private fun saveState() {
        if (!::player.isInitialized) return
        val ids = (0 until player.mediaItemCount).mapNotNull { player.getMediaItemAt(it).mediaId.toLongOrNull() }
        prefs.queueIds = ids
        prefs.queueIndex = player.currentMediaItemIndex.coerceAtLeast(0)
        prefs.queuePositionMs = player.currentPosition.coerceAtLeast(0)
    }

    // ───────────────────────── 이퀄라이저 · 음향 효과

    private fun setupEqualizer(audioSessionId: Int) {
        releaseEffects()
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId == 0) return
        equalizer = runCatching { Equalizer(0, audioSessionId) }.getOrNull()
        bassBoost = runCatching { BassBoost(0, audioSessionId).takeIf { it.strengthSupported } }.getOrNull()
        @Suppress("DEPRECATION")
        virtualizer = runCatching { Virtualizer(0, audioSessionId).takeIf { it.strengthSupported } }.getOrNull()
        loudness = runCatching { LoudnessEnhancer(audioSessionId) }.getOrNull()
        applyEq()
    }

    private fun releaseEffects() {
        listOf(equalizer, bassBoost, virtualizer, loudness).forEach { e -> runCatching { e?.release() } }
        equalizer = null; bassBoost = null; virtualizer = null; loudness = null
    }

    @Suppress("DEPRECATION")
    private fun applyEq() {
        val on = prefs.eqEnabled
        equalizer?.let { eq ->
            runCatching {
                val range = eq.bandLevelRange
                val levels = prefs.eqLevels
                for (b in 0 until eq.numberOfBands) {
                    eq.setBandLevel(b.toShort(), (levels.getOrNull(b) ?: 0).coerceIn(range[0].toInt(), range[1].toInt()).toShort())
                }
                eq.enabled = on
            }
        }
        // 값이 0 이면 아예 꺼서 소리에 손대지 않는다
        bassBoost?.let { e -> runCatching { e.setStrength((prefs.eqBass * 10).toShort()); e.enabled = on && prefs.eqBass > 0 } }
        virtualizer?.let { e -> runCatching { e.setStrength((prefs.eqSurround * 10).toShort()); e.enabled = on && prefs.eqSurround > 0 } }
        loudness?.let { e -> runCatching { e.setTargetGain(prefs.eqLoud * 9); e.enabled = on && prefs.eqLoud > 0 } }
    }

    private fun eqInfo(): Bundle {
        val b = Bundle()
        val eq = equalizer
        if (eq == null) {
            b.putBoolean(Commands.KEY_EQ_OK, false)
            return b
        }
        runCatching {
            val bands = eq.numberOfBands.toInt()
            b.putBoolean(Commands.KEY_EQ_OK, true)
            b.putIntArray(Commands.KEY_EQ_FREQS, IntArray(bands) { eq.getCenterFreq(it.toShort()) / 1000 })
            b.putInt(Commands.KEY_EQ_MIN, eq.bandLevelRange[0].toInt())
            b.putInt(Commands.KEY_EQ_MAX, eq.bandLevelRange[1].toInt())
            b.putIntArray(Commands.KEY_EQ_LEVELS, IntArray(bands) { eq.getBandLevel(it.toShort()).toInt() })
            b.putBoolean(Commands.KEY_EQ_BASS, bassBoost != null)
            b.putBoolean(Commands.KEY_EQ_SURROUND, virtualizer != null)
            b.putBoolean(Commands.KEY_EQ_LOUD, loudness != null)
        }.onFailure { b.putBoolean(Commands.KEY_EQ_OK, false) }
        return b
    }

    // ───────────────────────── 세션 콜백

    private inner class SessionCallback : MediaSession.Callback {

        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(Commands.SLEEP, Bundle.EMPTY))
                .add(SessionCommand(Commands.SLEEP_QUERY, Bundle.EMPTY))
                .add(SessionCommand(Commands.EQ_INFO, Bundle.EMPTY))
                .add(SessionCommand(Commands.EQ_APPLY, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            val result = Bundle()
            when (customCommand.customAction) {
                Commands.SLEEP -> {
                    val minutes = args.getInt(Commands.KEY_MINUTES, 0)
                    handler.removeCallbacks(sleepRunnable)
                    sleepAt = if (minutes > 0) {
                        val ms = minutes * 60_000L
                        handler.postDelayed(sleepRunnable, ms)
                        System.currentTimeMillis() + ms
                    } else 0L
                    result.putLong(Commands.KEY_SLEEP_AT, sleepAt)
                }
                Commands.SLEEP_QUERY -> result.putLong(Commands.KEY_SLEEP_AT, sleepAt)
                Commands.EQ_APPLY -> {
                    applyEq()
                    result.putAll(eqInfo())
                }
                Commands.EQ_INFO -> result.putAll(eqInfo())
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, result))
        }

        /** 화면에서 보낸 항목에 주소가 빠져 있으면 MediaStore id 로 채운다 */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.map { resolve(it) }.toMutableList())

        /** 블루투스 재생 버튼 / 시스템 미디어 컨트롤에서 마지막 대기열 이어 듣기 */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val ids = prefs.queueIds
            val songs = runCatching { MusicRepository.loadByIds(this@PlaybackService, ids) }.getOrDefault(emptyList())
            val items = songs.map { it.toMediaItem() }
            val savedIndex = prefs.queueIndex
            val savedId = ids.getOrNull(savedIndex)
            val index = songs.indexOfFirst { it.id == savedId }.coerceAtLeast(0)
            return Futures.immediateFuture(
                MediaSession.MediaItemsWithStartPosition(items, if (items.isEmpty()) 0 else index, prefs.queuePositionMs),
            )
        }
    }

    private fun resolve(item: MediaItem): MediaItem {
        if (item.localConfiguration != null) return item
        val id = item.mediaId.toLongOrNull() ?: return item
        return item.buildUpon().setUri(ContentUris.withAppendedId(MusicRepository.audioCollection, id)).build()
    }
}
