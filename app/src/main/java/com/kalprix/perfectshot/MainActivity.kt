package com.kalprix.perfectshot

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.kalprix.perfectshot.settings.CameraSettings
import com.kalprix.perfectshot.settings.SettingsStore
import com.kalprix.perfectshot.ui.SettingsScreen
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.kalprix.perfectshot.ui.CameraScreen
import com.kalprix.perfectshot.ui.DeviceReportScreen
import com.kalprix.perfectshot.ui.PerfectShotTheme
import com.kalprix.perfectshot.ui.PermissionGate

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            PerfectShotTheme {
                PermissionGate {
                    App()
                }
            }
        }
    }
}

private enum class Page { CAMERA, SETTINGS, REPORT }

@Composable
private fun App() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { SettingsStore(context) }
    var page by rememberSaveable { mutableStateOf(Page.CAMERA) }
    var settings by remember { mutableStateOf<CameraSettings?>(null) }
    // Read again each time the page changes, since the camera screen saves its own changes.
    LaunchedEffect(page) { settings = store.load() }

    val ready = settings ?: return
    when (page) {
        Page.CAMERA -> CameraScreen(
            saved = SettingsStore.session ?: ready,
            onOpenSettings = { page = Page.SETTINGS },
            onOpenReport = { page = Page.REPORT },
        )
        Page.SETTINGS -> SettingsScreen(
            settings = ready,
            onChange = {
                settings = it
                scope.launch { store.save(it) }
            },
            onOpenReport = { page = Page.REPORT },
            onClose = { page = Page.CAMERA },
        )
        Page.REPORT -> DeviceReportScreen(onClose = { page = Page.CAMERA })
    }
}
