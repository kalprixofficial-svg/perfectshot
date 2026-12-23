package com.kalprix.perfectshot.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Accent = Color(0xFFFFB84D)
val Ink = Color(0xFF0B0B0C)
val Glass = Color(0x99000000)

@Composable
fun PerfectShotTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            onPrimary = Ink,
            background = Ink,
            onBackground = Color.White,
            surface = Ink,
            onSurface = Color.White,
        ),
        content = content,
    )
}
