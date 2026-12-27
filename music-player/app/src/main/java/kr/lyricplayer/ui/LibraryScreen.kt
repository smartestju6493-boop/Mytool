package kr.lyricplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kr.lyricplayer.data.Hangul
import kr.lyricplayer.data.Song
import kr.lyricplayer.data.SortMode
import kr.lyricplayer.data.formatTime

private val TABS = listOf("노래", "앨범", "아티스트", "재생 목록", "폴더")

@Composable
fun LibraryScreen(vm: MusicViewModel, app: AppState) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = 14.dp), verticalAlignment = Alignment.Bottom) {
                TABS.forEachIndexed { i, name ->
                    val selected = app.tab == i
                    Text(
                        name, fontSize = if (selected) 25.sp else 17.sp, maxLines = 1,
                        color = if (selected) Palette.Text else Palette.TextDim, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { app.tab = i }
                            .padding(horizontal = 9.dp, vertical = if (selected) 6.dp else 9.dp),
                    )
                }
            }
            IconButton(onClick = { app.push(Screen.Settings) }) {
                Icon(Icons.Rounded.Settings, contentDescription = "설정", tint = Palette.TextDim)
            }
        }
        when (app.tab) {
            0 -> SongsTab(vm, app)
            1 -> AlbumsTab(vm, app)
            2 -> ArtistsTab(vm, app)
            3 -> PlaylistsTab(vm, app)
            else -> FoldersTab(vm, app)
        }
    }
}

fun songMenu(vm: MusicViewModel, app: AppState, song: Song, extra: List<MenuItem> = emptyList()): List<MenuItem> {
    val fav = song.id in vm.favorites.value
    return listOf(
        MenuItem("다음에 재생") { vm.playNext(listOf(song)) },
        MenuItem("대기열에 추가") { vm.addToQueue(listOf(song)) },
        MenuItem("재생목록에 추가") { app.addToPlaylist = listOf(song) },
        MenuItem(if (fav) "즐겨찾기 해제" else "즐겨찾기 추가") { vm.toggleFavorite(song) },
    ) + extra
}

