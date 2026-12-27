package kr.lyricplayer.ui

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kr.lyricplayer.data.Album
import kr.lyricplayer.data.Artist
import kr.lyricplayer.data.EqPreset
import kr.lyricplayer.data.Folder
import kr.lyricplayer.data.Hangul
import kr.lyricplayer.data.MusicRepository
import kr.lyricplayer.data.Playlist
import kr.lyricplayer.data.PlaylistStore
import kr.lyricplayer.data.Prefs
import kr.lyricplayer.data.Song
import kr.lyricplayer.data.SortMode
import kr.lyricplayer.data.TitleComparator
import kr.lyricplayer.lyrics.LrcLib
import kr.lyricplayer.lyrics.Lrc
import kr.lyricplayer.lyrics.Lyrics
import kr.lyricplayer.lyrics.LyricTimer
import kr.lyricplayer.lyrics.LyricsRepository
import kr.lyricplayer.lyrics.SyncKind
import kr.lyricplayer.lyrics.TitleParser
import kr.lyricplayer.playback.Commands
import kr.lyricplayer.playback.PlaybackService
import kr.lyricplayer.playback.toMediaItem
import java.text.Collator
import java.util.Locale

data class QueueEntry(val index: Int, val mediaId: String, val title: String, val artist: String, val song: Song?)

data class PlayerState(
    val connected: Boolean = false,
    val current: Song? = null,
    val title: String = "",
    val artist: String = "",
    val isPlaying: Boolean = false,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val speed: Float = 1f,
    val index: Int = -1,
    val count: Int = 0,
    val queue: List<QueueEntry> = emptyList(),
    val nextTitle: String? = null,
) {
    val hasMedia: Boolean get() = count > 0
}

sealed interface LyricsState {
    data object Idle : LyricsState
    data object Loading : LyricsState
    /** timing: 시간을 붙이는 중이면 진행률(0~1), 아니면 null */
    data class Found(val lyrics: Lyrics, val offsetMs: Long, val timing: Float? = null) : LyricsState
    data class NotFound(val offline: Boolean) : LyricsState
}

data class EqState(
    /** 이 기기에서 이퀄라이저를 쓸 수 있는지 */
    val ok: Boolean = false,
    val enabled: Boolean = false,
    val freqsHz: List<Int> = emptyList(),
    val min: Int = -1500,
    val max: Int = 1500,
    val levels: List<Int> = emptyList(),
    /** null = 직접 조절 */
    val preset: EqPreset? = null,
    val bass: Int = 0,
    val surround: Int = 0,
    val loud: Int = 0,
    val hasBass: Boolean = false,
    val hasSurround: Boolean = false,
    val hasLoud: Boolean = false,
)

/** 재생목록 탭의 기본 목록 id */
object BuiltInList {
    const val FAVORITES = -1L
    const val RECENT_ADDED = -2L
    const val RECENT_PLAYED = -3L
}

class MusicViewModel(app: Application) : AndroidViewModel(app) {

    val prefs = Prefs(app)
    private val playlistStore = PlaylistStore(app)
    val lyricsRepo = LyricsRepository(app, prefs)
    private val collator: Collator = Collator.getInstance(Locale.KOREAN)
    private val titleCmp = TitleComparator(collator)

    // ───────────────────────── 라이브러리

    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs.asStateFlow()
    val libraryLoaded = MutableStateFlow(false)
    val libraryLoading = MutableStateFlow(false)
    val sortMode = MutableStateFlow(prefs.sortMode)
    val query = MutableStateFlow("")
    val favorites = MutableStateFlow(prefs.favorites)
    val playlists = MutableStateFlow(playlistStore.load())
    val recentIds = MutableStateFlow(prefs.recentIds)
    private var songById: Map<Long, Song> = emptyMap()

