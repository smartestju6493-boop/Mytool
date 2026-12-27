package kr.lyricplayer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kr.lyricplayer.data.formatTime

/** 재생목록에 넣을 곡 고르기 (여러 곡 체크) */
@Composable
fun AddSongsScreen(vm: MusicViewModel, playlistId: Long, onBack: () -> Unit) {
    val all by vm.sortedSongs.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val already = remember(playlists) { playlists.firstOrNull { it.id == playlistId }?.songIds?.toSet() ?: emptySet() }
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(emptySet<Long>()) }
    val songs = remember(all, query) { vm.filter(all, query) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "뒤로", tint = Palette.Text) }
            Text(
                "'${vm.playlistName(playlistId)}'에 곡 추가", color = Palette.Text, fontSize = 19.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Search, null, tint = Palette.Text)
            Box(Modifier.weight(1f).padding(start = 10.dp)) {
                if (query.isEmpty()) Text("노래 검색 (${all.size})", color = Palette.TextDim, fontSize = 17.sp)
                BasicTextField(
                    query, { query = it }, singleLine = true, textStyle = LocalTextStyle.current.copy(color = Palette.Text, fontSize = 17.sp),
                    cursorBrush = SolidColor(Palette.Accent), modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        HorizontalDivider(color = Palette.Divider)
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(songs, key = { it.id }) { s ->
                val has = s.id in already
                val on = has || s.id in picked
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !has) { picked = if (s.id in picked) picked - s.id else picked + s.id }
                        .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(s, Modifier.size(46.dp), sizePx = 160, shape = RoundedCornerShape(11.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(s.title, color = if (has) Palette.TextFaint else Palette.Text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (has) "이미 들어 있음" else listOfNotNull(s.shownArtist, formatTime(s.durationMs)).joinToString("  "),
                            color = Palette.TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Checkbox(
                        checked = on, onCheckedChange = null, enabled = !has,
                        colors = CheckboxDefaults.colors(checkedColor = Palette.Fill, checkmarkColor = Palette.OnFill, uncheckedColor = Palette.TextDim),
                    )
                }
            }
        }
        Button(
            onClick = {
                // 화면에 보이는 순서대로 넣는다
                vm.addToPlaylist(playlistId, all.filter { it.id in picked })
                onBack()
            },
            enabled = picked.isNotEmpty(),
            colors = ButtonDefaults.buttonColors(
                containerColor = Palette.Fill, contentColor = Palette.OnFill,
                disabledContainerColor = Palette.Surface, disabledContentColor = Palette.TextDim,
            ),
            modifier = Modifier.fillMaxWidth().padding(12.dp),
        ) { Text(if (picked.isEmpty()) "추가할 곡을 고르세요" else "${picked.size}곡 추가", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
    }
}