@Composable
private fun SongsTab(vm: MusicViewModel, app: AppState) {
    val all by vm.sortedSongs.collectAsStateWithLifecycle()
    val songs by vm.filteredSongs.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val sort by vm.sortMode.collectAsStateWithLifecycle()
    val loading by vm.libraryLoading.collectAsStateWithLifecycle()
    val loaded by vm.libraryLoaded.collectAsStateWithLifecycle()
    val player by vm.player.collectAsStateWithLifecycle()
    vm.favorites.collectAsStateWithLifecycle().value // 메뉴 문구 갱신용
    var sortOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Palette.Surface).padding(start = 12.dp, end = 4.dp).height(46.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = Palette.TextDim, modifier = Modifier.size(22.dp))
                Box(Modifier.weight(1f).padding(start = 8.dp)) {
                    if (query.isEmpty()) Text("노래 검색 (${all.size})", color = Palette.TextDim, fontSize = 16.sp, maxLines = 1)
                    BasicTextField(
                        value = query, onValueChange = { vm.query.value = it }, singleLine = true,
                        textStyle = LocalTextStyle.current.copy(color = Palette.Text, fontSize = 16.sp),
                        cursorBrush = SolidColor(Palette.Accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = { vm.query.value = "" }) { Icon(Icons.Rounded.Close, "지우기", tint = Palette.Text) }
                } else {
                    IconButton(onClick = { ArtLoader.clearMissing(); vm.loadLibrary() }) {
                        if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.Refresh, "새로고침", tint = Palette.TextDim, modifier = Modifier.size(22.dp))
                    }
                }
            }
            IconButton(onClick = { vm.playSongs(songs, 0, shuffle = true) }) { Icon(Icons.Rounded.Shuffle, "섞어서 재생", tint = Palette.Text) }
            IconButton(onClick = { vm.playSongs(songs, 0, shuffle = false) }) { Icon(Icons.Rounded.PlayArrow, "전체 재생", tint = Palette.Text, modifier = Modifier.size(32.dp)) }
            Box {
                IconButton(onClick = { sortOpen = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, "정렬", tint = Palette.Text) }
                DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                    SortMode.entries.forEach { m ->
                        DropdownMenuItem(
                            text = { Text(m.label) },
                            leadingIcon = { RadioButton(selected = m == sort, onClick = null) },
                            onClick = { vm.setSort(m); sortOpen = false },
                        )
                    }
                }
            }
        }

        if (loaded && all.isEmpty()) {
            EmptyMessage("음악 파일이 없습니다.\n폰의 Music 이나 Download 폴더에 mp3 / m4a 파일을 넣고 새로고침을 눌러 주세요.")
            return
        }

        val sections = remember(songs, sort, query) {
            if (query.isNotBlank() || (sort != SortMode.TITLE && sort != SortMode.ARTIST)) emptyMap()
            else buildMap {
                songs.forEachIndexed { i, s ->
                    val key = Hangul.sectionOf(if (sort == SortMode.ARTIST) s.displayArtist else s.title)
                    putIfAbsent(key, i)
                }
            }
        }

        val recent by vm.recentIds.collectAsStateWithLifecycle()
        val recentSongs = remember(recent, all) { vm.playlistSongs(BuiltInList.RECENT_PLAYED).take(12) }
        val showRecent = query.isBlank() && recentSongs.size >= 3
        Box(Modifier.fillMaxSize()) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
                if (showRecent) item(key = "recent") { RecentShelf(vm, recentSongs, player.current?.id, player.isPlaying) }
                itemsIndexed(songs, key = { _, s -> s.id }) { i, s ->
                    SongRow(
                        song = s,
                        isCurrent = player.current?.id == s.id,
                        onClick = { vm.playSongs(songs, i) },
                        menu = songMenu(vm, app, s),
                        playing = player.isPlaying,
                        endGap = if (sections.size > 1) 20.dp else 0.dp,
                    )
                }
            }
            if (sections.size > 1) {
                // 최근 노래 줄이 보이는 동안은 그 아래에서 시작한다
                val shelfEnd by remember { derivedStateOf { listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "recent" }?.let { (it.offset + it.size).coerceAtLeast(0) } ?: 0 } }
                FastScroller(
                    sections = sections, listState = listState, headerCount = if (showRecent) 1 else 0,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(top = with(LocalDensity.current) { shelfEnd.toDp() }).padding(end = 3.dp, top = 6.dp, bottom = 10.dp).fillMaxHeight(),
                )
            }
        }
    }
}

