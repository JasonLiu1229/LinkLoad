package app.linkload.core

import app.linkload.core.drive.DriveOAuth
import app.linkload.core.gallery.GalleryDlCommands
import app.linkload.core.gallery.GalleryItemType
import app.linkload.core.gallery.GalleryJsonParser
import app.linkload.core.gallery.GalleryOutputParser
import app.linkload.core.model.ErrorKind
import app.linkload.core.update.Versions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NewFeaturesTest {
    private fun res(path: String) = javaClass.getResourceAsStream(path)!!.bufferedReader().readText()

    // ------------------------------------------------------------ gallery-dl

    @Test fun compactRange() {
        assertEquals("1-3,5,7-8", GalleryDlCommands.compactRange(listOf(8, 1, 2, 3, 5, 7, 2)))
        assertEquals("4", GalleryDlCommands.compactRange(listOf(4)))
        assertEquals("", GalleryDlCommands.compactRange(emptyList()))
    }

    @Test fun galleryArgs() {
        val a = GalleryDlCommands.downloadArgs("/bin/gallery-dl", "https://www.instagram.com/p/C1a2B3c4D5e/", "/out", "/c/ig.txt", listOf(1, 3))
        assertEquals(listOf("/bin/gallery-dl", "--config-ignore", "--cookies", "/c/ig.txt", "--directory", "/out", "--range", "1,3", "--", "https://www.instagram.com/p/C1a2B3c4D5e/"), a)
        val all = GalleryDlCommands.downloadArgs("gdl", "u", "/out", null, null)
        assertFalse("--range" in all); assertFalse("--cookies" in all)
        assertTrue("--dump-json" in GalleryDlCommands.listArgs("gdl", "u", null))
    }

    @Test fun parseInstagramCarousel() {
        val g = GalleryJsonParser.parse(res("/gallery/instagram_carousel.json"))
        assertEquals(3, g.items.size)
        assertEquals(listOf(1, 2, 3), g.items.map { it.index })
        assertEquals(listOf(GalleryItemType.PHOTO, GalleryItemType.VIDEO, GalleryItemType.PHOTO), g.items.map { it.type })
        assertEquals("some.user", g.author)
        assertEquals("https://scontent.cdninstagram.com/v/t51/2.jpg", g.items[1].thumbnail)
        assertEquals("webp", g.items[2].extension)
        assertEquals("@some.user · Weekend trip 🌊", g.title)
        assertEquals(2, g.photos.size); assertEquals(1, g.videos.size)
    }

    @Test fun parseTikTokSlides() {
        val g = GalleryJsonParser.parse(res("/gallery/tiktok_slides.json"))
        assertEquals(3, g.items.size)
        assertEquals(GalleryItemType.AUDIO, g.items.last().type)
        assertEquals("creator", g.author)
        assertEquals("photo dump", g.caption)
    }

    @Test fun parseEmpty() = assertEquals(0, GalleryJsonParser.parse("").items.size)

    @Test fun galleryOutput() {
        assertIs<GalleryOutputParser.Event.File>(GalleryOutputParser.parse("/out/some.user_C1a2B3c4D5e_1.jpg", false))
        assertEquals("C:\\out\\a.jpg", (GalleryOutputParser.parse("# C:\\out\\a.jpg", false) as GalleryOutputParser.Event.File).path)
        assertEquals("HttpError: '401 Unauthorized'", (GalleryOutputParser.parse("[instagram][error] HttpError: '401 Unauthorized'", true) as GalleryOutputParser.Event.Error).message)
        assertNull(GalleryOutputParser.parse("[instagram][info] Use '--cookies'", true))
        assertNull(GalleryOutputParser.parse("", false))
        assertEquals(ErrorKind.NEEDS_ACCOUNT, GalleryOutputParser.mapError(listOf("Redirected to login page"), emptyList()).kind)
    }

    // ------------------------------------------------------------ Google Drive OAuth

    @Test fun pkce() {
        // expected value computed independently (Python: urlsafe_b64encode(sha256(v)).rstrip("="))
        assertEquals("808IWXD_WEJXjjWawHnw_xRqhrLcOfOMEmhoJJWiO68", DriveOAuth.challenge("linkload-pkce-test-verifier-0123456789abcdefghijk"))
        assertTrue(DriveOAuth.newVerifier().length >= 43)
    }

    @Test fun authUrl() {
        val u = DriveOAuth.authUrl("id.apps.googleusercontent.com", "http://127.0.0.1:5555", "dBjftJeZ4CVP-mB92K27uhbUJU1p1r2wW1gFWFOEjXk", "st")
        assertTrue(u.startsWith("https://accounts.google.com/o/oauth2/v2/auth?client_id=id.apps.googleusercontent.com"))
        assertTrue("redirect_uri=http%3A%2F%2F127.0.0.1%3A5555" in u)
        assertTrue("scope=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fdrive.file" in u)
        assertTrue("code_challenge_method=S256" in u)
        assertTrue("access_type=offline" in u)
    }

    @Test fun callback() {
        assertEquals(mapOf("state" to "a b", "code" to "4/0Ab"), DriveOAuth.parseCallback("GET /?state=a+b&code=4%2F0Ab HTTP/1.1"))
        assertEquals(mapOf("error" to "access_denied"), DriveOAuth.parseCallback("GET /?error=access_denied HTTP/1.1"))
        assertEquals(emptyMap(), DriveOAuth.parseCallback("GET /favicon.ico HTTP/1.1"))
        assertEquals(0, DriveOAuth.CHUNK % (256 * 1024))
    }

    // ------------------------------------------------------------ updates

    @Test fun versions() {
        assertTrue(Versions.isNewer("v1.1.0", "1.0.9"))
        assertTrue(Versions.isNewer("1.0.10", "1.0.9"))
        assertTrue(Versions.isNewer("2", "1.9.9"))
        assertFalse(Versions.isNewer("1.0.0", "1.0.0"))
        assertFalse(Versions.isNewer("1.0", "1.0.0"))
        assertFalse(Versions.isNewer("0.9.0", "1.0.0"))
        assertFalse(Versions.isNewer("garbage", "1.0.0"))
        assertEquals(listOf(1, 3, 0), Versions.parse("1.3.0-beta1"))
    }

    @Test fun parseRelease() {
        val r = Versions.parseRelease(
            """{"tag_name":"v1.2.0","html_url":"https://github.com/JasonLiu1229/LinkLoad/releases/tag/v1.2.0","body":"notes","draft":false,"prerelease":false,
               "assets":[{"name":"LinkLoad-1.2.0.msi","browser_download_url":"https://github.com/x/LinkLoad-1.2.0.msi","size":123},
                         {"name":"LinkLoad-1.2.0.dmg","browser_download_url":"https://github.com/x/LinkLoad-1.2.0.dmg","size":456}]}""",
        )!!
        assertEquals("1.2.0", r.version)
        assertEquals(2, r.assets.size)
        assertNull(Versions.parseRelease("""{"tag_name":"v9","prerelease":true}"""))
    }

    @Test fun galleryDlAssetRegex() {
        val body = """{"tag_name":"v1.33.0","assets":[{"name":"gallery-dl.bin","browser_download_url":"https://codeberg.org/mikf/gallery-dl/releases/download/v1.33.0/gallery-dl.bin"},
            {"name":"gallery-dl.exe","browser_download_url": "https://codeberg.org/mikf/gallery-dl/releases/download/v1.33.0/gallery-dl.exe"}]}"""
        val asset = "gallery-dl.exe"
        val m = Regex("\"browser_download_url\"\\s*:\\s*\"([^\"]+/${Regex.escape(asset)})\"").find(body)?.groupValues?.get(1)
        assertEquals("https://codeberg.org/mikf/gallery-dl/releases/download/v1.33.0/gallery-dl.exe", m)
    }
}
