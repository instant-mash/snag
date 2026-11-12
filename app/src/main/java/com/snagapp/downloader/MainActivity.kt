package com.snagapp.downloader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.snagapp.downloader.ui.DownloadsList
import com.snagapp.downloader.ui.OverlaySettings
import com.snagapp.downloader.ui.OverlaySetupCard
import com.snagapp.downloader.ui.SnagTheme

/** Main screen: the downloads list. Downloads start by sharing a link to Snag. */
class MainActivity : ComponentActivity() {
    /** Whether "Display over other apps" is on; re-checked whenever the screen comes back. */
    private var overlayGranted by mutableStateOf(true)

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SnagTheme {
                val items by DownloadManager.items.collectAsState()
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text("Snag") },
                            actions = {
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
                        if (!overlayGranted) {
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
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 4.dp, bottom = 16.dp),
                            emptyText =
                                "Nothing downloading.\n\nShare a video link to Snag, or set Snag " +
                                    "(com.snagapp.downloader) as the external downloader in your " +
                                    "YouTube app's download settings. Files are saved to Download/Snag.",
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        overlayGranted = OverlaySettings.canDraw(this)
    }
}
