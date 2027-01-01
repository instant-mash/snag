package com.snagapp.downloader

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import android.content.Intent
import androidx.core.content.FileProvider
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject

sealed interface DownloadStatus {
    data object Queued : DownloadStatus

    data object FetchingInfo : DownloadStatus

    /** [progress] is the current file's 0..1 (or -1 if unknown); [filesDone] of [files] finished. */
    data class Downloading(val progress: Float, val filesDone: Int, val files: Int) : DownloadStatus

    /** MP4 export in progress; [progress] 0..1 or -1 until ffmpeg reports. */
    data class Converting(val progress: Float) : DownloadStatus

    data class Completed(val path: String?) : DownloadStatus

    /** [message] is a one-line summary; [details] is yt-dlp's full error output. */
    data class Failed(val message: String, val details: String = message) : DownloadStatus

    data object Canceled : DownloadStatus
}

data class DownloadItem(
    val id: String,
    val url: String,
    val audioOnly: Boolean,
    /** Export size in MB, or [ExportSize.ORIGINAL]. */
    val exportMb: Int,
    val createdAt: Long = System.currentTimeMillis(),
    val title: String = "",
    val uploader: String = "",
    val thumbnail: String? = null,
    val durationSeconds: Double? = null,
    /** The site's own ID for the video (from yt-dlp), used to find the finished file. */
    val videoId: String? = null,
    val status: DownloadStatus = DownloadStatus.Queued,
) {
    val isExporting: Boolean
        get() = !audioOnly && exportMb != ExportSize.ORIGINAL

    val isActive: Boolean
        get() =
            when (status) {
                DownloadStatus.Queued,
                DownloadStatus.FetchingInfo,
                is DownloadStatus.Downloading,
                is DownloadStatus.Converting -> true
                else -> false
            }

    /**
     * Whole-job progress 0..1, or null when there's no number yet. For exports, downloading is the
     * first half and converting the second.
     */
    val jobProgress: Float?
        get() =
            when (val s = status) {
                is DownloadStatus.Downloading -> {
                    val download =
                        if (s.progress < 0f) null
                        else ((s.filesDone + s.progress) / s.files).coerceIn(0f, 1f)
                    if (isExporting) download?.let { it * 0.5f } else download
                }
                is DownloadStatus.Converting ->
                    if (s.progress >= 0f) 0.5f + 0.5f * s.progress else 0.5f
                is DownloadStatus.Completed -> 1f
                else -> null
            }
}

/** Runs downloads with yt-dlp and publishes their state to the UI, bubble and service. */
object DownloadManager {
    private const val MAX_PARALLEL = 2

    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = _items.asStateFlow()

    private val jobs = ConcurrentHashMap<String, Job>()
    private val slots = Semaphore(MAX_PARALLEL)

    private val context: Context
        get() = SnagApp.context

