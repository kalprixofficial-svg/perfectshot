package com.kalprix.perfectshot.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.kalprix.perfectshot.capability.CapabilityReader
import com.kalprix.perfectshot.capability.DeviceCapabilities
import com.kalprix.perfectshot.capability.LiveCheck
import com.kalprix.perfectshot.capability.LiveResult
import com.kalprix.perfectshot.capability.ReportRow
import com.kalprix.perfectshot.capability.ReportSection
import com.kalprix.perfectshot.capability.asText
import com.kalprix.perfectshot.capability.liveSections
import com.kalprix.perfectshot.capability.report
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val Good = Color(0xFF7BD88F)
private val Bad = Color(0xFFFF8A7A)
private val Card = Color(0xFF17171A)

@Composable
fun DeviceReportScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var device by remember { mutableStateOf<DeviceCapabilities?>(null) }
    val live = remember { mutableStateListOf<LiveResult>() }
    var checking by remember { mutableStateOf<Job?>(null) }
    var checked by remember { mutableStateOf(false) }

    BackHandler(onBack = onClose)
    LaunchedEffect(Unit) { device = CapabilityReader(context).read() }
    // Let go of the camera if the user leaves the app during a check.
    LifecycleStartEffect(Unit) {
        onStopOrDispose {
            checking?.cancel()
            checking = null
        }
    }

    val found = device
    val sections = if (found == null) {
        emptyList()
    } else {
        liveSections(live, found.lenses) + found.report()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Ink)
            .safeDrawingPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onClose) { Text("Back") }
            Text(
                "Device report",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp),
            )
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    when {
                        found == null -> "Asking your phone what its cameras can do…"
                        checking != null -> "Checking… Keep the phone pointed at something well lit."
                        checked -> "Live check finished. Tap Copy report and paste it into the chat."
                        else -> "Point the phone at something well lit, then run the live check. " +
                            "It tests each setting on the real camera."
                    },
                    color = Color.White.copy(alpha = 0.8f),
                )
            }
            items(sections) { SectionCard(it) }
        }

        // Within reach of the thumb.
        Row(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                enabled = found != null && checking == null,
                onClick = {
                    val job = scope.launch {
                        live.clear()
                        checked = false
                        LiveCheck(context).run(found!!.lenses) { result -> scope.launch { live.add(result) } }
                        checked = true
                    }
                    checking = job
                    job.invokeOnCompletion { scope.launch { if (checking == job) checking = null } }
                },
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp),
            ) { Text(if (checking != null) "Checking…" else "Run live check") }
            Button(
                enabled = found != null && checking == null,
                onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("PerfectShot device report", sections.asText()))
                    Toast.makeText(context, "Report copied", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp),
            ) { Text("Copy report") }
        }
    }
}

@Composable
private fun SectionCard(section: ReportSection) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Card, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(section.title, color = Accent, fontWeight = FontWeight.SemiBold)
        section.rows.forEach { ReportLine(it) }
    }
}

@Composable
private fun ReportLine(row: ReportRow) {
    Column {
        Text(row.name, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.6f))
        val mark = when (row.ok) {
            true -> "Yes · "
            false -> "No · "
            null -> ""
        }
        val value = if (row.value == "Yes") "Yes" else mark + row.value
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = when (row.ok) {
                true -> Good
                false -> Bad
                null -> Color.White
            },
        )
    }
}
