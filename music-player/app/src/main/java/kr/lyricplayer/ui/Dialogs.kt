package kr.lyricplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kr.lyricplayer.data.Song
import kr.lyricplayer.data.formatTime
import kr.lyricplayer.lyrics.LrcLib

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .background(if (selected) Palette.Fill else Palette.Surface, RoundedCornerShape(18.dp))
            .border(1.dp, if (selected) Palette.Fill else Palette.Divider, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(text, color = if (selected) Palette.OnFill else Palette.Text, fontSize = 15.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
fun SpeedDialog(current: Float, onPick: (Float) -> Unit, onDismiss: () -> Unit) {
    val speeds = listOf(0.5f, 0.75f, 0.9f, 1.0f, 1.1f, 1.25f, 1.5f, 1.75f, 2.0f)
    var sel by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
        title = { Text("재생 속도") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                speeds.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { s ->
                            Chip("${s}x", kotlin.math.abs(sel - s) < 0.01f) { sel = s; onPick(s) }
                        }
                    }
                }
            }
        },
    )
}

@Composable
fun SleepDialog(sleepAt: Long, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sleepAt) { while (sleepAt > 0) { now = System.currentTimeMillis(); delay(1000) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
        dismissButton = if (sleepAt > 0) ({ TextButton(onClick = { onPick(0) }) { Text("타이머 끄기") } }) else null,
        title = { Text("취침 타이머") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (sleepAt > 0) Text("${formatTime(sleepAt - now)} 뒤에 멈춥니다", color = Palette.Accent)
                listOf(10, 15, 30, 45, 60, 90, 120).chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { m -> Chip("${m}분", false) { onPick(m) } }
                    }
                }
            }
        },
    )
}

/** fallback: 칸을 비워 두고 확인을 눌렀을 때 쓸 값 (흐린 글씨로 보여준다) */
@Composable
fun TextInputDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, fallback: String = initial, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    fun done() {
        val v = text.trim().ifEmpty { fallback }
        if (v.isNotEmpty()) onConfirm(v)
    }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        delay(150)
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, singleLine = true,
                label = { Text("이름") }, placeholder = { Text(fallback, color = Palette.TextFaint) },
                supportingText = if (initial.isEmpty()) ({ Text("비워 두면 '$fallback'(으)로 만들어집니다", color = Palette.TextDim) }) else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { done() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = ::done) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

@Composable
fun PlaylistPickerDialog(vm: MusicViewModel, songs: List<Song>, onDismiss: () -> Unit) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    if (creating) {
        TextInputDialog("새 재생목록", "", "만들고 추가", onDismiss = { creating = false }, fallback = vm.defaultPlaylistName()) {
            vm.createPlaylist(it, songs)
            vm.message("'$it' 에 ${songs.size}곡 추가")
            onDismiss()
        }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("재생목록에 추가 (${songs.size}곡)") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                item {
                    Row(Modifier.fillMaxWidth().clickable { creating = true }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Add, null, tint = Palette.Accent)
                        Text("새 재생목록 만들기", color = Palette.Accent, modifier = Modifier.padding(start = 12.dp))
                    }
                    HorizontalDivider(color = Palette.Divider)
                }
                items(playlists, key = { it.id }) { p ->
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.addToPlaylist(p.id, songs); onDismiss() }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.LibraryMusic, null, tint = Palette.TextDim)
                        Text(p.name, color = Palette.Text, modifier = Modifier.weight(1f).padding(start = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${p.songIds.size}곡", color = Palette.TextDim, fontSize = 13.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}

@Composable
fun LyricsEditDialog(initial: String, title: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth(0.94f),
        title = { Text(title) },
        text = {
            Column {
                Text(
                    "가사만 넣어도 노래에 맞춰 시간을 자동으로 붙입니다. [00:12.34] 처럼 시간이 붙은 LRC 형식이면 그 시간을 그대로 씁니다.",
                    color = Palette.TextDim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp),
                )
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth().height(380.dp),
                    placeholder = { Text("가사를 붙여넣거나 입력하세요") },
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) { Text("저장") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

@Composable
fun LyricsSearchDialog(vm: MusicViewModel, onDismiss: () -> Unit, onPick: (LrcLib.Record) -> Unit) {
    val guess = remember { vm.lyricsGuess() }
    var artist by remember { mutableStateOf(guess.artist ?: "") }
    var track by remember { mutableStateOf(guess.track) }
    var results by remember { mutableStateOf<List<LrcLib.Record>?>(null) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val duration = vm.player.value.durationMs

    fun search() {
        if (track.isBlank()) return
        loading = true
        scope.launch {
            results = vm.searchLyrics(artist, track)
            loading = false
        }
    }
    LaunchedEffect(Unit) { search() }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth(0.94f),
        title = { Text("가사 검색 (LRCLIB)") },
        text = {
            Column {
                OutlinedTextField(artist, { artist = it }, label = { Text("가수") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    track, { track = it }, label = { Text("제목") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                )
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("곡 길이 ${formatTime(duration)}", color = Palette.TextDim, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = ::search) { Text("검색") }
                }
                HorizontalDivider(color = Palette.Divider)
                when {
                    loading -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    results?.isEmpty() == true -> Text("결과가 없습니다. 가수나 제목을 바꿔 보세요.", color = Palette.TextDim, modifier = Modifier.padding(vertical = 24.dp))
                    else -> LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        items(results ?: emptyList(), key = { it.id }) { r ->
                            val diff = kotlin.math.abs(r.durationSec - duration / 1000.0)
                            Column(Modifier.fillMaxWidth().clickable { onPick(r) }.padding(vertical = 10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(r.track, color = Palette.Text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Text(
                                        if (r.hasSynced) "싱크" else "일반",
                                        color = if (r.hasSynced) Palette.OnFill else Palette.Text, fontSize = 11.sp,
                                        modifier = Modifier
                                            .background(if (r.hasSynced) Palette.Fill else Palette.SurfaceHigh, RoundedCornerShape(4.dp))
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                                Text(
                                    listOf(r.artist, r.album, formatTime((r.durationSec * 1000).toLong())).filter { it.isNotBlank() }.joinToString("  ") +
                                        if (duration > 0 && diff > 4) "  (길이 다름)" else "",
                                    color = if (duration > 0 && diff > 4) Palette.TextFaint else Palette.TextDim,
                                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                val preview = (r.plain ?: r.synced?.replace(Regex("""\[[^]]*]"""), "")).orEmpty()
                                    .lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
                                if (preview != null) Text("“$preview”", color = Palette.TextFaint, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            HorizontalDivider(color = Palette.Divider, thickness = 0.5.dp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}
