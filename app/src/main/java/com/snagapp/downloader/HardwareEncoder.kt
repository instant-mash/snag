package com.snagapp.downloader

import android.content.Context
import android.os.Build
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Whether the phone's hardware H.264 encoder (Android MediaCodec, through ffmpeg's
 * h264_mediacodec) works with the ffmpeg bundled by youtubedl-android. Hardware encoding is far
 * faster than x264 on the CPU, but depends on both the ffmpeg build and the phone, so Snag tests it
 * once with a 1-second encode and remembers the answer for this phone and ffmpeg version. Exports
 * use x264 with fast presets when it doesn't work.
 */
object HardwareEncoder {
    private var check: Deferred<Boolean>? = null

    /** Starts the test in the background (only the first time on this phone and ffmpeg). */
    fun start(context: Context) {
        if (check == null) check = SnagApp.appScope.async(Dispatchers.IO) { checkOnce(context) }
    }

    /** True if exports should use the hardware encoder. Waits briefly for the test if it's running. */
    suspend fun available(context: Context): Boolean {
        start(context)
        return withTimeoutOrNull(20_000L) { check?.await() } ?: false
    }

    /** Called when a real export with the hardware encoder failed: use x264 from now on. */
    fun markBroken(context: Context) {
        Prefs.hardwareEncoder = "${key(context)}=broken"
        check = SnagApp.appScope.async { false }
    }

    /** Forgets the saved result and tests again (from the nerd stats screen). */
    fun retest(context: Context) {
        Prefs.hardwareEncoder = null
        Prefs.hardwareEncoderDetail = null
        check = null
        start(context)
    }

    /** Which encoder exports use, in words, for the nerd stats screen. */
    fun describe(context: Context): String {
        val saved = Prefs.hardwareEncoder?.takeIf { it.startsWith("${key(context)}=") }
        return when {
            saved == null -> "Not tested yet"
            saved.endsWith("=yes") -> "Hardware (h264_mediacodec)"
            saved.endsWith("=broken") -> "x264 (hardware failed on a real export)"
            else -> "x264 (hardware test failed)"
        }
    }

    private fun ffmpegLib(context: Context) =
        File(context.applicationInfo.nativeLibraryDir, "libffmpeg.zip.so")

    /** Test results are kept per phone build and ffmpeg version (the bundled archive's size). */
    private fun key(context: Context) = "${Build.FINGERPRINT}|${ffmpegLib(context).length()}"

    private suspend fun checkOnce(context: Context): Boolean {
        runCatching { Ytdlp.ready() }.onFailure { return false }
        val key = key(context)
        Prefs.hardwareEncoder?.let { saved ->
            if (saved.startsWith("$key=")) return saved.endsWith("=yes")
        }
        val works = runCatching { testEncode(context) }.getOrElse {
            SnagApp.log("hardware encoder test failed to run", it)
            false
        }
        Prefs.hardwareEncoder = "$key=${if (works) "yes" else "no"}"
        return works
    }

    /**
     * Encodes 1 second of blank 640x360 video with the same settings exports use. Runs the bundled
     * ffmpeg the way youtubedl-android does: the binary from the app's native library folder, with
     * the unpacked python and ffmpeg libraries on LD_LIBRARY_PATH.
     */
    private fun testEncode(context: Context): Boolean {
        val ffmpeg = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        if (!ffmpeg.exists()) return false
        val packages = File(context.noBackupFilesDir, "youtubedl-android/packages")
        val out = File(context.cacheDir, "hw-encoder-test.mp4").apply { delete() }
        val command =
            listOf(ffmpeg.absolutePath, "-hide_banner", "-loglevel", "error", "-y") +
                listOf("-f", "rawvideo", "-pix_fmt", "yuv420p", "-s", "640x360", "-r", "30") +
                listOf("-i", "/dev/zero", "-frames:v", "30") +
                ExportPlan.hardwareVideoArgs(1000) +
                listOf(out.absolutePath)
        val process =
            ProcessBuilder(command)
                .redirectErrorStream(true)
                .apply {
                    environment()["LD_LIBRARY_PATH"] =
                        "${packages.absolutePath}/python/usr/lib:${packages.absolutePath}/ffmpeg/usr/lib"
                    environment()["TMPDIR"] = context.cacheDir.absolutePath
                }
                .start()
        val output = StringBuilder()
        val reader = Thread { runCatching { output.append(process.inputStream.bufferedReader().readText()) } }
        reader.start()
        val finished = process.waitFor(20, TimeUnit.SECONDS)
        if (!finished) process.destroy()
        reader.join(2_000)
        val works = finished && process.exitValue() == 0 && out.length() > 0
        val detail = if (finished) output.toString().trim().take(4000) else "Timed out after 20 seconds"
        Prefs.hardwareEncoderDetail = if (works) null else detail.ifEmpty { "Exit code ${process.exitValue()}" }
        SnagApp.log(if (works) "hardware encoder test passed" else "hardware encoder test failed: $detail")
        out.delete()
        return works
    }
}
