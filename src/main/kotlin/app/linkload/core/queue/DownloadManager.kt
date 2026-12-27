package app.linkload.core.queue

import app.linkload.core.model.DetectedLink
import app.linkload.core.model.DownloadJob
import app.linkload.core.model.DownloadRequest
import app.linkload.core.model.ErrorKind
import app.linkload.core.model.JobState
import app.linkload.core.model.MediaOptions
import app.linkload.core.model.OutputFormat
import app.linkload.core.model.Platform
import app.linkload.core.model.Processing
import app.linkload.core.model.ShrinkLevel
import app.linkload.core.drive.GoogleDrive
import app.linkload.core.gallery.GalleryDlCommands
import app.linkload.core.gallery.GalleryOutputParser
import app.linkload.core.media.MediaProcessor
import app.linkload.core.media.MediaTypes
import app.linkload.core.model.Stage
import app.linkload.core.model.UserError
import app.linkload.core.model.XPost
import app.linkload.core.platform.AppDirs
import app.linkload.core.platform.Os
import app.linkload.core.process.ProcessEvent
import app.linkload.core.process.ProcessRunner
import app.linkload.core.storage.HistoryEntry
import app.linkload.core.storage.HistoryRepo
import app.linkload.core.storage.SettingsRepo
import app.linkload.core.tools.ToolManager
import app.linkload.core.util.FileNames
import app.linkload.core.util.Format
import app.linkload.core.x.XService
import app.linkload.core.ytdlp.ErrorMapper
import app.linkload.core.ytdlp.UserFacingException
import app.linkload.core.ytdlp.YtDlpCommandBuilder
import app.linkload.core.ytdlp.YtDlpEvent
import app.linkload.core.ytdlp.YtDlpOutputParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.exists

sealed interface DownloadEvent {
    data class Completed(val job: DownloadJob) : DownloadEvent
    data class Failed(val job: DownloadJob) : DownloadEvent
    /** Saved locally, but the Google Drive upload failed. */
    data class DriveUploadFailed(val job: DownloadJob, val message: String) : DownloadEvent
}

/** Photos are light, so they get their own, larger parallel pool. */
val DownloadRequest.isPhotoJob: Boolean
    get() = this is DownloadRequest.XImages || this is DownloadRequest.Gallery

/**
 * Queue with limited parallelism, live progress, cancel, stop (live recordings) and retry.
 */
