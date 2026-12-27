package kr.lyricplayer.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private val audioPermission: String
    get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

fun hasAudioPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED

@Composable
fun App(vm: MusicViewModel) {
    val context = LocalContext.current
    val app = remember { AppState() }
    var granted by remember { mutableStateOf(hasAudioPermission(context)) }
    var asked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked = true
        granted = hasAudioPermission(context)
        if (granted) vm.loadLibrary()
    }
    val perms = if (Build.VERSION.SDK_INT >= 33) arrayOf(audioPermission, Manifest.permission.POST_NOTIFICATIONS) else arrayOf(audioPermission)

    LaunchedEffect(Unit) {
        if (granted) vm.loadLibrary() else launcher.launch(perms)
    }
    LaunchedEffect(Unit) {
        vm.messages.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    }

    BackHandler(enabled = app.playerOpen || app.stack.isNotEmpty()) {
        when {
            app.top?.overlay == true -> app.pop()
            app.playerOpen -> app.playerOpen = false
            else -> app.pop()
        }
    }

    // 상태 표시줄 글자색: 지금 맨 위에 보이는 화면의 밝기에 맞춘다
    SystemBarIcons(Palette.colors.dark)

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Palette.Bg, Palette.BgDeep)))) {
        if (!granted) {
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) {
                PermissionScreen(
                    asked = asked,
                    onRequest = { launcher.launch(perms) },
                    onSettings = {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    },
                    onRecheck = {
                        granted = hasAudioPermission(context)
                        if (granted) vm.loadLibrary()
                    },
                )
            }
            return@Box
        }

        val base = app.base
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) {
            Box(Modifier.weight(1f)) {
                when (base) {
                    null -> LibraryScreen(vm, app)
                    is Screen.AddSongs -> AddSongsScreen(vm, base.playlistId, onBack = { app.pop() })
                    Screen.Settings -> SettingsScreen(vm, onBack = { app.pop() }, onDecorate = { app.push(Screen.Decorate) }, onEqualizer = { app.push(Screen.Equalizer) })
                    Screen.Decorate -> DecorateScreen(vm, onBack = { app.pop() })
                    else -> DetailScreen(vm, app, base)
                }
            }
            if (base !is Screen.AddSongs) MiniPlayer(vm, app)
        }

        AnimatedVisibility(
            visible = app.playerOpen,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
        ) {
            PlayerScreen(vm, app)
        }

        // 재생 화면 위에 덮는 화면들. 재생 화면에서 열었으면 노래 색을 이어 쓴다
        val over = app.top?.takeIf { it.overlay }
        if (over != null) {
            val look = LocalLook.current
            val p by vm.player.collectAsStateWithLifecycle()
            val art by rememberArt(p.current, 160)
            val colors = if (app.playerOpen) look.playerColors(art?.tone ?: SongTone.NEUTRAL) else Palette.colors
            ProvideColors(colors) {
                when (over) {
                    is Screen.WebLyrics -> WebLyricsScreen(vm, over.engine, onBack = { app.pop() })
                    is Screen.SyncLyrics -> SyncLyricsScreen(vm, over.song, over.found, onBack = { app.pop() })
                    else -> EqualizerScreen(vm, onBack = { app.pop() })
                }
            }
        }
    }

    app.addToPlaylist?.let { songs ->
        PlaylistPickerDialog(vm, songs) { app.addToPlaylist = null }
    }
}

@Composable
private fun PermissionScreen(asked: Boolean, onRequest: () -> Unit, onSettings: () -> Unit, onRecheck: () -> Unit) {
    LaunchedEffect(Unit) { onRecheck() }
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Rounded.LibraryMusic, null, tint = Palette.Accent, modifier = Modifier.padding(bottom = 16.dp))
        Text("음악 파일 권한이 필요해요", color = Palette.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            "폰에 저장된 mp3 · m4a 파일을 목록으로 보여주고 재생하려면 '음악 및 오디오' 권한을 허용해 주세요.",
            color = Palette.TextDim, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp, bottom = 24.dp),
        )
        Button(
            onClick = onRequest, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Palette.Fill, contentColor = Palette.OnFill),
        ) { Text("권한 허용") }
        if (asked) {
            TextButton(onClick = onSettings) { Text("설정에서 직접 허용하기", color = Palette.TextDim) }
            TextButton(onClick = onRecheck) { Text("허용했어요 (다시 확인)", color = Palette.TextDim) }
        }
    }
}
