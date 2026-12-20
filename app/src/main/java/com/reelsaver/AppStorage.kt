package com.reelsaver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Lightweight local storage backed by SharedPreferences and org.json (no extra deps). */
object AppStorage {
    private const val PREFS = "reel_saver_prefs"
    private const val KEY_HISTORY = "history_json"
    private const val KEY_QUALITY = "default_quality"
    private const val KEY_NOTIFICATIONS = "notifications_enabled"
    private const val KEY_THEME = "theme_mode"
    private const val MAX_HISTORY = 100

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // --- Settings ---

    fun getDefaultQuality(ctx: Context): VideoQuality {
        val raw = prefs(ctx).getString(KEY_QUALITY, VideoQuality.BEST.name)
        return runCatching { VideoQuality.valueOf(raw ?: VideoQuality.BEST.name) }.getOrDefault(VideoQuality.BEST)
    }

    fun setDefaultQuality(ctx: Context, quality: VideoQuality) {
        prefs(ctx).edit().putString(KEY_QUALITY, quality.name).apply()
    }

    fun getNotificationsEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_NOTIFICATIONS, true)

    fun setNotificationsEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_NOTIFICATIONS, enabled).apply()
    }

    fun getThemeMode(ctx: Context): ThemeMode {
        val raw = prefs(ctx).getString(KEY_THEME, ThemeMode.SYSTEM.name)
        return runCatching { ThemeMode.valueOf(raw ?: ThemeMode.SYSTEM.name) }.getOrDefault(ThemeMode.SYSTEM)
    }

    fun setThemeMode(ctx: Context, mode: ThemeMode) {
        prefs(ctx).edit().putString(KEY_THEME, mode.name).apply()
    }

    // --- History ---

    fun getHistory(ctx: Context): List<HistoryEntry> {
        val raw = prefs(ctx).getString(KEY_HISTORY, "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                HistoryEntry(
                    id = o.optString("id", ""),
                    url = o.optString("url", ""),
                    shortcode = o.optString("shortcode", ""),
                    mediaType = o.optString("mediaType", "Post"),
                    itemCount = o.optInt("itemCount", 1),
                    dateMillis = o.optLong("dateMillis", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }

    fun addHistory(
        ctx: Context,
        url: String,
        shortcode: String,
        mediaType: String,
        itemCount: Int
    ) {
        val cleanUrl = ReelParser.stripTrackingParams(ReelParser.extractUrl(url))
        val entry = HistoryEntry(
            id = UUID.randomUUID().toString(),
            url = cleanUrl,
            shortcode = shortcode,
            mediaType = mediaType,
            itemCount = itemCount,
            dateMillis = System.currentTimeMillis()
        )
        val updated = (listOf(entry) + getHistory(ctx)).take(MAX_HISTORY)
        saveHistory(ctx, updated)
    }

    fun deleteHistoryItem(ctx: Context, id: String) {
        saveHistory(ctx, getHistory(ctx).filterNot { it.id == id })
    }

    fun clearHistory(ctx: Context) {
        saveHistory(ctx, emptyList())
    }

    private fun saveHistory(ctx: Context, items: List<HistoryEntry>) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("url", item.url)
                    .put("shortcode", item.shortcode)
                    .put("mediaType", item.mediaType)
                    .put("itemCount", item.itemCount)
                    .put("dateMillis", item.dateMillis)
            )
        }
        prefs(ctx).edit().putString(KEY_HISTORY, arr.toString()).apply()
    }
}