    val downloadDir: File
        get() =
            File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "Snag",
                )
                .apply { mkdirs() }

    private val tempDir: File
        get() = File(context.cacheDir, "yt-dlp-temp").apply { mkdirs() }

    private fun progressFile(id: String) = File(context.cacheDir, "export-progress-$id.txt")

    /** The video info read in the first step, reused by the download so YouTube is only read once. */
    private fun infoFile(id: String) = File(context.cacheDir, "info-$id.json")

    /** Where an export's source is downloaded before it's encoded into Download/Snag. */
    private fun workDir(id: String) = File(context.cacheDir, "export-$id")

    fun enqueue(url: String, audioOnly: Boolean, exportMb: Int) {
        val item =
            DownloadItem(
                id = UUID.randomUUID().toString().take(12),
                url = url,
                audioOnly = audioOnly,
                exportMb = if (audioOnly) ExportSize.ORIGINAL else exportMb,
            )
        _items.update { it + item }
        DownloadService.start(context)
        jobs[item.id] = SnagApp.appScope.launch(Dispatchers.IO) { run(item.id) }
    }

    fun cancel(id: String) {
        runCatching { YoutubeDL.destroyProcessById(id) }
        runCatching { YoutubeDL.destroyProcessById("$id-info") }
        FfmpegRunner.cancel(id)
        jobs.remove(id)?.cancel()
        set(id) { if (it.isActive) it.copy(status = DownloadStatus.Canceled) else it }
    }

    /** Re-sends the current list to the floating icon (e.g. right after its permission is granted). */
    fun refreshOverlay() {
        DownloadOverlay.update(_items.value)
    }

    /** Removes finished, failed and canceled downloads from the list. */
    fun clearFinished() {
        _items.update { list -> list.filter { it.isActive } }
    }

    private fun get(id: String): DownloadItem? = _items.value.find { it.id == id }

    private fun set(id: String, change: (DownloadItem) -> DownloadItem) {
        _items.update { list -> list.map { if (it.id == id) change(it) else it } }
    }

    private fun setStatus(id: String, status: DownloadStatus) = set(id) {
        // Never overwrite a cancel.
        if (it.status is DownloadStatus.Canceled) it else it.copy(status = status)
    }

    private suspend fun run(id: String) {
        try {
            slots.withPermit {
                if (get(id)?.status is DownloadStatus.Canceled) return
                val started = System.currentTimeMillis()
                fun secs() = "%.1f s".format((System.currentTimeMillis() - started) / 1000.0)
                Ytdlp.ready()
                SnagApp.log("download $id: ready after ${secs()} (${get(id)?.url})")
                setStatus(id, DownloadStatus.FetchingInfo)
                // Start right away with the yt-dlp Snag has. If it can't read the video (often
                // because YouTube changed something), update yt-dlp and try once more.
                val files =
                    try {
                        Ytdlp.use { fetchInfo(id) }
                    } catch (e: Exception) {
                        if (isCancel(id, e) || !Ytdlp.updateAfterFailure(context)) throw e
                        SnagApp.log("retrying after yt-dlp update", e)
                        Ytdlp.use { fetchInfo(id) }
                    }
                SnagApp.log("download $id: video info read after ${secs()}")
                val item = get(id) ?: return
                val plan =
                    if (item.isExporting) ExportPlan.create(item.exportMb, item.durationSeconds) else null
                SnagApp.log(
                    "download $id: " +
                        when {
                            item.audioOnly -> "audio"
                            plan == null -> "original"
                            else ->
                                "export ${item.exportMb} MB: ${plan.shortSide}p, " +
                                    "video ${plan.videoKbps ?: "crf 23"} kbps, audio ${plan.audioKbps} kbps, " +
                                    "x264 ${plan.x264Preset}"
                        }
                )
                val source = Ytdlp.use { download(id, files, plan) }
                if (plan != null && source != null) {
                    SnagApp.log("download $id: downloaded after ${secs()}")
                    export(id, source, plan)
                }
                SnagApp.log("download $id: finished after ${secs()}")
            }
        } catch (e: CancellationException) {
            setStatus(id, DownloadStatus.Canceled)
        } catch (e: YoutubeDL.CanceledException) {
            setStatus(id, DownloadStatus.Canceled)
        } catch (e: Throwable) {
            SnagApp.log("download failed", e)
            setStatus(id, DownloadStatus.Failed(shortError(e), e.message ?: e.toString()))
        } finally {
            jobs.remove(id)
            progressFile(id).delete()
            infoFile(id).delete()
            workDir(id).deleteRecursively()
        }
    }

    private fun isCancel(id: String, e: Throwable): Boolean =
        e is CancellationException ||
            e is YoutubeDL.CanceledException ||
            get(id)?.status is DownloadStatus.Canceled

    /** Reads title, thumbnail, length and how many files will download. Returns the file count. */
    private fun fetchInfo(id: String): Int {
        val item = get(id) ?: throw CancellationException()
        val request = baseRequest(item, plan = null).apply { addOption("-J") }
        val response = YoutubeDL.getInstance().execute(request, "$id-info", null)
        val line = response.out.trim().lines().last { it.startsWith("{") }
        val json = JSONObject(line)
        runCatching { infoFile(id).writeText(line) }
        val files = json.optJSONArray("requested_formats")?.length()?.takeIf { it > 0 } ?: 1
        set(id) {
            it.copy(
                title = json.optString("title"),
                uploader = json.optString("uploader").ifEmpty { json.optString("channel") },
                thumbnail = json.optString("thumbnail").takeIf { t -> t.startsWith("http") },
                durationSeconds = json.optDouble("duration").takeIf { d -> !d.isNaN() && d > 0 },
                videoId = json.optString("id").takeIf { v -> v.isNotEmpty() },
            )
        }
        return files
    }

    /**
     * Downloads with yt-dlp. A plain download is finished here; for an export ([plan] set) the
     * source goes to a work folder and is returned for [export] to encode.
     */
    private suspend fun download(id: String, files: Int, plan: ExportPlan?): File? {
        val item = get(id) ?: return null
        val info = infoFile(id).takeIf { it.exists() }
        if (plan != null) workDir(id).apply { deleteRecursively() }.mkdirs()

        setStatus(id, DownloadStatus.Downloading(-1f, 0, files))
        var filesDone = 0
        var last = 0f
        val onProgress: (Float, Long, String) -> Unit = { percent, _, _ ->
            val p = (percent / 100f)
            if (p >= 0f) {
                // yt-dlp restarts at 0% for each file (e.g. video, then audio).
                if (p < last - 0.5f) filesDone++
                last = p
                if (get(id)?.status is DownloadStatus.Downloading) {
                    setStatus(id, DownloadStatus.Downloading(p, filesDone.coerceAtMost(files - 1), files))
                }
            }
        }

        // Download from the info already read (--load-info-json), so yt-dlp doesn't read the
        // YouTube page a second time. If that fails, fall back to the link itself.
        val fromInfo =
            info != null &&
                runCatching {
                        YoutubeDL.getInstance().execute(baseRequest(item, plan, info), id, onProgress)
                    }
                    .onFailure { e ->
                        if (isCancel(id, e)) throw e
                        SnagApp.log("download from saved info failed; retrying from link", e)
                    }
                    .isSuccess
        if (!fromInfo) {
            filesDone = 0
            last = 0f
            YoutubeDL.getInstance().execute(baseRequest(item, plan), id, onProgress)
        }

        if (plan != null) {
            val partial = listOf(".part", ".ytdl", ".temp", ".tmp")
            return workDir(id)
                .listFiles()
                ?.filter { f -> f.isFile && partial.none { f.name.endsWith(it) } }
                ?.maxByOrNull { it.length() }
                ?: throw IOException("ERROR: downloaded file not found")
        }
        val output = get(id)?.let(::findOutput)
        output?.let { MediaScannerConnection.scanFile(context, arrayOf(it.absolutePath), null, null) }
        setStatus(id, DownloadStatus.Completed(output?.absolutePath))
        return null
    }

    /**
     * Encodes [source] into Download/Snag with ffmpeg: two x264 passes when the length is known
     * (the ring shows the first pass as the first third), checking the result fits the chosen size
     * and redoing the second pass a little lower if it doesn't.
     */
    private suspend fun export(id: String, source: File, plan: ExportPlan) {
        val item = get(id) ?: return
        val output = File(downloadDir, source.nameWithoutExtension + ".mp4")
        val progress = progressFile(id)
        val passLog = File(workDir(id), "x264pass")
        val duration = item.durationSeconds
        val started = System.currentTimeMillis()
        setStatus(id, DownloadStatus.Converting(0f))

        suspend fun encode(args: List<String>, from: Float, to: Float) {
            progress.delete()
            val poller =
                duration?.let { d ->
                    SnagApp.appScope.launch(Dispatchers.IO) {
                        while (isActive) {
                            delay(500)
                            val p = ExportPlan.readProgress(progress, d) ?: continue
                            setStatus(id, DownloadStatus.Converting(from + (to - from) * p))
                        }
                    }
                }
            try {
                FfmpegRunner.run(context, id, args)
            } finally {
                poller?.cancel()
            }
        }

        try {
            val kbps = plan.videoKbps
            if (kbps == null) {
                encode(plan.singlePassArgs(source, output, progress), 0f, 1f)
            } else {
                encode(plan.pass1Args(source, passLog, progress), 0f, 0.33f)
                SnagApp.log("download $id: pass 1 took ${secondsSince(started)}")
                encode(plan.pass2Args(source, passLog, output, progress, kbps), 0.33f, 1f)
                val limit = item.exportMb * 1_000_000L
                var attempt = 0
                var current: Int = kbps
                while (output.length() > limit && attempt++ < 2) {
                    // Rare with two passes; aim lower by the amount it went over, plus 3%.
                    val retry = (current * (limit.toDouble() / output.length()) * 0.97).toInt().coerceAtLeast(20)
                    current = retry
                    SnagApp.log(
                        "download $id: ${output.length() / 1024} KB is over ${item.exportMb} MB; " +
                            "redoing pass 2 at $retry kbps"
                    )
                    setStatus(id, DownloadStatus.Converting(0.33f))
                    encode(plan.pass2Args(source, passLog, output, progress, retry), 0.33f, 1f)
                }
            }
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
        SnagApp.log(
            "download $id: encoded in ${secondsSince(started)}, ${output.length() / 1024} KB"
        )
        MediaScannerConnection.scanFile(context, arrayOf(output.absolutePath), null, null)
        setStatus(id, DownloadStatus.Completed(output.absolutePath))
    }

    private fun secondsSince(start: Long) = "%.1f s".format((System.currentTimeMillis() - start) / 1000.0)

    private fun baseRequest(item: DownloadItem, plan: ExportPlan?, info: File? = null): YoutubeDLRequest =
        (if (info != null) YoutubeDLRequest(emptyList<String>()) else YoutubeDLRequest(item.url)).apply {
            if (info != null) addOption("--load-info-json", info.absolutePath)
            addOption("--no-playlist")
            addOption("--no-mtime")
            // Rank yt-dlp's `lang` first so the original audio track wins over dubbed or
            // AI-translated ones (yt-dlp: "original language preferred").
            // youtubedl-android passes --no-cache-dir unless the app gives a cache folder, so
            // without this yt-dlp re-downloads and re-solves YouTube's player code every time.
            addOption("--cache-dir", File(context.filesDir, "yt-dlp-cache").absolutePath)
            // Exports also prefer H.264 sources: they decode much faster than VP9/AV1 on a phone,
            // and the video is re-encoded smaller anyway.
            addOption("-S", if (item.isExporting) "lang,vcodec:h264" else "lang")
            when {
                item.audioOnly -> {
                    addOption("-f", "ba/b")
                    addOption("-x")
                    addOption("--audio-format", "m4a")
                    addOption("--audio-quality", "192K")
                    addOption("--embed-metadata")
                }
                plan != null -> {
                    // Download and merge only; Snag encodes the export itself (see export()).
                    addOption("-f", plan.formatSelector())
                    addOption("--merge-output-format", "mkv")
                }
                else -> {
                    addOption("-f", "bv*+ba/b")
                    addOption("--embed-metadata")
                    addOption("--embed-chapters")
                }
            }
            addOption("-P", (if (plan != null) workDir(item.id) else downloadDir).absolutePath)
            addOption("-P", "temp:" + tempDir.absolutePath)
            addOption("-o", "%(title).120B [%(id)s].%(ext)s")
        }

    /**
     * Finds the finished file: the newest file in the folder whose name carries this video's ID
     * (the output template ends in "[<id>]").
     */
    private fun findOutput(item: DownloadItem): File? {
        val videoId = item.videoId ?: return null
        val partial = listOf(".part", ".ytdl", ".temp", ".tmp")
        return downloadDir
            .listFiles()
            ?.filter { f ->
                f.isFile && f.name.contains("[$videoId]") && partial.none { f.name.endsWith(it) }
            }
            ?.maxByOrNull { it.lastModified() }
    }

    private fun shortError(e: Throwable): String =
        (e.message ?: e.toString())
            .lines()
            .lastOrNull { it.contains("ERROR") }
            ?.substringAfter("ERROR:")
            ?.trim()
            ?: (e.message ?: "Download failed").lines().firstOrNull().orEmpty()

    /** Content URI and MIME type that other apps can open for a finished file. */
    private fun shareableUri(path: String?): Pair<android.net.Uri, String>? {
        val file = path?.let(::File)?.takeIf { it.exists() } ?: return null
        val uri =
            runCatching {
                    FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
                }
                .getOrNull() ?: return null
        val mime =
            context.contentResolver.getType(uri)
                ?: if (file.extension.lowercase() in setOf("m4a", "mp3", "opus", "ogg")) "audio/*"
                else "video/*"
        return uri to mime
    }

    /**
     * Opens Download/Snag in the file manager. Android has no standard "open this folder" request,
     * so this asks for the folder as a document directory (handled by Android's Files app and
     * many file managers) and falls back to Android's Downloads view.
     */
    fun openDownloadFolder(from: Context) {
        downloadDir // make sure the folder exists
        val folder =
            android.provider.DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:${Environment.DIRECTORY_DOWNLOADS}/Snag",
            )
        val viewFolder =
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(folder, android.provider.DocumentsContract.Document.MIME_TYPE_DIR)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val viewDownloads =
            Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { from.startActivity(viewFolder) }
            .recoverCatching { from.startActivity(viewDownloads) }
            .onFailure { SnagApp.log("no file manager to open", it) }
    }

    /** Opens a finished file in the default video or music player. */
    fun playIntent(path: String?): Intent? {
        val (uri, mime) = shareableUri(path) ?: return null
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Share sheet intent for a finished file, or null if it can't be shared. */
    fun shareIntent(path: String?): Intent? {
        val (uri, mime) = shareableUri(path) ?: return null
        val send =
            Intent(Intent.ACTION_SEND).apply {
                setType(mime)
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        return Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
