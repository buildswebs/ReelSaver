package com.reelsaver

import org.json.JSONObject
import org.json.JSONTokener

/**
 * Pure Kotlin/JVM parsing utilities for Instagram links, embed pages, and JSON payloads.
 * Keeping this free of Android framework classes allows fast local unit testing.
 */
object ReelParser {

    private val URL_REGEX = Regex("""https?://[^\s"'<>]+""")
    private val SHORTCODE_REGEX = Regex(
        """(?:instagram\.com|instagr\.am)/(?:[^/?#]+/)?(?:reel|reels|p|tv)/([A-Za-z0-9_-]+)""",
        RegexOption.IGNORE_CASE
    )
    private val SHARE_REGEX = Regex(
        """(?:instagram\.com|instagr\.am|ig\.me)/share/(?:reel|reels|p|r|video/)?[A-Za-z0-9_-]+""",
        RegexOption.IGNORE_CASE
    )

    private val ALLOWED_MEDIA_HOST_SUFFIXES = listOf(
        "cdninstagram.com",
        "fbcdn.net",
        "instagram.com",
        "ig.me"
    )

    private val ALLOWED_WEBVIEW_HOSTS = setOf(
        "instagram.com",
        "www.instagram.com",
        "m.instagram.com",
        "l.instagram.com",
        "facebook.com",
        "www.facebook.com",
        "m.facebook.com",
        "accounts.google.com",
        "accountscenter.instagram.com",
        "accountscenter.facebook.com"
    )

    private const val MAX_INPUT_LENGTH = 4096

    private val TRACKING_PARAMS = setOf(
        "igsh", "igshid", "evlk", "fqnt", "utm_source", "utm_medium",
        "utm_campaign", "utm_term", "utm_content", "si", "fbclid", "img_index"
    )

    /** Extracts the first HTTP(S) URL from arbitrary shared text (length-capped and trimmed). */
    fun extractUrl(text: String): String {
        val capped = text.take(MAX_INPUT_LENGTH)
        val raw = URL_REGEX.find(capped)?.value ?: capped.trim()
        return raw.trimEnd('.', ',', ')', ']', ';', '"', '\'')
    }

    /** Returns true if the URL looks like a supported Instagram/instagr.am/ig.me link. */
    fun isInstagramUrl(link: String): Boolean {
        val host = extractHost(link) ?: return false
        return host == "instagram.com" || host.endsWith(".instagram.com") ||
            host == "instagr.am" || host.endsWith(".instagr.am") ||
            host == "ig.me" || host.endsWith(".ig.me")
    }

    /** Returns true if the URL is a short/share link that needs HTTP redirect resolution first. */
    fun needsRedirectResolution(link: String): Boolean {
        val lower = link.lowercase()
        return lower.contains("instagr.am/") || lower.contains("ig.me/") || SHARE_REGEX.containsMatchIn(lower)
    }

    /** Extracts the lowercased hostname from an HTTP/HTTPS URL without Android Uri dependency. */
    fun extractHost(url: String): String? {
        val match = Regex("""^https?://([^/?#:]+)""", RegexOption.IGNORE_CASE).find(url.trim())
        return match?.groupValues?.getOrNull(1)?.lowercase()
    }

