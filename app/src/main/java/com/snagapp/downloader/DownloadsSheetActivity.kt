package com.snagapp.downloader

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.snagapp.downloader.ui.DownloadsList
import com.snagapp.downloader.ui.SnagTheme

/** Downloads list as a bottom sheet over the current app; opened by tapping the floating icon. */
class DownloadsSheetActivity : ComponentActivity() {

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disableOpenAnimation()
        enableEdgeToEdge()
        setContent {
            SnagTheme {
                val items by DownloadManager.items.collectAsState()
                ModalBottomSheet(
                    onDismissRequest = { finish() },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Downloads",
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                startActivity(Intent(this@DownloadsSheetActivity, MainActivity::class.java))
                                finish()
                            }
                        ) {
                            Text("Open app")
                        }
                    }
                    DownloadsList(
                        items = items,
                        onCancel = { DownloadManager.cancel(it.id) },
                        onShare = { item ->
                            val path = (item.status as? DownloadStatus.Completed)?.path
                            DownloadManager.shareIntent(path)?.let { startActivity(it) }
                        },
                        onPlay = { item ->
                            val path = (item.status as? DownloadStatus.Completed)?.path
                            DownloadManager.playIntent(path)?.let { runCatching { startActivity(it) } }
                        },
                        modifier = Modifier.heightIn(max = 480.dp),
                        contentPadding = PaddingValues(start = 20.dp, end = 8.dp, bottom = 24.dp),
                    )
                }
            }
        }
    }

    override fun finish() {
        super.finish()
        disableCloseAnimation()
    }
}
