package com.example.data.api

import com.squareup.moshi.JsonClass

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

/** Arctic Shift `/api/posts/search` envelope; [data] is null when [error] is set. */
@JsonClass(generateAdapter = true)
data class ArcticPostsResponse(
    val data: List<ArcticPost>?,
    val error: String? = null
)

@JsonClass(generateAdapter = true)
data class ArcticPost(
    val id: String,
    val title: String?,
    val subreddit: String?,
    val url: String?,
    val post_hint: String?,
    val over_18: Boolean?,
    val score: Int?,
    val created_utc: Double?,
    val author: String?
) {
    companion object {
        /** The API rejects unknown field names (e.g. permalink, is_self) with HTTP 400. */
        const val FIELDS = "id,title,subreddit,url,post_hint,over_18,score,created_utc,author"
    }
}