class DownloadManager(
    private val tools: ToolManager,
    private val x: XService,
    private val settings: SettingsRepo,
    private val history: HistoryRepo,
    private val scope: CoroutineScope,
    /** Private cookies file for a site (Accounts), or null when not connected. */
    private val cookiesFor: (Platform) -> String? = { null },
    /** Google Drive, for "upload after download"; null to disable. */
    private val drive: GoogleDrive? = null,
    /** Looks up an X post, for its direct video links. */
    private val fetchXPost: suspend (DetectedLink) -> XPost = x::fetchPost,
) {
    private val log = LoggerFactory.getLogger(DownloadManager::class.java)

    private val _jobs = MutableStateFlow<List<DownloadJob>>(emptyList())
    val jobs: StateFlow<List<DownloadJob>> = _jobs.asStateFlow()

    private val _events = MutableSharedFlow<DownloadEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<DownloadEvent> = _events.asSharedFlow()

    private val running = ConcurrentHashMap<String, Job>()
    private val processes = ConcurrentHashMap<String, Process>()
    private val stopRequested = ConcurrentHashMap.newKeySet<String>()
    private val lock = Any()
    private val processor = MediaProcessor()

    val activeCount: Int get() = _jobs.value.count { it.isActive }

    fun enqueue(request: DownloadRequest, destinationDir: Path): String {
        val id = UUID.randomUUID().toString()
        _jobs.update { listOf(DownloadJob(id = id, request = request, destinationDir = destinationDir)) + it }
        schedule()
        return id
    }

    fun cancel(id: String) {
        running[id]?.cancel(CancellationException("Cancelled by user"))
            ?: updateJob(id) { if (it.state == JobState.QUEUED) it.copy(state = JobState.CANCELLED, stage = Stage.QUEUED) else it }
    }

    /** Ends a live recording and keeps what was recorded so far. */
    fun stopRecording(id: String) {
        stopRequested += id
        updateJob(id) { it.copy(stage = Stage.FINALIZING, progress = null) }
        processes[id]?.let { p -> scope.launch(Dispatchers.IO) { ProcessRunner.interrupt(p) } }
    }

    fun retry(id: String) {
        updateJob(id) {
            if (it.state == JobState.FAILED || it.state == JobState.CANCELLED) {
                it.copy(state = JobState.QUEUED, stage = Stage.QUEUED, progress = null, error = null, log = emptyList(),
                    speed = null, eta = null, subLabel = null, outputFiles = emptyList(), note = null, warning = null)
            } else it
        }
        schedule()
    }

    fun remove(id: String) {
        cancel(id)
        _jobs.update { list -> list.filterNot { it.id == id } }
    }

    fun clearFinished() = _jobs.update { list -> list.filter { it.isActive } }

    fun cancelAll() {
        running.values.forEach { it.cancel() }
        processes.values.forEach { ProcessRunner.destroyTree(it) }
    }

    /** Re-run the scheduler, e.g. after the max-parallel setting changed. */
    fun schedule() {
        synchronized(lock) {
            val s = settings.current
            val maxVideos = s.maxParallel.coerceIn(1, 6)
            val maxPhotos = s.maxParallelPhotos.coerceIn(1, 16)
            val runningJobs = _jobs.value.filter { running.containsKey(it.id) }
            var freeVideos = maxVideos - runningJobs.count { !it.request.isPhotoJob }
            var freePhotos = maxPhotos - runningJobs.count { it.request.isPhotoJob }
            val queued = _jobs.value.filter { it.state == JobState.QUEUED }.reversed() // oldest first
            for (job in queued) {
                if (freeVideos <= 0 && freePhotos <= 0) break
                if (running.containsKey(job.id)) continue
                val photo = job.request.isPhotoJob
                if (photo && freePhotos <= 0 || !photo && freeVideos <= 0) continue
                if (photo) freePhotos-- else freeVideos--
                updateJob(job.id) { it.copy(state = JobState.RUNNING, stage = Stage.FETCHING_INFO) }
                val j = scope.launch(Dispatchers.IO) { execute(job.id) }
                running[job.id] = j
                j.invokeOnCompletion {
                    running.remove(job.id)
                    processes.remove(job.id)
                    stopRequested.remove(job.id)
                    schedule()
                }
            }
        }
    }

    private fun job(id: String): DownloadJob? = _jobs.value.firstOrNull { it.id == id }

    private fun updateJob(id: String, transform: (DownloadJob) -> DownloadJob) =
        _jobs.update { list -> list.map { if (it.id == id) transform(it) else it } }

    private suspend fun execute(id: String) {
        val job = job(id) ?: return
        val processing = job.request.processing
        // Files that still need work are kept in a private folder, so the destination only ever gets finished ones,
        // and cancelling can't leave an uncleaned file behind.
        val workDir = if (processing.isActive) job.destinationDir.toAbsolutePath().resolve(".linkload-${id.take(8)}") else null
        var applied = processing
        try {
            Files.createDirectories(job.destinationDir)
            if (workDir != null) {
                Files.createDirectories(workDir)
                if (Os.isWindows) runCatching { Files.setAttribute(workDir, "dos:hidden", true) }
            }
            val downloadDir = workDir?.resolve("d")?.also { Files.createDirectories(it) }
            val staged = if (downloadDir != null) job.copy(destinationDir = downloadDir) else job
            val downloaded = when (val r = job.request) {
                is DownloadRequest.YtDlp -> runWithFallback(staged, r)
                is DownloadRequest.XImages -> runImages(staged, r)
                is DownloadRequest.Gallery -> runGallery(staged, r)
                is DownloadRequest.LocalFiles -> r.files.filter { it.exists() }
            }
            val files = if (workDir != null && downloaded.isNotEmpty()) {
                val done = processFiles(job, downloaded, workDir)
                applied = done.applied
                done.files
            } else downloaded
            if (files.isEmpty()) throw UserFacingException(UserError(ErrorKind.UNKNOWN, "The download finished but no file was saved."))
            updateJob(id) { it.copy(outputFiles = files) }
            uploadToDriveIfEnabled(id, files)
            updateJob(id) { it.copy(state = JobState.COMPLETED, stage = Stage.DONE, progress = 1f, outputFiles = files, speed = null, eta = null, subLabel = null) }
            recordHistory(job(id)!!, applied)
            _events.tryEmit(DownloadEvent.Completed(job(id)!!))
        } catch (e: CancellationException) {
            updateJob(id) { it.copy(state = JobState.CANCELLED, speed = null, eta = null, progress = null) }
            throw e
        } catch (e: UserFacingException) {
            fail(id, e.error)
        } catch (e: java.nio.file.AccessDeniedException) {
            fail(id, UserError(ErrorKind.DISK, ErrorMapper.messageFor(ErrorKind.DISK), e.toString()))
        } catch (e: java.io.IOException) {
            val kind = if (e.message?.contains("space", true) == true) ErrorKind.DISK else ErrorKind.NETWORK
            fail(id, UserError(kind, ErrorMapper.messageFor(kind), e.toString()))
        } catch (e: Exception) {
            log.error("job {} failed", id, e)
            fail(id, UserError(ErrorKind.UNKNOWN, ErrorMapper.messageFor(ErrorKind.UNKNOWN, e.message ?: ""), e.stackTraceToString()))
        } finally {
            if (workDir != null) withContext(NonCancellable) {
                processes[id]?.let { if (it.isAlive) ProcessRunner.destroyTree(it) } // Windows can't delete files in use
                deleteTree(workDir)
            }
        }
    }

    private fun deleteTree(dir: Path) {
        if (!dir.toFile().deleteRecursively()) log.warn("couldn't remove work folder {}", dir)
    }

    // ------------------------------------------------------------------ shrinking + Incognito

    private class Processed(val files: List<Path>, val applied: Processing)

    private suspend fun processFiles(job: DownloadJob, files: List<Path>, workDir: Path): Processed {
        val ffmpeg = tools.paths?.ffmpeg ?: throw UserFacingException(UserError(ErrorKind.TOOLS_MISSING, ErrorMapper.messageFor(ErrorKind.TOOLS_MISSING)))
        val p = job.request.processing
        val local = job.request is DownloadRequest.LocalFiles
        val saved = mutableListOf<Path>()
        val warnings = mutableListOf<String>()
        var before = 0L
        var after = 0L
        var shrunk = 0
        var cleaned = 0
        updateJob(job.id) { it.copy(progress = null, speed = null, eta = null, subLabel = null) }

        files.forEachIndexed { i, file ->
            val listener = object : MediaProcessor.Listener {
                override fun onProgress(stage: Stage, fraction: Float?) = updateJob(job.id) {
                    it.copy(stage = stage, progress = fraction?.let { f -> (i + f) / files.size },
                        subLabel = if (files.size > 1) "File ${i + 1} of ${files.size}" else null)
                }
                override fun onProcess(process: Process) { processes[job.id] = process }
            }
            val r = processor.process(file, workDir, p, ffmpeg, listener)
            r.warning?.let { warnings += it }
            if (r.shrunk) { shrunk++; before += Files.size(file); after += Files.size(r.file) }
            if (r.cleaned) cleaned++
            if (local && r.file == file) return@forEachIndexed // nothing changed: don't make a copy
            saved.add(place(job, file, r.file, i, workDir))
        }

        if (saved.isEmpty()) {
            val message = warnings.firstOrNull() ?: "This video is already about as small as it gets, so nothing was changed."
            throw UserFacingException(UserError(ErrorKind.UNKNOWN, message, warnings.joinToString("\n").ifEmpty { message }))
        }
        val wantedShrink = p.shrink != ShrinkLevel.OFF && files.any(MediaTypes::isVideo)
        val note = when {
            shrunk > 0 -> Format.savings(before, after)
            wantedShrink && warnings.isEmpty() -> "Already small, kept as is"
            else -> null
        }
        val warning = warnings.distinct().joinToString(" ").ifEmpty { null }
        updateJob(job.id) { it.copy(note = note, warning = warning) }
        return Processed(saved, p.copy(
            shrink = if (shrunk > 0) p.shrink else ShrinkLevel.OFF,
            incognito = p.incognito && cleaned == files.size,
        ))
    }

    /** Moves a finished file out of the work folder under its final, unused name. */
    private fun place(job: DownloadJob, original: Path, result: Path, index: Int, workDir: Path): Path {
        val request = job.request
        val incognito = request.processing.incognito
        val name = original.fileName.toString().substringBeforeLast('.')
        val dir: Path
        val base: String
        if (request is DownloadRequest.LocalFiles) {
            dir = original.toAbsolutePath().parent
            val suffix = if (request.processing.shrink != ShrinkLevel.OFF) " (small)" else " (incognito)"
            base = (if (incognito) FileNames.withoutId(name) else name) + suffix
        } else {
            // keeps playlist subfolders
            dir = job.destinationDir.toAbsolutePath().resolve(workDir.resolve("d").relativize(original.toAbsolutePath().parent).toString())
            // photo names are made of the account and post ID
            base = if (incognito && request !is DownloadRequest.YtDlp) "${request.platform.displayName} ${index + 1}" else name
        }
        Files.createDirectories(dir)
        return synchronized(lock) {
            FileNames.unique(dir, base, MediaTypes.ext(result)).also { Files.move(result, it) }
        }
    }

    private fun fail(id: String, error: UserError) {
        // the last error line tells apart cases that share one friendly message
        log.warn("job {} failed: {}: {}", id, error.kind, error.details?.lineSequence()?.lastOrNull { "ERROR" in it } ?: error.message)
        updateJob(id) {
            val details = error.details ?: it.log.takeLast(200).joinToString("\n")
            it.copy(state = JobState.FAILED, error = error.copy(details = details), speed = null, eta = null, progress = null)
        }
        job(id)?.let { _events.tryEmit(DownloadEvent.Failed(it)) }
    }

    // ------------------------------------------------------------------ yt-dlp jobs

    /**
     * X sometimes turns yt-dlp away for a while (rate limits, 403) although the post is public. The service behind the
     * preview also knows the direct address of the video file, so use that before giving up.
     */
    private suspend fun runWithFallback(job: DownloadJob, r: DownloadRequest.YtDlp): List<Path> {
        try {
            return runYtDlp(job, r)
        } catch (e: UserFacingException) {
            if (r.link.platform != Platform.X || e.error.kind in NOT_WORTH_ANOTHER_WAY) throw e
            log.warn("X download failed ({}), trying the direct video link", e.error.kind)
            updateJob(job.id) { it.copy(stage = Stage.FETCHING_INFO, progress = null, speed = null, eta = null, subLabel = "Trying another way") }
            try {
                val post = fetchXPost(r.link)
                val videos = (post.videos + post.gifs).ifEmpty { throw e }
                val files = videos.flatMapIndexed { i, video ->
                    val name = directFileName(post, r.options.processing.incognito, if (videos.size > 1) i + 1 else null)
                    runYtDlp(job, r.copy(link = r.link.copy(canonicalUrl = video.url)), name)
                }
                updateJob(job.id) { it.copy(subLabel = null) }
                return files
            } catch (second: CancellationException) {
                throw second
            } catch (second: Exception) {
                log.warn("direct video link failed too: {}", second.toString())
                throw e // the first error says more about what's wrong
            }
        }
    }

    /** [template] replaces the filename template from Settings. */
    private suspend fun runYtDlp(job: DownloadJob, r: DownloadRequest.YtDlp, template: String? = null): List<Path> {
        val paths = tools.paths ?: throw UserFacingException(UserError(ErrorKind.TOOLS_MISSING, ErrorMapper.messageFor(ErrorKind.TOOLS_MISSING)))
        val o = r.options
        val listFile = Files.createTempFile(AppDirs.temp, "files-", ".txt")
        val destinations = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val logLines = ArrayDeque<String>()
        var item: Pair<Int, Int>? = null
        var exitCode = -1

        val args = YtDlpCommandBuilder.downloadArgs(
            YtDlpCommandBuilder.Input(
                link = r.link,
                options = o,
                destinationDir = job.destinationDir.toString(),
                tools = paths,
                outputListFile = listFile.toString(),
                isWindows = Os.isWindows,
                filenameTemplate = template ?: settings.current.filenameTemplate,
                playlistTitle = r.playlistTitle,
                cookiesFile = cookiesFor(r.link.platform),
            ),
        )
        val parser = YtDlpOutputParser(
            clipDurationSeconds = o.clip?.length,
            expectsMerge = o.format != OutputFormat.AUDIO,
            audioOnly = o.format == OutputFormat.AUDIO,
            live = o.liveRecording,
        )
        if (o.liveRecording) updateJob(job.id) { it.copy(stage = Stage.RECORDING) }

        try {
            ProcessRunner.stream(args).collect { ev ->
                when (ev) {
                    is ProcessEvent.Started -> processes[job.id] = ev.process
                    is ProcessEvent.Exited -> exitCode = ev.code
                    is ProcessEvent.Line -> {
                        logLines.addLast(ev.text)
                        if (logLines.size > 400) logLines.removeFirst()
                        for (e in parser.parse(ev.text)) {
                            when (e) {
                                is YtDlpEvent.Error -> errors += e.message
                                is YtDlpEvent.Destination -> destinations += e.path
                                is YtDlpEvent.PlaylistItem -> {
                                    item = e.index to e.count
                                    updateJob(job.id) { it.copy(subLabel = "Item ${e.index} of ${e.count}") }
                                }
                                is YtDlpEvent.StageChanged -> updateJob(job.id) {
                                    val indeterminate = e.stage in setOf(Stage.MERGING, Stage.CONVERTING, Stage.EXTRACTING_AUDIO, Stage.EMBEDDING, Stage.FINALIZING)
                                    if (job.id in stopRequested) it
                                    else it.copy(stage = e.stage, progress = if (indeterminate) null else it.progress, speed = if (indeterminate) null else it.speed, eta = if (indeterminate) null else it.eta)
                                }
                                is YtDlpEvent.Progress -> updateJob(job.id) {
                                    val itemFraction = e.fraction
                                    val overall = item?.let { (i, n) -> itemFraction?.let { f -> ((i - 1) + f) / n } } ?: itemFraction
                                    // Live recordings have no total: show how much was recorded instead of a speed.
                                    val recorded = if (o.liveRecording) e.downloadedBytes?.let { b -> Format.bytes(b) + " recorded" } else null
                                    it.copy(
                                        progress = overall,
                                        speed = recorded ?: Format.speed(e.speedBytesPerSec),
                                        eta = Format.eta(e.etaSeconds),
                                    )
                                }
                                is YtDlpEvent.Warning -> Unit
                            }
                        }
                        // keep the visible log reasonably fresh without updating state for every line
                        if (logLines.size % 20 == 0) updateJob(job.id) { it.copy(log = logLines.toList()) }
                    }
                }
            }
            updateJob(job.id) { it.copy(log = logLines.toList()) }

            val stopped = job.id in stopRequested
            if (stopped && o.liveRecording) {
                updateJob(job.id) { it.copy(stage = Stage.FINALIZING, progress = null) }
                return finalizeRecording(destinations, paths.ffmpeg)
            }
            if (exitCode != 0) {
                throw UserFacingException(ErrorMapper.fromYtDlp(errors, logLines.toList()))
            }
            var files = readOutputList(listFile).ifEmpty { destinations.map { Path.of(it) }.filter { it.exists() } }
            if (o.format == OutputFormat.GIF) {
                updateJob(job.id) { it.copy(stage = Stage.CONVERTING, progress = null) }
                files = files.map { convertToGif(it, paths.ffmpeg) }
            }
            return files
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                processes[job.id]?.let { ProcessRunner.destroyTree(it) }
                cleanupPartials(destinations)
            }
            throw e
        } finally {
            Files.deleteIfExists(listFile)
        }
    }

    private fun readOutputList(file: Path): List<Path> =
        runCatching { Files.readAllLines(file, Charsets.UTF_8) }.getOrDefault(emptyList())
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .map { Path.of(it) }.filter { it.exists() }

    /** Deletes `.part`, `.ytdl`, fragment and un-merged format files left by a cancelled download. */
    private fun cleanupPartials(destinations: List<String>) {
        for (d in destinations) {
            val p = runCatching { Path.of(d) }.getOrNull() ?: continue
            val dir = p.parent ?: continue
            val name = p.fileName.toString()
            runCatching {
                Files.list(dir).use { s ->
                    s.filter { f ->
                        val n = f.fileName.toString()
                        n == "$name.part" || n == "$name.ytdl" || n.startsWith("$name.part-Frag") ||
                            (n == name && Regex("\\.f[0-9a-zA-Z_-]+\\.[a-z0-9]+$").containsMatchIn(n))
                    }.forEach { Files.deleteIfExists(it) }
                }
            }
        }
    }

    /** A stopped live recording is MPEG-TS data; remux it to a proper MP4 so every player opens it. */
    private suspend fun finalizeRecording(destinations: List<String>, ffmpeg: String): List<Path> {
        val src = destinations.map { Path.of(it) }.lastOrNull { it.exists() }
            ?: destinations.map { Path.of("$it.part") }.lastOrNull { it.exists() }
            ?: throw UserFacingException(UserError(ErrorKind.UNKNOWN, "Nothing was recorded."))
        val base = src.fileName.toString().removeSuffix(".part").substringBeforeLast('.')
        val target = FileNames.unique(src.parent, base, "mp4").let { if (it == src) src.resolveSibling("$base (recording).mp4") else it }
        val result = ProcessRunner.run(
            listOf(ffmpeg, "-hide_banner", "-loglevel", "error", "-y", "-i", src.toString(), "-c", "copy", "-movflags", "+faststart", target.toString()),
            timeoutMs = 30 * 60_000,
        )
        return if (result.exitCode == 0 && target.exists()) {
            Files.deleteIfExists(src)
            listOf(target)
        } else {
            log.warn("remux of recording failed: {}", result.stderr)
            listOf(src) // keep the raw recording rather than losing it
        }
    }

    private suspend fun convertToGif(input: Path, ffmpeg: String): Path {
        val target = FileNames.unique(input.parent, input.fileName.toString().substringBeforeLast('.'), "gif")
        val filter = "fps=15,scale='min(480,iw)':-1:flags=lanczos,split[s0][s1];[s0]palettegen=stats_mode=diff[p];[s1][p]paletteuse=dither=bayer:bayer_scale=5"
        val r = ProcessRunner.run(
            listOf(ffmpeg, "-hide_banner", "-loglevel", "error", "-y", "-i", input.toString(), "-vf", filter, "-loop", "0", target.toString()),
            timeoutMs = 10 * 60_000,
        )
        if (r.exitCode != 0 || !target.exists()) {
            throw UserFacingException(UserError(ErrorKind.UNKNOWN, "Couldn't convert to GIF.", r.stderr))
        }
        Files.deleteIfExists(input)
        return target
    }

    // ------------------------------------------------------------------ gallery-dl (photo posts)

    private suspend fun runGallery(job: DownloadJob, r: DownloadRequest.Gallery): List<Path> {
        val gdl = tools.paths?.galleryDl ?: throw UserFacingException(
            UserError(ErrorKind.TOOLS_MISSING, "The photo downloader (gallery-dl) isn't installed. Use Repair in Settings."),
        )
        val total = r.indices?.size ?: r.itemCount
        val files = mutableListOf<Path>()
        val errors = mutableListOf<String>()
        val logLines = ArrayDeque<String>()
        var exitCode = -1
        updateJob(job.id) { it.copy(stage = Stage.DOWNLOADING_IMAGES, progress = 0f, subLabel = "0 of $total") }
        val args = GalleryDlCommands.downloadArgs(gdl, r.url, job.destinationDir.toString(), cookiesFor(r.platform), r.indices)
        try {
            ProcessRunner.stream(args).collect { ev ->
                when (ev) {
                    is ProcessEvent.Started -> processes[job.id] = ev.process
                    is ProcessEvent.Exited -> exitCode = ev.code
                    is ProcessEvent.Line -> {
                        logLines.addLast(ev.text); if (logLines.size > 400) logLines.removeFirst()
                        when (val e = GalleryOutputParser.parse(ev.text, ev.stderr)) {
                            is GalleryOutputParser.Event.File -> {
                                val p = runCatching { Path.of(e.path) }.getOrNull()
                                if (p != null) files.add(p)
                                updateJob(job.id) {
                                    it.copy(progress = if (total > 0) (files.size.toFloat() / total).coerceAtMost(1f) else null,
                                        subLabel = "${files.size} of $total")
                                }
                            }
                            is GalleryOutputParser.Event.Error -> errors += e.message
                            null -> Unit
                        }
                    }
                }
            }
        } finally {
            updateJob(job.id) { it.copy(log = logLines.toList()) }
        }
        val saved = files.filter { it.exists() }
        if (saved.isEmpty() || (exitCode != 0 && errors.isNotEmpty())) {
            if (saved.isNotEmpty()) return saved // partial success: keep what we got
            throw UserFacingException(GalleryOutputParser.mapError(errors, logLines.toList()))
        }
        return saved
    }

    // ------------------------------------------------------------------ Google Drive

    private suspend fun uploadToDriveIfEnabled(id: String, files: List<Path>) {
        val d = drive ?: return
        if (!settings.current.driveAutoUpload || !d.isConnected) return
        try {
            uploadFiles(id, files)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("drive upload failed", e)
            job(id)?.let { _events.tryEmit(DownloadEvent.DriveUploadFailed(it, e.message ?: "Upload failed")) }
        }
    }

    private suspend fun uploadFiles(id: String, files: List<Path>) {
        val d = drive ?: return
        val folder = settings.current.driveFolder
        updateJob(id) { it.copy(stage = Stage.UPLOADING, progress = 0f, speed = null, eta = null) }
        files.forEachIndexed { i, f ->
            updateJob(id) { it.copy(subLabel = if (files.size > 1) "File ${i + 1} of ${files.size}" else null) }
            d.upload(f, folder) { p -> updateJob(id) { it.copy(progress = (i + p) / files.size) } }
        }
    }

    // ------------------------------------------------------------------ X images

    private suspend fun runImages(job: DownloadJob, r: DownloadRequest.XImages): List<Path> {
        updateJob(job.id) { it.copy(stage = Stage.DOWNLOADING_IMAGES, progress = 0f) }
        return x.downloadPhotos(r.post, r.photos, job.destinationDir) { done, total, fraction ->
            updateJob(job.id) { it.copy(progress = fraction, subLabel = "Image ${(done + 1).coerceAtMost(total)} of $total") }
        }
    }

    // ------------------------------------------------------------------ history

    /** [applied] is what was really done, so a file is never listed as Incognito when cleaning it failed. */
    private fun recordHistory(job: DownloadJob, applied: Processing) {
        val size = job.outputFiles.sumOf { runCatching { Files.size(it) }.getOrDefault(0L) }
        history.add(
            HistoryEntry(
                id = job.id,
                title = job.request.title,
                platform = job.request.platform,
                sourceUrl = job.request.sourceUrl,
                thumbnail = job.request.thumbnail,
                files = job.outputFiles.map { it.toString() },
                formatLabel = formatLabel(job.request, applied),
                sizeBytes = size,
            ),
        )
    }

    companion object {
        private val NOT_WORTH_ANOTHER_WAY = setOf(ErrorKind.DISK, ErrorKind.TOOLS_MISSING, ErrorKind.PRIVATE_OR_REMOVED)

        /** A direct file link carries no title, so the name comes from the post, in the style of yt-dlp's X names. */
        internal fun directFileName(post: XPost, incognito: Boolean, number: Int?): String {
            val text = post.displayText.lineSequence().firstOrNull().orEmpty().take(100).ifBlank { "video" }
            val base = FileNames.sanitize("${post.authorName} - $text") + (number?.let { " #$it" } ?: "") + (if (incognito) "" else " [${post.id}]")
            return base.replace("%", "%%") + ".%(ext)s"
        }

        fun formatLabel(r: DownloadRequest, processing: Processing = r.processing): String =
            listOfNotNull(baseLabel(r), processing.label).joinToString(" · ")

        private fun baseLabel(r: DownloadRequest): String? = when (r) {
            is DownloadRequest.LocalFiles -> null
            is DownloadRequest.XImages -> if (r.photos.size == 1) "Image" else "${r.photos.size} images"
            is DownloadRequest.Gallery -> (r.indices?.size ?: r.itemCount).let { n -> if (n == 1) "1 file" else "$n files" }
            is DownloadRequest.YtDlp -> {
                val o: MediaOptions = r.options
                val base = when (o.format) {
                    OutputFormat.AUDIO -> if (o.audioFormat == app.linkload.core.model.AudioFormat.MP3) "MP3 ${o.mp3Bitrate}k" else o.audioFormat.label
                    OutputFormat.GIF -> "GIF"
                    else -> o.format.label + (o.maxHeight?.let { " · ${it}p" } ?: "")
                }
                when {
                    o.liveRecording -> "Recording · $base"
                    o.clip != null -> "Clip ${Format.clipTime(o.clip.start).removeSuffix(".0")}–${Format.clipTime(o.clip.end).removeSuffix(".0")} · $base"
                    o.playlist -> "Playlist · $base"
                    else -> base
                }
            }
        }
    }
}
