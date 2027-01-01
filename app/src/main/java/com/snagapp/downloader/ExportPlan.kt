package com.snagapp.downloader

import java.io.File
import kotlin.math.max
import kotlin.math.min

/** Export size choices shown as chips. [ORIGINAL] keeps the download as-is. */
object ExportSize {
    const val ORIGINAL = 0
    val sizesMb = listOf(10, 20, 50, 100, 500)
    val choices = listOf(ORIGINAL) + sizesMb

    fun label(mb: Int): String = if (mb == ORIGINAL) "Original" else "$mb MB"
}

/**
 * Encoder settings for an export to a target size, aiming for the best picture that fits while
 * staying playable nearly everywhere: an MP4 with H.264 (High profile, 8-bit 4:2:0, at most 30
 * fps) and AAC-LC stereo audio, index at the start (+faststart).
 *
 * Video is encoded by x264 in two passes: the first studies the whole video, the second spends the
 * size budget where the picture needs it, landing close to the target size. Audio is 192 kbps
 * when it fits and never below 128 kbps.
 *
 * [shortSide] is the target length of the video's shorter edge (height for landscape, width for
 * portrait), so vertical videos aren't shrunk twice. [videoKbps] is null when the length is
 * unknown; then a single quality-based pass is used instead.
 */
