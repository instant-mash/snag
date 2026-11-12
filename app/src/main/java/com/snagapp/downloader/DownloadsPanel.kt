package com.snagapp.downloader

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.snagapp.downloader.ui.DownloadsList

/**
 * The downloads panel opened from the floating icon, drawn as an overlay sheet so no app window
 * opens around it. While it's open the floating icon moves up above it.
 */
object DownloadsPanel {
    private val context: Context
        get() = SnagApp.context

    private val sheet =
        OverlaySheet(
            onShown = { top -> DownloadOverlay.moveAbovePanel(top) },
            onClosing = { DownloadOverlay.restoreFromPanel() },
        ) { close ->
            Panel(close)
        }

    val isShowing: Boolean
        get() = sheet.isShowing

    fun show(): Boolean = sheet.show()

    fun close() = sheet.close()

    private fun startFrom(intent: Intent?, failure: String) {
        val started =
            intent != null &&
                runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .isSuccess
        if (started) close() else Toast.makeText(context, failure, Toast.LENGTH_SHORT).show()
    }

    @Composable
    private fun Panel(close: () -> Unit) {
        val items by DownloadManager.items.collectAsState()
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Downloads",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                if (items.any { !it.isActive }) {
                    TextButton(onClick = { DownloadManager.clearFinished() }) { Text("Clear finished") }
                }
                TextButton(
                    onClick = { startFrom(Intent(context, MainActivity::class.java), "Couldn't open Snag") }
                ) {
                    Text("Open app")
                }
            }
            DownloadsList(
                items = items,
                onCancel = { DownloadManager.cancel(it.id) },
                onShare = { item ->
                    val path = (item.status as? DownloadStatus.Completed)?.path
                    startFrom(DownloadManager.shareIntent(path), "Couldn't share this file")
                },
                onPlay = { item ->
                    val path = (item.status as? DownloadStatus.Completed)?.path
                    startFrom(DownloadManager.playIntent(path), "No app found to play this file")
                },
                modifier = Modifier.heightIn(max = 480.dp),
                contentPadding = PaddingValues(start = 20.dp, end = 8.dp, bottom = 24.dp),
            )
        }
    }
}
