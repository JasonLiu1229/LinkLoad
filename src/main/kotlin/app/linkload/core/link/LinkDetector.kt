package app.linkload.core.link

import app.linkload.core.model.DetectedLink
import app.linkload.core.model.LinkKind
import app.linkload.core.model.Platform
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

sealed interface DetectionResult {
    data object Empty : DetectionResult
    data class Success(val link: DetectedLink) : DetectionResult
    data class Failure(val message: String) : DetectionResult
}

/**
 * Turns pasted text into a [DetectedLink]. Pure and offline: no network, no IO.
 */
object LinkDetector {

    const val UNSUPPORTED_MESSAGE = "That link isn't from YouTube, X or Twitch."
    private const val NOT_A_LINK_MESSAGE = "This doesn't look like a YouTube, X or Twitch link."

    private val YT_ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val YT_LIST = Regex("^[A-Za-z0-9_-]{10,}$")
    private val X_STATUS_ID = Regex("^\\d{1,25}$")
    private val X_HANDLE = Regex("^[A-Za-z0-9_]{1,15}$")
    private val TWITCH_CHANNEL = Regex("^[A-Za-z0-9_]{3,25}$")
    private val TWITCH_CLIP_SLUG = Regex("^[A-Za-z0-9_-]{3,120}$")
    private val TWITCH_VOD_ID = Regex("^\\d{4,15}$")
    private val TIME_HMS = Regex("^(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s?)?$")

    private val YOUTUBE_HOSTS = setOf("youtube.com", "music.youtube.com", "youtu.be", "youtube-nocookie.com")
    private val X_HOSTS = setOf(
        "x.com", "twitter.com", "fxtwitter.com", "vxtwitter.com", "fixupx.com", "fixvx.com",
        "twittpr.com", "fxtwitter.net",
    )
    private val TWITCH_HOSTS = setOf("twitch.tv", "clips.twitch.tv")

    /** Twitch first-level paths that are not channels. */
    private val TWITCH_RESERVED = setOf(
        "directory", "settings", "videos", "p", "downloads", "jobs", "search", "subscriptions",
        "inventory", "wallet", "friends", "messages", "login", "signup", "turbo", "prime",
        "store", "drops", "privacy", "legal", "following", "broadcast", "dashboard", "moderator",
    )

    fun detect(input: String): DetectionResult {
        val raw = extractCandidate(input) ?: return if (input.isBlank()) DetectionResult.Empty
        else DetectionResult.Failure(NOT_A_LINK_MESSAGE)

        val uri = parse(raw) ?: return DetectionResult.Failure(NOT_A_LINK_MESSAGE)
        val host = normalizeHost(uri.host ?: return DetectionResult.Failure(NOT_A_LINK_MESSAGE))
        val segments = (uri.rawPath ?: "").split('/').filter { it.isNotEmpty() }.map { decode(it) }
        val query = parseQuery(uri.rawQuery)

        val link = when {
            host in YOUTUBE_HOSTS -> detectYouTube(host, segments, query)
            host in X_HOSTS -> detectX(segments)
            host in TWITCH_HOSTS -> detectTwitch(host, segments)
            else -> return DetectionResult.Failure(UNSUPPORTED_MESSAGE)
        }
        return if (link != null) DetectionResult.Success(link)
        else DetectionResult.Failure(unsupportedPageMessage(host))
    }

    private fun unsupportedPageMessage(host: String): String = when (host) {
        in YOUTUBE_HOSTS -> "That YouTube page isn't a video, Short or playlist."
        in X_HOSTS -> "That X link isn't a post. Open the post and copy its link."
        else -> "That Twitch page isn't a VOD, clip or channel."
    }

    // ---------------------------------------------------------------- parsing helpers

    /** Picks the first URL-looking token from free text (drag-and-drop often carries extra text). */
    internal fun extractCandidate(input: String): String? {
        val tokens = input.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            .map { it.trimStart('(', '[', '<', '"', '\'') }
        if (tokens.isEmpty()) return null
        val withScheme = tokens.firstOrNull { it.startsWith("http://", true) || it.startsWith("https://", true) }
        if (withScheme != null) return withScheme.trimEnd(')', ']', '>', '"', '\'', ',', '.')
        val hostLike = tokens.firstOrNull { token ->
            val host = token.substringBefore('/').substringBefore('?').lowercase()
            host.contains('.') && host.matches(Regex("^[a-z0-9.-]+$"))
        } ?: return null
        return "https://" + hostLike.trimEnd(')', ']', '>', '"', '\'', ',', '.')
    }

    private fun parse(raw: String): URI? = try {
        // Be lenient with characters browsers allow but URI rejects.
        val cleaned = raw.replace(" ", "%20").replace("|", "%7C").replace("^", "%5E")
        URI(cleaned).takeIf { it.scheme.equals("http", true) || it.scheme.equals("https", true) }
    } catch (_: Exception) {
        null
    }

    private fun normalizeHost(host: String): String {
        var h = host.lowercase().trimEnd('.')
        for (prefix in listOf("www.", "m.", "mobile.")) {
            if (h.startsWith(prefix)) h = h.removePrefix(prefix)
        }
        // m.twitch.tv / www.youtube.com, but keep music.youtube.com and clips.twitch.tv
        return h
    }

    private fun decode(s: String): String = try {
        URLDecoder.decode(s, StandardCharsets.UTF_8)
    } catch (_: Exception) {
        s
    }

