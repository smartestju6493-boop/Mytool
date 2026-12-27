package kr.lyricplayer.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun SettingsScreen(vm: MusicViewModel, onBack: () -> Unit, onDecorate: () -> Unit = {}, onEqualizer: () -> Unit = {}) {
    val auto by vm.autoLyrics.collectAsStateWithLifecycle()
    val look by vm.look.collectAsStateWithLifecycle()
    val minDur by vm.minDurationSec.collectAsStateWithLifecycle()
    val lrcCount by vm.lrcFolderCount.collectAsStateWithLifecycle()
    val folder = vm.prefs.lrcFolderUri
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) vm.setLrcFolder(uri)
    }
    LaunchedEffect(Unit) { if (folder != null && lrcCount < 0) vm.rescanLrcFolder() }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "뒤로", tint = Palette.Text) }
            Text("설정", color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            LinkRow(Icons.Rounded.Palette, "화면 꾸미기", "배경 ${look.backdrop.label}, 글자체 ${look.font.label}", onDecorate)
            LinkRow(Icons.Rounded.Tune, "이퀄라이저", "저음 · 고음, 장르별 소리", onEqualizer)

            Section("가사")
            SwitchRow(
                "가사 자동 검색 (LRCLIB)",
                "가사 탭을 열었을 때 파일 안에 가사가 없으면 lrclib.net 에서 찾아 저장합니다. 인터넷 데이터를 조금 씁니다.",
                auto, vm::setAutoLyrics,
            )
            Text("LRC 파일 폴더", color = Palette.Text, fontSize = 16.sp, modifier = Modifier.padding(top = 14.dp))
            Text(
                "안드로이드 11 이상에서는 음원 옆의 .lrc 파일을 바로 읽을 수 없어요. .lrc 가 들어 있는 폴더(예: Music)를 한 번 연결해 주세요.",
                color = Palette.TextDim, fontSize = 13.sp,
            )
            Text(
                if (folder == null) "연결 안 됨" else "${Uri.parse(folder).lastPathSegment ?: folder}" + if (lrcCount >= 0) "  ·  .lrc ${lrcCount}개" else "",
                color = if (folder == null) Palette.TextFaint else Palette.Accent, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp),
            )
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pick.launch(null) }) { Text(if (folder == null) "폴더 선택" else "다른 폴더", color = Palette.Text) }
                if (folder != null) {
                    OutlinedButton(onClick = vm::rescanLrcFolder) { Text("다시 읽기", color = Palette.Text) }
                    OutlinedButton(onClick = { vm.setLrcFolder(null) }) { Text("연결 해제", color = Palette.Text) }
                }
            }

            Section("목록")
            Text("짧은 파일 숨기기", color = Palette.Text, fontSize = 16.sp)
            Text("알림음 · 녹음 조각 같은 짧은 파일을 목록에서 뺍니다.", color = Palette.TextDim, fontSize = 13.sp)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 10, 30, 60).forEach { s ->
                    val sel = s == minDur
                    Text(
                        if (s == 0) "끄기" else "${s}초 미만",
                        color = if (sel) Palette.OnFill else Palette.Text,
                        modifier = Modifier
                            .background(if (sel) Palette.Fill else Palette.Surface, RoundedCornerShape(16.dp))
                            .clickable { vm.setMinDuration(s) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }

            Section("도움말")
            Text(
                "• PC 의 yt-audio-extractor 에서 '가사(.lrc) 저장'을 켜고 mp3/m4a 로 받으면 가사 · 커버 · 가수가 파일 안에 들어가서 이 앱에서 바로 보입니다.\n" +
                    "• 가사가 틀리면 가사 탭 ⋮ → '다른 가사 찾기' 에서 직접 고르거나, 구글 · 유튜브 · 네이버에서 찾아 가져올 수 있어요.\n" +
                    "• 시간 정보가 없는 가사는 노래 소리를 듣고 자동으로 시간을 붙입니다. 어긋나면 지금 부르는 줄을 길게 누르거나, '노래 들으며 맞추기'로 정확히 맞추세요.\n" +
                    "• 가사가 조금 빠르거나 늦으면 가사 탭의 -0.5 / +0.5 로 맞추세요. 곡마다 저장됩니다.\n" +
                    "• 제목·가수에 'ㄴㅇㄱ' 처럼 초성만 넣어도 검색됩니다.",
                color = Palette.TextDim, fontSize = 13.sp, lineHeight = 20.sp,
            )

            Section("정보")
            Text("음악 1.2", color = Palette.Text, fontSize = 15.sp)
            Text("가사 제공: LRCLIB (lrclib.net) · 파일 내장 가사 · LRC 파일\n목소리 구간 찾기: Silero VAD (MIT License, © Silero Team)\n글꼴: 프리텐다드, 고운돋움, 고운바탕, 주아, 도현, 개구 (SIL Open Font License)", color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.padding(bottom = 40.dp))
        }
    }
}

@Composable
private fun LinkRow(icon: ImageVector, title: String, desc: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(20.dp)).background(Palette.Surface).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Palette.Accent, modifier = Modifier.size(26.dp))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(desc, color = Palette.TextDim, fontSize = 13.sp)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Palette.TextDim)
    }
}

@Composable
private fun Section(title: String) {
    Text(title, color = Palette.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 26.dp, bottom = 8.dp))
}

@Composable
private fun SwitchRow(title: String, desc: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Palette.Text, fontSize = 16.sp)
            if (desc != null) Text(desc, color = Palette.TextDim, fontSize = 13.sp)
        }
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = appSwitchColors(),
        )
    }
}
