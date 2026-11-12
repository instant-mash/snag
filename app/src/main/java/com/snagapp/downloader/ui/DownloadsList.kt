package com.snagapp.downloader.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.snagapp.downloader.DownloadItem
import com.snagapp.downloader.DownloadStatus
import com.snagapp.downloader.ExportSize
import kotlin.math.roundToInt

/** List of downloads, newest first, with live progress, cancel and share. */
@Composable
fun DownloadsList(
    items: List<DownloadItem>,
    onCancel: (DownloadItem) -> Unit,
    onShare: (DownloadItem) -> Unit,
    onPlay: (DownloadItem) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    emptyText: String = "No downloads right now.",
) {
    val visible = items.filter { it.status !is DownloadStatus.Canceled }.sortedByDescending { it.createdAt }
    if (visible.isEmpty()) {
        Text(
            text = emptyText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.padding(contentPadding).padding(vertical = 24.dp),
        )
        return
    }
    LazyColumn(modifier = modifier, contentPadding = contentPadding) {
        items(visible, key = { it.id }) { item ->
            DownloadRow(
                item = item,
                onCancel = { onCancel(item) },
                onShare = { onShare(item) },
                onPlay = { onPlay(item) },
            )
        }
    }
}

@Composable
private fun DownloadRow(
    item: DownloadItem,
    onCancel: () -> Unit,
    onShare: () -> Unit,
    onPlay: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val failed = item.status as? DownloadStatus.Failed
    val done = item.status is DownloadStatus.Completed
    var menuOpen by remember { mutableStateOf(false) }
    // Tap a finished download for Play / Share; tap a failed one to copy yt-dlp's full error.
    val rowModifier =
        when {
            done -> Modifier.clickable { menuOpen = true }
            failed != null ->
                Modifier.clickable {
                    clipboard.setText(AnnotatedString("${item.url}\n${failed.details}"))
                    Toast.makeText(context, "Error copied", Toast.LENGTH_SHORT).show()
                }
            else -> Modifier
        }
    Box {
    Row(
        modifier = rowModifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.size(width = 96.dp, height = 54.dp),
        ) {
            if (item.thumbnail != null) {
                AsyncImage(
                    model = item.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = item.title.ifEmpty { item.url },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val detail =
                listOfNotNull(
                        item.uploader.takeIf { it.isNotEmpty() },
                        when {
                            item.audioOnly -> "Audio"
                            item.isExporting -> ExportSize.label(item.exportMb)
                            else -> null
                        },
                    )
                    .joinToString(" · ")
            if (detail.isNotEmpty()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Status(item.status)
        }
        when (item.status) {
            is DownloadStatus.Completed ->
                IconButton(onClick = onShare) {
                    Icon(Icons.Outlined.Share, contentDescription = "Share")
                }
            is DownloadStatus.Failed,
            DownloadStatus.Canceled -> {}
            else ->
                IconButton(onClick = onCancel) {
                    Icon(Icons.Outlined.Close, contentDescription = "Cancel")
                }
        }
    }
    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
        DropdownMenuItem(
            text = { Text("Play") },
            leadingIcon = { Icon(Icons.Outlined.PlayArrow, contentDescription = null) },
            onClick = {
                menuOpen = false
                onPlay()
            },
        )
        DropdownMenuItem(
            text = { Text("Share") },
            leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
            onClick = {
                menuOpen = false
                onShare()
            },
        )
    }
    }
}

@Composable
private fun Status(status: DownloadStatus) {
    val bar = Modifier.fillMaxWidth().padding(top = 4.dp)
    val label =
        when (status) {
            DownloadStatus.Queued -> {
                LinearProgressIndicator(modifier = bar)
                "Waiting…"
            }
            DownloadStatus.FetchingInfo -> {
                LinearProgressIndicator(modifier = bar)
                "Preparing…"
            }
            is DownloadStatus.Downloading ->
                if (status.progress >= 0f) {
                    val overall = ((status.filesDone + status.progress) / status.files).coerceIn(0f, 1f)
                    LinearProgressIndicator(progress = { overall }, modifier = bar)
                    "Downloading ${(overall * 100).roundToInt()}%"
                } else {
                    LinearProgressIndicator(modifier = bar)
                    "Downloading…"
                }
            is DownloadStatus.Converting ->
                if (status.progress >= 0f) {
                    LinearProgressIndicator(progress = { status.progress }, modifier = bar)
                    "Converting ${(status.progress * 100).roundToInt()}%"
                } else {
                    LinearProgressIndicator(modifier = bar)
                    "Converting…"
                }
            is DownloadStatus.Completed -> if (status.path != null) "Done" else "Done (file not found)"
            is DownloadStatus.Failed -> "Failed: ${status.message} (tap to copy error)"
            DownloadStatus.Canceled -> "Canceled"
        }
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color =
            if (status is DownloadStatus.Failed) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}
