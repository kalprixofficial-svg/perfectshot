package com.kalprix.perfectshot

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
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
                    var showReport by rememberSaveable { mutableStateOf(false) }
                    if (showReport) {
                        DeviceReportScreen(onClose = { showReport = false })
                    } else {
                        CameraScreen(onOpenReport = { showReport = true })
                    }
                }
            }
        }
    }
}
