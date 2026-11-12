package com.snagapp.downloader

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.snagapp.downloader.ui.OverlaySettings
import com.snagapp.downloader.ui.OverlaySetupGuide
import com.snagapp.downloader.ui.SnagTheme

/**
 * Setup guide for the floating download icon, shown as a bottom sheet over the current app. Opens
 * once automatically on the first download without the permission, and from the main screen's card.
 */
class OverlaySetupActivity : ComponentActivity() {
    private var granted by mutableStateOf(false)
    private var usageGranted by mutableStateOf(false)

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disableOpenAnimation()
        enableEdgeToEdge()
        granted = OverlaySettings.canDraw(this)
        usageGranted = ForegroundApp.hasAccess(this)
        setContent {
            SnagTheme {
                ModalBottomSheet(
                    onDismissRequest = { finish() },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                ) {
                    OverlaySetupGuide(granted = granted, usageGranted = usageGranted, onClose = { finish() })
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Coming back from Settings: move to the next step, or "All set" once both are on.
        granted = OverlaySettings.canDraw(this)
        usageGranted = ForegroundApp.hasAccess(this)
        if (granted) DownloadManager.refreshOverlay()
    }

    companion object {
        fun open(context: Context) {
            runCatching {
                context.startActivity(
                    Intent(context, OverlaySetupActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    noAnimationOptions(context),
                )
            }
        }
    }

    override fun finish() {
        super.finish()
        disableCloseAnimation()
    }
}
