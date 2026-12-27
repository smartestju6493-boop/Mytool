package kr.lyricplayer

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kr.lyricplayer.ui.App
import kr.lyricplayer.ui.LyricPlayerTheme
import kr.lyricplayer.ui.MusicViewModel
import kr.lyricplayer.ui.SongTone
import kr.lyricplayer.ui.rememberArt

class MainActivity : ComponentActivity() {

    private val vm: MusicViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        vm.connect()
        setContent {
            val look by vm.look.collectAsStateWithLifecycle()
            val player by vm.player.collectAsStateWithLifecycle()
            val art by rememberArt(player.current, 160)
            LyricPlayerTheme(look, art?.tone ?: SongTone.NEUTRAL) {
                App(vm)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.setUiVisible(true)
    }

    override fun onStop() {
        vm.setUiVisible(false)
        super.onStop()
    }
}
