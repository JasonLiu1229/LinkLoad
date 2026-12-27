package app.linkload.ui

import app.linkload.core.link.DetectionResult
import app.linkload.core.link.LinkDetector
import app.linkload.core.model.MediaInfo
import app.linkload.core.model.MediaOptions
import app.linkload.core.model.OutputFormat
import app.linkload.core.model.Processing
import app.linkload.core.model.ShrinkLevel
import app.linkload.core.model.XMedia
import app.linkload.core.model.XMediaType
import app.linkload.core.model.XPost
import app.linkload.core.storage.Settings
import app.linkload.core.storage.storageJson
import app.linkload.ui.home.HomeState
import app.linkload.ui.home.Preview
import app.linkload.ui.home.XMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeStateTest {
    private fun link(url: String) = (LinkDetector.detect(url) as DetectionResult.Success).link
    private val video = Preview.Media(
        link("https://youtu.be/dQw4w9WgXcQ"),
        MediaInfo("a", "T", null, 60, null, null, null, listOf(1080), hasVideo = true, hasAudio = true, isLive = false, webpageUrl = null),
    )
    private val photo = XMedia(XMediaType.PHOTO, "https://example.com/a.jpg", null, null, null)
    private val post = Preview.Post(link("https://x.com/a/status/1"), XPost("1", "https://x.com/a/status/1", "", "A", "a", null, false, null, null, null, null, null, listOf(photo, photo)))

    @Test fun summaryNamesWhatWillBeSaved() {
        val on = Processing(shrink = ShrinkLevel.BALANCED, incognito = true)
        assertEquals("MP4 · 1080p · Shrunk · Incognito", HomeState(preview = video, options = MediaOptions(maxHeight = 1080, processing = on)).summary)
        assertEquals("MP3 320k · Incognito", HomeState(preview = video, options = MediaOptions(format = OutputFormat.AUDIO, processing = on)).summary)
        assertEquals("1 image", HomeState(preview = post, xMode = XMode.IMAGES, selectedPhotos = setOf(0)).summary)
        assertEquals("2 images · Incognito", HomeState(preview = post, xMode = XMode.IMAGES, selectedPhotos = setOf(0, 1), options = MediaOptions(processing = on)).summary)
        assertEquals("Post card", HomeState(preview = post, xMode = XMode.CARD).summary)
    }

    @Test fun mediaLinksAreLeftOutOfPostText() {
        fun shown(text: String, media: List<XMedia> = listOf(photo)) = post.post.copy(text = text, media = media).displayText
        assertEquals("Look at this", shown("Look at this https://t.co/uXSmIGr1ab"))
        assertEquals("", shown("https://t.co/JGkIANXwIW"))
        assertEquals("https://t.co/a1 in the middle", shown("https://t.co/a1 in the middle"))
        assertEquals("Read https://t.co/a1", shown("Read https://t.co/a1", media = emptyList()), "without media it's a real link")
    }

    @Test fun optionsOnlyShowForLoadedLinks() {
        assertFalse(HomeState().loaded)
        assertFalse(HomeState(preview = Preview.Loading(video.link)).loaded)
        assertTrue(HomeState(preview = video).loaded)
    }

    @Test fun recentIsShownUnlessTurnedOff() {
        assertTrue(storageJson.decodeFromString<Settings>("{}").showRecent)
        assertFalse(storageJson.decodeFromString<Settings>("""{"showRecent":false}""").showRecent)
    }
}
