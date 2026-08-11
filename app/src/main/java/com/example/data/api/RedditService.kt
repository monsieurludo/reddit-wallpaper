package com.example.data.api

import android.util.Log
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Url
import java.util.concurrent.TimeUnit

import okhttp3.ResponseBody

interface RedditService {
    @GET
    suspend fun getSubredditRss(@Url url: String): ResponseBody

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

        /**
         * Single descriptive User-Agent reused for every Reddit request AND image
         * download. Reddit rate-limits / 403s generic or missing User-Agents hard,
         * so having one honest, consistent identifier reduces throttling.
         */
        const val USER_AGENT = "android:com.aistudio.redditwallpapers.qvkpzx:v1.0 (by /u/ludovic_c)"

        /**
         * Reddit's public endpoints throttle by IP over a short rolling window. Retrying
         * a 429 within a few seconds does NOT help (the window hasn't reset) and actually
         * makes it WORSE — each rapid retry is another request against the limiter. So on
         * 429 we FAIL FAST and let the app's browse-cache + manual "Refresh" handle
         * recovery a moment later.
         *
         * We retry ONCE only on 503 (genuine transient server error), honoring
         * `Retry-After` if provided.
         */
        private val backoffInterceptor = Interceptor { chain ->
            val request = chain.request()
            var response = chain.proceed(request)

            if (response.code == 503) {
                val retryAfterMs = response.header("Retry-After")?.toLongOrNull()?.let { it * 1000L } ?: 1000L
                Log.w("RedditService", "HTTP 503 on ${request.url}; single retry after ${retryAfterMs}ms")
                response.close()
                try {
                    Thread.sleep(retryAfterMs)
                    response = chain.proceed(request)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            } else if (response.code == 429) {
                // Reddit tells us exactly when the per-IP window resets. Record it so the
                // UI can show an accurate countdown + auto-retry instead of guessing.
                val resetSeconds = response.header("x-ratelimit-reset")
                    ?.toFloatOrNull()?.toInt()
                    ?: response.header("Retry-After")?.toIntOrNull()
                    ?: com.example.data.repository.RedditRateLimiter.DEFAULT_COOLDOWN_SECONDS
                com.example.data.repository.RedditRateLimiter.noteRateLimited(resetSeconds)
                Log.w("RedditService", "HTTP 429 (rate limited) on ${request.url}; reset in ${resetSeconds}s, failing fast")
            }
            response
        }

        private val userAgentInterceptor = Interceptor { chain ->
            val request = chain.request().newBuilder()
                .header("User-Agent", USER_AGENT)
                .build()
            chain.proceed(request)
        }

        /**
         * Shared OkHttp client used for both the Retrofit service and direct image
         * downloads, so the User-Agent and backoff behavior are identical everywhere.
         */
        fun buildOkHttpClient(): OkHttpClient {
            val logging = HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.HEADERS
            }
            return OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .addInterceptor(userAgentInterceptor)
                .addInterceptor(backoffInterceptor)
                .addInterceptor(logging)
                .build()
        }

        fun create(): RedditService {
            return Retrofit.Builder()
                .baseUrl(BASE_URL)
                .client(buildOkHttpClient())
                .addConverterFactory(MoshiConverterFactory.create())
                .build()
                .create(RedditService::class.java)
        }
    }
}
