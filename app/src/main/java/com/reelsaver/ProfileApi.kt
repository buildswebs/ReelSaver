package com.reelsaver

import android.net.Uri
import android.webkit.CookieManager
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class Profile(
    val id: String,
    val username: String,
    val fullName: String,
    val pic: String
)

data class Highlight(
    val id: String,
    val title: String,
    val cover: String
)

data class Page(
    val items: List<Media>,
    val next: String?
)

/**
 * Login lives strictly in the WebView's own cookie jar.
 * The app never sees, reads, or stores the user's password.
 */
object InstaSession {
    private const val BASE = "https://www.instagram.com"

    fun cookies(): String? = runCatching {
        CookieManager.getInstance().getCookie(BASE)
    }.getOrNull()

    private fun cookie(name: String): String? =
        cookies()
            ?.split(";")
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("$name=") }
            ?.substringAfter("=")

    fun isLoggedIn(): Boolean = !cookie("sessionid").isNullOrBlank()
    fun csrf(): String = cookie("csrftoken") ?: ""

    fun logout() {
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }
    }
}

object ProfileApi {
    const val UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    private const val BASE = "https://www.instagram.com"

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun JSONObject.s(k: String): String =
        if (isNull(k)) "" else optString(k, "")

    private fun req(url: String, post: FormBody? = null): Request {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("X-IG-App-ID", "936619743392459")
            .header("X-CSRFToken", InstaSession.csrf())
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Referer", "$BASE/")
            .header("Cookie", InstaSession.cookies() ?: "")
        if (post != null) builder.post(post)
        return builder.build()
    }

    private fun json(r: Request): JSONObject = client.newCall(r).execute().use { resp ->
        val body = resp.body?.string().orEmpty()
        when {
            resp.code == 429 -> error("Instagram is rate-limiting you. Stop for an hour, then try again.")
            body.contains("checkpoint_required") -> error("Instagram wants you to verify your account. Open Instagram, confirm it's you, then log in again.")
            resp.code == 401 || resp.code == 403 || body.contains("login_required") -> error("Session expired. Please log in again.")
            !resp.isSuccessful -> error("Instagram returned HTTP ${resp.code}")
        }
        runCatching { JSONObject(body) }.getOrElse { error("Unexpected reply. Please log in again.") }
    }

    private fun parseItem(m: JSONObject): List<Media> {
        val car = m.optJSONArray("carousel_media")
        if (car != null && car.length() > 0) {
            return (0 until car.length()).flatMap { parseItem(car.getJSONObject(it)) }
        }
        val imgCandidates = m.optJSONObject("image_versions2")?.optJSONArray("candidates")
        val img = imgCandidates?.optJSONObject(0)?.s("url") ?: ""

        val videoVersions = m.optJSONArray("video_versions")
        val options = mutableListOf<MediaOption>()
        if (videoVersions != null) {
            for (i in 0 until videoVersions.length()) {
                val v = videoVersions.optJSONObject(i) ?: continue
                val u = v.s("url")
                if (u.startsWith("http")) {
                    val w = v.optInt("width", 0)
                    val h = v.optInt("height", 0)
                    options += MediaOption(
                        url = u,
                        label = if (w > 0 && h > 0) "${w}x$h" else "Quality ${i + 1}",
                        width = w,
                        height = h,
                        isVideo = true
                    )
                }
            }
        }
        val bestVid = options.maxByOrNull { it.width * it.height }?.url ?: ""

        return when {
            bestVid.isNotBlank() -> listOf(Media(bestVid, true, img, options))
            img.isNotBlank() -> listOf(Media(img, false, img))
            else -> emptyList()
        }
    }

    fun extractUsername(input: String): String {
        val trimmed = input.trim()
        val afterDomain = when {
            trimmed.contains("instagram.com/", ignoreCase = true) ->
                trimmed.substringAfter("instagram.com/")
            trimmed.contains("instagr.am/", ignoreCase = true) ->
                trimmed.substringAfter("instagr.am/")
            else -> trimmed
        }
        return afterDomain
            .substringBefore("/")
            .substringBefore("?")
            .substringBefore("#")
            .removePrefix("@")
            .trim()
    }

    fun profile(input: String): Profile {
        val name = extractUsername(input)
        if (name.isBlank()) error("Enter a username or profile link")
        val u = json(req("$BASE/api/v1/users/web_profile_info/?username=${Uri.encode(name)}"))
            .optJSONObject("data")
            ?.optJSONObject("user")
            ?: error("Account not found")
        if (u.optBoolean("is_private") && !u.optBoolean("followed_by_viewer")) {
            error("This account is private and your logged-in account doesn't follow it")
        }
        return Profile(
            id = u.s("id"),
            username = u.s("username"),
            fullName = u.s("full_name"),
            pic = u.s("profile_pic_url")
        )
    }

    fun posts(userId: String, maxId: String?): Page {
        val suffix = maxId?.let { "&max_id=${Uri.encode(it)}" } ?: ""
        val j = json(req("$BASE/api/v1/feed/user/$userId/?count=12$suffix"))
        val a = j.optJSONArray("items")
        val items = if (a == null) emptyList() else (0 until a.length()).flatMap {
            parseItem(a.getJSONObject(it))
        }
        val next = if (j.optBoolean("more_available")) j.s("next_max_id").ifBlank { null } else null
        return Page(items, next)
    }

    fun reels(userId: String, maxId: String?): Page {
        val form = FormBody.Builder()
            .add("target_user_id", userId)
            .add("page_size", "12")
            .apply { maxId?.let { add("max_id", it) } }
            .build()
        val j = json(req("$BASE/api/v1/clips/user/", form))
        val a = j.optJSONArray("items")
        val items = if (a == null) emptyList() else (0 until a.length()).flatMap { i ->
            a.getJSONObject(i).optJSONObject("media")?.let { parseItem(it) } ?: emptyList()
        }
        val paging = j.optJSONObject("paging_info")
        val next = if (paging?.optBoolean("more_available") == true) {
            paging.s("max_id").ifBlank { null }
        } else null
        return Page(items, next)
    }

    private fun reelItems(reelId: String): List<Media> {
        val j = json(req("$BASE/api/v1/feed/reels_media/?reel_ids=${Uri.encode(reelId)}"))
        val a = j.optJSONArray("reels_media")?.optJSONObject(0)?.optJSONArray("items")
            ?: j.optJSONObject("reels")?.optJSONObject(reelId)?.optJSONArray("items")
        return if (a == null) emptyList() else (0 until a.length()).flatMap {
            parseItem(a.getJSONObject(it))
        }
    }

    fun stories(userId: String): List<Media> = reelItems(userId)

    fun highlightItems(id: String): List<Media> = reelItems(id)

    fun highlights(userId: String): List<Highlight> {
        val a = json(req("$BASE/api/v1/highlights/$userId/highlights_tray/"))
            .optJSONArray("tray") ?: return emptyList()
        return (0 until a.length()).map {
            val h = a.getJSONObject(it)
            Highlight(
                id = h.s("id"),
                title = h.s("title"),
                cover = h.optJSONObject("cover_media")
                    ?.optJSONObject("cropped_image_version")
                    ?.s("url") ?: ""
            )
        }
    }
}
