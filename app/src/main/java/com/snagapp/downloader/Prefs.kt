package com.snagapp.downloader

import android.content.Context
import android.content.SharedPreferences

/** Small settings store for the few choices Snag remembers. */
object Prefs {
    private val prefs: SharedPreferences
        get() = SnagApp.context.getSharedPreferences("snag", Context.MODE_PRIVATE)

    /** Last chosen export size in MB; 0 means Original (no re-encode). */
    var exportSizeMb: Int
        get() = prefs.getInt("export_size_mb", ExportSize.ORIGINAL).takeIf { it in ExportSize.choices } ?: ExportSize.ORIGINAL
        set(value) = prefs.edit().putInt("export_size_mb", value).apply()

    /** Last chosen download type. */
    var audioOnly: Boolean
        get() = prefs.getBoolean("audio_only", false)
        set(value) = prefs.edit().putBoolean("audio_only", value).apply()

    /** When yt-dlp was last updated (or checked), in epoch millis. */
    var lastYtdlpUpdate: Long
        get() = prefs.getLong("last_ytdlp_update", 0L)
        set(value) = prefs.edit().putLong("last_ytdlp_update", value).apply()

    /** The app that last sent a link to Snag; the floating icon shows only while it's open. */
    var hostPackage: String?
        get() = prefs.getString("host_package", null)
        set(value) = prefs.edit().putString("host_package", value).apply()

    /** Hardware encoder test result: "<phone build>|<ffmpeg version>=yes|no". */
    var hardwareEncoder: String?
        get() = prefs.getString("hardware_encoder", null)
        set(value) = prefs.edit().putString("hardware_encoder", value).apply()

    /** ffmpeg's output from a failed hardware encoder test, for the nerd stats screen. */
    var hardwareEncoderDetail: String?
        get() = prefs.getString("hardware_encoder_detail", null)
        set(value) = prefs.edit().putString("hardware_encoder_detail", value).apply()

    /** Whether Snag already opened the "Display over other apps" settings screen once. */
    var overlayPrompted: Boolean
        get() = prefs.getBoolean("overlay_prompted", false)
        set(value) = prefs.edit().putBoolean("overlay_prompted", value).apply()
}