/** 목록 맨 위의 '최근에 들은 노래' 커버 줄 */
@Composable
private fun RecentShelf(vm: MusicViewModel, songs: List<Song>, currentId: Long?, playing: Boolean) {
    Column(Modifier.padding(bottom = 10.dp)) {
        Text("최근에 들은 노래", color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 18.dp, top = 2.dp, bottom = 10.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(songs, key = { _, s -> s.id }) { i, s ->
                Column(Modifier.width(124.dp).clip(RoundedCornerShape(20.dp)).clickable { vm.playSongs(songs, i, shuffle = false) }) {
                    Box {
                        Artwork(s, Modifier.fillMaxWidth().aspectRatio(1f), sizePx = 400, shape = RoundedCornerShape(20.dp))
                        if (s.id == currentId) {
                            Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(CircleShape).background(Palette.Bg).padding(8.dp)) { PlayingBars(playing) }
                        }
                    }
                    Text(
                        tidyTitle(s.title), color = Palette.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp, top = 7.dp),
                    )
                    Text(s.shownArtist ?: "", color = Palette.TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun AlbumsTab(vm: MusicViewModel, app: AppState) {
    val albums by vm.albums.collectAsStateWithLifecycle()
    if (albums.isEmpty()) return EmptyMessage("앨범이 없습니다")
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(albums, key = { it.id }) { a ->
            Column(Modifier.clickable { app.push(Screen.AlbumDetail(a.id)) }) {
                Artwork(a.songs.firstOrNull(), Modifier.fillMaxWidth().aspectRatio(1f), sizePx = 400, shape = RoundedCornerShape(20.dp))
                Text(if (a.name == "<unknown>") "앨범 정보 없음" else a.name, color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                Text("${a.artist.takeIf { it != "<unknown>" }?.plus("  ") ?: ""}${a.songs.size}곡", color = Palette.TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ArtistsTab(vm: MusicViewModel, app: AppState) {
    val artists by vm.artists.collectAsStateWithLifecycle()
    if (artists.isEmpty()) return EmptyMessage("아티스트가 없습니다")
    LazyColumn(Modifier.fillMaxSize()) {
        items(artists, key = { it.name }) { a ->
            ListRow(
                leading = { Artwork(a.songs.firstOrNull(), Modifier.size(54.dp), sizePx = 160, shape = CircleShape) },
                title = if (a.name == "<unknown>") "가수 정보 없음" else a.name, subtitle = "${a.songs.size}곡",
                onClick = { app.push(Screen.ArtistDetail(a.name)) },
            )
        }
    }
}

@Composable
private fun PlaylistsTab(vm: MusicViewModel, app: AppState) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val favs by vm.favorites.collectAsStateWithLifecycle()
    val recent by vm.recentIds.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            ListRow(leadingIcon = Icons.Rounded.Favorite, title = "즐겨찾기", subtitle = "${favs.size}곡") { app.push(Screen.PlaylistDetail(BuiltInList.FAVORITES)) }
            ListRow(leadingIcon = Icons.Rounded.NewReleases, title = "최근 추가", subtitle = "새로 들어온 100곡") { app.push(Screen.PlaylistDetail(BuiltInList.RECENT_ADDED)) }
            ListRow(leadingIcon = Icons.Rounded.History, title = "최근 재생", subtitle = "${recent.size}곡") { app.push(Screen.PlaylistDetail(BuiltInList.RECENT_PLAYED)) }
            HorizontalDivider(color = Palette.Divider, modifier = Modifier.padding(vertical = 6.dp))
            ListRow(leadingIcon = Icons.Rounded.Add, title = "새 재생목록 만들기", subtitle = null) { creating = true }
        }
        items(playlists, key = { it.id }) { p ->
            ListRow(
                leading = { CoverMosaic(vm.playlistSongs(p.id), Modifier.size(54.dp), RoundedCornerShape(14.dp)) },
                title = p.name, subtitle = "${p.songIds.size}곡",
            ) { app.push(Screen.PlaylistDetail(p.id)) }
        }
    }
    if (creating) {
        TextInputDialog(title = "새 재생목록", initial = "", confirm = "만들기", onDismiss = { creating = false }, fallback = vm.defaultPlaylistName()) {
            val id = vm.createPlaylist(it)
            creating = false
            // 만든 목록을 열고 바로 곡을 고르게 한다 (뒤로 가면 빈 목록 화면)
            app.push(Screen.PlaylistDetail(id))
            app.push(Screen.AddSongs(id))
        }
    }
}

@Composable
private fun FoldersTab(vm: MusicViewModel, app: AppState) {
    val folders by vm.folders.collectAsStateWithLifecycle()
    if (folders.isEmpty()) return EmptyMessage("폴더가 없습니다")
    LazyColumn(Modifier.fillMaxSize()) {
        items(folders, key = { it.path }) { f ->
            ListRow(
                leading = { CoverMosaic(f.songs, Modifier.size(54.dp), RoundedCornerShape(14.dp)) },
                title = f.name, subtitle = "${f.songs.size}곡  ${f.path.ifBlank { "/" }}",
            ) {
                app.push(Screen.FolderDetail(f.path))
            }
        }
    }
}

@Composable
fun ListRow(
    leadingIcon: ImageVector? = null,
    title: String,
    subtitle: String?,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            leading != null -> leading()
            leadingIcon != null -> Box(Modifier.size(54.dp).background(Palette.Surface, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                Icon(leadingIcon, null, tint = Palette.Accent)
            }
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, color = Palette.Text, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = Palette.TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

/** 앨범 / 아티스트 / 폴더 / 재생목록 안의 곡 목록 */
@Composable
fun DetailScreen(vm: MusicViewModel, app: AppState, screen: Screen) {
    vm.songs.collectAsStateWithLifecycle().value
    vm.playlists.collectAsStateWithLifecycle().value
    vm.favorites.collectAsStateWithLifecycle().value
    vm.recentIds.collectAsStateWithLifecycle().value
    val albums by vm.albums.collectAsStateWithLifecycle()
    val artists by vm.artists.collectAsStateWithLifecycle()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val player by vm.player.collectAsStateWithLifecycle()
    var menuOpen by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }

    val (rawTitle, songs) = when (screen) {
        is Screen.AlbumDetail -> albums.firstOrNull { it.id == screen.albumId }.let { (it?.name ?: "") to (it?.songs ?: emptyList()) }
        is Screen.ArtistDetail -> artists.firstOrNull { it.name == screen.name }.let { screen.name to (it?.songs ?: emptyList()) }
        is Screen.FolderDetail -> folders.firstOrNull { it.path == screen.path }.let { (it?.name ?: screen.path) to (it?.songs ?: emptyList()) }
        is Screen.PlaylistDetail -> vm.playlistName(screen.id) to vm.playlistSongs(screen.id)
        else -> "" to emptyList()
    }
    val title = if (rawTitle == "<unknown>") (if (screen is Screen.ArtistDetail) "가수 정보 없음" else "앨범 정보 없음") else rawTitle
    val userPlaylistId = (screen as? Screen.PlaylistDetail)?.id?.takeIf { it > 0 }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { app.pop() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "뒤로", tint = Palette.Text) }
            Text(title, color = Palette.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (userPlaylistId != null) {
                IconButton(onClick = { app.push(Screen.AddSongs(userPlaylistId)) }) { Icon(Icons.Rounded.Add, "곡 추가", tint = Palette.Text) }
                Box {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Rounded.MoreVert, "메뉴", tint = Palette.Text) }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("이름 바꾸기") }, onClick = { menuOpen = false; renaming = true })
                        DropdownMenuItem(text = { Text("재생목록 삭제") }, onClick = {
                            menuOpen = false; vm.deletePlaylist(userPlaylistId); app.pop()
                        })
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverMosaic(songs, Modifier.size(112.dp), RoundedCornerShape(22.dp))
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                Text("${songs.size}곡  ${formatTime(songs.sumOf { it.durationMs })}", color = Palette.TextDim, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                Row {
                    PillButton("재생", Icons.Rounded.PlayArrow) { vm.playSongs(songs, 0, shuffle = false) }
                    Spacer(Modifier.width(8.dp))
                    PillButton("섞기", Icons.Rounded.Shuffle) { vm.playSongs(songs, 0, shuffle = true) }
                    Spacer(Modifier.width(8.dp))
                    IconButton(onClick = { app.addToPlaylist = songs }) { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "재생목록에 추가", tint = Palette.Text) }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        if (songs.isEmpty()) {
            if (userPlaylistId != null) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    EmptyMessage("아직 곡이 없습니다")
                    PillButton("곡 추가", Icons.Rounded.Add) { app.push(Screen.AddSongs(userPlaylistId)) }
                }
            } else {
                EmptyMessage(if (screen is Screen.PlaylistDetail && screen.id == BuiltInList.FAVORITES) "노래 메뉴(⋮)에서 즐겨찾기를 추가해 보세요" else "곡이 없습니다")
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(songs, key = { i, s -> "${s.id}-$i" }) { i, s ->
                val extra = if (userPlaylistId != null) listOf(MenuItem("재생목록에서 빼기") { vm.removeFromPlaylist(userPlaylistId, s) }) else emptyList()
                SongRow(s, player.current?.id == s.id, onClick = { vm.playSongs(songs, i) }, menu = songMenu(vm, app, s, extra), playing = player.isPlaying)
            }
        }
    }
    if (renaming && userPlaylistId != null) {
        TextInputDialog(title = "이름 바꾸기", initial = title, confirm = "저장", onDismiss = { renaming = false }) {
            vm.renamePlaylist(userPlaylistId, it); renaming = false
        }
    }
}

@Composable
fun PillButton(text: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.background(Palette.Fill, RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Palette.OnFill, modifier = Modifier.size(20.dp))
        Text(text, color = Palette.OnFill, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
    }
}
