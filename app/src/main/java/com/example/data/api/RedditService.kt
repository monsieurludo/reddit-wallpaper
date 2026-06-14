package com.example.data.api

import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.concurrent.TimeUnit

interface RedditService {
    @GET("r/{subreddit}/hot.json")
    suspend fun getSubredditPosts(
        @Path("subreddit") subreddit: String,
        @Query("limit") limit: Int = 50,
        @Query("after") after: String? = null
    ): RedditResponse

    @GET("r/{subreddit}/{sort}.json")
    suspend fun getSubredditPostsSorted(
        @Path("subreddit") subreddit: String,
        @Path("sort") sort: String, // "hot", "new", "top"
        @Query("limit") limit: Int = 50,
        @Query("after") after: String? = null
    ): RedditResponse

    companion object {
        private const val BASE_URL = "https://www.reddit.com/"

        fun create(): RedditService {
            // Logging interceptor for debugging network communication
            val logging = HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.HEADERS
            }

            // Custom User-Agent mimicking a standard web browser to prevent Reddit 429/403 blocks in cloud environments
            val client = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .addInterceptor(logging)
                .addInterceptor { chain ->
                    val original = chain.request()
                    val request = original.newBuilder()
                        .header("User-Agent", "android:com.example.wallpaper.app:v1.2.3 (by /u/dev)")
                        .build()
                    chain.proceed(request)
                }
                .build()

            return Retrofit.Builder()
                .baseUrl(BASE_URL)
                .client(client)
                .addConverterFactory(MoshiConverterFactory.create())
                .build()
                .create(RedditService::class.java)
        }
    }
}
