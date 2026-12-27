package kr.lyricplayer.ui

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray
import java.net.URLEncoder

/**
 * 구글 / 유튜브 / 네이버 검색 결과를 앱 안에서 열고,
 * 사용자가 고른(길게 눌러 선택하거나 복사한) 글을 가사로 저장한다.
 * 검색 결과를 자동으로 긁어오지는 않는다 (각 사이트 약관 · 가사 저작권).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebLyricsScreen(vm: MusicViewModel, initial: WebEngine, onBack: () -> Unit) {
    val context = LocalContext.current
    val guess = remember { vm.lyricsGuess() }
    var engine by remember { mutableStateOf(initial) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var editText by remember { mutableStateOf<String?>(null) }
    val query = guess.query.ifBlank { vm.player.value.title }

    fun urlFor(e: WebEngine): String {
        val q = URLEncoder.encode("$query 가사", "UTF-8")
        return when (e) {
            WebEngine.GOOGLE -> "https://www.google.com/search?q=$q"
            WebEngine.YOUTUBE -> "https://m.youtube.com/results?search_query=$q"
            WebEngine.NAVER -> "https://m.search.naver.com/search.naver?query=$q"
        }
    }

    LaunchedEffect(engine, webView) { webView?.loadUrl(urlFor(engine)) }
    DisposableEffect(Unit) { onDispose { webView?.destroy() } }
    BackHandler {
        val w = webView
        if (w != null && w.canGoBack()) w.goBack() else onBack()
    }

    Column(Modifier.fillMaxSize().background(Palette.Bg).blockTouches().windowInsetsPadding(WindowInsets.systemBars)) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "뒤로", tint = Palette.Text) }
            Column(Modifier.weight(1f)) {
                Text("웹에서 가사 찾기", color = Palette.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("\"$query 가사\"", color = Palette.TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WebEngine.entries.forEach { e ->
                if (e == engine) {
                    Button(
                        onClick = {}, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Palette.Fill, contentColor = Palette.OnFill),
                    ) { Text(e.label) }
                } else {
                    OutlinedButton(onClick = { engine = e }, modifier = Modifier.weight(1f)) { Text(e.label, color = Palette.Text) }
                }
            }
        }
        if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp), color = Palette.Accent)

        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    webViewClient = WebViewClient()
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            progress = newProgress
                        }
                    }
                    webView = this
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )

        Column(Modifier.fillMaxWidth().background(Palette.BgDeep).padding(12.dp)) {
            Text(
                "가사 부분을 길게 눌러 선택(또는 복사)한 뒤 아래 버튼을 누르세요. 유튜브는 영상 설명란에 가사가 있는 경우가 많아요.",
                color = Palette.TextDim, fontSize = 12.sp,
            )
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        webView?.evaluateJavascript("(function(){return window.getSelection().toString();})()") { result ->
                            val text = runCatching {
                                val arr = JSONArray("[$result]")
                                if (arr.isNull(0)) "" else arr.getString(0)
                            }.getOrDefault("")
                            if (text.isBlank()) vm.message("선택한 글이 없습니다. 가사를 길게 눌러 선택하거나 복사해 주세요.")
                            else editText = text
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Fill, contentColor = Palette.OnFill),
                    modifier = Modifier.weight(1f),
                ) { Text("선택한 글 가져오기") }
                OutlinedButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        if (text.isBlank()) vm.message("클립보드가 비어 있습니다") else editText = text
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("복사한 글 가져오기", color = Palette.Text) }
            }
        }
    }

    editText?.let { t ->
        LyricsEditDialog(initial = t.trim(), title = "가져온 가사 확인", onDismiss = { editText = null }) {
            vm.saveManualLyrics(it, "웹에서 가져옴 (${engine.label})")
            editText = null
            onBack()
        }
    }
}
