package com.snagapp.downloader

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL

/** Setup and updates for the bundled yt-dlp (via youtubedl-android). */
object Ytdlp {
    /** Check for a yt-dlp update at most this often. YouTube changes often, so keep it short. */
    private const val UPDATE_INTERVAL_MS = 24L * 60 * 60 * 1000

    fun init(context: Context): Result<Unit> = runCatching {
        YoutubeDL.init(context)
        FFmpeg.init(context)
        Unit
    }.onFailure { SnagApp.log("yt-dlp init failed", it) }

    /** Waits until yt-dlp is unpacked and ready; throws if setup failed. */
    suspend fun ready() {
        SnagApp.ytdlpInit.await().getOrThrow()
    }

    fun isUpdateDue(): Boolean =
        System.currentTimeMillis() - Prefs.lastYtdlpUpdate >= UPDATE_INTERVAL_MS

    /**
     * Updates yt-dlp to the latest nightly build when an update is due. Nightly gets YouTube fixes
     * first. Failures are logged and ignored so downloads can still try the current version.
     */
    suspend fun updateIfDue(context: Context) {
        if (!isUpdateDue()) return
        ready()
        runCatching {
                YoutubeDL.getInstance()
                    .updateYoutubeDL(context.applicationContext, YoutubeDL.UpdateChannel.NIGHTLY)
            }
            .onSuccess { Prefs.lastYtdlpUpdate = System.currentTimeMillis() }
            .onFailure { SnagApp.log("yt-dlp update failed", it) }
    }

    fun version(context: Context): String? =
        runCatching { YoutubeDL.getInstance().version(context.applicationContext) }.getOrNull()
}
