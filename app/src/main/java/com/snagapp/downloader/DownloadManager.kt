package com.snagapp.downloader

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import android.content.Intent
import androidx.core.content.FileProvider
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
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
                Ytdlp.ready()
                // Never download with an out-of-date yt-dlp: run a due update first (or wait for
                // one already in progress).
                Ytdlp.updateIfDue(context)
                setStatus(id, DownloadStatus.FetchingInfo)
                val files = fetchInfo(id)
                download(id, files)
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
        }
    }

    /** Reads title, thumbnail, length and how many files will download. Returns the file count. */
    private fun fetchInfo(id: String): Int {
        val item = get(id) ?: throw CancellationException()
        val request = baseRequest(item, plan = null, progressFile = null).apply { addOption("-J") }
        val response = YoutubeDL.getInstance().execute(request, "$id-info", null)
        val json = JSONObject(response.out.trim().lines().last { it.startsWith("{") })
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

    private suspend fun download(id: String, files: Int) {
        val item = get(id) ?: return
        val progressFile = progressFile(id).apply { delete() }
        val plan = if (item.isExporting) ExportPlan.create(item.exportMb, item.durationSeconds) else null
        val request = baseRequest(item, plan, progressFile)

        setStatus(id, DownloadStatus.Downloading(-1f, 0, files))
        var filesDone = 0
        var last = 0f

        // While exporting, follow ffmpeg's progress file to show conversion progress.
        val duration = item.durationSeconds
        val poller =
            if (plan != null && duration != null) {
                SnagApp.appScope.launch(Dispatchers.IO) {
                    while (isActive) {
                        delay(500)
                        val p = ExportPlan.readProgress(progressFile, duration) ?: continue
                        val current = get(id)?.status
                        if (current is DownloadStatus.Downloading || current is DownloadStatus.Converting) {
                            setStatus(id, DownloadStatus.Converting(p))
                        }
                    }
                }
            } else null

        try {
            YoutubeDL.getInstance().execute(request, id) { percent, _, _ ->
                val p = (percent / 100f)
                if (p < 0f) return@execute
                // yt-dlp restarts at 0% for each file (e.g. video, then audio).
                if (p < last - 0.5f) filesDone++
                last = p
                if (get(id)?.status is DownloadStatus.Downloading) {
                    setStatus(id, DownloadStatus.Downloading(p, filesDone.coerceAtMost(files - 1), files))
                }
            }
        } finally {
            poller?.cancel()
        }

        val output = get(id)?.let(::findOutput)
        output?.let { MediaScannerConnection.scanFile(context, arrayOf(it.absolutePath), null, null) }
        setStatus(id, DownloadStatus.Completed(output?.absolutePath))
    }

    private fun baseRequest(item: DownloadItem, plan: ExportPlan?, progressFile: File?): YoutubeDLRequest =
        YoutubeDLRequest(item.url).apply {
            addOption("--no-playlist")
            addOption("--no-mtime")
            // Rank yt-dlp's `lang` first so the original audio track wins over dubbed or
            // AI-translated ones (yt-dlp: "original language preferred").
            addOption("-S", "lang")
            when {
                item.audioOnly -> {
                    addOption("-f", "ba/b")
                    addOption("-x")
                    addOption("--audio-format", "m4a")
                    addOption("--audio-quality", "192K")
                    addOption("--embed-metadata")
                }
                item.isExporting -> {
                    if (plan != null) {
                        addOption("-f", plan.formatSelector())
                        // Merge to MKV first so yt-dlp never skips the MP4 re-encode as "already mp4".
                        addOption("--merge-output-format", "mkv")
                        addOption("--recode-video", "mp4")
                        addOption("--ppa", "VideoConvertor:" + plan.ffmpegArgs(progressFile))
                    } else {
                        addOption("-f", "bv*+ba/b")
                    }
                }
                else -> {
                    addOption("-f", "bv*+ba/b")
                    addOption("--embed-metadata")
                    addOption("--embed-chapters")
                }
            }
            addOption("-P", downloadDir.absolutePath)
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
