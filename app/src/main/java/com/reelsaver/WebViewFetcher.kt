package com.reelsaver

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Hidden off-screen WebView fallback (Method D).
 * Loads Instagram's public embed page with a real browser engine (Chrome TLS fingerprint + JS),
 * intercepts CDN video URLs, and inspects the rendered DOM for media.
 */
object WebViewFetcher {

    private const val TIMEOUT_MS = 16_000L
    private const val POLL_INTERVAL_MS = 900L

    private val EXTRACT_JS = """
        (function() {
            var result = { videos: [], images: [], thumb: '', caption: '' };
            try {
                var vids = document.querySelectorAll('video');
                for (var i = 0; i < vids.length; i++) {
                    var src = vids[i].currentSrc || vids[i].src || '';
                    if (src && src.indexOf('http') === 0) result.videos.push(src);
                    if (vids[i].poster && vids[i].poster.indexOf('http') === 0) result.thumb = vids[i].poster;
                    var sources = vids[i].querySelectorAll('source');
                    for (var j = 0; j < sources.length; j++) {
                        if (sources[j].src && sources[j].src.indexOf('http') === 0) result.videos.push(sources[j].src);
                    }
                }
                var ogv = document.querySelector('meta[property="og:video"], meta[property="og:video:secure_url"]');
                if (ogv && ogv.content && ogv.content.indexOf('http') === 0) result.videos.push(ogv.content);
                var ogi = document.querySelector('meta[property="og:image"]');
                if (ogi && ogi.content && ogi.content.indexOf('http') === 0 && !result.thumb) result.thumb = ogi.content;

                var capEl = document.querySelector('.Caption');
                if (capEl && capEl.innerText) result.caption = capEl.innerText.trim();
                if (!result.caption) {
                    var ogd = document.querySelector('meta[property="og:description"]');
                    if (ogd && ogd.content) result.caption = ogd.content.trim();
                }

                var embedImgs = document.querySelectorAll('img.EmbeddedMediaImage, article img');
                for (var k = 0; k < embedImgs.length; k++) {
                    var isrc = embedImgs[k].currentSrc || embedImgs[k].src || '';
                    if (isrc && isrc.indexOf('http') === 0 && isrc.indexOf('static.cdninstagram') === -1 && isrc.indexOf('rsrc.php') === -1) {
                        result.images.push(isrc);
                    }
                }

                var html = document.documentElement ? document.documentElement.innerHTML : '';
                var m = html.match(/"video_url"\\*:\s*\\*"(https:[^"]+?)\\*"/);
                if (m && m[1]) result.videos.push(m[1]);
                var m2 = html.match(/video_url\\*":\s*\\*"(https:[^"]+?)\\*"/);
                if (m2 && m2[1]) result.videos.push(m2[1]);
            } catch (e) {}
            return JSON.stringify(result);
        })();
    """.trimIndent()

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun fetch(ctx: Context, code: String): Pair<List<Media>, String> =
        suspendCancellableCoroutine { cont ->
            val mainHandler = Handler(Looper.getMainLooper())
            val done = AtomicBoolean(false)
            val capturedVideos = CopyOnWriteArrayList<String>()
            val urlsToTry = listOf(
                "https://www.instagram.com/p/$code/embed/captioned/",
                "https://www.instagram.com/reel/$code/embed/"
            )
            var currentIndex = 0
            var webView: WebView? = null
            var pollRunnable: Runnable? = null

            fun cleanup() {
                mainHandler.post {
                    pollRunnable?.let { mainHandler.removeCallbacks(it) }
                    runCatching {
                        webView?.stopLoading()
                        webView?.webViewClient = WebViewClient()
                        webView?.loadUrl("about:blank")
                        webView?.removeAllViews()
                        webView?.destroy()
                    }
                    webView = null
                }
            }

            fun finish(items: List<Media>, caption: String = "") {
                if (done.compareAndSet(false, true)) {
                    cleanup()
                    if (cont.isActive) cont.resume(items to caption)
                }
            }

            val timeoutRunnable = Runnable {
                val fallback = capturedVideos.distinct()
                    .filter { it.startsWith("http") }
                    .map { Media(it, true, "") }
                finish(fallback)
            }
            mainHandler.postDelayed(timeoutRunnable, TIMEOUT_MS)

            cont.invokeOnCancellation {
                mainHandler.removeCallbacks(timeoutRunnable)
                cleanup()
            }

            mainHandler.post {
                try {
                    val wv = WebView(ctx).apply {
                        visibility = View.GONE
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mediaPlaybackRequiresUserGesture = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.loadsImagesAutomatically = false
                        settings.blockNetworkImage = true
                    }
                    webView = wv

                    fun probeDom(attempt: Int) {
                        if (done.get()) return
                        // Prefer intercepted CDN video URLs immediately if already captured
                        val intercepted = capturedVideos.distinct().filter { it.startsWith("http") }
                        wv.evaluateJavascript(EXTRACT_JS) { raw ->
                            if (done.get()) return@evaluateJavascript
                            val (parsed, caption) = parseJsResult(raw, intercepted)
                            if (parsed.isNotEmpty()) {
                                mainHandler.removeCallbacks(timeoutRunnable)
                                finish(parsed, caption)
                                return@evaluateJavascript
                            }
                            if (attempt < 5) {
                                val next = Runnable { probeDom(attempt + 1) }
                                pollRunnable = next
                                mainHandler.postDelayed(next, POLL_INTERVAL_MS)
                            } else if (currentIndex + 1 < urlsToTry.size) {
                                currentIndex++
                                wv.loadUrl(urlsToTry[currentIndex])
                            } else {
                                mainHandler.removeCallbacks(timeoutRunnable)
                                finish(emptyList())
                            }
                        }
                    }

                    wv.webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val reqUrl = request?.url?.toString().orEmpty()
                            if (isDirectVideoUrl(reqUrl)) {
                                capturedVideos.add(reqUrl)
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            if (done.get()) return
                            val start = Runnable { probeDom(0) }
                            pollRunnable = start
                            mainHandler.postDelayed(start, 600L)
                        }
                    }

                    wv.loadUrl(urlsToTry[currentIndex])
                } catch (_: Throwable) {
                    mainHandler.removeCallbacks(timeoutRunnable)
                    finish(emptyList())
                }
            }
        }

    private fun isDirectVideoUrl(url: String): Boolean {
        val lower = url.lowercase()
        val isMetaCdn = lower.contains("cdninstagram.com") || lower.contains("fbcdn.net")
        val isMp4 = lower.contains(".mp4")
        return isMetaCdn && isMp4
    }

    private fun parseJsResult(raw: String?, interceptedVideos: List<String>): Pair<List<Media>, String> {
        val videos = mutableListOf<String>()
        val images = mutableListOf<String>()
        var thumb = ""
        var caption = ""

        videos += interceptedVideos

        if (!raw.isNullOrBlank() && raw != "null") {
            runCatching {
                val unwrapped = if (raw.startsWith("\"")) {
                    JSONTokener(raw).nextValue() as? String ?: raw
                } else raw
                val obj = JSONObject(unwrapped)
                thumb = ReelParser.cleanMediaUrl(obj.optString("thumb", ""))
                caption = obj.optString("caption", "").trim()
                obj.optJSONArray("videos")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val u = ReelParser.cleanMediaUrl(arr.optString(i, ""))
                        if (u.startsWith("http")) videos += u
                    }
                }
                obj.optJSONArray("images")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val u = ReelParser.cleanMediaUrl(arr.optString(i, ""))
                        if (u.startsWith("http")) images += u
                    }
                }
            }
        }

        val cleanVideos = videos.distinct().filter { it.startsWith("http") && !it.endsWith(".jpg") }
        if (cleanVideos.isNotEmpty()) {
            return listOf(Media(cleanVideos.first(), true, thumb)) to caption
        }
        val cleanImages = images.distinct().filter { it.startsWith("http") }
        if (cleanImages.isNotEmpty()) {
            return cleanImages.map { Media(it, false, it) } to caption
        }
        return emptyList<Media>() to caption
    }
}
