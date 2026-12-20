package com.snagapp.downloader

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/**
 * Runs the ffmpeg bundled by youtubedl-android directly (for two-pass exports, which yt-dlp's
 * single ffmpeg call can't do). Started the way youtubedl-android starts it: the binary from the
 * app's native library folder, with the unpacked python and ffmpeg libraries on LD_LIBRARY_PATH.
 */
object FfmpegRunner {
    private val processes = ConcurrentHashMap<String, Process>()
    private val canceled = ConcurrentHashMap.newKeySet<String>()

    /** Runs ffmpeg with [args]; throws with ffmpeg's last output lines if it fails. */
    suspend fun run(context: Context, id: String, args: List<String>) {
        val ffmpeg = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        val packages = File(context.noBackupFilesDir, "youtubedl-android/packages")
        val command =
            listOf(ffmpeg.absolutePath, "-hide_banner", "-nostdin", "-nostats", "-loglevel", "error", "-y") +
                args
        val process =
            ProcessBuilder(command)
                .redirectErrorStream(true)
                .apply {
                    environment()["LD_LIBRARY_PATH"] =
                        "${packages.absolutePath}/python/usr/lib:${packages.absolutePath}/ffmpeg/usr/lib"
                    environment()["TMPDIR"] = context.cacheDir.absolutePath
                }
                .start()
        processes[id] = process
        try {
            // Keep the last lines of output for the error message; reading also stops the pipe
            // from filling up and stalling ffmpeg.
            val tail = ArrayDeque<String>()
            val reader = Thread {
                runCatching {
                    process.inputStream.bufferedReader().forEachLine { line ->
                        synchronized(tail) {
                            tail.addLast(line)
                            if (tail.size > 20) tail.removeFirst()
                        }
                    }
                }
            }
            reader.start()
            val exit = runInterruptible(Dispatchers.IO) { process.waitFor() }
            reader.join(2_000)
            if (canceled.remove(id)) throw CancellationException("canceled")
            if (exit != 0) {
                val output = synchronized(tail) { tail.joinToString("\n") }
                throw IOException("ERROR: ffmpeg export failed (exit $exit)\n$output")
            }
        } catch (e: CancellationException) {
            process.destroy()
            throw e
        } finally {
            processes.remove(id)
        }
    }

    /** Stops the ffmpeg run for [id], if one is going. */
    fun cancel(id: String) {
        processes[id]?.let {
            canceled.add(id)
            it.destroy()
        }
    }
}