    internal fun parseQuery(raw: String?): Map<String, String> {
        if (raw.isNullOrEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (part in raw.split('&')) {
            if (part.isEmpty()) continue
            val key = decode(part.substringBefore('='))
            val value = if ('=' in part) decode(part.substringAfter('=')) else ""
            if (key !in out) out[key] = value
        }
        return out
    }

    /** Parses YouTube `t` / `start` values: "90", "90s", "1m30s", "1h2m3s". */
    internal fun parseStartTime(value: String?): Int? {
        if (value.isNullOrBlank()) return null
        val v = value.trim().lowercase()
        v.toIntOrNull()?.let { return it.takeIf { s -> s > 0 } }
        val m = TIME_HMS.matchEntire(v) ?: return null
        val h = m.groupValues[1].toIntOrNull() ?: 0
        val min = m.groupValues[2].toIntOrNull() ?: 0
        val s = m.groupValues[3].toIntOrNull() ?: 0
        val total = h * 3600 + min * 60 + s
        return total.takeIf { it > 0 }
    }

    // ---------------------------------------------------------------- YouTube

    private fun detectYouTube(host: String, seg: List<String>, q: Map<String, String>): DetectedLink? {
        val start = parseStartTime(q["t"] ?: q["start"])
        val list = q["list"]?.takeIf { YT_LIST.matches(it) }

        fun video(id: String, kind: LinkKind = LinkKind.Video): DetectedLink? {
            if (!YT_ID.matches(id)) return null
            val finalKind = if (kind == LinkKind.Video && list != null) LinkKind.VideoInPlaylist(list) else kind
            val url = buildString {
                when (kind) {
                    LinkKind.Short -> append("https://www.youtube.com/shorts/").append(id)
                    LinkKind.YouTubeLive -> append("https://www.youtube.com/live/").append(id)
                    else -> {
                        append("https://www.youtube.com/watch?v=").append(id)
                        if (start != null) append("&t=").append(start).append('s')
                    }
                }
            }
            return DetectedLink(Platform.YOUTUBE, finalKind, url, id, startSeconds = start)
        }

        if (host == "youtu.be") {
            val id = seg.firstOrNull() ?: return null
            return video(id)
        }
        val first = seg.firstOrNull()?.lowercase()
        return when (first) {
            null -> null
            "watch" -> q["v"]?.let { video(it) }
            "shorts" -> seg.getOrNull(1)?.let { video(it, LinkKind.Short) }
            "live" -> seg.getOrNull(1)?.let { video(it, LinkKind.YouTubeLive) }
            "embed", "v", "e" -> seg.getOrNull(1)?.let { video(it) }
            "playlist" -> list?.let {
                DetectedLink(Platform.YOUTUBE, LinkKind.Playlist, "https://www.youtube.com/playlist?list=$it", it)
            }
            else -> null
        }
    }

    // ---------------------------------------------------------------- X / Twitter

    private fun detectX(seg: List<String>): DetectedLink? {
        // /{user}/status/{id}[/photo/1|/video/1]  or  /i/web/status/{id}  or  /i/status/{id}
        val statusIdx = seg.indexOfFirst { it.equals("status", true) || it.equals("statuses", true) }
        if (statusIdx < 0) return null
        val id = seg.getOrNull(statusIdx + 1)?.takeIf { X_STATUS_ID.matches(it) } ?: return null
        val user = seg.getOrNull(statusIdx - 1)
            ?.takeIf { statusIdx == 1 && X_HANDLE.matches(it) && !it.equals("i", true) }
        val url = "https://x.com/${user ?: "i"}/status/$id"
        return DetectedLink(Platform.X, LinkKind.Post, url, id, owner = user)
    }

    // ---------------------------------------------------------------- Twitch

    private fun detectTwitch(host: String, seg: List<String>): DetectedLink? {
        if (host == "clips.twitch.tv") {
            val slug = seg.firstOrNull()?.takeIf { TWITCH_CLIP_SLUG.matches(it) && it != "embed" } ?: return null
            return DetectedLink(Platform.TWITCH, LinkKind.Clip, "https://clips.twitch.tv/$slug", slug)
        }
        val first = seg.firstOrNull() ?: return null
        if (first.equals("videos", true)) {
            val id = seg.getOrNull(1)?.removePrefix("v")?.takeIf { TWITCH_VOD_ID.matches(it) } ?: return null
            return DetectedLink(Platform.TWITCH, LinkKind.Vod, "https://www.twitch.tv/videos/$id", id)
        }
        if (first.lowercase() in TWITCH_RESERVED || !TWITCH_CHANNEL.matches(first)) return null
        val channel = first.lowercase()
        return when (seg.getOrNull(1)?.lowercase()) {
            null -> DetectedLink(Platform.TWITCH, LinkKind.TwitchLive, "https://www.twitch.tv/$channel", channel, owner = channel)
            "clip" -> seg.getOrNull(2)?.takeIf { TWITCH_CLIP_SLUG.matches(it) }?.let { slug ->
                DetectedLink(Platform.TWITCH, LinkKind.Clip, "https://clips.twitch.tv/$slug", slug, owner = channel)
            }
            "video", "v" -> seg.getOrNull(2)?.takeIf { TWITCH_VOD_ID.matches(it) }?.let { id ->
                DetectedLink(Platform.TWITCH, LinkKind.Vod, "https://www.twitch.tv/videos/$id", id, owner = channel)
            }
            else -> null
        }
    }
}
