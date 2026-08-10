package com.example.data.api

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class JsonFeedResponse(
    val title: String?,
    val items: List<JsonFeedItem>?
)

@JsonClass(generateAdapter = true)
data class JsonFeedItem(
    val guid: String?,
    val url: String?,
    val title: String?,
    val content_html: String?,
    val date_published: String?,
    val author: JsonFeedAuthor?
)

@JsonClass(generateAdapter = true)
data class JsonFeedAuthor(
    val name: String?
)

@JsonClass(generateAdapter = true)
data class MemeApiResponse(
    val count: Int,
    val memes: List<MemeApiPost>?
)

@JsonClass(generateAdapter = true)
data class MemeApiPost(
    val postLink: String?,
    val subreddit: String?,
    val title: String?,
    val url: String?,
    val nsfw: Boolean?,
    val spoiler: Boolean?,
    val author: String?,
    val ups: Int?,
    val preview: List<String>?
)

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

fun getUtcFromRedditId(idStr: String): Double {
    val cleanId = idStr.trim().lowercase().substringAfter("t3_")
    return try {
        val idVal = cleanId.toLong(36)
        // Reddit submissions base36 sequential sequence.
        // Target: "1ucldg4" (June 22, 2026 14:00 UTC -> 1782143622.0)
        val targetId = 4013101612L
        val targetUtc = 1782143622.0
        val currentUtc = System.currentTimeMillis() / 1000.0
        val diffInSeconds = (idVal - targetId) * 0.025 // ~40 posts per second across all subreddits
        val calculated = targetUtc + diffInSeconds
        if (calculated > currentUtc) {
            currentUtc
        } else {
            calculated
        }
    } catch (e: Exception) {
        // Stable timestamp fallback based on hashcode
        val seed = cleanId.hashCode().toLong()
        val randomOffset = Math.abs(seed % 604800) // within last week
        (System.currentTimeMillis() / 1000.0) - randomOffset
    }
}

fun JsonFeedItem.toRedditPost(subredditName: String): RedditPost {
    val srcRegex = """src="([^"]+)"""".toRegex()
    val matchResult = content_html?.let { srcRegex.find(it) }
    var imageUrl = matchResult?.groupValues?.get(1)?.replace("&amp;", "&")
    
    val linkRegex = """<span><a href="([^"]+)">\[link\]</a></span>""".toRegex()
    val linkMatch = content_html?.let { linkRegex.find(it) }
    val linkUrl = linkMatch?.groupValues?.get(1)

    val idStr = guid ?: url?.hashCode().toString()

    return RedditPost(
        id = idStr,
        title = title,
        subreddit = subredditName,
        url = imageUrl ?: linkUrl,
        thumbnail = imageUrl,
        is_self = false,
        over_18 = false,
        permalink = url,
        created_utc = parseIso8601ToUtc(date_published) ?: getUtcFromRedditId(idStr),
        author = author?.name,
        score = 10,
        preview = null
    )
}

fun MemeApiPost.toRedditPost(): RedditPost {
    val idStr = postLink?.substringAfterLast("/") ?: url?.hashCode().toString()
    val thumb = if (!preview.isNullOrEmpty()) {
        preview.getOrNull(2) ?: preview.last()
    } else url

    return RedditPost(
        id = idStr,
        title = title,
        subreddit = subreddit,
        url = url,
        thumbnail = thumb,
        is_self = false,
        over_18 = nsfw,
        permalink = postLink,
        created_utc = getUtcFromRedditId(idStr),
        author = author,
        score = ups,
        preview = null
    )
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

data class RedditPostsPage(
    val posts: List<RedditPost>,
    val after: String?
)
