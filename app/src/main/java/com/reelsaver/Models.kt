package com.reelsaver

import android.net.Uri

/** A single selectable quality variant for a video or image. */
data class MediaOption(
    val url: String,
    val label: String,
    val width: Int = 0,
    val height: Int = 0,
    val isVideo: Boolean = true
)

/** One downloadable photo or video belonging to a post/reel. */
data class Media(
    val url: String,
    val isVideo: Boolean,
    val thumb: String,
    val options: List<MediaOption> = emptyList()
) {
    /** Returns the best matching URL for the requested quality preference. */
    fun urlFor(quality: VideoQuality): String {
        val candidates = options.filter { it.isVideo == isVideo && it.url.isNotBlank() }
        if (candidates.size <= 1) return url
        val sorted = candidates.sortedByDescending { it.width * it.height }
        return when (quality) {
            VideoQuality.BEST -> sorted.first().url
            VideoQuality.MEDIUM -> sorted[sorted.size / 2].url
            VideoQuality.LOW -> sorted.last().url
        }
    }
}

/** An item already saved in the device Gallery / Music (MediaStore). */
data class DownloadedItem(
    val uri: Uri,
    val name: String,
    val sizeMb: Double,
    val date: Long,
    val isVideo: Boolean,
    val isAudio: Boolean = false
)

/** A record of a download attempt stored locally in History. */
data class HistoryEntry(
    val id: String,
    val url: String,
    val shortcode: String,
    val mediaType: String,
    val itemCount: Int,
    val dateMillis: Long
)

enum class VideoQuality(val label: String, val description: String) {
    BEST("Best", "Highest available resolution"),
    MEDIUM("Balanced", "Good quality, smaller file size"),
    LOW("Data Saver", "Lowest available resolution")
}

enum class ThemeMode(val label: String) {
    SYSTEM("System default"),
    LIGHT("Light"),
    DARK("Dark")
}

/** Exception that carries both a friendly message and per-method diagnostic details. */
class FetchException(
    val userMessage: String,
    val details: String
) : Exception("$userMessage\n$details")

/** Result of fetching an Instagram post or reel. */
data class FetchResult(
    val shortcode: String,
    val items: List<Media>,
    val sourceMethod: String,
    val caption: String = ""
)
