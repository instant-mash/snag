package com.snagapp.downloader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.snagapp.downloader.ui.OverlaySettings
import com.snagapp.downloader.ui.SnagTheme

/**
 * Receives links shared to Snag (e.g. from a YouTube app's download button set to use an external
 * downloader). It has no window of its own (Theme.NoDisplay) and closes immediately: with "Display
 * over other apps" on, the download sheet is drawn as an overlay, so Android has no app window to
 * animate; otherwise it opens [ShareSheetActivity].
 */
class ShareActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.sharedUrl()
        if (url != null) ForegroundApp.rememberHost(this)
        when {
            url == null ->
                Toast.makeText(this, "No link found to download", Toast.LENGTH_SHORT).show()
            OverlaySettings.canDraw(this) && hasStorageAccess() && DownloadSheetOverlay.show(url) -> {}
            else ->
                startActivity(
                    Intent(this, ShareSheetActivity::class.java).putExtra(ShareSheetActivity.EXTRA_URL, url)
                )
        }
        finish()
        disableCloseAnimation()
    }

    /** Android 10 and older need the storage permission, which only the fallback sheet can ask for. */
    private fun hasStorageAccess(): Boolean =
        Build.VERSION.SDK_INT > Build.VERSION_CODES.Q ||
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun Intent.sharedUrl(): String? {
        val text =
            when (action) {
                Intent.ACTION_SEND -> getStringExtra(Intent.EXTRA_TEXT)
                Intent.ACTION_VIEW -> dataString
                else -> null
            } ?: return null
        return Regex("""https?://\S+""").find(text)?.value?.trimEnd(')', ']', '"', '\'', ',', '.')
    }
}

/** The download sheet drawn as an overlay over the current app. */
object DownloadSheetOverlay {
    private var current: OverlaySheet? = null

    /** Shows the sheet for [url]; returns false if the overlay couldn't be shown. */
    fun show(url: String): Boolean {
        current?.close()
        val sheet =
            OverlaySheet { close ->
                DownloadSheetContent(
                    url = url,
                    onDismiss = close,
                    onDownload = { audioOnly, exportMb ->
                        startDownload(url, audioOnly, exportMb)
                        close()
                    },
                )
            }
        current = sheet
        return sheet.show()
    }
}

internal fun startDownload(url: String, audioOnly: Boolean, exportMb: Int) {
    Prefs.audioOnly = audioOnly
    if (!audioOnly) Prefs.exportSizeMb = exportMb
    DownloadManager.enqueue(url, audioOnly, exportMb)
}

/**
 * Fallback download sheet in its own see-through window, used when the overlay permission is off
 * (or Android 10 and older still need the storage permission).
 */
class ShareSheetActivity : ComponentActivity() {

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disableOpenAnimation()
        val url = intent.getStringExtra(EXTRA_URL)
        if (url == null) {
            finish()
            return
        }
        enableEdgeToEdge()
        requestStoragePermissionIfNeeded()

        setContent {
            SnagTheme {
                ModalBottomSheet(
                    onDismissRequest = { finish() },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                ) {
                    DownloadSheetContent(
                        url = url,
                        onDismiss = { finish() },
                        onDownload = { audioOnly, exportMb ->
                            startDownload(url, audioOnly, exportMb)
                            finish()
                        },
                    )
                }
            }
        }
    }

    private fun requestStoragePermissionIfNeeded() {
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.Q) return
        val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(permission), 0)
        }
    }

    override fun finish() {
        super.finish()
        disableCloseAnimation()
    }

    companion object {
        const val EXTRA_URL = "url"
    }
}

/**
 * The download sheet's contents: Video/Audio, export size, Cancel/Download. Shown either as an
 * overlay sheet (no app window, so no window animation) or, without the overlay permission, inside
 * [ShareSheetActivity].
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DownloadSheetContent(
    url: String,
    onDismiss: () -> Unit,
    onDownload: (audioOnly: Boolean, exportMb: Int) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var audioOnly by remember { mutableStateOf(Prefs.audioOnly) }
    var exportMb by remember { mutableIntStateOf(Prefs.exportSizeMb) }
    var updating by remember { mutableStateOf(Ytdlp.isUpdateDue()) }

    // Check for a yt-dlp update every time a link is shared (YouTube breaks old versions). The
    // Download button stays disabled, reading "Updating yt-dlp…", until the check finishes.
    LaunchedEffect(Unit) {
        if (updating) {
            Ytdlp.updateIfDue(context)
            updating = false
        }
    }

        Column(modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text("Download", style = MaterialTheme.typography.headlineSmall)
            Text(
                text = url,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
            )

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                listOf(false to "Video", true to "Audio").forEachIndexed { index, (isAudio, label) ->
                    SegmentedButton(
                        selected = audioOnly == isAudio,
                        onClick = { audioOnly = isAudio },
                        shape = SegmentedButtonDefaults.itemShape(index, 2),
                    ) {
                        Text(label)
                    }
                }
            }

            if (!audioOnly) {
                Text(
                    "Export size",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 20.dp, bottom = 4.dp),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportSize.choices.forEach { mb ->
                        FilterChip(
                            selected = exportMb == mb,
                            onClick = { exportMb = mb },
                            label = { Text(ExportSize.label(mb)) },
                        )
                    }
                }
                Text(
                    text =
                        if (exportMb == ExportSize.ORIGINAL) "Best quality, kept as downloaded."
                        else
                            "Re-encoded to MP4 (H.264 + AAC) that fits $exportMb MB. " +
                                "Resolution is lowered automatically to fit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    "Saved as M4A (AAC, 192 kbps).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }

            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(onClick = onDismiss) { Text("Cancel") }
                Spacer(Modifier.width(12.dp))
                Button(onClick = { onDownload(audioOnly, exportMb) }, enabled = !updating) {
                    Text(if (updating) "Updating yt-dlp…" else "Download")
                }
            }
        }
}
