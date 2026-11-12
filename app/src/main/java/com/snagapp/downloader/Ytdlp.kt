package com.snagapp.downloader

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Setup and updates for the bundled yt-dlp (via youtubedl-android). */
object Ytdlp {
    /** Check for a yt-dlp update at most this often. YouTube changes often, so keep it short. */
    private const val UPDATE_INTERVAL_MS = 24L * 60 * 60 * 1000

    /** Only one update at a time; other callers wait for it instead of starting their own. */
    private val updateLock = Mutex()

    fun init(context: Context): Result<Unit> = runCatching {
        YoutubeDL.init(context)
        FFmpeg.init(context)
        Unit
    }.onFailure { SnagApp.log("yt-dlp init failed", it) }

    /** Waits until yt-dlp is unpacked and ready; throws if setup failed. */
    suspend fun ready() {
        SnagApp.ytdlpInit.await().getOrThrow()
    }

    /** True on a fresh install (never updated) and once a day after that. */
    fun isUpdateDue(): Boolean =
        System.currentTimeMillis() - Prefs.lastYtdlpUpdate >= UPDATE_INTERVAL_MS

    /**
     * Updates yt-dlp to the latest nightly (which gets YouTube fixes first) if an update is due.
     * Waits for an update already in progress. Returns a short result for the user, or null when no
     * update was needed. A failed update leaves the update due, so the next caller tries again.
     */
    suspend fun updateIfDue(context: Context): String? =
        updateLock.withLock { if (isUpdateDue()) update(context) else null }

    /** Updates yt-dlp now, ignoring the daily interval. Returns a short result for the user. */
    suspend fun updateNow(context: Context): String = updateLock.withLock { update(context) }

    private suspend fun update(context: Context): String =
        runCatching {
                ready()
                val status =
                    withContext(Dispatchers.IO) {
                        YoutubeDL.getInstance()
                            .updateYoutubeDL(context.applicationContext, YoutubeDL.UpdateChannel.NIGHTLY)
                    }
                Prefs.lastYtdlpUpdate = System.currentTimeMillis()
                val v = withContext(Dispatchers.IO) { version(context) } ?: "unknown version"
                if (status == YoutubeDL.UpdateStatus.DONE) "Updated to $v"
                else "Already up to date ($v)"
            }
            .onFailure { SnagApp.log("yt-dlp update failed", it) }
            .getOrElse { "Update failed: ${it.message ?: it}" }

    fun version(context: Context): String? =
        runCatching { YoutubeDL.getInstance().version(context.applicationContext) }.getOrNull()
}
