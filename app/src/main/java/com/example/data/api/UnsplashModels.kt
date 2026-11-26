package com.example.data.api

import com.squareup.moshi.JsonClass

/**
 * Parses an ISO-8601 date string (as returned by Unsplash `created_at`) into a UTC epoch-seconds value.
 *
 * Returns null when the input is blank or unparseable. Callers MUST treat null as
 * "unknown timestamp" and never substitute a fabricated value — a real timestamp is
 * the only thing that makes "sort by newest" trustworthy.
 */
fun parseIso8601ToUtc(dateStr: String?): Double? {
    if (dateStr.isNullOrBlank()) return null
    return try {
        // Instant.parse handles standard "Z" or offsets
        val instant = java.time.Instant.parse(dateStr)
        instant.epochSecond.toDouble()
    } catch (e: Exception) {
        try {
            val offsetDateTime = java.time.OffsetDateTime.parse(dateStr)
            offsetDateTime.toInstant().epochSecond.toDouble()
        } catch (e2: Exception) {
            null
        }
    }
}

const val PIXEL_MIN_WIDTH = 1080
const val PIXEL_MIN_HEIGHT = 2424

@JsonClass(generateAdapter = true)
data class UnsplashUrlsDto(
    val regular: String? = null,
    val full: String? = null,
    val raw: String? = null
)

@JsonClass(generateAdapter = true)
data class UnsplashUserLinksDto(val html: String? = null)

@JsonClass(generateAdapter = true)
data class UnsplashUserDto(
    val name: String? = null,
    val links: UnsplashUserLinksDto? = null
)

@JsonClass(generateAdapter = true)
data class UnsplashLinksDto(val download_location: String? = null)

@JsonClass(generateAdapter = true)
data class UnsplashPhotoDto(
    val id: String,
    val alt_description: String? = null,
    val description: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val blur_hash: String? = null,
    val created_at: String? = null,
    val urls: UnsplashUrlsDto? = null,
    val user: UnsplashUserDto? = null,
    val links: UnsplashLinksDto? = null
)

@JsonClass(generateAdapter = true)
data class UnsplashSearchDto(
    val total: Int? = null,
    val total_pages: Int? = null,
    val results: List<UnsplashPhotoDto>? = null
)

@JsonClass(generateAdapter = true)
data class UnsplashTopicDto(
    val id: String,
    val slug: String,
    val title: String
)

/** App-side photo model. [createdAt] is epoch seconds, or null when Unsplash gave none. */
data class UnsplashPhoto(
    val id: String,
    val title: String,
    val category: String,
    val previewUrl: String,
    val fullUrl: String,
    val width: Int,
    val height: Int,
    val authorName: String,
    val authorUrl: String,
    val downloadLocationUrl: String,
    val createdAt: Double?
)

data class UnsplashPage(
    val photos: List<UnsplashPhoto>,
    val page: Int,
    val hasMore: Boolean
)

fun UnsplashPhotoDto.meetsQuality(allowLandscape: Boolean): Boolean {
    val w = width ?: return false
    val h = height ?: return false
    if (w < PIXEL_MIN_WIDTH || h < PIXEL_MIN_HEIGHT) return false
    return allowLandscape || h > w
}

fun UnsplashPhotoDto.toPhoto(category: String): UnsplashPhoto {
    val preview = urls?.regular ?: urls?.full ?: urls?.raw.orEmpty()
    val full = urls?.full ?: urls?.raw ?: preview
    return UnsplashPhoto(
        id = id,
        title = (alt_description ?: description ?: "Untitled Wallpaper").trim(),
        category = category,
        previewUrl = preview,
        fullUrl = full,
        width = width ?: PIXEL_MIN_WIDTH,
        height = height ?: PIXEL_MIN_HEIGHT,
        authorName = user?.name ?: "Unsplash Creator",
        authorUrl = user?.links?.html ?: "https://unsplash.com",
        downloadLocationUrl = links?.download_location.orEmpty(),
        // Real timestamp only; null stays null so "newest first" never lies.
        createdAt = parseIso8601ToUtc(created_at)
    )
}

/** Unsplash API guidelines: link to the author with UTM referral params. */
fun attributionUrl(authorUrl: String): String {
    val separator = if (authorUrl.contains('?')) "&" else "?"
    return "$authorUrl${separator}utm_source=personal_wallpaper_app&utm_medium=referral"
}
