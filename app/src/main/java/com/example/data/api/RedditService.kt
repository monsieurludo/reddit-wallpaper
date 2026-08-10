package com.example.data.api

import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.concurrent.TimeUnit

import okhttp3.ResponseBody

interface RedditService {
    @GET
    suspend fun getSubredditRss(@retrofit2.http.Url url: String): ResponseBody

    @GET
    suspend fun getMemeSubmissions(@retrofit2.http.Url url: String): MemeApiResponse

    @GET("r/{subreddit}/{sort}.json")
    suspend fun getSubredditJson(
        @Path("subreddit") subreddit: String,
        @Path("sort") sort: String,
        @Query("limit") limit: Int = 30,
        @Query("after") after: String? = null
    ): RedditListingResponse

    @GET("search.json")
    suspend fun searchSubmissions(
        @Query("q") query: String,
        @Query("limit") limit: Int = 50,
        @Query("after") after: String? = null
    ): RedditListingResponse

    companion object {
        private const val BASE_URL = "https://www.reddit.com/"

        fun create(): RedditService {
            // Logging interceptor for debugging network communication
            val logging = HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.HEADERS
            }

            // Custom User-Agent mimicking a standard mobile browser to prevent Reddit 429/403 blocks
            val client = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .addInterceptor(logging)
                .addInterceptor { chain ->
                    val original = chain.request()
                    val request = original.newBuilder()
                        .header("User-Agent", "android:com.example.wallpaper:v1.0.0 (by /u/ludovic_c)")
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
