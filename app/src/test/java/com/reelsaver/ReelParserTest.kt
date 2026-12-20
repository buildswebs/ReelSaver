package com.reelsaver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReelParserTest {

    @Test
    fun extractUrl_fromSharedText() {
        val text = "Check out this reel! https://www.instagram.com/reel/C8xYz123_ab/?igsh=MW9zeHhodnE2bjFnZQ=="
        assertEquals(
            "https://www.instagram.com/reel/C8xYz123_ab/?igsh=MW9zeHhodnE2bjFnZQ==",
            ReelParser.extractUrl(text)
        )
    }

    @Test
    fun extractShortcode_supportsAllStandardFormats() {
        assertEquals("ABC123xyz", ReelParser.extractShortcode("https://www.instagram.com/reel/ABC123xyz/"))
        assertEquals("ABC123xyz", ReelParser.extractShortcode("https://www.instagram.com/reels/ABC123xyz/?evlk=foo"))
        assertEquals("DEF456_-", ReelParser.extractShortcode("https://www.instagram.com/p/DEF456_-/?fqnt=MW9zeHhodnE2bjFnZQ=="))
        assertEquals("GHI789", ReelParser.extractShortcode("https://instagram.com/tv/GHI789/"))
        assertEquals("USER_REEL", ReelParser.extractShortcode("https://www.instagram.com/someuser/reel/USER_REEL/"))
        assertEquals("SHORT1", ReelParser.extractShortcode("https://instagr.am/p/SHORT1/"))
        assertNull(ReelParser.extractShortcode("https://example.com/reel/ABC123xyz/"))
    }

    @Test
    fun needsRedirectResolution_detectsShareAndShortLinks() {
        assertTrue(ReelParser.needsRedirectResolution("https://www.instagram.com/share/reel/BAL123abc/"))
        assertTrue(ReelParser.needsRedirectResolution("https://www.instagram.com/share/p/BAL123abc/"))
        assertTrue(ReelParser.needsRedirectResolution("https://instagr.am/p/ABC/"))
        assertFalse(ReelParser.needsRedirectResolution("https://www.instagram.com/reel/ABC123xyz/"))
    }

    @Test
    fun stripTrackingParams_removesKnownTrackers() {
        val url = "https://www.instagram.com/reel/ABC123/?fqnt=MW9zeHhodnE2bjFnZQ==&igsh=xyz&evlk=123#top"
        assertEquals("https://www.instagram.com/reel/ABC123/", ReelParser.stripTrackingParams(url))
    }

    @Test
    fun parseGraphqlResponse_singleVideoWithPrefix() {
        val json = """
            for (;;);{"data":{"xdt_shortcode_media":{
              "video_url":"https:\/\/cdninstagram.com\/v\/sample.mp4?a=1\u0026b=2",
              "display_url":"https:\/\/cdninstagram.com\/thumb.jpg",
              "dimensions":{"width":1080,"height":1920}
            }}}
        """.trimIndent()
        val items = ReelParser.parseGraphqlResponse(json)
        assertEquals(1, items.size)
        assertTrue(items[0].isVideo)
        assertEquals("https://cdninstagram.com/v/sample.mp4?a=1&b=2", items[0].url)
        assertEquals("https://cdninstagram.com/thumb.jpg", items[0].thumb)
    }

    @Test
    fun parseGraphqlResponse_carouselMixedMedia() {
        val json = """
            {"data":{"xdt_shortcode_media":{
              "edge_sidecar_to_children":{"edges":[
                {"node":{"display_url":"https://cdn.example/1.jpg"}},
                {"node":{"video_url":"https://cdn.example/2.mp4","display_url":"https://cdn.example/2.jpg"}}
              ]}
            }}}
        """.trimIndent()
        val items = ReelParser.parseGraphqlResponse(json)
        assertEquals(2, items.size)
        assertFalse(items[0].isVideo)
        assertTrue(items[1].isVideo)
    }

    @Test
    fun parseMediaNode_videoVersionsQualitySelection() {
        val json = org.json.JSONObject(
            """
            {
              "display_url":"https://cdn.example/cover.jpg",
              "video_versions":[
                {"url":"https://cdn.example/low.mp4","width":480,"height":854},
                {"url":"https://cdn.example/high.mp4","width":1080,"height":1920},
                {"url":"https://cdn.example/mid.mp4","width":720,"height":1280}
              ]
            }
            """.trimIndent()
        )
        val items = ReelParser.parseMediaNode(json)
        assertEquals(1, items.size)
        assertEquals(3, items[0].options.size)
        assertEquals("https://cdn.example/high.mp4", items[0].urlFor(VideoQuality.BEST))
        assertEquals("https://cdn.example/mid.mp4", items[0].urlFor(VideoQuality.MEDIUM))
        assertEquals("https://cdn.example/low.mp4", items[0].urlFor(VideoQuality.LOW))
    }

    @Test
    fun parseEmbedHtml_contextJsonAndImageFallback() {
        val html = """
            <html><script>
            window.__s = {"contextJSON":"{\"gql_data\":{\"shortcode_media\":{\"display_url\":\"https:\/\/cdn.example\/photo.jpg\"}}}"};
            </script></html>
        """.trimIndent()
        val items = ReelParser.parseEmbedHtml(html)
        assertEquals(1, items.size)
        assertFalse(items[0].isVideo)
        assertEquals("https://cdn.example/photo.jpg", items[0].url)

        val imgHtml = """<img class="EmbeddedMediaImage" src="https://cdn.example/embed.jpg?a=1&amp;b=2"/>"""
        val imgItems = ReelParser.parseEmbedHtml(imgHtml)
        assertEquals(1, imgItems.size)
        assertEquals("https://cdn.example/embed.jpg?a=1&b=2", imgItems[0].url)
    }

    @Test
    fun parsePageHtml_ogVideo() {
        val html = """
            <meta property="og:image" content="https://cdn.example/cover.jpg" />
            <meta property="og:video" content="https://cdn.example/reel.mp4?x=1&amp;y=2" />
        """.trimIndent()
        val items = ReelParser.parsePageHtml(html)
        assertEquals(1, items.size)
        assertTrue(items[0].isVideo)
        assertEquals("https://cdn.example/reel.mp4?x=1&y=2", items[0].url)
        assertEquals("https://cdn.example/cover.jpg", items[0].thumb)
    }

    @Test
    fun parseGraphqlCaption_extractsTextAndHashtags() {
        val json = """
            for (;;);{"data":{"xdt_shortcode_media":{
              "edge_media_to_caption":{"edges":[{"node":{"text":"Morning coffee #reels #vibes"}}]}
            }}}
        """.trimIndent()
        assertEquals("Morning coffee #reels #vibes", ReelParser.parseGraphqlCaption(json))
    }

    @Test
    fun parseEmbedCaption_extractsFromCaptionDiv() {
        val html = """<div class="Caption">Nice sunset<br/>#travel &amp; #nature</div>"""
        assertEquals("Nice sunset\n#travel & #nature", ReelParser.parseEmbedCaption(html))
    }

    @Test
    fun parsePageCaption_stripsInstagramPrefix() {
        val html = """<meta property="og:description" content="1,234 likes, 56 comments - user on Jan 1, 2026: &quot;Hello world #kotlin&quot;." />"""
        assertEquals("Hello world #kotlin", ReelParser.parsePageCaption(html))
    }

    @Test
    fun isAllowedMediaUrl_onlyAllowsHttpsMetaCdn() {
        assertTrue(ReelParser.isAllowedMediaUrl("https://scontent.cdninstagram.com/v/reel.mp4"))
        assertTrue(ReelParser.isAllowedMediaUrl("https://instagram.fdel1-1.fna.fbcdn.net/v/video.mp4"))
        assertFalse(ReelParser.isAllowedMediaUrl("http://scontent.cdninstagram.com/v/reel.mp4"))
        assertFalse(ReelParser.isAllowedMediaUrl("https://evil.example.com/reel.mp4"))
        assertFalse(ReelParser.isAllowedMediaUrl("https://cdninstagram.com.evil.com/reel.mp4"))
    }

    @Test
    fun isAllowedWebViewHost_blocksExternalDomains() {
        assertTrue(ReelParser.isAllowedWebViewHost("www.instagram.com"))
        assertTrue(ReelParser.isAllowedWebViewHost("accounts.google.com"))
        assertTrue(ReelParser.isAllowedWebViewHost("m.facebook.com"))
        assertFalse(ReelParser.isAllowedWebViewHost("evil.com"))
        assertFalse(ReelParser.isAllowedWebViewHost("instagram.com.evil.com"))
        assertFalse(ReelParser.isAllowedWebViewHost(null))
    }

    @Test
    fun sanitizeFileName_removesTraversalAndSpecialChars() {
        assertEquals("user_name_1", ReelParser.sanitizeFileName("../user/name:1"))
        assertEquals("media", ReelParser.sanitizeFileName("../../"))
        assertTrue(ReelParser.sanitizeFileName("a".repeat(100), 40).length <= 40)
    }

    @Test
    fun scrubSecrets_redactsCookiesAndTokens() {
        val raw = "Cookie: sessionid=abc123; csrftoken=xyz789; Bearer my.secret.jwt https://x.com?sig=999"
        val scrubbed = ReelParser.scrubSecrets(raw)
        assertFalse(scrubbed.contains("abc123"))
        assertFalse(scrubbed.contains("xyz789"))
        assertFalse(scrubbed.contains("my.secret.jwt"))
        assertFalse(scrubbed.contains("sig=999"))
    }

    @Test
    fun extractUrl_capsHugeInput() {
        val huge = "x".repeat(10_000)
        assertTrue(ReelParser.extractUrl(huge).length <= 4096)
    }
}
