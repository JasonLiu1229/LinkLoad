package app.linkload.ui.home

import app.linkload.core.link.DetectionResult
import app.linkload.core.link.LinkDetector
import app.linkload.core.model.AudioFormat
import app.linkload.core.model.ClipRange
import app.linkload.core.model.DetectedLink
import app.linkload.core.model.DownloadRequest
import app.linkload.core.model.ErrorKind
import app.linkload.core.model.LinkKind
import app.linkload.core.model.MediaInfo
import app.linkload.core.model.MediaOptions
import app.linkload.core.model.OutputFormat
import app.linkload.core.model.Platform
import app.linkload.core.model.Processing
import app.linkload.core.model.ShrinkLevel
import app.linkload.core.model.UserError
import app.linkload.core.model.XPost
import app.linkload.core.model.XPostKind
import app.linkload.core.gallery.GalleryDlClient
import app.linkload.core.gallery.GalleryInfo
import app.linkload.core.gallery.GalleryItemType
import app.linkload.core.queue.DownloadManager
import app.linkload.core.storage.SettingsRepo
import app.linkload.core.x.XService
import app.linkload.core.ytdlp.UserFacingException
import app.linkload.core.ytdlp.YtDlpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.nio.file.Path

sealed interface Preview {
    data object None : Preview
    data class Loading(val link: DetectedLink) : Preview
    data class Media(val link: DetectedLink, val info: MediaInfo) : Preview
    data class Post(val link: DetectedLink, val post: XPost) : Preview
    data class Failed(val link: DetectedLink, val error: UserError) : Preview
    /** A photo post (or mixed carousel) listed by gallery-dl. [url] is what gets downloaded. */
    data class Gallery(val link: DetectedLink, val url: String, val info: GalleryInfo) : Preview
}

/** What to do with an X post. */
enum class XMode(val label: String) { VIDEO("Video"), IMAGES("Images"), CARD("Post card") }

data class HomeState(
    val input: String = "",
    val detection: DetectionResult = DetectionResult.Empty,
    val preview: Preview = Preview.None,
    val options: MediaOptions = MediaOptions(),
    /** Indices into post.photos. */
    val selectedPhotos: Set<Int> = emptySet(),
    /** 1-based gallery item indices to download. */
    val selectedItems: Set<Int> = emptySet(),
    /** 1-based playlist indices; null = all. */
    val playlistSelection: Set<Int>? = null,
    val xMode: XMode = XMode.VIDEO,
    val clipboardSuggestion: DetectedLink? = null,
    val starting: Boolean = false,
    val showMore: Boolean = false,
) {
    val link: DetectedLink? get() = (detection as? DetectionResult.Success)?.link

    /** A link was read and can be downloaded, so options and the Download button are shown. */
    val loaded: Boolean get() = preview is Preview.Media || preview is Preview.Post || preview is Preview.Gallery

    val isPostCard: Boolean get() = preview is Preview.Post && xMode == XMode.CARD

    /** What Download will save, in a few words: "MP4 · 1080p · Incognito". */
    val summary: String
        get() {
            fun media(link: DetectedLink) = DownloadManager.formatLabel(DownloadRequest.YtDlp(link, "", null, options))
            fun items(n: Int, noun: String) =
                listOfNotNull("$n $noun${if (n == 1) "" else "s"}", if (options.processing.incognito) "Incognito" else null).joinToString(" · ")
            return when (val p = preview) {
                is Preview.Media -> media(p.link)
                is Preview.Gallery -> items(selectedItems.size, "file")
                is Preview.Post -> when (xMode) {
                    XMode.VIDEO -> media(p.link)
                    XMode.IMAGES -> items(selectedPhotos.size, "image")
                    XMode.CARD -> "Post card"
                }
                else -> ""
            }
        }

    /** Duration for clipping, when this link can be clipped. */
    val clipDuration: Double?
        get() {
            val p = preview as? Preview.Media ?: return null
            if (p.info.playlist != null || p.info.isLive || options.playlist || options.liveRecording) return null
            if (options.format == OutputFormat.GIF) return null
            val okKind = when (p.link.kind) {
                LinkKind.Video, LinkKind.Short, LinkKind.YouTubeLive, is LinkKind.VideoInPlaylist, LinkKind.Vod, LinkKind.Clip,
                LinkKind.Reel, LinkKind.Post, LinkKind.Story, LinkKind.ShortLink -> true
                else -> false
            }
            val d = p.info.durationSeconds?.toDouble() ?: return null
            return if (okKind && d >= 2) d else null
        }

    val canDownload: Boolean
        get() = !starting && when (val p = preview) {
            is Preview.Media -> !(options.playlist && playlistSelection?.isEmpty() == true)
            is Preview.Gallery -> selectedItems.isNotEmpty()
            is Preview.Post -> when (xMode) {
                XMode.IMAGES -> selectedPhotos.isNotEmpty()
                XMode.VIDEO -> p.post.videos.isNotEmpty() || p.post.gifs.isNotEmpty()
                XMode.CARD -> true
            }
            else -> false
        }
}

