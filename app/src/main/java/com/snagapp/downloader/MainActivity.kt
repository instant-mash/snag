package com.snagapp.downloader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.snagapp.downloader.ui.DownloadsList
import com.snagapp.downloader.ui.SnagTheme

/** Main screen: the downloads list. Downloads start by sharing a link to Snag. */
class MainActivity : ComponentActivity() {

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
                    DownloadsList(
                        items = items,
                        onCancel = { DownloadManager.cancel(it.id) },
                        onShare = { item ->
                            val path = (item.status as? DownloadStatus.Completed)?.path
                            DownloadManager.shareIntent(path)?.let { startActivity(it) }
                        },
                        modifier = Modifier.fillMaxSize().padding(padding),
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
