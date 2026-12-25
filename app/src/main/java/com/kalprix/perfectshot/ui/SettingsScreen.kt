package com.kalprix.perfectshot.ui

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kalprix.perfectshot.settings.CameraSettings

/** Settings that aren't needed while shooting. Every switch takes effect at once. */
@Composable
fun SettingsScreen(
    settings: CameraSettings,
    onChange: (CameraSettings) -> Unit,
    onOpenReport: () -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    var confirmReset by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxSize()
            .background(Ink)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("Back") }
            Text("Settings", color = Color.White, style = MaterialTheme.typography.titleLarge)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Remember my settings", color = Color.White, style = MaterialTheme.typography.titleMedium)
                Hint("Keeps the camera, mode, flash, shape and colour for next time. Brightness, focus lock and zoom always start fresh.")
            }
            Switch(
                checked = settings.remember,
                onCheckedChange = { onChange(settings.copy(remember = it)) },
                modifier = Modifier.semantics { contentDescription = "Remember my settings" },
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Anti-shake photos", color = Color.White, style = MaterialTheme.typography.titleMedium)
                Hint("In dim light, waits up to a third of a second for a calmer hand. Also asks for optical stabilisation where the lens has it.")
            }
            Switch(
                checked = settings.antiShake,
                onCheckedChange = { onChange(settings.copy(antiShake = it)) },
                modifier = Modifier.semantics { contentDescription = "Anti-shake photos" },
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Device report", color = Color.White, style = MaterialTheme.typography.titleMedium)
            Hint("Shows what your phone lets this app do, and tests it")
            OutlinedButton(onClick = onOpenReport, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("Open device report")
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Reset camera settings", color = Color.White, style = MaterialTheme.typography.titleMedium)
            Hint("Your photos and videos are not touched")
            OutlinedButton(
                onClick = {
                    if (confirmReset) onChange(CameraSettings())
                    confirmReset = !confirmReset
                },
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text(if (confirmReset) "Tap again to reset" else "Reset") }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.bodyMedium)
}