    /**
     * Strict allow-list for downloaded media URLs: HTTPS only and must belong to a
     * known Instagram or Meta CDN domain.
     */
    fun isAllowedMediaUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        val host = extractHost(trimmed) ?: return false
        return ALLOWED_MEDIA_HOST_SUFFIXES.any { suffix ->
            host == suffix || host.endsWith(".$suffix")
        }
    }

    /** Strict allow-list for the Profiles login WebView navigation. */
    fun isAllowedWebViewHost(host: String?): Boolean {
        val normalized = host?.lowercase()?.trim() ?: return false
        return normalized in ALLOWED_WEBVIEW_HOSTS ||
            normalized.endsWith(".instagram.com") ||
            normalized.endsWith(".facebook.com")
    }

    /** Sanitizes dynamic text (username, shortcode) before placing it into a MediaStore file name. */
    fun sanitizeFileName(raw: String, maxLen: Int = 50): String {
        val cleaned = raw
            .replace("..", "")
            .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            .trim('_', '.', '-')
            .take(maxLen)
        return cleaned.ifBlank { "media" }
    }

    /** Redacts session cookies, tokens, and long signed query strings from diagnostic text. */
    fun scrubSecrets(raw: String): String {
        return raw
            .replace(Regex("""(sessionid|csrftoken|ds_user_id|mid|ig_did|rur|shbid|shbts)=[^;\s&]+""", RegexOption.IGNORE_CASE), "$1=[REDACTED]")
            .replace(Regex("""(Bearer\s+)[A-Za-z0-9._-]+""", RegexOption.IGNORE_CASE), "$1[REDACTED]")
            .replace(Regex("""([?&](?:sig|oh|oe|token|access_token)=)[^&\s]+""", RegexOption.IGNORE_CASE), "$1[REDACTED]")
            .take(2000)
    }

    /** Extracts the post/reel shortcode from standard Instagram URLs. */
    fun extractShortcode(link: String): String? =
        SHORTCODE_REGEX.find(link)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

    /** Strips known tracking query parameters while keeping the URL clean. */
    fun stripTrackingParams(rawUrl: String): String {
        val hashIndex = rawUrl.indexOf('#')
        val withoutHash = if (hashIndex >= 0) rawUrl.substring(0, hashIndex) else rawUrl
        val qIndex = withoutHash.indexOf('?')
        if (qIndex < 0) return withoutHash
        val base = withoutHash.substring(0, qIndex)
        val query = withoutHash.substring(qIndex + 1)
        val kept = query.split('&')
            .filter { it.isNotBlank() }
            .filter { part ->
                val key = part.substringBefore('=').lowercase()
                key !in TRACKING_PARAMS
            }
        return if (kept.isEmpty()) base else "$base?${kept.joinToString("&")}"
    }

    /** Unescapes JSON/HTML-escaped URLs commonly found inside Instagram scripts and meta tags. */
    fun cleanMediaUrl(raw: String): String {
        return raw
            .replace("\\u0026", "&")
            .replace("\\u0025", "%")
            .replace("\\u003d", "=")
            .replace("\\u002F", "/")
            .replace("\\u002f", "/")
            .replace("\\/", "/")
            .replace("&amp;", "&")
            .replace("&#x2F;", "/")
            .replace("&#47;", "/")
            .replace("\\", "")
            .trim()
    }

    private fun JSONObject.str(k: String): String =
        if (isNull(k)) "" else optString(k, "").trim()

    /**
     * Parses a GraphQL or v1 API media node into a list of [Media] items.
     * Supports single videos, single photos, carousels (`edge_sidecar_to_children` / `carousel_media`),
     * and quality variants (`video_versions`, `image_versions2`).
     */
    fun parseMediaNode(n: JSONObject): List<Media> {
        // 1. GraphQL carousel
        val sidecar = n.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges")
        if (sidecar != null && sidecar.length() > 0) {
            val out = mutableListOf<Media>()
            for (i in 0 until sidecar.length()) {
                val child = sidecar.optJSONObject(i)?.optJSONObject("node") ?: continue
                out += parseMediaNode(child)
            }
            if (out.isNotEmpty()) return out
        }

        // 2. REST/web_info carousel
        val carousel = n.optJSONArray("carousel_media")
        if (carousel != null && carousel.length() > 0) {
            val out = mutableListOf<Media>()
            for (i in 0 until carousel.length()) {
                val child = carousel.optJSONObject(i) ?: continue
                out += parseMediaNode(child)
            }
            if (out.isNotEmpty()) return out
        }

        // Thumbnail / image candidates
        val imageOptions = mutableListOf<MediaOption>()
        val displayUrl = n.str("display_url").takeIf { it.isNotBlank() }?.let(::cleanMediaUrl) ?: ""
        val imageCandidates = n.optJSONObject("image_versions2")?.optJSONArray("candidates")
        if (imageCandidates != null) {
            for (i in 0 until imageCandidates.length()) {
                val c = imageCandidates.optJSONObject(i) ?: continue
                val url = cleanMediaUrl(c.str("url"))
                if (url.startsWith("http")) {
                    val w = c.optInt("width", 0)
                    val h = c.optInt("height", 0)
                    imageOptions += MediaOption(
                        url = url,
                        label = if (w > 0 && h > 0) "${w}x$h" else "Image ${i + 1}",
                        width = w,
                        height = h,
                        isVideo = false
                    )
                }
            }
        }
        val bestThumb = displayUrl.ifBlank {
            imageOptions.maxByOrNull { it.width * it.height }?.url ?: ""
        }

        // Video candidates
        val videoOptions = mutableListOf<MediaOption>()
        val directVideo = n.str("video_url").takeIf { it.isNotBlank() }?.let(::cleanMediaUrl) ?: ""
        if (directVideo.startsWith("http")) {
            val dims = n.optJSONObject("dimensions")
            val w = dims?.optInt("width", 0) ?: 0
            val h = dims?.optInt("height", 0) ?: 0
            videoOptions += MediaOption(
                url = directVideo,
                label = if (w > 0 && h > 0) "${w}x$h" else "Default",
                width = w,
                height = h,
                isVideo = true
            )
        }

        val videoVersions = n.optJSONArray("video_versions")
        if (videoVersions != null) {
            for (i in 0 until videoVersions.length()) {
                val v = videoVersions.optJSONObject(i) ?: continue
                val url = cleanMediaUrl(v.str("url"))
                if (url.startsWith("http") && videoOptions.none { it.url == url }) {
                    val w = v.optInt("width", 0)
                    val h = v.optInt("height", 0)
                    videoOptions += MediaOption(
                        url = url,
                        label = if (w > 0 && h > 0) "${w}x$h" else "Quality ${i + 1}",
                        width = w,
                        height = h,
                        isVideo = true
                    )
                }
            }
        }

        if (videoOptions.isNotEmpty()) {
            val bestVideo = videoOptions.maxByOrNull { it.width * it.height } ?: videoOptions.first()
            return listOf(Media(bestVideo.url, true, bestThumb, videoOptions))
        }

        if (imageOptions.isNotEmpty()) {
            val bestImage = imageOptions.maxByOrNull { it.width * it.height } ?: imageOptions.first()
            return listOf(Media(bestImage.url, false, bestThumb.ifBlank { bestImage.url }, imageOptions))
        }

        if (displayUrl.startsWith("http")) {
            return listOf(Media(displayUrl, false, displayUrl))
        }

        return emptyList()
    }

    /** Parses a GraphQL JSON response (after stripping any `for (;;);` prefix). */
    fun parseGraphqlResponse(rawBody: String): List<Media> {
        val cleaned = rawBody.trim().removePrefix("for (;;);").trim()
        val root = JSONObject(cleaned)
        val data = root.optJSONObject("data") ?: return emptyList()
        val node = data.optJSONObject("xdt_shortcode_media")
            ?: data.optJSONObject("shortcode_media")
            ?: return emptyList()
        return parseMediaNode(node)
    }

    /** Parses an Instagram embed HTML page for media using multiple patterns. */
    fun parseEmbedHtml(html: String): List<Media> {
        // 1. contextJSON blob (carousels, videos, high-res photos)
        Regex("\"contextJSON\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(html)?.let { m ->
            runCatching {
                val decoded = JSONTokener("\"" + m.groupValues[1] + "\"").nextValue() as String
                val json = JSONObject(decoded)
                val node = json.optJSONObject("gql_data")?.optJSONObject("shortcode_media")
                    ?: json.optJSONObject("gql_data")?.optJSONObject("xdt_shortcode_media")
                    ?: json.optJSONObject("shortcode_media")
                if (node != null) {
                    val items = parseMediaNode(node)
                    if (items.isNotEmpty()) return items
                }
            }
        }

        // 2. Escaped video_url inside inline script
        Regex("video_url\\\\*\"\\s*:\\s*\\\\*\"(https:[^\"]+?)\\\\*\"").find(html)?.let { m ->
            val videoUrl = cleanMediaUrl(m.groupValues[1])
            if (videoUrl.startsWith("http")) {
                val thumb = Regex("display_url\\\\*\"\\s*:\\s*\\\\*\"(https:[^\"]+?)\\\\*\"").find(html)
                    ?.groupValues?.getOrNull(1)?.let(::cleanMediaUrl) ?: ""
                return listOf(Media(videoUrl, true, thumb))
            }
        }

        // 3. video_versions JSON array embedded inside scripts
        Regex("\"video_versions\"\\s*:\\s*(\\[.*?\\])").find(html)?.let { m ->
            runCatching {
                val temp = JSONObject("{\"video_versions\":${m.groupValues[1]}}")
                val items = parseMediaNode(temp)
                if (items.isNotEmpty()) return items
            }
        }

        // 4. <video src="..."> tag
        Regex("""<video[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(html)?.let { m ->
            val url = cleanMediaUrl(m.groupValues[1])
            if (url.startsWith("http")) return listOf(Media(url, true, ""))
        }

        // 5. EmbeddedMediaImage photo fallback
        Regex("class=\"EmbeddedMediaImage\"[^>]*src=\"([^\"]+)\"").find(html)?.let { m ->
            val url = cleanMediaUrl(m.groupValues[1])
            if (url.startsWith("http")) return listOf(Media(url, false, url))
        }

        return emptyList()
    }

    /** Parses standard web page HTML for og:video, og:image, or embedded JSON media blobs. */
    fun parsePageHtml(html: String): List<Media> {
        // 1. Meta og:video / og:video:secure_url
        val ogVideo = Regex(
            """<meta[^>]+(?:property|name)=["']og:video(?::secure_url)?["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        ).find(html)?.groupValues?.getOrNull(1)?.let(::cleanMediaUrl)

        val ogImage = Regex(
            """<meta[^>]+(?:property|name)=["']og:image["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        ).find(html)?.groupValues?.getOrNull(1)?.let(::cleanMediaUrl) ?: ""

        if (!ogVideo.isNullOrBlank() && ogVideo.startsWith("http")) {
            return listOf(Media(ogVideo, true, ogImage))
        }

        // 2. Embedded script JSON containing xdt_shortcode_media or video_url
        Regex("video_url\\\\*\"\\s*:\\s*\\\\*\"(https:[^\"]+?)\\\\*\"").find(html)?.let { m ->
            val v = cleanMediaUrl(m.groupValues[1])
            if (v.startsWith("http")) return listOf(Media(v, true, ogImage))
        }

        // 3. Reversed attribute order meta tag: content="..." property="og:video"
        val ogVideoRev = Regex(
            """<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']og:video(?::secure_url)?["']""",
            RegexOption.IGNORE_CASE
        ).find(html)?.groupValues?.getOrNull(1)?.let(::cleanMediaUrl)
        if (!ogVideoRev.isNullOrBlank() && ogVideoRev.startsWith("http")) {
            return listOf(Media(ogVideoRev, true, ogImage))
        }

        return emptyList()
    }

    /** Extracts a CSRF token from cookie headers or HTML if present. */
    fun extractCsrfToken(html: String): String? =
        Regex("\"csrf_token\"\\s*:\\s*\"([^\"]+)\"").find(html)?.groupValues?.getOrNull(1)

    /** Extracts the LSD token used by Instagram's web GraphQL API if present in HTML. */
    fun extractLsdToken(html: String): String? =
        Regex("\"LSD\"\\s*,\\s*\\[\\]\\s*,\\s*\\{\\s*\"token\"\\s*:\\s*\"([^\"]+)\"").find(html)?.groupValues?.getOrNull(1)
            ?: Regex("\"lsd\"\\s*:\\s*\"([^\"]+)\"").find(html)?.groupValues?.getOrNull(1)

    /** Decodes common HTML entities and strips tags for clean captions. */
    fun cleanHtmlText(raw: String): String {
        val withNewlines = raw
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
        return withNewlines
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    /** Extracts caption text (including hashtags) from a GraphQL or REST media node. */
    fun extractCaptionFromNode(n: JSONObject): String {
        // GraphQL format: edge_media_to_caption.edges[0].node.text
        val edges = n.optJSONObject("edge_media_to_caption")?.optJSONArray("edges")
        if (edges != null && edges.length() > 0) {
            val text = edges.optJSONObject(0)?.optJSONObject("node")?.str("text").orEmpty()
            if (text.isNotBlank()) return text
        }
        // REST / web_info format: caption.text
        val captionObj = n.optJSONObject("caption")
        if (captionObj != null) {
            val text = captionObj.str("text")
            if (text.isNotBlank()) return text
        }
        // Fallback plain string caption
        return n.str("caption")
    }

    /** Extracts caption from a GraphQL JSON response body. */
    fun parseGraphqlCaption(rawBody: String): String {
        return runCatching {
            val cleaned = rawBody.trim().removePrefix("for (;;);").trim()
            val data = JSONObject(cleaned).optJSONObject("data") ?: return ""
            val node = data.optJSONObject("xdt_shortcode_media")
                ?: data.optJSONObject("shortcode_media")
                ?: return ""
            extractCaptionFromNode(node)
        }.getOrDefault("")
    }

    /** Extracts caption from an Instagram embed HTML page. */
    fun parseEmbedCaption(html: String): String {
        // 1. contextJSON blob
        Regex("\"contextJSON\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(html)?.let { m ->
            runCatching {
                val decoded = JSONTokener("\"" + m.groupValues[1] + "\"").nextValue() as String
                val json = JSONObject(decoded)
                val node = json.optJSONObject("gql_data")?.optJSONObject("shortcode_media")
                    ?: json.optJSONObject("gql_data")?.optJSONObject("xdt_shortcode_media")
                    ?: json.optJSONObject("shortcode_media")
                if (node != null) {
                    val c = extractCaptionFromNode(node)
                    if (c.isNotBlank()) return c
                }
            }
        }
        // 2. Embed caption div: <div class="Caption">...</div>
        Regex("class=\"Caption\"[^>]*>(.*?)</div>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .find(html)?.groupValues?.getOrNull(1)?.let { raw ->
                val cleaned = cleanHtmlText(raw)
                if (cleaned.isNotBlank()) return cleaned
            }
        return ""
    }

    /** Extracts caption from standard page HTML meta tags (`og:description`). */
    fun parsePageCaption(html: String): String {
        val raw = Regex(
            "<meta[^>]+(?:property|name)=[\"']og:description[\"'][^>]+content=[\"']([^\"']+)[\"']",
            RegexOption.IGNORE_CASE
        ).find(html)?.groupValues?.getOrNull(1)
            ?: Regex(
                "<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+(?:property|name)=[\"']og:description[\"']",
                RegexOption.IGNORE_CASE
            ).find(html)?.groupValues?.getOrNull(1)
            ?: return ""

        val decoded = cleanHtmlText(raw)
        // Strip Instagram's typical prefix: '1,234 likes, 56 comments - user on Jan 1, 2026: "actual caption"'
        val quoted = Regex(":\\s*\"(.*)\"\\s*\\.?$", RegexOption.DOT_MATCHES_ALL).find(decoded)?.groupValues?.getOrNull(1)
        return (quoted ?: decoded).trim()
    }
}
