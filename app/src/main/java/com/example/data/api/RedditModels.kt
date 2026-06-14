package com.example.data.api

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class RedditResponse(
    val data: RedditListingData?
)

@JsonClass(generateAdapter = true)
data class RedditListingData(
    val children: List<RedditChild>?,
    val after: String?
)

@JsonClass(generateAdapter = true)
data class RedditChild(
    val data: RedditPost?
)

@JsonClass(generateAdapter = true)
data class RedditPost(
    val id: String, // Ensure id is present or fallback
    val title: String?,
    val subreddit: String?,
    val url: String?,
    val thumbnail: String?,
    val is_self: Boolean?,
    val over_18: Boolean?,
    val permalink: String?,
    val created_utc: Double? = null,
    val author: String? = null,
    val score: Int? = null
)

data class RedditPostsPage(
    val posts: List<RedditPost>,
    val after: String?
)
