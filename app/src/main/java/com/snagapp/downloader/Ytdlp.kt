package com.snagapp.downloader

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Setup and updates for the bundled yt-dlp (via youtubedl-android).
 *
 * Updates never hold up a download on their own: Snag checks for one in the background (at start
 * and when a link is shared, at most every 10 minutes) and downloads go ahead with the yt-dlp it
 * has. If a download can't read the video, Snag updates right then and tries once more. yt-dlp's
 * files can't be swapped while it runs, so an update waits for running downloads to finish, and a
 * download that starts mid-update waits for the update.
 */
object Ytdlp {
    private const val UPDATE_INTERVAL_MS = 10L * 60 * 1000

    /** After a failed check, try again this soon rather than a full interval later. */
    private const val RETRY_AFTER_FAILURE_MS = 2L * 60 * 1000

    /** Guards [running] and is held for the whole of an update. */
    private val lock = Mutex()

    /** yt-dlp runs in progress (guarded by [lock]). */
    private var running = 0

    fun init(context: Context): Result<Unit> = runCatching {
        YoutubeDL.init(context)
        FFmpeg.init(context)
        Unit
    }.onFailure { SnagApp.log("yt-dlp init failed", it) }

    /** Waits until yt-dlp is unpacked and ready; throws if setup failed. */
    suspend fun ready() {
        SnagApp.ytdlpInit.await().getOrThrow()
    }

    private fun isUpdateDue(): Boolean =
        System.currentTimeMillis() - Prefs.lastYtdlpUpdate >= UPDATE_INTERVAL_MS

    /** Runs [block] (a yt-dlp call), first waiting for any update in progress. */
    suspend fun <T> use(block: suspend () -> T): T {
        ready()
        lock.withLock { running++ }
        try {
            return block()
        } finally {
            withContext(NonCancellable) { lock.withLock { running-- } }
        }
    }

    /** Checks for an update in the background if one is due; never blocks the caller. */
    fun updateInBackground(context: Context) {
        if (!isUpdateDue()) return
        SnagApp.appScope.launch(Dispatchers.IO) { update(context, force = false) }
    }

    /**
     * Called when yt-dlp couldn't read a video: updates now (unless another download is running or
     * a check just happened). Returns true if a newer yt-dlp was installed, so it's worth retrying.
     */
    suspend fun updateAfterFailure(context: Context): Boolean = update(context, force = true)

    private suspend fun update(context: Context, force: Boolean): Boolean =
        lock.withLock {
            if (running > 0) return@withLock false
            val sinceLast = System.currentTimeMillis() - Prefs.lastYtdlpUpdate
            if (if (force) sinceLast < 60_000L else !isUpdateDue()) return@withLock false
            runCatching {
                    ready()
                    val status =
                        withContext(Dispatchers.IO) {
                            YoutubeDL.getInstance()
                                .updateYoutubeDL(context.applicationContext, YoutubeDL.UpdateChannel.NIGHTLY)
                        }
                    Prefs.lastYtdlpUpdate = System.currentTimeMillis()
                    status == YoutubeDL.UpdateStatus.DONE
                }
                .onFailure {
                    SnagApp.log("yt-dlp update failed", it)
                    Prefs.lastYtdlpUpdate =
                        System.currentTimeMillis() - UPDATE_INTERVAL_MS + RETRY_AFTER_FAILURE_MS
                }
                .getOrDefault(false)
        }

    fun version(context: Context): String? =
        runCatching { YoutubeDL.getInstance().version(context.applicationContext) }.getOrNull()
}
