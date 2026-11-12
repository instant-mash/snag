package com.snagapp.downloader.ui

import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.snagapp.downloader.ForegroundApp
import com.snagapp.downloader.HardwareEncoder
import com.snagapp.downloader.Prefs
import com.snagapp.downloader.SnagApp
import com.snagapp.downloader.Ytdlp
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Hidden screen (tap "Snag" three times) with versions, encoder status and Snag's log. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NerdStatsSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var refresh by remember { mutableIntStateOf(0) }
    var ytdlpVersion by remember { mutableStateOf("…") }
    var log by remember { mutableStateOf("") }

    // Asking yt-dlp its version starts Python, so only once per opening.
    LaunchedEffect(Unit) {
        ytdlpVersion = withContext(Dispatchers.IO) {
            runCatching { Ytdlp.ready() }.fold({ Ytdlp.version(context) ?: "unknown" }, { "not ready: ${it.message}" })
        }
    }
    // Downloads and the encoder test may still be running; keep the stats and log fresh.
    LaunchedEffect(Unit) {
        while (true) {
            log = withContext(Dispatchers.IO) { readLog() }
            refresh++
            delay(2_000)
        }
    }

    val stats = buildStats(context, ytdlpVersion, refresh)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier =
                Modifier.padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
                    .verticalScroll(rememberScrollState())
        ) {
            Text("Nerd stats", style = MaterialTheme.typography.headlineSmall)
            Column(modifier = Modifier.padding(vertical = 12.dp)) {
                stats.forEach { (label, value) -> StatRow(label, value) }
            }

            Prefs.hardwareEncoderDetail?.let { detail ->
                Text("Hardware encoder test output", style = MaterialTheme.typography.titleSmall)
                Mono(detail, Modifier.padding(top = 4.dp, bottom = 8.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { HardwareEncoder.retest(context); refresh++ }) {
                    Text("Re-test encoder")
                }
                OutlinedButton(
                    onClick = {
                        val text = stats.joinToString("\n") { "${it.first}: ${it.second}" } +
                            (Prefs.hardwareEncoderDetail?.let { "\n\nEncoder test:\n$it" } ?: "") +
                            "\n\nLog:\n" + log
                        clipboard.setText(AnnotatedString(text))
                        Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Text("Copy all")
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Log", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { SnagApp.clearLog(); log = "" }) { Text("Clear") }
            }
            Mono(log.ifEmpty { "Nothing logged yet." })
        }
    }
}

private fun readLog(): String =
    runCatching { SnagApp.logFile.takeIf { it.exists() }?.readText() }.getOrNull()
        ?.lines()?.takeLast(300)?.joinToString("\n")?.trim().orEmpty()

@Suppress("UNUSED_PARAMETER")
private fun buildStats(context: Context, ytdlpVersion: String, refresh: Int): List<Pair<String, String>> {
    val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
    @Suppress("DEPRECATION")
    val versionCode = info?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong() }
    val lastCheck = Prefs.lastYtdlpUpdate.takeIf { it > 0 }
        ?.let { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)) }
    return listOf(
        "Snag" to "${info?.versionName ?: "?"} ($versionCode)",
        "yt-dlp" to ytdlpVersion,
        "Last yt-dlp update check" to (lastCheck ?: "never"),
        "Export video encoder" to HardwareEncoder.describe(context),
        "Display over other apps" to if (OverlaySettings.canDraw(context)) "on" else "off",
        "Usage access" to if (ForegroundApp.hasAccess(context)) "on" else "off",
        "Bubble shows over" to (Prefs.hostPackage ?: "every app (no link shared yet)"),
        "Device" to "${Build.MANUFACTURER} ${Build.MODEL}",
        "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        "CPU" to Build.SUPPORTED_ABIS.joinToString(", "),
    )
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.45f),
        )
        Text(value, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.55f))
    }
}

@Composable
private fun Mono(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        softWrap = false,
        modifier = modifier.horizontalScroll(rememberScrollState()),
    )
}