    val sortedSongs: StateFlow<List<Song>> = combine(_songs, sortMode) { list, mode -> sort(list, mode) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val filteredSongs: StateFlow<List<Song>> = combine(sortedSongs, query) { list, q -> filter(list, q) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val albums: StateFlow<List<Album>> = _songs.map { list ->
        list.groupBy { it.albumId }.map { (id, s) ->
            val sorted = s.sortedWith { a, b -> collator.compare(a.title, b.title) }
            val artist = s.groupingBy { it.displayArtist }.eachCount().maxByOrNull { it.value }?.key ?: ""
            Album(id, s.first().album.takeIf { s.first().albumKnown } ?: "<unknown>", artist, sorted)
        }.sortedWith { a, b -> collator.compare(a.name, b.name) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val artists: StateFlow<List<Artist>> = _songs.map { list ->
        list.groupBy { it.displayArtist }.map { (name, s) ->
            Artist(name, s.sortedWith { a, b -> collator.compare(a.title, b.title) })
        }.sortedWith { a, b -> collator.compare(a.name, b.name) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val folders: StateFlow<List<Folder>> = _songs.map { list ->
        list.groupBy { it.folder }.map { (path, s) ->
            Folder(path, s.sortedWith { a, b -> collator.compare(a.title, b.title) })
        }.sortedWith { a, b -> collator.compare(a.path, b.path) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun sort(list: List<Song>, mode: SortMode): List<Song> = when (mode) {
        SortMode.TITLE -> list.sortedWith { a, b -> titleCmp.compare(a.title, b.title) }
        SortMode.ARTIST -> list.sortedWith { a, b ->
            titleCmp.compare(a.displayArtist, b.displayArtist).takeIf { it != 0 } ?: titleCmp.compare(a.title, b.title)
        }
        SortMode.DATE_ADDED -> list.sortedByDescending { it.dateAdded }
        SortMode.DURATION -> list.sortedBy { it.durationMs }
        SortMode.FOLDER -> list.sortedWith { a, b ->
            collator.compare(a.folder, b.folder).takeIf { it != 0 } ?: collator.compare(a.title, b.title)
        }
    }

    fun filter(list: List<Song>, q: String): List<Song> {
        val n = q.trim().lowercase().replace(" ", "")
        if (n.isEmpty()) return list
        return if (Hangul.isChosungQuery(n)) list.filter { it.chosung.contains(n) }
        else list.filter { it.searchText.contains(n) }
    }

    fun loadLibrary() {
        if (libraryLoading.value) return
        libraryLoading.value = true
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                runCatching { MusicRepository.loadSongs(getApplication(), prefs.minDurationSec) }.getOrDefault(emptyList())
            }
            setSongs(list)
            libraryLoading.value = false
            libraryLoaded.value = true
            maybeRestoreQueue()
        }
    }

    /** 테스트 / 미리보기용 */
    fun setSongs(list: List<Song>) {
        songById = list.associateBy { it.id }
        _songs.value = list
        refreshPlayer()
    }

    fun songOf(id: Long): Song? = songById[id]

    fun setSort(mode: SortMode) {
        sortMode.value = mode
        prefs.sortMode = mode
    }

    // ───────────────────────── 재생 (MediaController)

    private val _player = MutableStateFlow(PlayerState())
    val player: StateFlow<PlayerState> = _player.asStateFlow()
    val position = MutableStateFlow(0L)
    val sleepAt = MutableStateFlow(0L)
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    private var controller: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var uiVisible = true
    private var restored = false

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            refreshPlayer()
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                recentIds.value = prefs.recentIds
                if (lyricsVisible) requestLyrics()
            }
            if (events.contains(Player.EVENT_POSITION_DISCONTINUITY) || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                position.value = player.currentPosition
            }
        }
    }

    private var pollJob: Job? = null

    /** 재생 위치를 주기적으로 읽는다 (컨트롤러가 연결된 뒤에만) */
    private fun startPolling() {
        if (pollJob != null) return
        pollJob = viewModelScope.launch {
            while (isActive) {
                val c = controller
                if (c != null && uiVisible) position.value = c.currentPosition
                val s = sleepAt.value
                if (s > 0 && System.currentTimeMillis() > s) sleepAt.value = 0
                delay(if (_player.value.isPlaying && uiVisible) 200 else 700)
            }
        }
    }

    fun connect() {
        if (controllerFuture != null) return
        val ctx = getApplication<Application>()
        val token = SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java))
        val future = MediaController.Builder(ctx, token).buildAsync()
        controllerFuture = future
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: run {
                controllerFuture = null
                return@addListener
            }
            controller = c
            c.addListener(playerListener)
            startPolling()
            loadEq()
            refreshPlayer()
            maybeRestoreQueue()
            viewModelScope.launch {
                sleepAt.value = runCatching {
                    c.sendCustomCommand(SessionCommand(Commands.SLEEP_QUERY, Bundle.EMPTY), Bundle.EMPTY).await()
                        .extras.getLong(Commands.KEY_SLEEP_AT, 0L)
                }.getOrDefault(0L)
            }
        }, ContextCompat.getMainExecutor(ctx))
    }

    fun setUiVisible(visible: Boolean) {
        uiVisible = visible
        if (visible) {
            controller?.let { position.value = it.currentPosition }
            refreshPlayer()
        }
    }

    override fun onCleared() {
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controller = null
        super.onCleared()
    }

    private fun maybeRestoreQueue() {
        val c = controller ?: return
        if (restored || !libraryLoaded.value) return
        restored = true
        if (c.mediaItemCount > 0) return
        val ids = prefs.queueIds
        if (ids.isEmpty()) return
        val songs = ids.mapNotNull { songById[it] }
        if (songs.isEmpty()) return
        val savedId = ids.getOrNull(prefs.queueIndex)
        val idx = songs.indexOfFirst { it.id == savedId }.coerceAtLeast(0)
        c.setMediaItems(songs.map { it.toMediaItem() }, idx, prefs.queuePositionMs)
        c.prepare()
    }

    private fun refreshPlayer() {
        val c = controller ?: return
        val count = c.mediaItemCount
        val queue = (0 until count).map { i ->
            val item = c.getMediaItemAt(i)
            val song = item.mediaId.toLongOrNull()?.let { songById[it] }
            QueueEntry(
                i, item.mediaId,
                song?.title ?: item.mediaMetadata.title?.toString() ?: "",
                song?.displayArtist ?: item.mediaMetadata.artist?.toString() ?: "",
                song,
            )
        }
        val idx = c.currentMediaItemIndex
        val cur = queue.getOrNull(idx)
        val nextIdx = c.nextMediaItemIndex
        _player.value = PlayerState(
            connected = true,
            current = cur?.song,
            title = cur?.title ?: "",
            artist = cur?.artist ?: "",
            isPlaying = c.isPlaying,
            durationMs = c.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: (cur?.song?.durationMs ?: 0L),
            shuffle = c.shuffleModeEnabled,
            repeatMode = c.repeatMode,
            speed = c.playbackParameters.speed,
            index = if (count == 0) -1 else idx,
            count = count,
            queue = queue,
            nextTitle = if (nextIdx != C.INDEX_UNSET) queue.getOrNull(nextIdx)?.title else null,
        )
    }

    /** shuffle: true/false 면 섞기 켜기/끄기, null 이면 지금 상태 유지 (곡을 눌러 재생할 때) */
    fun playSongs(list: List<Song>, startIndex: Int = 0, shuffle: Boolean? = null) {
        val c = controller ?: return message("재생 준비 중입니다. 잠시 후 다시 눌러 주세요.")
        if (list.isEmpty()) return
        if (shuffle != null) c.shuffleModeEnabled = shuffle
        val start = if (shuffle == true && startIndex == 0) list.indices.random() else startIndex.coerceIn(0, list.size - 1)
        c.setMediaItems(list.map { it.toMediaItem() }, start, 0L)
        c.prepare()
        c.play()
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.mediaItemCount == 0) {
            if (sortedSongs.value.isNotEmpty()) playSongs(sortedSongs.value)
            return
        }
        when {
            c.isPlaying -> c.pause()
            c.playbackState == Player.STATE_ENDED -> {
                c.seekTo(c.currentMediaItemIndex, 0); c.play()
            }
            else -> {
                if (c.playbackState == Player.STATE_IDLE) c.prepare()
                c.play()
            }
        }
    }

    fun next() = controller?.seekToNext() ?: Unit
    fun previous() = controller?.seekToPrevious() ?: Unit
    fun seekTo(ms: Long) {
        controller?.seekTo(ms.coerceAtLeast(0)); position.value = ms
    }

    fun toggleShuffle() {
        controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    }

    fun cycleRepeat() {
        val c = controller ?: return
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        message(
            when (c.repeatMode) {
                Player.REPEAT_MODE_ALL -> "전체 반복"
                Player.REPEAT_MODE_ONE -> "한 곡 반복"
                else -> "반복 안 함"
            },
        )
    }

    fun setSpeed(speed: Float) {
        controller?.setPlaybackSpeed(speed)
    }

    fun jumpTo(index: Int) {
        controller?.let { it.seekTo(index, 0L); it.play() }
    }

    fun removeFromQueue(index: Int) {
        controller?.removeMediaItem(index)
    }

    fun moveInQueue(from: Int, to: Int) {
        controller?.moveMediaItem(from, to)
    }

    fun playNext(songs: List<Song>) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) return playSongs(songs)
        c.addMediaItems(c.currentMediaItemIndex + 1, songs.map { it.toMediaItem() })
        message("다음에 재생: ${songs.size}곡")
    }

    fun addToQueue(songs: List<Song>) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) return playSongs(songs)
        c.addMediaItems(songs.map { it.toMediaItem() })
        message("대기열에 추가: ${songs.size}곡")
    }

    fun setSleepTimer(minutes: Int) {
        val c = controller ?: return
        viewModelScope.launch {
            val r = runCatching {
                c.sendCustomCommand(SessionCommand(Commands.SLEEP, Bundle.EMPTY), Bundle().apply { putInt(Commands.KEY_MINUTES, minutes) }).await()
            }.getOrNull()
            sleepAt.value = r?.extras?.getLong(Commands.KEY_SLEEP_AT, 0L) ?: 0L
            message(if (minutes > 0) "${minutes}분 뒤에 멈춥니다" else "타이머를 껐습니다")
        }
    }

    private val _eq = MutableStateFlow(EqState(enabled = prefs.eqEnabled))
    val eq: StateFlow<EqState> = _eq.asStateFlow()

    /** 기기의 대역 정보를 읽어 온다 (이퀄라이저 화면을 열 때) */
    fun loadEq() {
        viewModelScope.launch {
            val b = eqCommand(Commands.EQ_INFO) ?: return@launch
            _eq.value = if (!b.getBoolean(Commands.KEY_EQ_OK, false)) EqState(ok = false) else {
                val freqs = b.getIntArray(Commands.KEY_EQ_FREQS)?.toList() ?: emptyList()
                val saved = prefs.eqLevels
                EqState(
                    ok = true, enabled = prefs.eqEnabled, freqsHz = freqs,
                    min = b.getInt(Commands.KEY_EQ_MIN, -1500), max = b.getInt(Commands.KEY_EQ_MAX, 1500),
                    levels = freqs.indices.map { saved.getOrNull(it) ?: 0 },
                    preset = EqPreset.entries.firstOrNull { it.name == prefs.eqPresetName },
                    bass = prefs.eqBass, surround = prefs.eqSurround, loud = prefs.eqLoud,
                    hasBass = b.getBoolean(Commands.KEY_EQ_BASS), hasSurround = b.getBoolean(Commands.KEY_EQ_SURROUND), hasLoud = b.getBoolean(Commands.KEY_EQ_LOUD),
                )
            }
        }
    }

    /** 화면에서 바꾼 값을 저장하고 바로 소리에 적용한다. 무엇이든 건드리면 자동으로 켜진다 */
    fun changeEq(turnOn: Boolean = true, change: (EqState) -> EqState) {
        val s = change(_eq.value).let { if (turnOn) it.copy(enabled = true) else it }
        _eq.value = s
        prefs.eqEnabled = s.enabled
        prefs.eqPresetName = s.preset?.name ?: ""
        prefs.eqLevels = s.levels
        prefs.eqBass = s.bass
        prefs.eqSurround = s.surround
        prefs.eqLoud = s.loud
        viewModelScope.launch { eqCommand(Commands.EQ_APPLY) }
    }

    fun setEqPreset(p: EqPreset) = changeEq { it.copy(preset = p, levels = p.levels(it.freqsHz, it.min, it.max)) }

    internal fun debugSetEq(state: EqState) {
        _eq.value = state
    }

    private suspend fun eqCommand(action: String): Bundle? {
        val c = controller ?: return null
        return runCatching { c.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), Bundle.EMPTY).await().extras }.getOrNull()
    }

    // ───────────────────────── 꾸미기

    private val _look = MutableStateFlow(readLook())
    val look: StateFlow<Look> = _look.asStateFlow()

    private fun readLook(): Look {
        val d = Look()
        return Look(
            backdrop = Backdrop.entries.firstOrNull { it.name == prefs.lookValue("backdrop") } ?: d.backdrop,
            customColor = prefs.lookValue("custom")?.toIntOrNull() ?: d.customColor,
            accent = Accent.entries.firstOrNull { it.name == prefs.lookValue("accent") } ?: d.accent,
            font = AppFont.entries.firstOrNull { it.name == prefs.lookValue("font") } ?: d.font,
            artShape = ArtShape.entries.firstOrNull { it.name == prefs.lookValue("art") } ?: d.artShape,
            songColors = prefs.lookValue("song_colors")?.toBooleanStrictOrNull() ?: d.songColors,
        )
    }

    fun setLook(l: Look) {
        _look.value = l
        prefs.setLookValues(
            mapOf(
                "backdrop" to l.backdrop.name, "custom" to l.customColor.toString(), "accent" to l.accent.name,
                "font" to l.font.name, "art" to l.artShape.name, "song_colors" to l.songColors.toString(),
            ),
        )
    }

    // ───────────────────────── 즐겨찾기 · 재생목록

    fun toggleFavorite(song: Song) {
        val set = favorites.value.toMutableSet()
        if (!set.add(song.id)) set.remove(song.id)
        favorites.value = set
        prefs.favorites = set
        message(if (song.id in set) "즐겨찾기에 추가했습니다" else "즐겨찾기에서 뺐습니다")
    }

    /** 이름을 비워 두면 쓰는 기본 이름 ("새 재생목록", "새 재생목록 2", …) */
    fun defaultPlaylistName(): String {
        val used = playlists.value.map { it.name }.toSet()
        return generateSequence(1) { it + 1 }.map { if (it == 1) "새 재생목록" else "새 재생목록 $it" }.first { it !in used }
    }

    fun createPlaylist(name: String, songs: List<Song> = emptyList()): Long {
        var list = playlistStore.create(name.ifBlank { defaultPlaylistName() })
        val id = list.maxOf { it.id }
        if (songs.isNotEmpty()) list = playlistStore.add(id, songs.map { it.id })
        playlists.value = list
        return id
    }

    fun renamePlaylist(id: Long, name: String) {
        playlists.value = playlistStore.rename(id, name)
    }

    fun deletePlaylist(id: Long) {
        playlists.value = playlistStore.delete(id)
    }

    fun addToPlaylist(id: Long, songs: List<Song>) {
        val before = playlists.value.firstOrNull { it.id == id }?.songIds?.size ?: 0
        playlists.value = playlistStore.add(id, songs.map { it.id })
        val added = (playlists.value.firstOrNull { it.id == id }?.songIds?.size ?: 0) - before
        message(if (added > 0) "'${playlistName(id)}'에 ${added}곡을 추가했습니다" else "이미 들어 있는 곡입니다")
    }

    fun removeFromPlaylist(id: Long, song: Song) {
        playlists.value = playlistStore.remove(id, song.id)
    }

    fun playlistSongs(id: Long): List<Song> = when (id) {
        BuiltInList.FAVORITES -> sortedSongs.value.filter { it.id in favorites.value }
        BuiltInList.RECENT_ADDED -> _songs.value.sortedByDescending { it.dateAdded }.take(100)
        BuiltInList.RECENT_PLAYED -> recentIds.value.mapNotNull { songById[it] }
        else -> playlists.value.firstOrNull { it.id == id }?.songIds?.mapNotNull { songById[it] } ?: emptyList()
    }

    fun playlistName(id: Long): String = when (id) {
        BuiltInList.FAVORITES -> "즐겨찾기"
        BuiltInList.RECENT_ADDED -> "최근 추가"
        BuiltInList.RECENT_PLAYED -> "최근 재생"
        else -> playlists.value.firstOrNull { it.id == id }?.name ?: ""
    }

    fun userPlaylists(): List<Playlist> = playlists.value

    // ───────────────────────── 가사

    private val _lyrics = MutableStateFlow<LyricsState>(LyricsState.Idle)
    val lyrics: StateFlow<LyricsState> = _lyrics.asStateFlow()
    val autoLyrics = MutableStateFlow(prefs.autoLyrics)
    private var lyricsJob: Job? = null
    private var lyricsSongId = -1L
    private var lyricsVisible = false

    fun setLyricsVisible(visible: Boolean) {
        lyricsVisible = visible
        if (visible) requestLyrics()
    }

    /** 지금 곡의 가사 불러오기 (같은 곡이면 다시 읽지 않음) */
    fun requestLyrics(force: Boolean = false) {
        val song = _player.value.current ?: run {
            _lyrics.value = LyricsState.Idle; return
        }
        if (!force && song.id == lyricsSongId && _lyrics.value !is LyricsState.Idle) return
        lyricsSongId = song.id
        lyricsJob?.cancel()
        _lyrics.value = LyricsState.Loading
        lyricsJob = viewModelScope.launch {
            val allowNet = force || autoLyrics.value
            val result = withContext(Dispatchers.IO) {
                runCatching { lyricsRepo.load(song, allowNet, force) }.getOrNull()
            }
            if (song.id != lyricsSongId) return@launch
            if (result != null && !result.isEmpty) showLyrics(song, result)
            else _lyrics.value = LyricsState.NotFound(offline = !allowNet)
        }
    }

    // ── 시간 정보 없는 가사에 시간 붙이기

    private var timingJob: Job? = null

    /** 가사를 화면에 올리고, 시간 정보가 없으면 저장된 시간을 쓰거나 새로 붙인다 */
    private fun showLyrics(song: Song, base: Lyrics, anchors: Map<Int, Long> = emptyMap()) {
        lyricsSongId = song.id
        timingJob?.cancel()
        _lyrics.value = LyricsState.Found(base, lyricsRepo.offset(song))
        if (base.synced || lyricsRepo.isTimingOff(song)) return
        val stored = if (anchors.isEmpty()) lyricsRepo.storedTiming(song, base) else null
        if (stored != null) _lyrics.value = LyricsState.Found(stored, lyricsRepo.offset(song))
        else startTiming(song, base, anchors)
    }

    private fun startTiming(song: Song, base: Lyrics, anchors: Map<Int, Long>) {
        timingJob?.cancel()
        fun current() = (_lyrics.value as? LyricsState.Found)?.takeIf { lyricsSongId == song.id }
        timingJob = viewModelScope.launch {
            current()?.let { _lyrics.value = it.copy(timing = 0f) }
            val allowNet = autoLyrics.value
            val result = withContext(Dispatchers.Default) {
                val job = coroutineContext
                var shown = 0f
                try {
                    lyricsRepo.computeTiming(song, base, anchors, allowNet) { p ->
                        job.ensureActive()
                        if (p - shown >= 0.02f) {
                            shown = p
                            viewModelScope.launch { if (job.isActive) current()?.let { _lyrics.value = it.copy(timing = p) } }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("MusicViewModel", "시간 붙이기 실패", e)
                    null
                }
            }
            val now = current() ?: return@launch
            _lyrics.value = if (result != null) LyricsState.Found(result, lyricsRepo.offset(song)) else now.copy(timing = null)
        }
    }

    /** 가사 줄을 길게 눌렀을 때: '지금 이 줄을 부르고 있다' */
    fun syncLineNow(index: Int) {
        val song = _player.value.current ?: return
        val st = _lyrics.value as? LyricsState.Found ?: return
        val line = st.lyrics.lines.getOrNull(index) ?: return
        val now = currentPositionMs()
        when (st.lyrics.kind) {
            SyncKind.AUTO, SyncKind.MANUAL -> {
                startTiming(song, st.lyrics.untimed(), LyricTimer.addAnchor(st.lyrics.anchors, index, (now - st.offsetMs).coerceAtLeast(0)))
                message("이 줄을 지금 위치에 맞췄습니다")
            }
            else -> {
                val v = now - line.timeMs
                if (v !in -30_000..30_000) return message("차이가 30초를 넘어서 맞출 수 없습니다")
                lyricsRepo.setOffset(song, v)
                _lyrics.value = st.copy(offsetMs = v)
                message("전체 가사를 이 줄에 맞춰 옮겼습니다")
            }
        }
    }

    /** '노래 들으며 맞추기' 화면에서 저장 */
    fun saveSync(song: Song, lyrics: Lyrics, offsetMs: Long, taps: Map<Int, Long>) {
        if (taps.isEmpty()) return
        var anchors: Map<Int, Long> = when (lyrics.kind) {
            // 이미 믿을 만한 시간이면 누르지 않은 줄은 그대로 둔다
            SyncKind.MATCHED, SyncKind.MANUAL -> if (lyrics.synced) lyrics.lines.mapIndexed { i, l -> i to l.timeMs + offsetMs }.toMap() else emptyMap()
            else -> lyrics.anchors.mapValues { it.value + offsetMs }
        }
        taps.toSortedMap().forEach { (i, t) -> anchors = LyricTimer.addAnchor(anchors, i, t) }
        lyricsRepo.setOffset(song, 0)
        lyricsRepo.clearTiming(song)
        if (_player.value.current?.id == song.id) {
            lyricsSongId = song.id
            (_lyrics.value as? LyricsState.Found)?.let { _lyrics.value = it.copy(offsetMs = 0) }
            startTiming(song, lyrics.untimed(), anchors)
        } else {
            // 맞추는 사이 다음 곡으로 넘어갔으면 화면은 그대로 두고 저장만 한다
            viewModelScope.launch(Dispatchers.Default) { runCatching { lyricsRepo.computeTiming(song, lyrics.untimed(), anchors, false) {} } }
        }
        message("${taps.size}줄을 맞췄습니다")
    }

    /** 직접 맞춘 것을 버리고 처음부터 자동으로 */
    fun retimeLyrics() {
        val song = _player.value.current ?: return
        val st = _lyrics.value as? LyricsState.Found ?: return
        lyricsRepo.setOffset(song, 0)
        lyricsRepo.clearTiming(song)
        showLyrics(song, st.lyrics.untimed())
    }

    fun turnOffTiming() {
        val song = _player.value.current ?: return
        val st = _lyrics.value as? LyricsState.Found ?: return
        lyricsRepo.setTimingOff(song)
        showLyrics(song, st.lyrics.untimed())
    }

    /** 200ms 마다 읽는 position 대신 지금 순간의 재생 위치 */
    fun currentPositionMs(): Long = controller?.currentPosition ?: position.value

    fun pause() {
        controller?.pause()
    }

    fun play() {
        val c = controller ?: return
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
        c.play()
    }

    fun saveManualLyrics(text: String, source: String) {
        val song = _player.value.current ?: return
        val lyrics = Lrc.fromText(text, source)
        if (lyrics.isEmpty) return message("가사 내용이 비어 있습니다")
        val old = (_lyrics.value as? LyricsState.Found)?.lyrics
        lyricsJob?.cancel()
        viewModelScope.launch(Dispatchers.IO) { lyricsRepo.saveManual(song, lyrics) }
        var anchors = emptyMap<Int, Long>()
        if (!lyrics.synced) {
            if (old != null && old.synced && old.kind != SyncKind.GIVEN) {
                // 오타만 고친 경우: 글이 그대로인 줄은 맞춰 둔 시간을 이어 쓴다
                val texts = LyricTimer.groups(lyrics.plain).map { it.text }
                var from = 0
                old.lines.forEachIndexed { i, l ->
                    val t = if (old.kind == SyncKind.AUTO) old.anchors[i] else l.timeMs
                    val k = (from until texts.size).firstOrNull { texts[it] == l.text }
                    if (k != null) {
                        from = k + 1
                        if (t != null) anchors = LyricTimer.addAnchor(anchors, k, t)
                    }
                }
            } else {
                lyricsRepo.setOffset(song, 0)
            }
            if (lyrics.plain != old?.plain) lyricsRepo.clearTiming(song)
        }
        showLyrics(song, lyrics, anchors)
        message(if (lyrics.synced) "싱크 가사를 저장했습니다" else "가사를 저장했습니다. 노래에 맞춰 시간을 붙입니다")
    }

    fun applyRecord(rec: LrcLib.Record) {
        val song = _player.value.current ?: return
        val lyrics = rec.toLyrics("LRCLIB (직접 선택)") ?: return message("이 항목에는 가사가 없습니다")
        lyricsJob?.cancel()
        viewModelScope.launch(Dispatchers.IO) { lyricsRepo.saveManual(song, lyrics) }
        lyricsRepo.setOffset(song, 0)
        lyricsRepo.clearTiming(song)
        showLyrics(song, lyrics)
    }

    fun deleteSavedLyrics() {
        val song = _player.value.current ?: return
        viewModelScope.launch {
            timingJob?.cancel()
            withContext(Dispatchers.IO) { lyricsRepo.deleteSaved(song) }
            lyricsSongId = -1
            requestLyrics()
            message("이 기기에 저장한 가사를 지웠습니다")
        }
    }

    fun adjustLyricsOffset(deltaMs: Long) {
        val song = _player.value.current ?: return
        val st = _lyrics.value as? LyricsState.Found ?: return
        val v = (st.offsetMs + deltaMs).coerceIn(-30_000, 30_000)
        lyricsRepo.setOffset(song, v)
        _lyrics.value = st.copy(offsetMs = v)
    }

    fun lyricsGuess(): TitleParser.Guess {
        val s = _player.value.current
        return if (s != null) TitleParser.guess(s.title, s.artist) else TitleParser.Guess(null, _player.value.title)
    }

    suspend fun searchLyrics(artist: String, track: String): List<LrcLib.Record> = withContext(Dispatchers.IO) {
        val dur = _player.value.current?.durationMs?.div(1000.0)
        val a = artist.trim().ifBlank { null }
        val results = LinkedHashMap<Long, LrcLib.Record>()
        runCatching {
            if (a != null) LrcLib.search(track = track, artist = a).forEach { results.putIfAbsent(it.id, it) }
            LrcLib.search(query = listOfNotNull(a, track).joinToString(" ")).forEach { results.putIfAbsent(it.id, it) }
            if (results.isEmpty() && a != null) LrcLib.search(query = track).forEach { results.putIfAbsent(it.id, it) }
        }.onFailure { message("인터넷 연결을 확인해 주세요") }
        LrcLib.rank(results.values.filter { it.hasSynced || !it.plain.isNullOrBlank() }, a, track, dur)
    }

    // ───────────────────────── 설정

    val lrcFolderCount = MutableStateFlow(-1)
    val minDurationSec = MutableStateFlow(prefs.minDurationSec)

    fun setAutoLyrics(on: Boolean) {
        prefs.autoLyrics = on; autoLyrics.value = on
    }

    fun setMinDuration(sec: Int) {
        prefs.minDurationSec = sec; minDurationSec.value = sec
        loadLibrary()
    }

    fun setLrcFolder(uri: Uri?) {
        val ctx = getApplication<Application>()
        prefs.lrcFolderUri?.let { old ->
            runCatching { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        prefs.lrcFolderUri = uri?.toString()
        lyricsRepo.invalidateLrcIndex()
        rescanLrcFolder()
    }

    fun rescanLrcFolder() {
        viewModelScope.launch {
            lrcFolderCount.value = withContext(Dispatchers.IO) { lyricsRepo.rebuildLrcIndex() }
            if (prefs.lrcFolderUri != null) message("LRC 파일 ${lrcFolderCount.value}개를 찾았습니다")
            lyricsSongId = -1
            if (lyricsVisible) requestLyrics()
        }
    }

    /** 화면 테스트용 */
    internal fun debugSetPlayer(state: PlayerState) {
        _player.value = state
    }

    internal fun debugSetLyrics(state: LyricsState) {
        lyricsSongId = _player.value.current?.id ?: -1
        _lyrics.value = state
    }

    fun message(text: String) {
        messages.tryEmit(text)
    }

    @Suppress("unused")
    private fun MediaItem.songId(): Long? = mediaId.toLongOrNull()
}
