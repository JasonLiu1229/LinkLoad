package app.linkload.core.storage

import app.linkload.core.model.AudioFormat
import app.linkload.core.model.OutputFormat
import app.linkload.core.model.Platform
import app.linkload.core.model.Processing
import app.linkload.core.platform.AppDirs
import app.linkload.core.ytdlp.YtDlpCommandBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Serializable
enum class LibraryView { GRID, LIST }

@Serializable
data class WindowPlacement(val x: Int? = null, val y: Int? = null, val width: Int = 1200, val height: Int = 780, val maximized: Boolean = false)

@Serializable
data class Settings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val downloadDir: String? = null,
    val askWhereToSave: Boolean = false,
    val defaultFormat: OutputFormat = OutputFormat.MP4,
    /** Null = best available. */
    val defaultMaxHeight: Int? = 1080,
    val defaultAudioFormat: AudioFormat = AudioFormat.MP3,
    val mp3Bitrate: Int = 320,
    val embedThumbnail: Boolean = true,
    val embedMetadata: Boolean = true,
    val maxCompatibility: Boolean = false,
    /** Parallel video/audio downloads (heavy: bandwidth, ffmpeg). */
    val maxParallel: Int = 2,
    /** Parallel photo downloads (light, so more at once). */
    val maxParallelPhotos: Int = 6,
    /** YouTube: cut sponsor, self-promo and "subscribe" segments using SponsorBlock. */
    val removeSponsors: Boolean = true,
    /** Default for new downloads: shrinking and Incognito. */
    val processing: Processing = Processing(),
    /** Google Drive: OAuth "Desktop app" client from the user's Google Cloud project. */
    val driveClientId: String = "",
    val driveClientSecret: String = "",
    /** Upload every finished download to Google Drive. */
    val driveAutoUpload: Boolean = false,
    val driveFolder: String = "LinkLoad",
    val autoCheckAppUpdates: Boolean = true,
    val filenameTemplate: String = YtDlpCommandBuilder.DEFAULT_TEMPLATE,
    val useSystemBinaries: Boolean = false,
    val autoUpdateEngine: Boolean = true,
    val lastEngineUpdateCheck: Long = 0,
    val acceptedNotice: Boolean = false,
    val clipboardDetection: Boolean = true,
    /** The "Recent" row on Home. */
    val showRecent: Boolean = true,
    val libraryView: LibraryView = LibraryView.GRID,
    val window: WindowPlacement = WindowPlacement(),
)

internal val storageJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = true
    coerceInputValues = true
}

/** Writes via a temp file + atomic move so a crash can't leave half a file behind. */
internal fun atomicWrite(target: Path, text: String) {
    Files.createDirectories(target.parent)
    val tmp = target.resolveSibling(target.fileName.toString() + ".tmp")
    Files.writeString(tmp, text)
    try {
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } catch (_: Exception) {
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
    }
}

@OptIn(FlowPreview::class)
class SettingsRepo(private val file: Path = AppDirs.data.resolve("settings.json")) {
    private val log = LoggerFactory.getLogger(SettingsRepo::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<Settings> = _settings.asStateFlow()
    val current: Settings get() = _settings.value

    init {
        // Persist changes, coalescing rapid edits (e.g. window resizing).
        _settings.drop(1).debounce(400).onEach { save(it) }.launchIn(scope)
    }

    fun update(transform: (Settings) -> Settings) = _settings.update(transform)

    /** Writes immediately (used on app exit). */
    fun flush() = save(_settings.value)

    private fun load(): Settings = try {
        if (Files.exists(file)) storageJson.decodeFromString<Settings>(Files.readString(file)) else Settings()
    } catch (e: Exception) {
        log.warn("settings unreadable, using defaults", e)
        Settings()
    }

    private fun save(s: Settings) {
        runCatching { atomicWrite(file, storageJson.encodeToString(s)) }
            .onFailure { log.error("couldn't save settings", it) }
    }

    fun downloadDir(): Path = current.downloadDir?.let { Path.of(it) } ?: AppDirs.defaultDownloads
}

@Serializable
data class HistoryEntry(
    val id: String,
    val title: String,
    val platform: Platform,
    val sourceUrl: String,
    val thumbnail: String? = null,
    val files: List<String>,
    /** Short label: "MP4 · 1080p", "MP3", "Images", "Post card", "Clip 0:12–0:40"… */
    val formatLabel: String,
    val sizeBytes: Long = 0,
    val completedAt: Long = System.currentTimeMillis(),
)

class HistoryRepo(private val file: Path = AppDirs.data.resolve("history.json")) {
    private val log = LoggerFactory.getLogger(HistoryRepo::class.java)
    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<List<HistoryEntry>> = _entries.asStateFlow()

    fun add(entry: HistoryEntry) {
        _entries.update { listOf(entry) + it.filterNot { e -> e.id == entry.id } }
        persist()
    }

    fun remove(ids: Set<String>) {
        _entries.update { list -> list.filterNot { it.id in ids } }
        persist()
    }

    /** Drops files that were deleted from an entry; removes entries with no files left. */
    fun removeFiles(paths: Set<String>) {
        _entries.update { list ->
            list.mapNotNull { e ->
                val left = e.files.filterNot { it in paths }
                if (left.isEmpty()) null else e.copy(files = left)
            }
        }
        persist()
    }

    fun clear() {
        _entries.value = emptyList()
        persist()
    }

    private fun load(): List<HistoryEntry> = try {
        if (Files.exists(file)) storageJson.decodeFromString<List<HistoryEntry>>(Files.readString(file)) else emptyList()
    } catch (e: Exception) {
        log.warn("history unreadable, starting fresh", e)
        emptyList()
    }

    @Synchronized
    private fun persist() {
        runCatching { atomicWrite(file, storageJson.encodeToString(_entries.value)) }
            .onFailure { log.error("couldn't save history", it) }
    }
}
