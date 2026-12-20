package com.reelsaver

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import okhttp3.OkHttpClient
import okhttp3.Request

object ReelDownloader {
    private val client = OkHttpClient()
    private const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
    const val FOLDER = "ReelSaver"

    fun shortcode(link: String) =
        Regex("instagram\\.com/(?:[^/]+/)?(?:reel|reels|p|tv)/([A-Za-z0-9_-]+)").find(link)?.groupValues?.get(1)

    private fun get(url: String): String? = runCatching {
        client.newCall(Request.Builder().url(url).header("User-Agent", UA).build())
            .execute().use { if (it.isSuccessful) it.body?.string() else null }
    }.getOrNull()

    /** Finds the direct .mp4 URL of a public reel. Instagram changes its pages often, so this may need updates. */
    fun videoUrl(link: String): Pair<String, String> {
        val code = shortcode(link) ?: error("That doesn't look like an Instagram Reel link")
        for (page in listOf("https://www.instagram.com/reel/$code/embed/captioned/", "https://www.instagram.com/reel/$code/")) {
            val html = get(page) ?: continue
            Regex("video_url\\\\*\"\\s*:\\s*\\\\*\"(https:[^\"]+?)\\\\*\"").find(html)?.let {
                return code to it.groupValues[1].replace("\\u0026", "&").replace("\\/", "/").replace("\\", "")
            }
            Regex("property=\"og:video\" content=\"([^\"]+)\"").find(html)?.let {
                return code to it.groupValues[1].replace("&amp;", "&")
            }
        }
        error("Couldn't find the video. The reel may be private, or Instagram changed its page.")
    }

    /** Streams the video straight into the phone's gallery (Movies/ReelSaver). No storage permission needed. */
    fun saveToGallery(ctx: Context, videoUrl: String, name: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "reel_$name.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("Couldn't create file")
        try {
            client.newCall(Request.Builder().url(videoUrl).header("User-Agent", UA).build()).execute().use { r ->
                if (!r.isSuccessful) error("Download failed (${r.code})")
                resolver.openOutputStream(uri)!!.use { out -> r.body!!.byteStream().copyTo(out) }
            }
        } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
        values.clear(); values.put(MediaStore.Video.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }

    data class Item(val uri: Uri, val name: String, val sizeMb: Double, val date: Long)

    fun list(ctx: Context): List<Item> {
        val out = mutableListOf<Item>()
        val proj = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DATE_ADDED)
        ctx.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, proj,
            "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?", arrayOf("%$FOLDER%"),
            "${MediaStore.Video.Media.DATE_ADDED} DESC"
        )?.use { c ->
            while (c.moveToNext()) out += Item(
                Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0).toString()),
                c.getString(1), c.getLong(2) / 1048576.0, c.getLong(3) * 1000
            )
        }
        return out
    }
}
