package com.snagapp.downloader

import android.app.Activity
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.provider.Settings

/**
 * Which app is on screen, read from Android's usage events. Needs "Usage access"
 * (PACKAGE_USAGE_STATS), which the user turns on in Settings. Used to show the floating icon only
 * while the app that sent the link (e.g. YouTube ReVanced) is open.
 */
object ForegroundApp {
    /** Packages that pass a link along rather than being where it came from. */
    private val PASS_THROUGH =
        setOf("android", "com.android.intentresolver", "com.android.systemui", "com.google.android.gms")

    /** Snag activities drawn over the current app rather than replacing it. */
    private val SEE_THROUGH =
        setOf(
            ShareActivity::class.java.name,
            ShareSheetActivity::class.java.name,
            OverlaySetupActivity::class.java.name,
        )

    private var lastPackage: String? = null
    private var lastQuery = 0L

    fun hasAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName,
                )
            else
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName,
                )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** Opens Settings → Usage access (the system list; Snag can't open its own row directly). */
    fun openSettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /**
     * Remembers which app sent the link to [activity], so the floating icon shows over that app.
     * Uses the activity's referrer when Android provides one, otherwise the last other app that was
     * on screen.
     */
    fun rememberHost(activity: Activity) {
        val own = activity.packageName
        val fromReferrer =
            activity.referrer
                ?.takeIf { it.scheme == "android-app" }
                ?.host
                ?.takeIf { it != own && it !in PASS_THROUGH }
        val host = fromReferrer ?: lastOtherApp(activity, own)
        if (host != null) Prefs.hostPackage = host
    }

    /** The last app other than [own] (and the share/system screens) to come to the front. */
    private fun lastOtherApp(context: Context, own: String): String? {
        if (!hasAccess(context)) return null
        val now = System.currentTimeMillis()
        var found: String? = null
        forEachResumed(context, now - 10 * 60_000L, now) { pkg ->
            if (pkg != own && pkg !in PASS_THROUGH) found = pkg
        }
        return found
    }

    /**
     * The package of the app most recently brought to the front, or null if unknown (no usage
     * access, or the device is locked). After the first call, reads only the newest events.
     */
    fun current(context: Context): String? {
        if (!hasAccess(context)) return null
        val now = System.currentTimeMillis()
        // Fresh start (or long gap): look back a day to find the app that's open now.
        val begin = if (now - lastQuery > 60_000L) now - 24 * 3_600_000L else lastQuery - 2_000L
        val ok = forEachResumed(context, begin, now) { lastPackage = it }
        if (ok) lastQuery = now
        return lastPackage
    }

    /** Calls [onResumed] for each app brought to the front between [begin] and [end], in order. */
    private fun forEachResumed(
        context: Context,
        begin: Long,
        end: Long,
        onResumed: (String) -> Unit,
    ): Boolean {
        val own = context.packageName
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        // Returns null while the device is locked.
        val events = runCatching { usm.queryEvents(begin, end) }.getOrNull() ?: return false
        val event = UsageEvents.Event()
        @Suppress("DEPRECATION")
        val resumed =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) UsageEvents.Event.ACTIVITY_RESUMED
            else UsageEvents.Event.MOVE_TO_FOREGROUND
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType != resumed) continue
            // Snag's see-through screens (download sheet, setup guide) sit on top of the app the
            // user is in, so they don't count as leaving it.
            if (event.packageName == own && event.className in SEE_THROUGH) continue
            onResumed(event.packageName)
        }
        return true
    }
}
