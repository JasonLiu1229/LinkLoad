package app.linkload.core.link

import app.linkload.core.model.LinkKind
import app.linkload.core.model.Platform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkDetectorTest {

    private fun ok(input: String) = assertIs<DetectionResult.Success>(LinkDetector.detect(input), "expected success for: $input").link
    private fun fail(input: String) = assertIs<DetectionResult.Failure>(LinkDetector.detect(input), "expected failure for: $input")

    // ------------------------------------------------------------ YouTube

    @Test fun youtubeWatch() {
        val l = ok("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        assertEquals(Platform.YOUTUBE, l.platform)
        assertEquals(LinkKind.Video, l.kind)
        assertEquals("dQw4w9WgXcQ", l.id)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", l.canonicalUrl)
    }

    @Test fun youtubeWithoutScheme() = assertEquals("dQw4w9WgXcQ", ok("youtube.com/watch?v=dQw4w9WgXcQ").id)
    @Test fun youtubeWithoutSchemeWww() = assertEquals("dQw4w9WgXcQ", ok("www.youtube.com/watch?v=dQw4w9WgXcQ").id)
    @Test fun youtubeHttp() = assertEquals("dQw4w9WgXcQ", ok("http://youtube.com/watch?v=dQw4w9WgXcQ").id)
    @Test fun youtubeMobile() = assertEquals("dQw4w9WgXcQ", ok("https://m.youtube.com/watch?v=dQw4w9WgXcQ&feature=share").id)
    @Test fun youtubeUppercaseHost() = assertEquals("dQw4w9WgXcQ", ok("HTTPS://WWW.YOUTUBE.COM/watch?v=dQw4w9WgXcQ").id)

    @Test fun youtuBeShortLinkStripsSi() {
        val l = ok("https://youtu.be/dQw4w9WgXcQ?si=AbCdEfGhIjKlMnOp")
        assertEquals(LinkKind.Video, l.kind)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", l.canonicalUrl)
    }

    @Test fun youtuBeKeepsStartTime() {
        val l = ok("https://youtu.be/dQw4w9WgXcQ?t=42")
        assertEquals(42, l.startSeconds)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s", l.canonicalUrl)
    }

    @Test fun startTimeHms() = assertEquals(3723, ok("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=1h2m3s").startSeconds)
    @Test fun startTimeWithS() = assertEquals(90, ok("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=90s").startSeconds)

    @Test fun utmParamsDropped() =
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            ok("https://www.youtube.com/watch?v=dQw4w9WgXcQ&utm_source=x&utm_medium=y").canonicalUrl)

    @Test fun youtubeShorts() {
        val l = ok("https://www.youtube.com/shorts/aBcDeFgHiJk")
        assertEquals(LinkKind.Short, l.kind)
        assertEquals("https://www.youtube.com/shorts/aBcDeFgHiJk", l.canonicalUrl)
    }

    @Test fun youtubeShortsWithFeature() = assertEquals(LinkKind.Short, ok("youtube.com/shorts/aBcDeFgHiJk?feature=share").kind)

    @Test fun youtubeLive() = assertEquals(LinkKind.YouTubeLive, ok("https://www.youtube.com/live/aBcDeFgHiJk?si=zz").kind)

    @Test fun youtubePlaylist() {
        val l = ok("https://www.youtube.com/playlist?list=PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG")
        assertEquals(LinkKind.Playlist, l.kind)
        assertEquals("PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG", l.id)
    }

    @Test fun youtubeVideoInPlaylist() {
        val l = ok("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG&index=3")
        val k = assertIs<LinkKind.VideoInPlaylist>(l.kind)
        assertEquals("PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG", k.playlistId)
        assertEquals("dQw4w9WgXcQ", l.id)
    }

    @Test fun youtubeMusic() {
        val l = ok("https://music.youtube.com/watch?v=dQw4w9WgXcQ&feature=share")
        assertEquals(Platform.YOUTUBE, l.platform)
        assertEquals(LinkKind.Video, l.kind)
    }

    @Test fun youtubeEmbed() = assertEquals("dQw4w9WgXcQ", ok("https://www.youtube.com/embed/dQw4w9WgXcQ").id)
    @Test fun youtubeNoCookie() = assertEquals("dQw4w9WgXcQ", ok("https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ").id)

    @Test fun youtubeChannelUnsupported() {
        val f = fail("https://www.youtube.com/@SomeChannel")
        assertTrue(f.message.contains("YouTube"))
    }

    @Test fun youtubeBadId() { fail("https://www.youtube.com/watch?v=short") }
    @Test fun youtubeHomeUnsupported() { fail("https://www.youtube.com/") }

    @Test fun linkInsideText() = assertEquals("dQw4w9WgXcQ", ok("check this out https://youtu.be/dQw4w9WgXcQ lol").id)
    @Test fun linkWithTrailingPunctuation() = assertEquals("dQw4w9WgXcQ", ok("(https://youtu.be/dQw4w9WgXcQ).").id)
    @Test fun surroundingWhitespace() = assertEquals("dQw4w9WgXcQ", ok("   https://youtu.be/dQw4w9WgXcQ \n").id)

    // ------------------------------------------------------------ X

    @Test fun xStatus() {
        val l = ok("https://x.com/jack/status/20")
        assertEquals(Platform.X, l.platform)
        assertEquals(LinkKind.Post, l.kind)
        assertEquals("20", l.id)
        assertEquals("jack", l.owner)
        assertEquals("https://x.com/jack/status/20", l.canonicalUrl)
    }

    @Test fun twitterStatus() = assertEquals("1548602399862013953", ok("https://twitter.com/dangeredwolf/status/1548602399862013953?s=20").id)
    @Test fun mobileTwitter() = assertEquals("1548602399862013953", ok("https://mobile.twitter.com/dangeredwolf/status/1548602399862013953").id)
    @Test fun fxTwitter() = assertEquals("1548602399862013953", ok("https://fxtwitter.com/dangeredwolf/status/1548602399862013953").id)
    @Test fun vxTwitter() = assertEquals("1548602399862013953", ok("https://vxtwitter.com/dangeredwolf/status/1548602399862013953").id)
    @Test fun fixupx() = assertEquals("1548602399862013953", ok("https://fixupx.com/dangeredwolf/status/1548602399862013953").id)
    @Test fun xPhotoSuffix() = assertEquals("1548602399862013953", ok("https://x.com/dangeredwolf/status/1548602399862013953/photo/1").id)
    @Test fun xVideoSuffix() = assertEquals("1548602399862013953", ok("https://x.com/dangeredwolf/status/1548602399862013953/video/1").id)

    @Test fun xWebStatus() {
        val l = ok("https://x.com/i/web/status/1548602399862013953")
        assertEquals("1548602399862013953", l.id)
        assertNull(l.owner)
    }

    @Test fun xProfileUnsupported() { fail("https://x.com/jack") }
    @Test fun xBadId() { fail("https://x.com/jack/status/abc") }

    // ------------------------------------------------------------ Twitch

    @Test fun twitchVod() {
        val l = ok("https://www.twitch.tv/videos/1234567890")
        assertEquals(Platform.TWITCH, l.platform)
        assertEquals(LinkKind.Vod, l.kind)
        assertEquals("1234567890", l.id)
    }

    @Test fun twitchVodWithTime() = assertEquals(LinkKind.Vod, ok("https://www.twitch.tv/videos/1234567890?t=01h02m03s").kind)

    @Test fun twitchClipChannelForm() {
        val l = ok("https://www.twitch.tv/somestreamer/clip/FunnyClipSlug-AbC123xYz")
        assertEquals(LinkKind.Clip, l.kind)
        assertEquals("FunnyClipSlug-AbC123xYz", l.id)
        assertEquals("https://clips.twitch.tv/FunnyClipSlug-AbC123xYz", l.canonicalUrl)
    }

    @Test fun twitchClipsHost() = assertEquals(LinkKind.Clip, ok("https://clips.twitch.tv/FunnyClipSlug-AbC123xYz").kind)
    @Test fun twitchMobileClip() = assertEquals(LinkKind.Clip, ok("https://m.twitch.tv/somestreamer/clip/FunnyClipSlug").kind)

    @Test fun twitchLive() {
        val l = ok("https://www.twitch.tv/SomeStreamer")
        assertEquals(LinkKind.TwitchLive, l.kind)
        assertEquals("somestreamer", l.id)
    }

    @Test fun twitchDirectoryUnsupported() { fail("https://www.twitch.tv/directory") }
    @Test fun twitchHomeUnsupported() { fail("https://www.twitch.tv/") }

    // ------------------------------------------------------------ Instagram

    @Test fun instagramReel() {
        val l = ok("https://www.instagram.com/reel/CpzNBoHjXRg/?igsh=cWFhN3R1enA3bjg0")
        assertEquals(Platform.INSTAGRAM, l.platform)
        assertEquals(LinkKind.Reel, l.kind)
        assertEquals("CpzNBoHjXRg", l.id)
        assertEquals("https://www.instagram.com/reel/CpzNBoHjXRg/", l.canonicalUrl)
    }

    @Test fun instagramReelsPlural() = assertEquals(LinkKind.Reel, ok("instagram.com/reels/CpzNBoHjXRg").kind)
    @Test fun instagramReelWithUser() = assertEquals("CpzNBoHjXRg", ok("https://www.instagram.com/some.user/reel/CpzNBoHjXRg/").id)

    @Test fun instagramPost() {
        val l = ok("https://www.instagram.com/p/C1a2B3c4D5e/?img_index=2")
        assertEquals(LinkKind.Post, l.kind)
        assertEquals("https://www.instagram.com/p/C1a2B3c4D5e/", l.canonicalUrl)
    }

    @Test fun instagramTv() = assertEquals(LinkKind.Video, ok("https://www.instagram.com/tv/C1a2B3c4D5e/").kind)
    @Test fun instagramShortHost() = assertEquals(LinkKind.Post, ok("https://instagr.am/p/C1a2B3c4D5e/").kind)
    @Test fun instagramMobile() = assertEquals(LinkKind.Reel, ok("https://m.instagram.com/reel/CpzNBoHjXRg/").kind)

    @Test fun instagramStory() {
        val l = ok("https://www.instagram.com/stories/some_user/3456789012345678901/")
        assertEquals(LinkKind.Story, l.kind)
        assertEquals("some_user", l.owner)
    }

    @Test fun instagramProfileUnsupported() { fail("https://www.instagram.com/some_user/") }
    @Test fun instagramExploreUnsupported() { fail("https://www.instagram.com/explore/") }

    // ------------------------------------------------------------ TikTok

    @Test fun tiktokVideo() {
        val l = ok("https://www.tiktok.com/@scout2015/video/6718335390845095173?is_from_webapp=1&sender_device=pc")
        assertEquals(Platform.TIKTOK, l.platform)
        assertEquals(LinkKind.Video, l.kind)
        assertEquals("6718335390845095173", l.id)
        assertEquals("scout2015", l.owner)
        assertEquals("https://www.tiktok.com/@scout2015/video/6718335390845095173", l.canonicalUrl)
    }

    @Test fun tiktokPhoto() = assertEquals(LinkKind.Slideshow, ok("https://www.tiktok.com/@user.name/photo/7301234567890123456").kind)
    @Test fun tiktokVm() = assertEquals(LinkKind.ShortLink, ok("https://vm.tiktok.com/ZMabc123/").kind)
    @Test fun tiktokVt() = assertEquals("https://vt.tiktok.com/ZSxyz789/", ok("vt.tiktok.com/ZSxyz789").canonicalUrl)
    @Test fun tiktokT() = assertEquals(LinkKind.ShortLink, ok("https://www.tiktok.com/t/ZTRabc123/").kind)
    @Test fun tiktokMobileV() = assertEquals("6718335390845095173", ok("https://m.tiktok.com/v/6718335390845095173.html").id)
    @Test fun tiktokEmbed() = assertEquals("6718335390845095173", ok("https://www.tiktok.com/embed/v2/6718335390845095173").id)
    @Test fun tiktokProfileUnsupported() { fail("https://www.tiktok.com/@scout2015") }
    @Test fun tiktokLookalike() { fail("https://tiktok.com.example.net/@a/video/6718335390845095173") }

    // ------------------------------------------------------------ junk

    @Test fun blankIsEmpty() = assertIs<DetectionResult.Empty>(LinkDetector.detect("   "))
    @Test fun plainWords() { fail("hello world") }
    @Test fun otherSite() = assertEquals(LinkDetector.UNSUPPORTED_MESSAGE, fail("https://vimeo.com/123456").message)
    @Test fun lookalikeHost() { fail("https://youtube.com.evil.example/watch?v=dQw4w9WgXcQ") }
    @Test fun ftpScheme() { fail("ftp://youtube.com/watch?v=dQw4w9WgXcQ") }
    @Test fun javascriptScheme() { fail("javascript:alert(1)") }

    // ------------------------------------------------------------ helpers

    @Test fun parseStartTimeVariants() {
        assertEquals(90, LinkDetector.parseStartTime("90"))
        assertEquals(90, LinkDetector.parseStartTime("1m30s"))
        assertEquals(3600, LinkDetector.parseStartTime("1h"))
        assertNull(LinkDetector.parseStartTime("0"))
        assertNull(LinkDetector.parseStartTime("abc"))
        assertNull(LinkDetector.parseStartTime(null))
    }
}
