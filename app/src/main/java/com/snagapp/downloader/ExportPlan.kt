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
 * Encoder settings for an export to a target size. Output is a broadly compatible MP4: H.264
 * 8-bit 4:2:0, at most 30 fps, AAC-LC stereo, index at the start (+faststart).
 *
 * With [hardware], video is encoded by the phone's hardware H.264 encoder (much faster); otherwise
 * by x264 (Main profile) on the CPU with a fast preset.
 *
 * [shortSide] is the target length of the video's shorter edge (height for landscape, width for
 * portrait), so vertical videos aren't shrunk twice.
 */
data class ExportPlan(
    val shortSide: Int,
    val videoKbps: Int?,
    val audioKbps: Int = AUDIO_KBPS,
    val x264Preset: String = "veryfast",
    val hardware: Boolean = false,
) {
    /**
     * yt-dlp format selector. yt-dlp filters can't compare width with height, so allow a source up
     * to 16:9 of the short side; that covers landscape sources and still finds portrait ones.
     */
    fun formatSelector(): String {
        val cap = (shortSide * 16 + 8) / 9
        return "bv*[height<=$cap]+ba/b[height<=$cap]/bv*+ba/b"
    }

    /** ffmpeg arguments for yt-dlp's VideoConvertor post-processor. */
    fun ffmpegArgs(progressFile: File?): String {
        val video =
            if (hardware) {
                // No quality-based mode in hardware; without a duration, a bitrate that suits 480p.
                hardwareVideoArgs(videoKbps ?: 1500).joinToString(" ")
            } else {
                val rate =
                    if (videoKbps != null) {
                        "-b:v ${videoKbps}k -maxrate ${videoKbps * 13 / 10}k -bufsize ${videoKbps * 2}k"
                    } else {
                        "-crf 26" // Duration unknown: quality-based encoding.
                    }
                "-c:v libx264 -profile:v main -pix_fmt yuv420p -preset $x264Preset $rate"
            }
        val f = "min(1,$shortSide/min(iw,ih))"
        val scale = "scale=w='trunc(iw*$f/2)*2':h='trunc(ih*$f/2)*2'"
        return listOfNotNull(
                video,
                "-vf \"$scale\"",
                "-fpsmax 30",
                "-c:a aac",
                "-b:a ${audioKbps}k",
                "-ac 2",
                "-movflags +faststart",
                // ffmpeg writes key=value progress lines here (~every 0.5 s), ending in progress=end.
                progressFile?.let { "-progress \"${it.absolutePath}\"" },
            )
            .joinToString(" ")
    }

    companion object {
        /** Preferred audio bitrate. */
        const val AUDIO_KBPS = 192

        /** Used when 192 kbps would push the video below [MIN_SIDE_FOR_HQ_AUDIO]. */
        const val AUDIO_KBPS_FALLBACK = 128
        private const val MIN_SIDE_FOR_HQ_AUDIO = 240

        /** Headroom for MP4 overhead and encoder overshoot. */
        private const val SAFETY = 0.92
        private const val MIN_VIDEO_KBPS = 40

        /** Minimum H.264 bits per pixel per frame; resolution drops before blockiness sets in. */
        private const val MIN_BITS_PER_PIXEL = 0.08
        private val SHORT_SIDES = listOf(1080, 720, 540, 480, 360, 288, 240, 180, 144)

        /**
         * Video arguments for the phone's hardware H.264 encoder (ffmpeg's h264_mediacodec). A
         * keyframe every 2 seconds (60 frames at 30 fps) rather than ffmpeg's default of every 12
         * frames, which would waste bits at small sizes. Also used by [HardwareEncoder]'s test.
         */
        fun hardwareVideoArgs(videoKbps: Int): List<String> =
            listOf("-c:v", "h264_mediacodec", "-b:v", "${videoKbps}k", "-g", "60", "-pix_fmt", "yuv420p")

        /** Hardware encoders overshoot their bitrate more than x264, so they aim a bit lower. */
        private const val HARDWARE_SAFETY = 0.9

        fun create(targetMb: Int, durationSeconds: Double?, hardware: Boolean = false): ExportPlan {
            if (durationSeconds == null || durationSeconds <= 0.0) {
                return ExportPlan(shortSide = 480, videoKbps = null, hardware = hardware)
            }
            val totalKbps = targetMb * 8.0 * 1024.0 * SAFETY / durationSeconds

            fun videoKbpsFor(audio: Int): Int =
                min(max((totalKbps - audio).toInt(), MIN_VIDEO_KBPS), 8000)

            // Keep 192 kbps audio if the video can still be at least 240p; otherwise 128.
            val hqFits = totalKbps - AUDIO_KBPS >= MIN_VIDEO_KBPS
            val audio =
                if (hqFits && shortSideFor(videoKbpsFor(AUDIO_KBPS)) >= MIN_SIDE_FOR_HQ_AUDIO)
                    AUDIO_KBPS
                else AUDIO_KBPS_FALLBACK
            val video = videoKbpsFor(audio)
            val side = shortSideFor(video)
            // x264 only: fast presets keep CPU encoding quick on a phone; small frames can afford a
            // slightly slower one for better quality at the same size.
            val preset = if (side <= 360) "faster" else "veryfast"
            val videoKbps = if (hardware) (video * HARDWARE_SAFETY).toInt() else video
            return ExportPlan(side, videoKbps, audio, preset, hardware)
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
