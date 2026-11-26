package com.example.data.repository

import com.example.data.api.UnsplashPhoto
import com.example.data.db.FavoriteImage

/** Saved pictures keep the full-res URL in `url` and the preview in `thumbnailUrl`. */
fun UnsplashPhoto.toFavorite() = FavoriteImage(
    id = id,
    title = title,
    subreddit = category, // legacy column name: holds the category label
    url = fullUrl,
    thumbnailUrl = previewUrl,
    authorName = authorName,
    authorUrl = authorUrl,
    downloadLocationUrl = downloadLocationUrl
)

/** Works for legacy Reddit favorites too: they just have blank author fields. */
fun FavoriteImage.toPhoto() = UnsplashPhoto(
    id = id,
    title = title,
    category = subreddit,
    previewUrl = thumbnailUrl.ifBlank { url },
    fullUrl = url,
    width = 0,
    height = 0,
    authorName = authorName,
    authorUrl = authorUrl,
    downloadLocationUrl = downloadLocationUrl,
    createdAt = addedAt / 1000.0
)
