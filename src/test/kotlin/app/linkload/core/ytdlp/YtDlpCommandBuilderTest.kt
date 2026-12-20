package app.linkload.core.ytdlp

import app.linkload.core.link.DetectionResult
import app.linkload.core.link.LinkDetector
import app.linkload.core.model.AudioFormat
import app.linkload.core.model.ClipRange
import app.linkload.core.model.DetectedLink
import app.linkload.core.model.MediaOptions
import app.linkload.core.model.OutputFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class YtDlpCommandBuilderTest {

    private val tools = ToolPaths(ytDlp = "/bin/yt-dlp", ffmpegDir = "/bin", ffmpeg = "/bin/ffmpeg", deno = "/bin/deno")

    private fun link(url: String): DetectedLink = (LinkDetector.detect(url) as DetectionResult.Success).link

    private fun args(url: String, options: MediaOptions, windows: Boolean = false, playlistTitle: String? = null) =
        YtDlpCommandBuilder.downloadArgs(
            YtDlpCommandBuilder.Input(link(url), options, "/out", tools, "/tmp/files.txt", windows, playlistTitle = playlistTitle),
        )

    private fun List<String>.valueOf(flag: String): String? = indexOf(flag).takeIf { it >= 0 }?.let { getOrNull(it + 1) }

    private val video = "https://youtu.be/dQw4w9WgXcQ"

    @Test fun commonFlags() {
        val a = args(video, MediaOptions())
        assertEquals("/bin/yt-dlp", a.first())
        assertTrue("--newline" in a)
        assertTrue("--ignore-config" in a)
        assertEquals("/bin", a.valueOf("--ffmpeg-location"))
        assertEquals("deno:/bin/deno", a.valueOf("--js-runtimes"))
        assertEquals(YtDlpCommandBuilder.PROGRESS_TEMPLATE, a.valueOf("--progress-template"))
        assertEquals("after_move:filepath", a.valueOf("--print-to-file"))
        assertEquals("/out", a.valueOf("-P"))
        assertEquals("--", a[a.size - 2])
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", a.last())
        assertTrue("--no-playlist" in a)
        assertFalse("--windows-filenames" in a)
    }

    @Test fun windowsFilenames() = assertTrue("--windows-filenames" in args(video, MediaOptions(), windows = true))

    @Test fun mp4Default() {
        val a = args(video, MediaOptions(format = OutputFormat.MP4, maxHeight = 1080))
        assertEquals("mp4", a.valueOf("--merge-output-format"))
        val f = a.valueOf("-f")!!
        assertTrue(f.startsWith("bv*[height<=1080][vcodec^=avc1]+ba[acodec^=mp4a]"), f)
        assertTrue("--embed-thumbnail" in a)
        assertTrue("--embed-metadata" in a)
        assertFalse("--recode-video" in a)
    }

    @Test fun mp4BestHasNoHeightFilter() =
        assertTrue(args(video, MediaOptions(maxHeight = null)).valueOf("-f")!!.startsWith("bv*[vcodec^=avc1]"))

    @Test fun mp4MaxCompatibility() {
        val a = args(video, MediaOptions(maxCompatibility = true))
        assertEquals("mkv", a.valueOf("--merge-output-format"))
        assertEquals("mp4", a.valueOf("--recode-video"))
        assertTrue(a.valueOf("--postprocessor-args")!!.startsWith("VideoConvertor:-c:v libx264"))
    }

    @Test fun mov() {
        val a = args(video, MediaOptions(format = OutputFormat.MOV))
        assertEquals("mov", a.valueOf("--remux-video"))
        assertFalse("--embed-thumbnail" in a)
    }

    @Test fun audioMp3() {
        val a = args(video, MediaOptions(format = OutputFormat.AUDIO, audioFormat = AudioFormat.MP3, mp3Bitrate = 192))
        assertTrue("-x" in a)
        assertEquals("mp3", a.valueOf("--audio-format"))
        assertEquals("192K", a.valueOf("--audio-quality"))
        assertEquals("ba/b", a.valueOf("-f"))
        assertTrue("--embed-thumbnail" in a)
    }

    @Test fun audioWavSkipsThumbnail() {
        val a = args(video, MediaOptions(format = OutputFormat.AUDIO, audioFormat = AudioFormat.WAV))
        assertEquals("wav", a.valueOf("--audio-format"))
        assertEquals("0", a.valueOf("--audio-quality"))
        assertFalse("--embed-thumbnail" in a)
    }

    @Test fun subtitles() {
        val a = args(video, MediaOptions(subtitles = true))
        assertTrue("--embed-subs" in a)
        assertEquals("en.*,en", a.valueOf("--sub-langs"))
    }

    @Test fun clipSection() {
        val a = args(video, MediaOptions(clip = ClipRange(62.5, 90.0)))
        assertEquals("*62.5-90", a.valueOf("--download-sections"))
        assertTrue("--force-keyframes-at-cuts" in a)
        assertTrue(a.valueOf("-o")!!.contains("(clip 1m03s-1m30s)"), a.valueOf("-o"))
        assertTrue(a.valueOf("-o")!!.endsWith(".%(ext)s"))
    }

    @Test fun clipDropsFullLengthTracks() {
        val a = args(video, MediaOptions(clip = ClipRange(91.0, 143.0), subtitles = true, embedMetadata = true))
        assertTrue("--no-embed-chapters" in a)
        assertTrue(a.indexOf("--no-embed-chapters") > a.indexOf("--embed-metadata"))
        assertFalse("--embed-subs" in a)
        val full = args(video, MediaOptions(embedMetadata = true))
        assertFalse("--no-embed-chapters" in full)
    }

    @Test fun clipWithoutPreciseCuts() =
        assertFalse("--force-keyframes-at-cuts" in args(video, MediaOptions(clip = ClipRange(1.0, 2.0), preciseCuts = false)))

    @Test fun twitchVodClip() {
        val a = args("https://www.twitch.tv/videos/1234567890", MediaOptions(clip = ClipRange(3600.0, 3720.0)))
        assertEquals("*3600-3720", a.valueOf("--download-sections"))
        assertEquals("https://www.twitch.tv/videos/1234567890", a.last())
    }

    @Test fun clipIgnoredForWholePlaylist() {
        val a = args("https://www.youtube.com/playlist?list=PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG",
            MediaOptions(playlist = true, clip = ClipRange(1.0, 5.0)))
        assertFalse("--download-sections" in a)
    }

    @Test fun playlistAll() {
        val a = args("https://www.youtube.com/playlist?list=PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG",
            MediaOptions(playlist = true), playlistTitle = "My: Mix / 2026")
        assertTrue("--yes-playlist" in a)
        assertFalse("--playlist-items" in a)
        assertEquals("My_ Mix _ 2026/%(playlist_index)03d - %(title).150B [%(id)s].%(ext)s", a.valueOf("-o"))
    }

    @Test fun playlistSubset() {
        val a = args("https://www.youtube.com/playlist?list=PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG",
            MediaOptions(playlist = true, playlistItems = listOf(5, 1, 3, 3)))
        assertEquals("1,3,5", a.valueOf("--playlist-items"))
    }

    @Test fun videoInPlaylistSingle() {
        val a = args("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG", MediaOptions(playlist = false))
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", a.last())
        assertTrue("--no-playlist" in a)
    }

    @Test fun videoInPlaylistWhole() {
        val a = args("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG", MediaOptions(playlist = true))
        assertEquals("https://www.youtube.com/playlist?list=PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG", a.last())
    }

    @Test fun liveRecording() {
        val a = args("https://www.twitch.tv/somestreamer", MediaOptions(liveRecording = true, clip = ClipRange(1.0, 2.0)))
        assertTrue("--hls-use-mpegts" in a)
        assertTrue("--no-part" in a)
        assertFalse("--download-sections" in a)
        assertFalse("--embed-thumbnail" in a)
        assertTrue(a.valueOf("-o")!!.contains("recorded"))
    }

    @Test fun urlNeverInterpretedAsFlag() {
        val a = args(video, MediaOptions())
        assertEquals("--", a[a.size - 2])
    }

    @Test fun metadataSingle() {
        val a = YtDlpCommandBuilder.metadataArgs(link(video), tools)
        assertTrue("-J" in a)
        assertTrue("--no-playlist" in a)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", a.last())
    }

    @Test fun metadataPlaylist() {
        val a = YtDlpCommandBuilder.metadataArgs(link("https://www.youtube.com/playlist?list=PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG"), tools)
        assertTrue("--flat-playlist" in a)
    }

    @Test fun cookiesFile() {
        val a = YtDlpCommandBuilder.downloadArgs(
            YtDlpCommandBuilder.Input(link("https://www.instagram.com/reel/CpzNBoHjXRg/"), MediaOptions(), "/out", tools, "/tmp/f.txt", false, cookiesFile = "/data/instagram.cookies.txt"),
        )
        assertEquals("/data/instagram.cookies.txt", a.valueOf("--cookies"))
        assertEquals("https://www.instagram.com/reel/CpzNBoHjXRg/", a.last())
        assertEquals("/c.txt", YtDlpCommandBuilder.metadataArgs(link(video), tools, "/c.txt").valueOf("--cookies"))
        assertFalse("--cookies" in args(video, MediaOptions()))
        assertFalse("--cookies-from-browser" in a)
    }

    @Test fun sponsorBlock() {
        assertEquals(YtDlpCommandBuilder.SPONSORBLOCK_CATEGORIES, args(video, MediaOptions(removeSponsors = true)).valueOf("--sponsorblock-remove"))
        assertFalse("--sponsorblock-remove" in args(video, MediaOptions(removeSponsors = false)))
        // not for clips (times would shift) or other sites
        assertFalse("--sponsorblock-remove" in args(video, MediaOptions(removeSponsors = true, clip = ClipRange(1.0, 5.0))))
        assertFalse("--sponsorblock-remove" in args("https://www.twitch.tv/videos/1234567890", MediaOptions(removeSponsors = true)))
    }

    @Test fun instagramCarousel() {
        val post = link("https://www.instagram.com/p/C1a2B3c4D5e/")
        assertTrue("--yes-playlist" in YtDlpCommandBuilder.metadataArgs(post, tools))
        val a = args("https://www.instagram.com/p/C1a2B3c4D5e/", MediaOptions(playlist = true, playlistItems = listOf(2)))
        assertTrue("--yes-playlist" in a)
        assertEquals("2", a.valueOf("--playlist-items"))
        assertTrue("--no-playlist" in YtDlpCommandBuilder.metadataArgs(link("https://www.instagram.com/reel/CpzNBoHjXRg/"), tools))
    }

    @Test fun tiktokClip() {
        val a = args("https://www.tiktok.com/@scout2015/video/6718335390845095173", MediaOptions(clip = ClipRange(2.0, 9.5)))
        assertEquals("*2-9.5", a.valueOf("--download-sections"))
    }

    @Test fun noDenoOrFfmpegLocation() {
        val t = ToolPaths("yt-dlp", null, "ffmpeg", null)
        val a = YtDlpCommandBuilder.metadataArgs(link(video), t)
        assertFalse("--js-runtimes" in a)
        assertFalse("--ffmpeg-location" in a)
    }
}
