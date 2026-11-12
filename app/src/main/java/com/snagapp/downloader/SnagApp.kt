package com.snagapp.downloader

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SnagApp : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        installCrashCatcher()
        createNotificationChannel()
        // Unpacking Python/yt-dlp/ffmpeg can take a few seconds on first launch, so it runs in the
        // background; downloads wait for it with Ytdlp.ready().
        ytdlpInit = appScope.async(Dispatchers.IO) { Ytdlp.init(this@SnagApp) }
        // Fresh installs (and once a day after) update yt-dlp right away, before any download.
        appScope.launch(Dispatchers.IO) { Ytdlp.updateIfDue(this@SnagApp) }
        // Keep the floating icon in sync with the download list.
        appScope.launch(Dispatchers.Main) {
            DownloadManager.items.collect { DownloadOverlay.update(it) }
        }
    }

    /**
     * Saves the details of a crash so the main screen can offer to copy them next time, then lets
     * Android handle the crash as usual.
     */
    private fun installCrashCatcher() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                crashFile.writeText(
                    "Snag ${packageManager.getPackageInfo(packageName, 0).versionName} " +
                        "on Android ${Build.VERSION.RELEASE} (${Build.MANUFACTURER} ${Build.MODEL})\n" +
                        error.stackTraceToString()
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel =
            NotificationChannel(
                    SERVICE_CHANNEL,
                    "Download service",
                    NotificationManager.IMPORTANCE_LOW,
                )
                .apply {
                    description = "Shown by Android while Snag downloads in the background."
                    setShowBadge(false)
                }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val TAG = "Snag"
        const val SERVICE_CHANNEL = "download_service"

        lateinit var instance: SnagApp
            private set

        val context: Context
            get() = instance.applicationContext

        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /** Details of the last crash, if Snag crashed since the user last dismissed them. */
        val crashFile: java.io.File
            get() = java.io.File(context.filesDir, "last-crash.txt")

        lateinit var ytdlpInit: Deferred<Result<Unit>>
            private set

        suspend fun <T> onMain(block: () -> T): T = withContext(Dispatchers.Main) { block() }

        fun log(message: String, error: Throwable? = null) {
            if (error != null) Log.e(TAG, message, error) else Log.d(TAG, message)
        }
    }
}
