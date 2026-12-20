package com.reelsaver

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.TimeUnit

data class Media(val url: String, val isVideo: Boolean, val thumb: String)
data class Item(val uri: Uri, val name: String, val sizeMb: Double, val date: Long, val isVideo: Boolean)

object ReelDownloader {
    const val FOLDER = "ReelSaver"
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    fun extractUrl(text: String): String = Regex("https?://\\S+").find(text)?.value ?: text.trim()

    private fun shortcode(link: String): String? =
        Regex("instagram\\.com/(?:[^/?#]+/)?(?:reel|reels|p|tv)/([A-Za-z0-9_-]+)").find(link)?.groupValues?.get(1)

    private fun call(req: Request): Pair<Int, String> =
        client.newCall(req).execute().use { it.code to (it.body?.string() ?: "") }

    private fun JSONObject.str(k: String): String = if (isNull(k)) "" else optString(k)
    private fun clean(s: String) = s.replace("\\u0026", "&").replace("\\/", "/").replace("\\", "").replace("&amp;", "&")

    /** Turns an Instagram media node into a list of photos/videos (carousels become several). */
    private fun parseNode(n: JSONObject): List<Media> {
        val kids = n.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges")
        if (kids != null && kids.length() > 0)
            return (0 until kids.length()).flatMap { parseNode(kids.getJSONObject(it).getJSONObject("node")) }
        val img = n.str("display_url"); val vid = n.str("video_url")
        return when {
            vid.isNotBlank() -> listOf(Media(vid, true, img))
            img.isNotBlank() -> listOf(Media(img, false, img))
            else -> emptyList()
        }
    }

    // Method 1: Instagram's web GraphQL endpoint (handles reels, photos and multi-photo posts)
    private fun viaGraphql(code: String): List<Media> {
        val vars = JSONObject().put("shortcode", code).put("fetch_tagged_user_count", JSONObject.NULL)
            .put("hoisted_comment_id", JSONObject.NULL).put("hoisted_reply_id", JSONObject.NULL)
        val body = FormBody.Builder()
            .add("av", "0").add("__d", "www").add("__user", "0").add("__a", "1").add("__req", "3")
            .add("dpr", "3").add("__ccg", "GOOD").add("lsd", "AVqbxe3J_YA").add("jazoest", "2957")
            .add("fb_api_caller_class", "RelayModern")
            .add("fb_api_req_friendly_name", "PolarisPostActionLoadPostQueryQuery")
            .add("variables", vars.toString()).add("server_timestamps", "true")
            .add("doc_id", "8845758582119845").build()
        val req = Request.Builder().url("https://www.instagram.com/graphql/query").post(body)
            .header("User-Agent", UA).header("X-IG-App-ID", "936619743392459")
            .header("X-FB-LSD", "AVqbxe3J_YA").header("X-ASBD-ID", "129477")
            .header("Origin", "https://www.instagram.com").header("Referer", "https://www.instagram.com/p/$code/").build()
        val (c, t) = call(req)
        if (c != 200) error("HTTP $c")
        val media = JSONObject(t.removePrefix("for (;;);")).optJSONObject("data")?.optJSONObject("xdt_shortcode_media")
            ?: error("no post data (private or blocked)")
        return parseNode(media)
    }

    // Method 2: the public embed page
    private fun viaEmbed(code: String): List<Media> {
        val (c, html) = call(Request.Builder().url("https://www.instagram.com/p/$code/embed/captioned/")
            .header("User-Agent", UA).header("Accept-Language", "en-US,en;q=0.9").build())
        if (c != 200) error("HTTP $c")
        Regex("\"contextJSON\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(html)?.let { m ->
            runCatching {
                val decoded = JSONTokener("\"" + m.groupValues[1] + "\"").nextValue() as String
                val media = JSONObject(decoded).optJSONObject("gql_data")?.optJSONObject("shortcode_media")
                if (media != null) parseNode(media).takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        Regex("video_url\\\\*\"\\s*:\\s*\\\\*\"(https:[^\"]+?)\\\\*\"").find(html)?.let {
            return listOf(Media(clean(it.groupValues[1]), true, ""))
        }
        Regex("class=\"EmbeddedMediaImage\"[^>]*src=\"([^\"]+)\"").find(html)?.let {
            val u = clean(it.groupValues[1]); return listOf(Media(u, false, u))
        }
        error("no media in page")
    }

    // Method 3: the normal page's og:video tag
    private fun viaPage(code: String): List<Media> {
        val (c, html) = call(Request.Builder().url("https://www.instagram.com/p/$code/").header("User-Agent", UA).build())
        if (c != 200) error("HTTP $c")
        val v = Regex("<meta[^>]+property=\"og:video\"[^>]+content=\"([^\"]+)\"").find(html)?.groupValues?.get(1)
            ?: error("login wall")
        return listOf(Media(v.replace("&amp;", "&"), true, ""))
    }

    /** Returns the post's shortcode and all its photos/videos. */
    fun fetch(link: String): Pair<String, List<Media>> {
        val code = shortcode(extractUrl(link)) ?: error("That doesn't look like an Instagram post or reel link")
        val problems = mutableListOf<String>()
        val methods = listOf<Pair<String, (String) -> List<Media>>>("A" to ::viaGraphql, "B" to ::viaEmbed, "C" to ::viaPage)
        for ((name, f) in methods) {
            try {
                val r = f(code)
                if (r.isNotEmpty()) return code to r
                problems += "$name: empty"
            } catch (e: Exception) { problems += "$name: ${e.message}" }
        }
        error("Couldn't fetch this post. Instagram may have blocked the request or the post is private.\n[${problems.joinToString(" | ")}]")
    }

    /** Streams the file straight into the Gallery: videos -> Movies/ReelSaver, photos -> Pictures/ReelSaver. */
    fun save(ctx: Context, m: Media, code: String, index: Int): Uri {
        val ext = if (m.isVideo) "mp4" else if (m.url.substringBefore('?').endsWith(".png")) "png" else "jpg"
        val mime = when (ext) { "mp4" -> "video/mp4"; "png" -> "image/png"; else -> "image/jpeg" }
        val name = "${if (m.isVideo) "reel" else "photo"}_${code}_${index + 1}_${System.currentTimeMillis() % 100000}.$ext"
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
        try {
            client.newCall(Request.Builder().url(m.url).header("User-Agent", UA).build()).execute().use { r ->
                if (!r.isSuccessful) error("Download failed (HTTP ${r.code})")
                resolver.openOutputStream(uri)!!.use { out -> r.body!!.byteStream().copyTo(out, 64 * 1024) }
            }
        } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
        values.clear(); values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }

    fun list(ctx: Context): List<Item> {
        val out = mutableListOf<Item>()
        val cols = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED)
        val sources = listOf(MediaStore.Video.Media.EXTERNAL_CONTENT_URI to true, MediaStore.Images.Media.EXTERNAL_CONTENT_URI to false)
        for ((base, video) in sources) {
            ctx.contentResolver.query(base, cols, "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("%$FOLDER%"), null)?.use { c ->
                while (c.moveToNext()) out += Item(ContentUris.withAppendedId(base, c.getLong(0)), c.getString(1), c.getLong(2) / 1048576.0, c.getLong(3) * 1000, video)
            }
        }
        return out.sortedByDescending { it.date }
    }
}
