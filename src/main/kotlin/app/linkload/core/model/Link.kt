package app.linkload.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class Platform(val displayName: String) {
    YOUTUBE("YouTube"),
    X("X"),
    TWITCH("Twitch"),
    INSTAGRAM("Instagram"),
    TIKTOK("TikTok"),
}

/** What a link points to. Refined for X posts once metadata is known (see [XPost.kind]). */
sealed interface LinkKind {
    data object Video : LinkKind
    data object Short : LinkKind
    /** YouTube `/live/{id}`: may be a running stream or a finished VOD. */
    data object YouTubeLive : LinkKind
    data object Playlist : LinkKind
    data class VideoInPlaylist(val playlistId: String) : LinkKind
    data object Post : LinkKind
    data object Vod : LinkKind
    data object Clip : LinkKind
    data object TwitchLive : LinkKind
    /** Instagram Reel. */
    data object Reel : LinkKind
    /** Instagram Story (needs sign-in). */
    data object Story : LinkKind
    /** TikTok photo slideshow (only its sound can be downloaded). */
    data object Slideshow : LinkKind
    /** Shortened link (vm.tiktok.com/…) — resolved by the engine. */
    data object ShortLink : LinkKind

    val label: String
        get() = when (this) {
            Video -> "Video"
            Short -> "Short"
            YouTubeLive -> "Live"
            Playlist -> "Playlist"
            is VideoInPlaylist -> "Video in playlist"
            Post -> "Post"
            Vod -> "VOD"
            Clip -> "Clip"
            TwitchLive -> "Live channel"
            Reel -> "Reel"
            Story -> "Story"
            Slideshow -> "Photo slideshow"
            ShortLink -> "Video"
        }
}

data class DetectedLink(
    val platform: Platform,
    val kind: LinkKind,
    val canonicalUrl: String,
    val id: String,
    /** Start time in seconds (YouTube `t=`), kept from the original link. */
    val startSeconds: Int? = null,
    /** Author handle for X posts or channel for Twitch, when present in the URL. */
    val owner: String? = null,
)
