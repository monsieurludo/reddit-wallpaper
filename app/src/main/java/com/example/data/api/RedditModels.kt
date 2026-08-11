package com.example.data.api

import com.squareup.moshi.JsonClass

/**
 * Parses an ISO-8601 date string (as returned by Reddit RSS <published>/<updated>
 * and the JSON API) into a UTC epoch-seconds value.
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

@JsonClass(generateAdapter = true)
data class RedditListingResponse(
    val data: RedditListingData?
)

@JsonClass(generateAdapter = true)
data class RedditListingData(
    val children: List<RedditListingChild>?,
    val after: String?,
    val before: String? = null
)

@JsonClass(generateAdapter = true)
data class RedditListingChild(
    val kind: String?,
    val data: RedditPost?
)

@JsonClass(generateAdapter = true)
data class RedditPost(
    val id: String,
    val title: String?,
    val subreddit: String?,
    val url: String?,
    val thumbnail: String?,
    val is_self: Boolean?,
    val over_18: Boolean?,
    val permalink: String?,
    val created_utc: Double? = null,
    val author: String? = null,
    val score: Int? = null,
    val preview: RedditPreview? = null
)

@JsonClass(generateAdapter = true)
data class RedditPreview(
    val images: List<RedditPreviewImage>?
)

@JsonClass(generateAdapter = true)
data class RedditPreviewImage(
    val source: RedditPreviewSource?,
    val resolutions: List<RedditPreviewSource>? = null
)

@JsonClass(generateAdapter = true)
data class RedditPreviewSource(
    val url: String?,
    val width: Int?,
    val height: Int?
)

val RedditPost.mediumImageUrl: String
    get() {
        val resolutions = preview?.images?.firstOrNull()?.resolutions
        if (!resolutions.isNullOrEmpty()) {
            val targetRes = resolutions.find { it.width != null && it.width >= 320 } ?: resolutions.last()
            if (targetRes.url != null) {
                return targetRes.url.replace("&amp;", "&")
            }
        }
        val t = thumbnail.orEmpty()
        if (t.startsWith("http")) return t.replace("&amp;", "&")
        return url.orEmpty().replace("&amp;", "&")
    }

/**
 * A page of posts plus the cursor needed to fetch the next page.
 * [after] is a Reddit fullname (e.g. "t3_abc123") for both RSS and JSON paths;
 * null means there are no more pages.
 */
data class RedditPostsPage(
    val posts: List<RedditPost>,
    val after: String?
)
