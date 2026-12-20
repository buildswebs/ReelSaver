package com.reelsaver

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object ReelDownloader {
    const val FOLDER = "ReelSaver"

    private const val UA_DESKTOP =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    private const val IG_APP_ID = "936619743392459"
    private const val DEFAULT_LSD = "AVqbxe3J_YA"

    // Simple in-memory cookie jar so GraphQL requests can reuse csrftoken/mid from embed pages.
    private val cookieStore = ConcurrentHashMap<String, List<Cookie>>()
    private val cookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val existing = cookieStore[url.host].orEmpty().associateBy { it.name }.toMutableMap()
            for (c in cookies) existing[c.name] = c
            cookieStore[url.host] = existing.values.toList()
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            return cookieStore[url.host].orEmpty().filter { it.expiresAt >= now }
        }
    }

    private fun csrfTokenFor(host: String = "www.instagram.com"): String? =
        cookieStore[host]?.firstOrNull { it.name == "csrftoken" }?.value

    private const val MAX_RESPONSE_BYTES = 8L * 1024L * 1024L // 8 MB cap for JSON/HTML fetches

    private val client = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .followRedirects(true)
        .followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    // Public wrappers delegating to pure-JVM ReelParser
    fun extractUrl(text: String): String = ReelParser.extractUrl(text)

    private fun call(req: Request): Pair<Int, String> =
        client.newCall(req).execute().use { resp ->
            val len = resp.body?.contentLength() ?: -1L
            if (len > MAX_RESPONSE_BYTES) error("Response too large")
            val text = resp.body?.byteStream()?.bufferedReader()?.use { reader ->
                val buf = CharArray(8192)
                val sb = StringBuilder()
                while (sb.length < MAX_RESPONSE_BYTES) {
                    val read = reader.read(buf)
                    if (read == -1) break
                    sb.append(buf, 0, read)
                }
                sb.toString()
            }.orEmpty()
            resp.code to text
        }

    /** Follows redirects for /share/ and instagr.am links to uncover the canonical URL & shortcode. */
    private fun resolveLink(rawLink: String): String {
        val cleaned = ReelParser.stripTrackingParams(rawLink)
        if (!ReelParser.needsRedirectResolution(cleaned) && ReelParser.extractShortcode(cleaned) != null) {
            return cleaned
        }
        return try {
            val req = Request.Builder()
                .url(cleaned)
                .header("User-Agent", UA_DESKTOP)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
            client.newCall(req).execute().use { resp ->
                resp.request.url.toString()
            }
        } catch (_: Exception) {
            cleaned
        }
    }

    /** Lightly primes cookies and LSD token from the public embed page for GraphQL. */
    private fun primeSession(code: String): Pair<String, String?> {
        var lsd = DEFAULT_LSD
        var csrf = csrfTokenFor()
        runCatching {
            val req = Request.Builder()
                .url("https://www.instagram.com/p/$code/embed/captioned/")
                .header("User-Agent", UA_DESKTOP)
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
            val (status, html) = call(req)
            if (status == 200) {
                ReelParser.extractLsdToken(html)?.let { lsd = it }
                csrf = csrfTokenFor() ?: ReelParser.extractCsrfToken(html)
            }
        }
        return lsd to csrf
    }

    // Method A: Instagram web GraphQL query (tries multiple known doc_ids with primed cookies)
    private fun viaGraphql(code: String): Pair<List<Media>, String> {
        val (lsd, csrf) = primeSession(code)
        val docIds = listOf("8845758582119845", "10015901848480474")
        var lastError = "no post data"

        for (docId in docIds) {
            val vars = JSONObject()
                .put("shortcode", code)
                .put("fetch_tagged_user_count", JSONObject.NULL)
                .put("hoisted_comment_id", JSONObject.NULL)
                .put("hoisted_reply_id", JSONObject.NULL)
            val body = FormBody.Builder()
                .add("av", "0")
                .add("__d", "www")
                .add("__user", "0")
                .add("__a", "1")
                .add("__req", "3")
                .add("dpr", "3")
                .add("__ccg", "GOOD")
                .add("lsd", lsd)
                .add("jazoest", "2957")
                .add("fb_api_caller_class", "RelayModern")
                .add("fb_api_req_friendly_name", "PolarisPostActionLoadPostQueryQuery")
                .add("variables", vars.toString())
                .add("server_timestamps", "true")
                .add("doc_id", docId)
                .build()
            val reqBuilder = Request.Builder()
                .url("https://www.instagram.com/graphql/query")
                .post(body)
                .header("User-Agent", UA_DESKTOP)
                .header("X-IG-App-ID", IG_APP_ID)
                .header("X-FB-LSD", lsd)
                .header("X-ASBD-ID", "129477")
                .header("X-FB-Friendly-Name", "PolarisPostActionLoadPostQueryQuery")
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Sec-Fetch-Dest", "empty")
                .header("Sec-Fetch-Mode", "cors")
                .header("Sec-Fetch-Site", "same-origin")
                .header("Origin", "https://www.instagram.com")
                .header("Referer", "https://www.instagram.com/p/$code/")
            if (!csrf.isNullOrBlank()) {
                reqBuilder.header("X-CSRFToken", csrf)
            }

            val (c, t) = call(reqBuilder.build())
            if (c != 200) {
                lastError = "HTTP $c"
                continue
            }
            val parsed = runCatching { ReelParser.parseGraphqlResponse(t) }.getOrNull()
            if (!parsed.isNullOrEmpty()) {
                return parsed to ReelParser.parseGraphqlCaption(t)
            }
            lastError = "no post data"
        }
        error(lastError)
    }

    // Method B: Public embed page variants (/p/.../embed/captioned/, /reel/.../embed/, /p/.../embed/)
    private fun viaEmbed(code: String): Pair<List<Media>, String> {
        val urls = listOf(
            "https://www.instagram.com/p/$code/embed/captioned/",
            "https://www.instagram.com/reel/$code/embed/",
            "https://www.instagram.com/p/$code/embed/"
        )
        var lastError = "no media in page"
        for (url in urls) {
            val (c, html) = call(
                Request.Builder()
                    .url(url)
                    .header("User-Agent", UA_DESKTOP)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .header("Sec-Fetch-Dest", "iframe")
                    .header("Sec-Fetch-Mode", "navigate")
                    .header("Sec-Fetch-Site", "cross-site")
                    .build()
            )
            if (c != 200) {
                lastError = "HTTP $c"
                continue
            }
            val parsed = ReelParser.parseEmbedHtml(html)
            if (parsed.isNotEmpty()) {
                return parsed to ReelParser.parseEmbedCaption(html)
            }
            lastError = "no media in page"
        }
        error(lastError)
    }

    // Method C: Standard web page meta tags and embedded script JSON
    private fun viaPage(code: String): Pair<List<Media>, String> {
        val urls = listOf(
            "https://www.instagram.com/reel/$code/",
            "https://www.instagram.com/p/$code/"
        )
        var lastError = "login wall"
        for (url in urls) {
            val (c, html) = call(
                Request.Builder()
                    .url(url)
                    .header("User-Agent", UA_DESKTOP)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .build()
            )
            if (c != 200) {
                lastError = "HTTP $c"
                continue
            }
            val parsed = ReelParser.parsePageHtml(html)
            if (parsed.isNotEmpty()) {
                return parsed to ReelParser.parsePageCaption(html)
            }
            lastError = if (html.contains("login", ignoreCase = true)) "login wall" else "no media tags"
        }
        error(lastError)
    }

    /**
     * Fetches media for a public Instagram post/reel using HTTP methods A, B, C,
     * followed by the hidden WebView fallback (Method D) if HTTP methods fail.
     */
    suspend fun fetch(ctx: Context, link: String): FetchResult {
        val extracted = extractUrl(link)
        if (extracted.isBlank() || !ReelParser.isInstagramUrl(extracted)) {
            throw FetchException(
                userMessage = "That doesn't look like an Instagram post or reel link.",
                details = "[URL: invalid or unsupported domain]"
            )
        }

        val resolved = resolveLink(extracted)
        val code = ReelParser.extractShortcode(resolved)
            ?: ReelParser.extractShortcode(extracted)
            ?: throw FetchException(
                userMessage = "Couldn't find a post or reel code in that link.",
                details = "[URL: $resolved]"
            )

        val problems = mutableListOf<String>()

        // HTTP Methods A, B, C
        val httpMethods = listOf<Pair<String, (String) -> Pair<List<Media>, String>>>(
            "A" to ::viaGraphql,
            "B" to ::viaEmbed,
            "C" to ::viaPage
        )
        for ((name, fn) in httpMethods) {
            try {
                val (items, caption) = fn(code)
                if (items.isNotEmpty()) return FetchResult(code, items, name, caption)
                problems += "$name: empty"
            } catch (e: Exception) {
                problems += "$name: ${e.message ?: e.javaClass.simpleName}"
            }
        }

        // Method D: Hidden WebView fallback
        try {
            val (webItems, webCaption) = WebViewFetcher.fetch(ctx, code)
            if (webItems.isNotEmpty()) return FetchResult(code, webItems, "D", webCaption)
            problems += "D: no media via WebView"
        } catch (e: Exception) {
            problems += "D: ${e.message ?: e.javaClass.simpleName}"
        }

        throw FetchException(
            userMessage = "Couldn't fetch this post. Instagram may have blocked the request, rate-limited this network, or the post is private.",
            details = "[${problems.joinToString(" | ")}]"
        )
    }

    /**
     * Streams a media file straight into the Gallery (Movies/ReelSaver or Pictures/ReelSaver)
     * with real byte progress reporting, cancellation check, and automatic retry on transient network failure.
     */
    fun save(
        ctx: Context,
        m: Media,
        code: String,
        index: Int,
        quality: VideoQuality = VideoQuality.BEST,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): Uri {
        val targetUrl = m.urlFor(quality)
        if (!ReelParser.isAllowedMediaUrl(targetUrl)) {
            error("Blocked untrusted media URL")
        }
        val safeCode = ReelParser.sanitizeFileName(code, 40)
        val ext = if (m.isVideo) "mp4" else if (targetUrl.substringBefore('?').endsWith(".png", true)) "png" else "jpg"
        val mime = when (ext) {
            "mp4" -> "video/mp4"
            "png" -> "image/png"
            else -> "image/jpeg"
        }
        val name = "${if (m.isVideo) "reel" else "photo"}_${safeCode}_${index + 1}_${System.currentTimeMillis() % 100000}.$ext"
        val collection = if (m.isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val dir = (if (m.isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/" + FOLDER

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, dir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val resolver = ctx.contentResolver
        val uri = resolver.insert(collection, values) ?: error("Couldn't create file in Gallery")

        var lastError: Exception? = null
        val maxAttempts = 2
        for (attempt in 1..maxAttempts) {
            try {
                if (isCancelled()) throw IOException("Download cancelled")
                val req = Request.Builder()
                    .url(targetUrl)
                    .header("User-Agent", UA_DESKTOP)
                    .header("Referer", "https://www.instagram.com/")
                    .build()

                client.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) error("Download failed (HTTP ${r.code})")
                    val body = r.body ?: error("Empty response body")
                    val total = body.contentLength()
                    var downloaded = 0L
                    val buf = ByteArray(32 * 1024)

                    resolver.openOutputStream(uri)?.use { out ->
                        body.byteStream().use { input ->
                            while (true) {
                                if (isCancelled()) throw IOException("Download cancelled")
                                val read = input.read(buf)
                                if (read == -1) break
                                out.write(buf, 0, read)
                                downloaded += read
                                if (total > 0) {
                                    onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                                } else {
                                    onProgress(-1f) // indeterminate
                                }
                            }
                        }
                    } ?: error("Couldn't open Gallery output stream")
                }

                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                onProgress(1f)
                return uri
            } catch (e: Exception) {
                lastError = e
                if (isCancelled()) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw e
                }
                if (attempt < maxAttempts) {
                    Thread.sleep(700L)
                }
            }
        }

        runCatching { resolver.delete(uri, null, null) }
        throw (lastError ?: IOException("Download failed"))
    }

    /**
     * Downloads a video to a temp file, losslessly extracts its AAC audio track into an M4A file
     * using Android's built-in MediaExtractor + MediaMuxer (no extra deps), and saves it to
     * Music/ReelSaver via MediaStore.
     */
    fun saveAudio(
        ctx: Context,
        m: Media,
        code: String,
        quality: VideoQuality = VideoQuality.LOW,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): Uri {
        if (!m.isVideo) error("This post is a photo and has no audio track.")
        val targetUrl = m.urlFor(quality)
        if (!ReelParser.isAllowedMediaUrl(targetUrl)) {
            error("Blocked untrusted media URL")
        }
        val safeCode = ReelParser.sanitizeFileName(code, 40)
        val tmpVideo = File(ctx.cacheDir, "audio_src_${safeCode}_${System.currentTimeMillis()}.mp4")
        val tmpAudio = File(ctx.cacheDir, "audio_out_${safeCode}_${System.currentTimeMillis()}.m4a")
        val resolver = ctx.contentResolver
        var savedUri: Uri? = null

        try {
            // 1. Download video to temp file (0% -> 85%)
            val req = Request.Builder()
                .url(targetUrl)
                .header("User-Agent", UA_DESKTOP)
                .header("Referer", "https://www.instagram.com/")
                .build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) error("Download failed (HTTP ${r.code})")
                val body = r.body ?: error("Empty response body")
                val total = body.contentLength()
                var downloaded = 0L
                val buf = ByteArray(32 * 1024)
                tmpVideo.outputStream().use { out ->
                    body.byteStream().use { input ->
                        while (true) {
                            if (isCancelled()) throw IOException("Download cancelled")
                            val read = input.read(buf)
                            if (read == -1) break
                            out.write(buf, 0, read)
                            downloaded += read
                            if (total > 0) {
                                onProgress(((downloaded.toFloat() / total.toFloat()) * 0.85f).coerceIn(0f, 0.85f))
                            } else {
                                onProgress(-1f)
                            }
                        }
                    }
                }
            }

            if (isCancelled()) throw IOException("Download cancelled")
            onProgress(0.88f)

            // 2. Remux audio track into M4A container (88% -> 95%)
            extractAudioTrack(tmpVideo, tmpAudio, isCancelled)
            if (isCancelled()) throw IOException("Download cancelled")
            onProgress(0.95f)

            // 3. Save M4A into Music/ReelSaver via MediaStore
            val name = "audio_${safeCode}_${System.currentTimeMillis() % 100000}.m4a"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/$FOLDER")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Couldn't create audio file in Music folder")
            savedUri = uri
            resolver.openOutputStream(uri)?.use { out ->
                tmpAudio.inputStream().use { input -> input.copyTo(out, 32 * 1024) }
            } ?: error("Couldn't open output stream for audio")

            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            onProgress(1f)
            return uri
        } catch (e: Exception) {
            savedUri?.let { runCatching { resolver.delete(it, null, null) } }
            throw e
        } finally {
            runCatching { tmpVideo.delete() }
            runCatching { tmpAudio.delete() }
        }
    }

    private fun extractAudioTrack(inputFile: File, outputFile: File, isCancelled: () -> Boolean) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(inputFile.absolutePath)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || audioFormat == null) {
                error("This video doesn't have an audio track.")
            }

            extractor.selectTrack(audioTrackIndex)
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val maxSize = if (audioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(64 * 1024)
            } else {
                256 * 1024
            }
            val buffer = ByteBuffer.allocate(maxSize)
            val info = MediaCodec.BufferInfo()

            while (true) {
                if (isCancelled()) throw IOException("Download cancelled")
                info.offset = 0
                info.size = extractor.readSampleData(buffer, 0)
                if (info.size < 0) break
                info.presentationTimeUs = extractor.sampleTime
                info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                muxer.writeSampleData(muxTrack, buffer, info)
                extractor.advance()
            }
            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    /** Lists all photos, videos, and extracted audio saved in ReelSaver folders. */
    fun list(ctx: Context): List<DownloadedItem> {
        val out = mutableListOf<DownloadedItem>()
        val cols = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED
        )
        val sources = listOf(
            Triple(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, false),
            Triple(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false, false),
            Triple(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, false, true)
        )
        for ((base, video, audio) in sources) {
            runCatching {
                ctx.contentResolver.query(
                    base,
                    cols,
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                    arrayOf("%$FOLDER%"),
                    null
                )?.use { c ->
                    while (c.moveToNext()) {
                        out += DownloadedItem(
                            uri = ContentUris.withAppendedId(base, c.getLong(0)),
                            name = c.getString(1) ?: "media",
                            sizeMb = c.getLong(2) / 1048576.0,
                            date = c.getLong(3) * 1000L,
                            isVideo = video,
                            isAudio = audio
                        )
                    }
                }
            }
        }
        return out.sortedByDescending { it.date }
    }

    /** Returns count and total size in MB of saved ReelSaver media. */
    fun storageSummary(ctx: Context): Pair<Int, Double> {
        val items = list(ctx)
        return items.size to items.sumOf { it.sizeMb }
    }
}
