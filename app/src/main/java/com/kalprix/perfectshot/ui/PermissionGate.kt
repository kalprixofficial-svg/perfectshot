package com.kalprix.perfectshot.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect

private val needsStoragePermission = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P

private val requiredPermissions: Array<String> =
    if (needsStoragePermission) {
        arrayOf(Manifest.permission.CAMERA, Manifest.permission.WRITE_EXTERNAL_STORAGE)
    } else {
        arrayOf(Manifest.permission.CAMERA)
    }

private fun Context.missingPermissions(): List<String> = requiredPermissions.filter {
    ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
}

/** Shows [content] once the needed permissions are granted; until then, explains why. */
@Composable
fun PermissionGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var granted by remember { mutableStateOf(context.missingPermissions().isEmpty()) }
    // True once Android will no longer show its own pop-up, so only Settings can help.
    var blocked by rememberSaveable { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val missing = context.missingPermissions()
        granted = missing.isEmpty()
        blocked = activity != null && missing.any {
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
        }
    }

    // Picks up a change made in the phone's Settings.
    LifecycleResumeEffect(Unit) {
        granted = context.missingPermissions().isEmpty()
        onPauseOrDispose { }
    }

    if (granted) {
        content()
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink)
            .safeDrawingPadding()
            .padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Bottom),
    ) {
        Text(
            text = "Let PerfectShot use your camera",
            style = MaterialTheme.typography.headlineMedium,
            color = Color.White,
        )
        Text(
            text = buildString {
                append("It needs the camera to show the live view and take photos.")
                if (needsStoragePermission) append(" It needs storage to save them to your gallery.")
                append(" Everything stays on your phone.")
                if (blocked) append("\n\nTap below, then Permissions, and allow each one listed.")
            },
            style = MaterialTheme.typography.bodyLarge,
            color = Color.White.copy(alpha = 0.75f),
        )
        Button(
            onClick = {
                if (blocked) {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        ),
                    )
                } else {
                    launcher.launch(requiredPermissions)
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
        ) {
            Text(if (blocked) "Open settings" else "Continue")
        }
    }
}