class HomeViewModel(
    private val ytDlp: YtDlpClient,
    private val gallery: GalleryDlClient,
    private val x: XService,
    private val downloads: DownloadManager,
    private val settings: SettingsRepo,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(HomeState(options = defaultOptions()))
    val state: StateFlow<HomeState> = _state.asStateFlow()

    private var fetchJob: Job? = null
    private var lastClipboard: String? = null
    private val dismissedSuggestions = mutableSetOf<String>()

    private fun defaultOptions(): MediaOptions {
        val s = settings.current
        return MediaOptions(
            format = s.defaultFormat.takeIf { it != OutputFormat.GIF } ?: OutputFormat.MP4,
            maxHeight = s.defaultMaxHeight,
            audioFormat = s.defaultAudioFormat,
            mp3Bitrate = s.mp3Bitrate,
            embedThumbnail = s.embedThumbnail,
            embedMetadata = s.embedMetadata,
            maxCompatibility = s.maxCompatibility,
            removeSponsors = s.removeSponsors,
            processing = s.processing,
        )
    }

    // ------------------------------------------------------------------ input

    fun onInputChange(text: String) {
        val detection = LinkDetector.detect(text)
        val prevLink = _state.value.link
        val link = (detection as? DetectionResult.Success)?.link
        _state.update {
            // once the copied link is in the field, there's nothing left to suggest
            val used = link != null && it.clipboardSuggestion?.canonicalUrl == link.canonicalUrl
            it.copy(input = text, detection = detection, clipboardSuggestion = if (used) null else it.clipboardSuggestion)
        }
        if (link == null) {
            fetchJob?.cancel()
            _state.update { it.copy(preview = Preview.None) }
        } else if (link.canonicalUrl != prevLink?.canonicalUrl || _state.value.preview is Preview.None) {
            fetch(link, debounceMs = 250)
        }
    }

    fun paste(text: String) = onInputChange(text.trim())

    fun clear() {
        fetchJob?.cancel()
        _state.value = HomeState(options = defaultOptions(), clipboardSuggestion = _state.value.clipboardSuggestion)
    }

    fun retryPreview() {
        _state.value.link?.let { fetch(it, 0) }
    }

    /** Called when the window gains focus. Never starts a download on its own. */
    fun onClipboard(text: String?) {
        if (!settings.current.clipboardDetection) return
        val t = text?.trim()?.takeIf { it.length in 8..2000 } ?: return
        if (t == lastClipboard) return
        lastClipboard = t
        val link = (LinkDetector.detect(t) as? DetectionResult.Success)?.link ?: return
        if (link.canonicalUrl in dismissedSuggestions || link.canonicalUrl == _state.value.link?.canonicalUrl) return
        _state.update { it.copy(clipboardSuggestion = link) }
    }

    fun useSuggestion() {
        val s = _state.value.clipboardSuggestion ?: return
        _state.update { it.copy(clipboardSuggestion = null) }
        dismissedSuggestions += s.canonicalUrl
        onInputChange(s.canonicalUrl)
    }

    fun dismissSuggestion() {
        _state.value.clipboardSuggestion?.let { dismissedSuggestions += it.canonicalUrl }
        _state.update { it.copy(clipboardSuggestion = null) }
    }

    private fun fetch(link: DetectedLink, debounceMs: Long) {
        fetchJob?.cancel()
        _state.update {
            it.copy(
                preview = Preview.Loading(link), options = defaultOptions(), selectedPhotos = emptySet(), selectedItems = emptySet(),
                playlistSelection = null, showMore = false,
            )
        }
        fetchJob = scope.launch {
            delay(debounceMs)
            val preview = try {
                when {
                    link.platform == Platform.X -> Preview.Post(link, x.fetchPost(link))
                    prefersGallery(link) && gallery.isAvailable -> galleryOr(link) { mediaPreview(link) }
                    else -> mediaPreview(link)
                }
            } catch (e: UserFacingException) {
                // photo-only posts: yt-dlp finds no video, gallery-dl can still get the pictures
                if (e.error.kind == ErrorKind.NO_VIDEO && gallery.isAvailable) galleryOr(link) { Preview.Failed(link, e.error) }
                else Preview.Failed(link, e.error)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Preview.Failed(link, UserError(ErrorKind.UNKNOWN, "Couldn't load this link.", e.toString()))
            }
            if (_state.value.link?.canonicalUrl != link.canonicalUrl) return@launch
            _state.update { s -> applyDefaultsFor(s.copy(preview = preview)) }
        }
    }

    /** Instagram posts (photos/carousels) and TikTok slideshows are gallery-dl's job. */
    private fun prefersGallery(link: DetectedLink) =
        (link.platform == Platform.INSTAGRAM && link.kind == LinkKind.Post) || link.kind == LinkKind.Slideshow

    private suspend fun mediaPreview(link: DetectedLink): Preview {
        val info = ytDlp.fetchInfo(link)
        // A TikTok short link can turn out to be a slideshow: show its photos instead of just the sound.
        if (link.platform == Platform.TIKTOK && !info.hasVideo && gallery.isAvailable) {
            val url = info.webpageUrl ?: link.canonicalUrl
            return runCatching { Preview.Gallery(link, url, gallery.list(link, url)) }.getOrElse { Preview.Media(link, info) }
        }
        return Preview.Media(link, info)
    }

    private suspend fun galleryOr(link: DetectedLink, fallback: suspend () -> Preview): Preview = try {
        Preview.Gallery(link, link.canonicalUrl, gallery.list(link))
    } catch (e: UserFacingException) {
        if (link.platform == Platform.INSTAGRAM && e.error.kind != ErrorKind.NEEDS_ACCOUNT) runCatching { fallback() }.getOrElse { Preview.Failed(link, e.error) }
        else Preview.Failed(link, e.error)
    }

    /** Picks sensible defaults once metadata arrives (PLAN §4.2). */
    private fun applyDefaultsFor(s: HomeState): HomeState = when (val p = s.preview) {
        is Preview.Gallery -> s.copy(selectedItems = p.info.items.map { it.index }.toSet())
        is Preview.Post -> {
            val mode = when (p.post.kind) {
                XPostKind.VIDEO, XPostKind.GIF -> XMode.VIDEO
                XPostKind.IMAGES -> XMode.IMAGES
                XPostKind.TEXT -> XMode.CARD
                XPostKind.MIXED -> if (p.post.videos.isNotEmpty()) XMode.VIDEO else XMode.IMAGES
            }
            val fmt = if (p.post.kind == XPostKind.GIF) OutputFormat.GIF else s.options.format.takeIf { it != OutputFormat.GIF } ?: OutputFormat.MP4
            s.copy(xMode = mode, selectedPhotos = p.post.photos.indices.toSet(), options = s.options.copy(format = fmt))
        }
        is Preview.Media -> {
            val heights = p.info.availableHeights
            val wanted = s.options.maxHeight
            // keep "best" or the closest available height not above the default cap
            val height = if (wanted == null || heights.isEmpty()) wanted else heights.firstOrNull { it <= wanted } ?: heights.last()
            val isPlaylist = p.info.playlist != null
            val isLive = p.info.isLive
            s.copy(
                options = s.options.copy(
                    maxHeight = height,
                    playlist = isPlaylist,
                    liveRecording = isLive,
                    clip = null,
                    format = if (!p.info.hasVideo) OutputFormat.AUDIO else s.options.format,
                ),
            )
        }
        else -> s
    }

    // ------------------------------------------------------------------ options

    fun updateOptions(transform: (MediaOptions) -> MediaOptions) = _state.update { s ->
        val next = transform(s.options)
        // a clip no longer applies when switching to a whole playlist
        s.copy(options = if (next.playlist && s.options.clip != null) next.copy(clip = null) else next)
    }

    fun setFormat(f: OutputFormat) = updateOptions { it.copy(format = f, clip = if (f == OutputFormat.GIF) null else it.clip) }
    fun setHeight(h: Int?) = updateOptions { it.copy(maxHeight = h) }
    fun setAudioFormat(a: AudioFormat) = updateOptions { it.copy(audioFormat = a) }
    fun setBitrate(b: Int) = updateOptions { it.copy(mp3Bitrate = b) }
    fun setClip(c: ClipRange?) = updateOptions { it.copy(clip = c) }
    fun setPreciseCuts(v: Boolean) = updateOptions { it.copy(preciseCuts = v) }
    fun setWholePlaylist(v: Boolean) = updateOptions { it.copy(playlist = v) }
    fun setProcessing(p: Processing) = updateOptions { it.copy(processing = p) }
    fun setXMode(m: XMode) = _state.update { it.copy(xMode = m) }
    fun toggleMore() = _state.update { it.copy(showMore = !it.showMore) }

    fun togglePhoto(i: Int) = _state.update {
        it.copy(selectedPhotos = if (i in it.selectedPhotos) it.selectedPhotos - i else it.selectedPhotos + i)
    }

    fun selectAllPhotos(all: Boolean) = _state.update { s ->
        val post = (s.preview as? Preview.Post)?.post
        s.copy(selectedPhotos = if (all && post != null) post.photos.indices.toSet() else emptySet())
    }

    fun togglePlaylistItem(index: Int) = _state.update { s ->
        val entries = (s.preview as? Preview.Media)?.info?.playlist?.entries ?: return@update s
        val all = entries.map { it.index }.toSet()
        val current = s.playlistSelection ?: all
        val next = if (index in current) current - index else current + index
        s.copy(playlistSelection = if (next == all) null else next)
    }

    fun toggleItem(index: Int) = _state.update {
        it.copy(selectedItems = if (index in it.selectedItems) it.selectedItems - index else it.selectedItems + index)
    }

    fun selectAllItems(all: Boolean) = _state.update { s ->
        val items = (s.preview as? Preview.Gallery)?.info?.items ?: return@update s
        s.copy(selectedItems = if (all) items.map { it.index }.toSet() else emptySet())
    }

    fun selectAllPlaylist(all: Boolean) = _state.update { it.copy(playlistSelection = if (all) null else emptySet()) }

    // ------------------------------------------------------------------ download

    /**
     * Queues the download. Returns a short description for the toast, or null if nothing was queued.
     * X post cards are handled by the UI (card editor), not here.
     */
    fun download(destination: Path): String? {
        val s = _state.value
        if (!s.canDownload) return null
        val request: DownloadRequest = when (val p = s.preview) {
            is Preview.Media -> {
                val playlist = p.info.playlist
                val items = if (playlist != null && s.options.playlist) s.playlistSelection?.sorted() else null
                if (items != null && items.isEmpty()) return null
                DownloadRequest.YtDlp(
                    link = p.link,
                    title = if (s.options.playlist && playlist != null) playlist.title else p.info.title,
                    thumbnail = p.info.thumbnail,
                    options = s.options.copy(playlistItems = items),
                    playlistTitle = playlist?.title?.takeIf { s.options.playlist },
                )
            }
            is Preview.Gallery -> {
                val all = p.info.items.map { it.index }
                val chosen = s.selectedItems.sorted()
                DownloadRequest.Gallery(
                    link = p.link,
                    url = p.url,
                    title = p.info.title,
                    thumbnail = p.info.items.firstOrNull { it.index in s.selectedItems }?.let { it.thumbnail ?: it.url.takeIf { _ -> it.type == GalleryItemType.PHOTO } },
                    indices = chosen.takeIf { it.size != all.size },
                    itemCount = all.size,
                    processing = s.options.processing.let { o ->
                        if (p.info.videos.any { it.index in s.selectedItems }) o else o.copy(shrink = ShrinkLevel.OFF)
                    },
                )
            }
            is Preview.Post -> when (s.xMode) {
                XMode.IMAGES -> DownloadRequest.XImages(p.post, s.selectedPhotos.sorted().map { p.post.photos[it] }, s.options.processing.copy(shrink = ShrinkLevel.OFF))
                XMode.VIDEO -> DownloadRequest.YtDlp(
                    link = p.link,
                    title = "@${p.post.authorHandle} · " + p.post.displayText.lineSequence().firstOrNull().orEmpty().take(80).ifBlank { "video" },
                    thumbnail = (p.post.videos + p.post.gifs).firstOrNull()?.thumbnailUrl,
                    options = s.options.copy(embedThumbnail = false),
                )
                XMode.CARD -> return null
            }
            else -> return null
        }
        _state.update { it.copy(starting = true) }
        downloads.enqueue(request, destination)
        scope.launch {
            delay(400) // brief spinner so the click visibly registers
            _state.update { it.copy(starting = false) }
        }
        return request.title
    }
}
