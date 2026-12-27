package app.linkload.core.ytdlp

import app.linkload.core.model.ErrorKind
import app.linkload.core.model.UserError

/** Maps raw yt-dlp / network error text to friendly copy (PLAN §10). Pure. */
object ErrorMapper {

    fun fromYtDlp(errorLines: List<String>, fullLog: List<String> = errorLines): UserError {
        val text = errorLines.joinToString("\n").ifBlank { fullLog.takeLast(20).joinToString("\n") }
        val lower = text.lowercase()
        val kind = when {
            "cookie database" in lower || "failed to decrypt with dpapi" in lower || "could not find firefox cookies" in lower ||
                "could not find chrome cookies" in lower || "cookies from browser" in lower && "error" in lower ->
                ErrorKind.COOKIES
            "impersonat" in lower -> ErrorKind.ENGINE_OUTDATED
            "no video formats found" in lower || "there is no video in this post" in lower ||
                "this post does not contain" in lower ->
                ErrorKind.NO_VIDEO
            "confirm you're not a bot" in lower || "confirm you’re not a bot" in lower ||
                "http error 429" in lower || "too many requests" in lower || "http error 403" in lower ->
                ErrorKind.RATE_LIMITED
            "confirm your age" in lower || "age-restricted" in lower || "age restricted" in lower ||
                "members-only" in lower || "members only" in lower || "join this channel" in lower ||
                "subscriber-only" in lower || "subscriber only" in lower || "requires authentication" in lower ||
                "login required" in lower || "use --cookies" in lower ->
                ErrorKind.NEEDS_ACCOUNT
            "available in your country" in lower || "blocked it in your country" in lower ||
                "geo restriction" in lower || "geo-restricted" in lower || "not available from your location" in lower ->
                ErrorKind.GEO_BLOCKED
            "live event will begin" in lower || "premieres in" in lower || "is offline" in lower ||
                "this live event" in lower || "the channel is not currently live" in lower ->
                ErrorKind.LIVE_NOT_STARTED
            "private video" in lower || "video unavailable" in lower || "has been removed" in lower ||
                "does not exist" in lower || "http error 404" in lower || "no longer available" in lower ||
                "account associated with this video has been terminated" in lower || "this tweet is unavailable" in lower ->
                ErrorKind.PRIVATE_OR_REMOVED
            "no space left" in lower || "errno 28" in lower || "permission denied" in lower ||
                "errno 13" in lower || "access is denied" in lower || "read-only file system" in lower ->
                ErrorKind.DISK
            "unable to download webpage" in lower || "getaddrinfo" in lower || "failed to resolve" in lower ||
                "timed out" in lower || "network is unreachable" in lower || "connection refused" in lower ||
                "name or service not known" in lower || "temporary failure in name resolution" in lower ->
                ErrorKind.NETWORK
            "unsupported url" in lower -> ErrorKind.UNSUPPORTED_LINK
            else -> ErrorKind.UNKNOWN
        }
        val details = fullLog.takeLast(200).joinToString("\n")
        return UserError(kind, messageFor(kind, text), details)
    }

    fun messageFor(kind: ErrorKind, raw: String = ""): String = when (kind) {
        ErrorKind.UNSUPPORTED_LINK -> "That link isn't from YouTube, X, Twitch, Instagram or TikTok."
        ErrorKind.PRIVATE_OR_REMOVED -> "This video is private or was removed."
        ErrorKind.NEEDS_ACCOUNT -> "This needs you to be signed in. Pick your browser under Settings → Sign-in (Firefox works best), then retry."
        ErrorKind.GEO_BLOCKED -> "This video isn't available in your region."
        ErrorKind.RATE_LIMITED ->
            if ("http error 403" in raw.lowercase()) "The site refused this download. Try again in a few minutes, or update the engine in Settings."
            else "The site is slowing us down. Try again in a few minutes, or update the engine in Settings."
        ErrorKind.LIVE_NOT_STARTED -> "This stream isn't live right now."
        ErrorKind.DISK -> "Couldn't save to this folder. Pick another location."
        ErrorKind.TOOLS_MISSING -> "Download engine missing."
        ErrorKind.NETWORK -> "Couldn't reach the site. Check your internet connection."
        ErrorKind.NO_VIDEO -> "This post only has photos, and the photo downloader (gallery-dl) isn't available. Use Repair in Settings."
        ErrorKind.COOKIES -> "Couldn't read your browser's sign-in. Close that browser and retry, or switch to Firefox in Settings → Sign-in."
        ErrorKind.ENGINE_OUTDATED -> "The download engine needs an update for this site. Update it in Settings."
        ErrorKind.UNKNOWN -> raw.lineSequence().firstOrNull { it.isNotBlank() }
            ?.removePrefix("ERROR:")?.trim()
            ?.replace(Regex("^\\[[^]]+] [^:]+: "), "")
            ?.take(200)
            ?.let { "Something went wrong: $it" }
            ?: "Something went wrong."
    }
}
