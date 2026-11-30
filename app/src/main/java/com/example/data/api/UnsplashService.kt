package com.example.data.api

import com.example.BuildConfig
import com.example.data.repository.UnsplashRateLimiter
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Url
import java.util.concurrent.TimeUnit

/** What we know about the hourly request quota. [remaining] is null when unknown. */
data class QuotaState(
    val remaining: Int?,
    val limit: Int = 50,
    val resetAtMs: Long?
)

@Suppress("PropertyName", "FunctionParameterNaming")
interface UnsplashService {
    @GET("topics")
    suspend fun topics(
        @Query("per_page") per_page: Int = 20,
        @Query("order_by") order_by: String = "featured"
    ): List<UnsplashTopicDto>

    @GET("topics/{slug}/photos")
    suspend fun topicPhotos(
        @Path("slug") slug: String,
        @Query("page") page: Int,
        @Query("per_page") per_page: Int = 30,
        @Query("order_by") order_by: String,
        @Query("orientation") orientation: String? = null
    ): List<UnsplashPhotoDto>

    @GET("search/photos")
    suspend fun searchPhotos(
        @Query("query") query: String,
        @Query("page") page: Int,
        @Query("per_page") per_page: Int = 30,
        @Query("order_by") order_by: String,
        @Query("orientation") orientation: String? = null
    ): UnsplashSearchDto

    @GET("illustrations")
    suspend fun illustrations(
        @Query("page") page: Int,
        @Query("per_page") per_page: Int = 30,
        @Query("order_by") order_by: String,
        @Query("orientation") orientation: String? = null
    ): List<UnsplashPhotoDto>

    @GET("search/illustrations")
    suspend fun searchIllustrations(
        @Query("query") query: String,
        @Query("page") page: Int,
        @Query("per_page") per_page: Int = 30,
        @Query("order_by") order_by: String,
        @Query("orientation") orientation: String? = null
    ): UnsplashSearchDto

    /**
     * One random photo. Unlike /topics and /photos this is never served from Unsplash's CDN cache
     * (`Cache-Control: private`), so it always counts against the quota and its remaining header is current.
     */
    @GET("photos/random")
    suspend fun randomPhotos(@Query("count") count: Int = 1): List<UnsplashPhotoDto>

    /** Unsplash requires a ping to a photo's download_location when it is used. */
    @GET
    suspend fun trackDownload(@Url url: String): ResponseBody

    companion object {
        private const val BASE_URL = "https://api.unsplash.com/"

        fun isConfigured(accessKey: String): Boolean = accessKey.isNotBlank()

        /** Shared by the Retrofit service and image downloads (images need no auth). */
        fun buildOkHttpClient(accessKey: String = BuildConfig.UNSPLASH_ACCESS_KEY): OkHttpClient {
            val authInterceptor = Interceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("Authorization", "Client-ID $accessKey")
                    .header("Accept-Version", "v1")
                    .header("Accept", "application/json")
                    .build()
                chain.proceed(request)
            }
            // Track the hourly quota from every API response. 403/429 both mean throttled.
            val quotaInterceptor = Interceptor { chain ->
                val response = chain.proceed(chain.request())
                // Responses replayed from Unsplash's CDN cache did not spend quota and carry the count from
                // when they were stored, so they would show an old number. Only fresh responses are readings.
                val fromCdnCache = response.header("X-Cache")?.contains("hit", ignoreCase = true) == true
                if (!fromCdnCache) {
                    UnsplashRateLimiter.noteRemaining(response.header("X-Ratelimit-Remaining")?.toIntOrNull())
                }
                if (response.code == 403 || response.code == 429) {
                    UnsplashRateLimiter.noteRateLimited()
                }
                response
            }
            val logging = HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BASIC
                redactHeader("Authorization")
            }
            return OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .addInterceptor(authInterceptor)
                .addInterceptor(quotaInterceptor)
                .addInterceptor(logging)
                .build()
        }

        /**
         * Client for downloading image bytes from images.unsplash.com. No API key and no quota
         * tracking: image CDN requests do not count against the 50/hour API limit.
         */
        fun buildImageClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()

        fun create(
            baseUrl: String = BASE_URL,
            accessKey: String = BuildConfig.UNSPLASH_ACCESS_KEY
        ): UnsplashService {
            return Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(buildOkHttpClient(accessKey))
                .addConverterFactory(MoshiConverterFactory.create())
                .build()
                .create(UnsplashService::class.java)
        }
    }
}
