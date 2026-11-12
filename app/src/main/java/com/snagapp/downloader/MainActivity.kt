package com.snagapp.downloader

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.snagapp.downloader.ui.DownloadsList
import com.snagapp.downloader.ui.NerdStatsSheet
import com.snagapp.downloader.ui.OverlaySettings
import com.snagapp.downloader.ui.OverlaySetupCard
import com.snagapp.downloader.ui.SnagTheme

/** Main screen: the downloads list. Downloads start by sharing a link to Snag. */
class MainActivity : ComponentActivity() {
    /** Whether "Display over other apps" is on; re-checked whenever the screen comes back. */
    private var overlayGranted by mutableStateOf(true)
    private var usageGranted by mutableStateOf(true)
    private var showNerdStats by mutableStateOf(false)
    private var titleTaps = 0
    private var lastTitleTap = 0L

    /** Saved details of the last crash, shown with a Copy button until dismissed. */
    private var lastCrash by mutableStateOf<String?>(null)

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SnagTheme {
                val items by DownloadManager.items.collectAsState()
                val clipboard = LocalClipboardManager.current
                Scaffold(
                    topBar = {
                        TopAppBar(
                            // Hidden: tap the title three times for nerd stats.
                            title = {
                                Text(
                                    "Snag",
                                    modifier =
                                        Modifier.clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                        ) {
                                            val now = System.currentTimeMillis()
                                            titleTaps = if (now - lastTitleTap < 600) titleTaps + 1 else 1
                                            lastTitleTap = now
                                            if (titleTaps >= 3) {
                                                titleTaps = 0
                                                showNerdStats = true
                                            }
                                        },
                                )
                            },
                            actions = {
                                IconButton(onClick = { DownloadManager.openDownloadFolder(this@MainActivity) }) {
                                    Icon(
                                        painterResource(R.drawable.ic_folder),
                                        contentDescription = "Open download folder",
                                    )
                                }
                                if (items.any { !it.isActive }) {
                                    TextButton(onClick = { DownloadManager.clearFinished() }) {
                                        Text("Clear finished")
                                    }
                                }
                            },
                        )
                    }
                ) { padding ->
                    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                        lastCrash?.let { details ->
                            CrashCard(
                                onCopy = {
                                    clipboard.setText(AnnotatedString(details))
                                    Toast.makeText(this@MainActivity, "Crash details copied", Toast.LENGTH_SHORT).show()
                                },
                                onDismiss = {
                                    SnagApp.crashFile.delete()
                                    lastCrash = null
                                },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                        if (!overlayGranted || !usageGranted) {
                            OverlaySetupCard(
                                onSetUp = { OverlaySetupActivity.open(this@MainActivity) },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                        DownloadsList(
                            items = items,
                            onCancel = { DownloadManager.cancel(it.id) },
                            onShare = { item ->
                                val path = (item.status as? DownloadStatus.Completed)?.path
                                DownloadManager.shareIntent(path)?.let { startActivity(it) }
                            },
                            onPlay = { item -> play(item) },
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 4.dp, bottom = 16.dp),
                            emptyText =
                                "Nothing downloading.\n\nShare a video link to Snag, or set Snag " +
                                    "(com.snagapp.downloader) as the external downloader in your " +
                                    "YouTube app's download settings. Files are saved to Download/Snag.",
                        )
                    }
                }
                if (showNerdStats) NerdStatsSheet(onDismiss = { showNerdStats = false })
            }
        }
    }

    private fun play(item: DownloadItem) {
        val path = (item.status as? DownloadStatus.Completed)?.path
        val intent = DownloadManager.playIntent(path)
        if (intent == null || runCatching { startActivity(intent) }.isFailure) {
            Toast.makeText(this, "No app found to play this file", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        lastCrash = SnagApp.crashFile.takeIf { it.exists() }?.readText()
        overlayGranted = OverlaySettings.canDraw(this)
        usageGranted = ForegroundApp.hasAccess(this)
    }
}

@androidx.compose.runtime.Composable
private fun CrashCard(onCopy: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.material3.Card(modifier = modifier) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Snag crashed last time", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
            Text(
                "Copy the details and send them to whoever builds Snag for you.",
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            androidx.compose.foundation.layout.Row {
                androidx.compose.material3.Button(onClick = onCopy) { Text("Copy details") }
                androidx.compose.foundation.layout.Spacer(Modifier.padding(start = 8.dp))
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
        }
    }
}
