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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.snagapp.downloader.ForegroundApp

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
                "Snag can show a floating progress icon over your YouTube app while you keep " +
                    "watching. It needs Android permissions, which you turn on yourself.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            Button(onClick = onSetUp) { Text("Set up") }
        }
    }
}

/**
 * Step-by-step guide for "Display over other apps". On Android 13+ Android blocks it for some
 * installed APKs until "Allow restricted settings" is on, and that option only appears in App info
 * after trying the switch once; so the guide goes: try the switch, allow restricted settings, turn
 * the switch on. Snag can't check the restricted switch itself. [granted] is re-checked by the
 * caller whenever the screen comes back.
 */
@Composable
fun OverlaySetupGuide(granted: Boolean, usageGranted: Boolean, onClose: () -> Unit) {
    Column(modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        Text("Floating download icon", style = MaterialTheme.typography.headlineSmall)

        if (granted && !usageGranted) {
            UsageAccessStep(onClose)
        } else if (granted) {
            Text(
                "All set. The floating icon will show over your YouTube app while downloads run.",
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

        // Android 13+ blocks this permission for some installed APKs. The "Allow restricted
        // settings" option in App info only appears after trying the switch once, so the order is:
        // try the switch, allow restricted settings, then turn the switch on.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Step(
                number = 1,
                title = "Try turning on Display over other apps",
                body =
                    "Tap the switch for Snag. If it turns on, you're done. If Android says the " +
                        "app was denied access, tap Close and continue with step 2.",
            ) {
                Button(onClick = { OverlaySettings.openOverlayPermission(context) }) {
                    Text("Open setting")
                }
            }
            Step(
                number = 2,
                title = "Allow restricted settings",
                body =
                    "Open App info, tap ⋮ at the top right, choose Allow restricted settings, " +
                        "and confirm.",
            ) {
                Button(onClick = { OverlaySettings.openAppInfo(context) }) { Text("Open App info") }
            }
            Step(
                number = 3,
                title = "Turn on Display over other apps",
                body = "Go back to the switch and turn it on for Snag, then come back here.",
            ) {
                Button(onClick = { OverlaySettings.openOverlayPermission(context) }) {
                    Text("Open setting")
                }
            }
        } else {
            Step(
                number = 1,
                title = "Turn on Display over other apps",
                body = "Turn on the switch for Snag, then come back here.",
            ) {
                Button(onClick = { OverlaySettings.openOverlayPermission(context) }) {
                    Text("Open setting")
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onClose) { Text("Not now") }
        }
    }
}

/** Second part of the setup: Usage access, so the icon shows only over the app that sent the link. */
@Composable
private fun UsageAccessStep(onClose: () -> Unit) {
    val context = LocalContext.current
    Column {
        Text(
            "Display over other apps is on. One more optional step keeps the icon over your " +
                "YouTube app only, instead of over every app.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        Step(
            number = 1,
            title = "Turn on Usage access",
            body =
                "Find Snag in the list, turn on Permit usage access, then come back here. Snag " +
                    "only uses it to see which app is on screen.",
        ) {
            Button(onClick = { ForegroundApp.openSettings(context) }) { Text("Open setting") }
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
