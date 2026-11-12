package com.snagapp.downloader.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Opens the system screens the setup guide points to. */
object OverlaySettings {
    fun canDraw(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    fun openOverlayPermission(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        open(
            context,
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            ),
        )
    }

    /** App info page, where ⋮ → "Allow restricted settings" lives (Android 13+). */
    fun openAppInfo(context: Context) {
        open(
            context,
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}"),
            ),
        )
    }

    private fun open(context: Context, intent: Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

/** Card on the main screen while the floating icon isn't set up. */
@Composable
fun OverlaySetupCard(onSetUp: () -> Unit, modifier: Modifier = Modifier) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Show downloads over other apps", style = MaterialTheme.typography.titleMedium)
            Text(
                "Snag can show a floating progress icon while you keep watching. It needs one " +
                    "Android permission, which you turn on yourself.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            Button(onClick = onSetUp) { Text("Set up") }
        }
    }
}

/**
 * Step-by-step guide for "Display over other apps". Android blocks that permission for some
 * installed APKs until "Allow restricted settings" is turned on in App info; Snag can't check that
 * switch, so the guide tries the permission first and explains the restricted step if Android
 * refuses. [granted] is re-checked by the caller whenever the screen comes back.
 */
@Composable
fun OverlaySetupGuide(granted: Boolean, onClose: () -> Unit) {
    Column(modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        Text("Floating download icon", style = MaterialTheme.typography.headlineSmall)

        if (granted) {
            Text(
                "All set. The floating icon will show while downloads run.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 16.dp),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(onClick = onClose) { Text("Done") }
            }
        } else {
            SetupSteps(onClose)
        }
    }
}

@Composable
private fun SetupSteps(onClose: () -> Unit) {
    val context = LocalContext.current
    Column {
        Text(
            "Turn on one Android permission so Snag can show download progress over other apps.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )

        Step(
            number = 1,
            title = "Turn on Display over other apps",
            body = "Turn on the switch for Snag, then come back here.",
        ) {
            Button(onClick = { OverlaySettings.openOverlayPermission(context) }) {
                Text("Open setting")
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Step(
                number = 2,
                title = "If Android says the app was denied access",
                body =
                    "Some installed apps need restricted settings allowed first. Open App info, " +
                        "tap ⋮ at the top right, choose Allow restricted settings, and confirm.",
            ) {
                OutlinedButton(onClick = { OverlaySettings.openAppInfo(context) }) {
                    Text("Open App info")
                }
            }
            Step(
                number = 3,
                title = "Then try the switch again",
                body = "Go back to Display over other apps and turn it on for Snag.",
            ) {
                OutlinedButton(onClick = { OverlaySettings.openOverlayPermission(context) }) {
                    Text("Open setting")
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onClose) { Text("Not now") }
        }
    }
}

@Composable
private fun Step(number: Int, title: String, body: String, action: @Composable () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(28.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    number.toString(),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
            )
            action()
        }
    }
}
