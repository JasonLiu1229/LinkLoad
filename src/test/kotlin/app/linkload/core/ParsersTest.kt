package app.linkload.core

import app.linkload.core.model.XMediaType
import app.linkload.core.model.XPostKind
import app.linkload.core.util.FileNames
import app.linkload.core.util.Format
import app.linkload.core.x.XPostParser
import app.linkload.core.ytdlp.MediaInfoParser
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParsersTest {

    private fun res(path: String) = javaClass.getResourceAsStream(path)!!.bufferedReader().readText()

    // ------------------------------------------------------------ yt-dlp -J

    @Test fun mediaInfoVideo() {
        val info = MediaInfoParser.parse(res("/ytdlp/info_video.json"))
        assertEquals("dQw4w9WgXcQ", info.id)
        assertEquals("Sample Video Title", info.title)
        assertEquals("Sample Channel", info.uploader)
        assertEquals(213L, info.durationSeconds)
        assertEquals(listOf(2160, 1080, 720, 360), info.availableHeights)
        assertTrue(info.hasAudio)
        assertTrue(info.hasVideo)
        assertFalse(info.isLive)
        assertNull(info.playlist)
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg", info.thumbnail)
    }

    @Test fun storyboardPicked() {
        val sb = assertNotNull(MediaInfoParser.parse(res("/ytdlp/info_video.json")).storyboard)
        assertEquals(90, sb.tileHeight) // closest to 120 px
        assertEquals(5, sb.rows); assertEquals(5, sb.columns)
        assertEquals(2.0, sb.intervalSeconds)
        assertEquals(5, sb.fragments.size)
        assertNull(MediaInfoParser.parse(res("/ytdlp/info_video.json")).previewStreamUrl) // YouTube: storyboards only
    }

    @Test fun storyboardTiles() {
        val sb = MediaInfoParser.parse(res("/ytdlp/info_video.json")).storyboard!!
        assertEquals(app.linkload.core.model.Storyboard.Tile(0, 0, 0), sb.tileAt(0.0))
        assertEquals(app.linkload.core.model.Storyboard.Tile(0, 1, 0), sb.tileAt(2.5))
        assertEquals(app.linkload.core.model.Storyboard.Tile(0, 0, 1), sb.tileAt(10.0))   // 5th tile -> next row
        assertEquals(app.linkload.core.model.Storyboard.Tile(1, 0, 0), sb.tileAt(50.0))   // second sheet
        assertEquals(app.linkload.core.model.Storyboard.Tile(4, 1, 1), sb.tileAt(212.9))  // last sheet has only 7 tiles
        assertEquals(app.linkload.core.model.Storyboard.Tile(4, 1, 1), sb.tileAt(9999.0)) // clamped
    }

    @Test fun twitchPreviewStream() {
        val info = MediaInfoParser.parse(
            """{"id":"v1","title":"VOD","extractor_key":"TwitchVod","duration":3600,"formats":[
              {"format_id":"Source","height":1080,"vcodec":"avc1","acodec":"mp4a","url":"https://x/source.m3u8"},
              {"format_id":"160p","height":160,"vcodec":"avc1","acodec":"mp4a","url":"https://x/160p.m3u8"},
              {"format_id":"audio","vcodec":"none","acodec":"mp4a","url":"https://x/audio.m3u8"}]}""",
        )
        assertEquals("https://x/160p.m3u8", info.previewStreamUrl)
        assertNull(info.storyboard)
    }

    @Test fun mediaInfoPlaylist() {
        val info = MediaInfoParser.parse(res("/ytdlp/info_playlist.json"))
        val pl = assertNotNull(info.playlist)
        assertEquals("Sample Playlist", pl.title)
        assertEquals(3, pl.entries.size)
        assertEquals(listOf(1, 2, 3), pl.entries.map { it.index })
        assertEquals(600L, info.durationSeconds)
        assertEquals("https://i.ytimg.com/vi/aaaaaaaaaaa/hqdefault.jpg", info.thumbnail)
    }

    @Test fun mediaInfoLive() {
        val info = MediaInfoParser.parse("""{"id":"x","title":"Live now","is_live":true,"formats":[{"height":1080,"vcodec":"avc1","acodec":"mp4a"}]}""")
        assertTrue(info.isLive)
        assertNull(info.durationSeconds)
    }

    // ------------------------------------------------------------ FxTwitter / vxTwitter

    @Test fun fxV2Photos() {
        val post = XPostParser.parseFx(res("/x/fx_v2_photos.json"))
        assertEquals("1800000000000000001", post.id)
        assertEquals("Sample Author", post.authorName)
        assertEquals("sample", post.authorHandle)
        assertTrue(post.verified)
        assertEquals(4, post.photos.size)
        assertEquals(XPostKind.IMAGES, post.kind)
        assertEquals(1200L, post.likes)
        assertEquals(34L, post.reposts)
        assertEquals("https://pbs.twimg.com/profile_images/1/abc_400x400.jpg", post.avatarUrl)
        assertEquals(1765195200L, post.createdAtEpoch)
        assertEquals("Hello & welcome 👋 #test", post.text)
        val q = assertNotNull(post.quote)
        assertEquals("quoted", q.authorHandle)
    }

    @Test fun fxV1VideoAndGif() {
        val post = XPostParser.parseFx(res("/x/fx_v1_video.json"))
        assertEquals(XPostKind.VIDEO, post.kind)
        assertEquals(XMediaType.VIDEO, post.media.single().type)
        assertEquals(10L, post.reposts)
        assertTrue(post.createdAtEpoch != null)
        val gif = XPostParser.parseFx(res("/x/fx_v1_video.json").replace("\"type\": \"video\"", "\"type\": \"gif\""))
        assertEquals(XPostKind.GIF, gif.kind)
    }

    @Test fun fxTextOnly() {
        val post = XPostParser.parseFx("""{"code":200,"status":{"id":"5","text":"just text","author":{"name":"A","screen_name":"a"}}}""")
        assertEquals(XPostKind.TEXT, post.kind)
    }

    @Test fun fxNotFound() {
        assertFailsWith<XPostParser.NotFound> { XPostParser.parseFx("""{"code":404,"message":"NOT_FOUND","tweet":null}""") }
    }

    @Test fun vx() {
        val post = XPostParser.parseVx(res("/x/vx.json"))
        assertEquals("1700000000000000000", post.id)
        assertEquals(XPostKind.MIXED, post.kind)
        assertEquals(2, post.media.size)
    }

    @Test fun originalPhotoUrls() {
        assertEquals("https://pbs.twimg.com/media/AbC?format=jpg&name=orig",
            XPostParser.originalPhotoUrl("https://pbs.twimg.com/media/AbC.jpg"))
        assertEquals("https://pbs.twimg.com/media/AbC?format=png&name=orig",
            XPostParser.originalPhotoUrl("https://pbs.twimg.com/media/AbC?format=png&name=small"))
        assertEquals("png", XPostParser.photoExtension("https://pbs.twimg.com/media/AbC?format=png&name=orig"))
        assertEquals("jpg", XPostParser.photoExtension("https://pbs.twimg.com/media/AbC.jpeg"))
    }

    // ------------------------------------------------------------ cookie jars

    private val jar = """
        # Netscape HTTP Cookie File
        .instagram.com	TRUE	/	TRUE	1800000000	sessionid	abc
        #HttpOnly_.instagram.com	TRUE	/	TRUE	1790000000	csrftoken	def
        .google.com	TRUE	/	TRUE	1800000000	SID	secret
        www.bank.example	FALSE	/	TRUE	0	session	nope
        .tiktok.com	TRUE	/	TRUE	0	tt_webid	1
        broken line
    """.trimIndent().replace("        ", "")

    @Test fun cookieFilterKeepsOnlySite() {
        val ig = app.linkload.core.accounts.SITE_AUTH.getValue(app.linkload.core.model.Platform.INSTAGRAM)
        val out = app.linkload.core.accounts.CookieJar.filter(jar, ig)
        assertTrue(out.contains("sessionid\tabc"))
        assertTrue(out.contains("#HttpOnly_.instagram.com")) // HttpOnly cookies are real cookies
        assertFalse(out.contains("bank"))
        assertFalse(out.contains("google"))
        assertTrue(app.linkload.core.accounts.CookieJar.isSignedIn(jar, ig))
        assertEquals(1800000000L, app.linkload.core.accounts.CookieJar.authExpiry(jar, ig))
    }

    @Test fun cookieNotSignedIn() {
        val tt = app.linkload.core.accounts.SITE_AUTH.getValue(app.linkload.core.model.Platform.TIKTOK)
        assertFalse(app.linkload.core.accounts.CookieJar.isSignedIn(jar, tt)) // only tt_webid, no session
        assertEquals(5, app.linkload.core.accounts.CookieJar.parse(jar).size)
    }

    // ------------------------------------------------------------ formatting

    @Test fun durations() {
        assertEquals("0:05", Format.duration(5))
        assertEquals("1:15", Format.duration(75))
        assertEquals("1:02:05", Format.duration(3725))
        assertEquals("1:02.5", Format.clipTime(62.5))
    }

    @Test fun parseClipTimes() {
        assertEquals(90.0, Format.parseClipTime("90"))
        assertEquals(90.0, Format.parseClipTime("1:30"))
        assertEquals(3723.0, Format.parseClipTime("1:02:03"))
        assertEquals(90.5, Format.parseClipTime("1:30.5"))
        assertNull(Format.parseClipTime("1:75"))
        assertNull(Format.parseClipTime("abc"))
        assertNull(Format.parseClipTime(""))
        assertNull(Format.parseClipTime("1::2"))
    }

    @Test fun sectionSeconds() {
        assertEquals("62", Format.sectionSeconds(62.0))
        assertEquals("62.5", Format.sectionSeconds(62.5))
        assertEquals("0.125", Format.sectionSeconds(0.125))
    }

    @Test fun bytesAndCounts() {
        assertEquals("512 B", Format.bytes(512))
        assertEquals("1.5 KB", Format.bytes(1536))
        assertEquals("10.0 MB", Format.bytes(10L * 1024 * 1024))
        assertEquals("1.2K", Format.compactCount(1234))
        assertEquals("12K", Format.compactCount(12_345))
        assertEquals("3.4M", Format.compactCount(3_400_000))
        assertEquals("999", Format.compactCount(999))
    }

    @Test fun postDate() = assertEquals("12:00 PM · Dec 8, 2025", Format.postDate(1765195200L, ZoneOffset.UTC))

    @Test fun sanitize() {
        assertEquals("a_b_c_d", FileNames.sanitize("a/b\\c:d"))
        assertEquals("download", FileNames.sanitize("..."))
        assertEquals("_CON", FileNames.sanitize("CON"))
        assertEquals("Emoji 🎉 title", FileNames.sanitize("Emoji 🎉 title"))
        val long = FileNames.sanitize("x".repeat(149) + "🎉")
        assertEquals(149, long.length) // emoji surrogate pair not split
        assertEquals(150, FileNames.sanitize("y".repeat(400)).length)
    }
}