data class ExportPlan(
    val shortSide: Int,
    val videoKbps: Int?,
    val audioKbps: Int = AUDIO_KBPS,
    val x264Preset: String = "medium",
) {
    /**
     * yt-dlp format selector. yt-dlp filters can't compare width with height, so allow a source up
     * to 16:9 of the short side; that covers landscape sources and still finds portrait ones.
     */
    fun formatSelector(): String {
        val cap = (shortSide * 16 + 8) / 9
        return "bv*[height<=$cap]+ba/b[height<=$cap]/bv*+ba/b"
    }

    private fun videoArgs(input: File, kbps: Int?): List<String> {
        val f = "min(1,$shortSide/min(iw,ih))"
        return listOf(
            "-i", input.absolutePath,
            "-map", "0:v:0",
            "-vf", "scale=w='trunc(iw*$f/2)*2':h='trunc(ih*$f/2)*2'",
            "-fpsmax", "30",
            "-c:v", "libx264",
            "-profile:v", "high",
            "-pix_fmt", "yuv420p",
            "-preset", x264Preset,
        ) + if (kbps != null) listOf("-b:v", "${kbps}k") else listOf("-crf", "23")
    }

    private fun audioAndOutputArgs(output: File, progressFile: File): List<String> =
        listOf(
            "-map", "0:a:0?",
            "-c:a", "aac",
            "-b:a", "${audioKbps}k",
            "-ac", "2",
            "-movflags", "+faststart",
            // ffmpeg writes key=value progress lines here (~every 0.5 s), ending in progress=end.
            "-progress", progressFile.absolutePath,
            output.absolutePath,
        )

    /** First pass: analysis only, no output file. Needs [videoKbps]. */
    fun pass1Args(input: File, passLog: File, progressFile: File): List<String> =
        videoArgs(input, videoKbps) +
            listOf("-pass", "1", "-passlogfile", passLog.absolutePath, "-an") +
            listOf("-progress", progressFile.absolutePath, "-f", "null", "/dev/null")

    /** Second pass, at [kbps] (normally [videoKbps]; lower when redoing an oversized result). */
    fun pass2Args(input: File, passLog: File, output: File, progressFile: File, kbps: Int): List<String> =
        videoArgs(input, kbps) +
            listOf("-pass", "2", "-passlogfile", passLog.absolutePath) +
            audioAndOutputArgs(output, progressFile)

    /** Single quality-based pass, used when the video's length (so the budget) is unknown. */
    fun singlePassArgs(input: File, output: File, progressFile: File): List<String> =
        videoArgs(input, null) + audioAndOutputArgs(output, progressFile)

    companion object {
        /** Preferred audio bitrate. */
        const val AUDIO_KBPS = 192

        /** Lowest audio bitrate ever used: bad audio is worse than bad video. */
        const val AUDIO_KBPS_FALLBACK = 128
        private const val MIN_SIDE_FOR_HQ_AUDIO = 240

        /** Headroom for MP4 overhead; two-pass lands close to its target, so this can be small. */
        private const val SAFETY = 0.96
        private const val MIN_VIDEO_KBPS = 40

        /** Minimum H.264 bits per pixel per frame; resolution drops before blockiness sets in. */
        private const val MIN_BITS_PER_PIXEL = 0.08
        private val SHORT_SIDES = listOf(1080, 720, 540, 480, 360, 288, 240, 180, 144)

        /** Pixels encoded by one minute of 720p at 30 fps; the unit for picking a preset. */
        private const val MINUTE_OF_720P = 60.0 * 30 * 1280 * 720

        fun create(targetMb: Int, durationSeconds: Double?): ExportPlan {
            if (durationSeconds == null || durationSeconds <= 0.0) {
                return ExportPlan(shortSide = 480, videoKbps = null)
            }
            // Sizes are decimal megabytes (1 MB = 1,000,000 bytes), as Android's file managers
            // and most upload limits count them; ffmpeg's "k" is 1,000 bits.
            val totalKbps = targetMb * 8000.0 * SAFETY / durationSeconds

            fun videoKbpsFor(audio: Int): Int =
                min(max((totalKbps - audio).toInt(), MIN_VIDEO_KBPS), 8000)

            // Keep 192 kbps audio if the video can still be at least 240p; otherwise 128 (never
            // lower, even if that means the video gets very little).
            val hqFits = totalKbps - AUDIO_KBPS >= MIN_VIDEO_KBPS
            val audio =
                if (hqFits && shortSideFor(videoKbpsFor(AUDIO_KBPS)) >= MIN_SIDE_FOR_HQ_AUDIO)
                    AUDIO_KBPS
                else AUDIO_KBPS_FALLBACK
            val video = videoKbpsFor(audio)
            val side = shortSideFor(video)

            // Slower presets give a better picture at the same size but take longer; use the
            // slowest one that keeps the encode reasonable for this much video.
            val work = durationSeconds * 30 * side * (side * 16.0 / 9.0) / MINUTE_OF_720P
            val preset =
                when {
                    work <= 3 -> "medium"
                    work <= 10 -> "fast"
                    work <= 30 -> "faster"
                    else -> "veryfast"
                }
            return ExportPlan(side, video, audio, preset)
        }

        private fun shortSideFor(videoKbps: Int): Int =
            SHORT_SIDES.firstOrNull { side ->
                val pixels = side * (side * 16.0 / 9.0)
                videoKbps * 1000.0 / (pixels * 30.0) >= MIN_BITS_PER_PIXEL
            } ?: SHORT_SIDES.last()

        /**
         * Reads ffmpeg's `-progress` output. Returns 0..1, or null if nothing usable is there yet.
         */
        fun readProgress(file: File, durationSeconds: Double): Float? {
            if (durationSeconds <= 0.0 || !file.exists()) return null
            val lines = runCatching { file.readLines() }.getOrNull() ?: return null
            if (lines.any { it.trim() == "progress=end" }) return 1f
            val seconds =
                lines.lastOrNull { it.startsWith("out_time=") }
                    ?.substringAfter('=')
                    ?.trim()
                    ?.let(::parseClock)
                    ?: lines.lastOrNull { it.startsWith("out_time_us=") }
                        ?.substringAfter('=')
                        ?.trim()
                        ?.toLongOrNull()
                        ?.let { it / 1_000_000.0 }
                    ?: return null
            return (seconds / durationSeconds).toFloat().coerceIn(0f, 1f)
        }

        /** "HH:MM:SS.micro" to seconds; null for N/A or negative values. */
        private fun parseClock(text: String): Double? {
            val parts = text.split(':')
            if (parts.size != 3) return null
            val h = parts[0].toDoubleOrNull() ?: return null
            val m = parts[1].toDoubleOrNull() ?: return null
            val s = parts[2].toDoubleOrNull() ?: return null
            return (h * 3600 + m * 60 + s).takeIf { it >= 0 }
        }
    }
}
