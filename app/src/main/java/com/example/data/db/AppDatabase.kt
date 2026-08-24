package com.example.data.db

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

// --- Entities ---

@Entity(tableName = "favorite_subreddits")
data class FavoriteSubreddit(
    @PrimaryKey val name: String, // subreddit name in lowercase
    val displayName: String,       // original subreddit name
    val addedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "favorite_images")
data class FavoriteImage(
    @PrimaryKey val id: String, // Reddit post ID
    val title: String,
    val subreddit: String,
    val url: String,
    val thumbnailUrl: String,
    val addedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "settings")
data class Settings(
    @PrimaryKey val id: Int = 1,
    val isRotationEnabled: Boolean = false,
    val intervalHours: Int = 4,
    val onlyWifi: Boolean = true,
    val onlyLightBackgrounds: Boolean = false,
    val wallpaperTarget: Int = 3, // 1 = Home screen, 2 = Lock screen, 3 = Both
    val lastUpdateTime: Long = 0,
    val currentWallpaperUrl: String = "",
    val currentWallpaperSubreddit: String = "",
    val themePreference: Int = 0, // 0 = Follow System, 1 = Always Light, 2 = Always Dark
    val wallpaperSource: Int = 0, // 0 = Favorite subreddits, 1 = Saved pictures (favorite images), 2 = Both
    val historyUrls: String = "", // Comma-separated history of max 10 URLs
    val blockedUrls: String = "", // Comma-separated list of blocked URLs
    val preferredScheduleHour: Int = -1, // Preferred hour of day (0-23) for rotation, -1 for disabled
    val preferredScheduleMinute: Int = 0 // Preferred minute of hour (0-59) for rotation
)

// --- DAOs ---

@Dao
interface SubredditDao {
    @Query("SELECT * FROM favorite_subreddits ORDER BY addedAt DESC")
    fun getFavoriteSubreddits(): Flow<List<FavoriteSubreddit>>

    @Query("SELECT * FROM favorite_subreddits")
    suspend fun getFavoriteSubredditsList(): List<FavoriteSubreddit>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSubreddit(subreddit: FavoriteSubreddit)

    @Delete
    suspend fun deleteSubreddit(subreddit: FavoriteSubreddit)

    @Query("SELECT EXISTS(SELECT 1 FROM favorite_subreddits WHERE name = :name)")
    fun isSubredditFavorite(name: String): Flow<Boolean>
}

@Dao
interface ImageDao {
    @Query("SELECT * FROM favorite_images ORDER BY addedAt DESC")
    fun getFavoriteImages(): Flow<List<FavoriteImage>>

    @Query("SELECT * FROM favorite_images")
    suspend fun getFavoriteImagesList(): List<FavoriteImage>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertImage(image: FavoriteImage)

    @Delete
    suspend fun deleteImage(image: FavoriteImage)

    @Query("SELECT EXISTS(SELECT 1 FROM favorite_images WHERE id = :id)")
    fun isImageFavorite(id: String): Flow<Boolean>
}

@Dao
interface SettingsDao {
    @Query("SELECT * FROM settings WHERE id = 1")
    fun getSettingsFlow(): Flow<Settings?>

    @Query("SELECT * FROM settings WHERE id = 1")
    suspend fun getSettings(): Settings?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveSettings(settings: Settings)
}

// --- Room Database ---

@Database(
    entities = [FavoriteSubreddit::class, FavoriteImage::class, Settings::class],
    version = 6,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun subredditDao(): SubredditDao
    abstract fun imageDao(): ImageDao
    abstract fun settingsDao(): SettingsDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /**
         * v3 → v6: five columns were added to the settings table.
         * All have safe defaults so existing rows keep their data intact.
         */
        private val MIGRATION_3_6 = object : Migration(3, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE settings ADD COLUMN currentWallpaperSubreddit TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE settings ADD COLUMN historyUrls TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE settings ADD COLUMN blockedUrls TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE settings ADD COLUMN preferredScheduleHour INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE settings ADD COLUMN preferredScheduleMinute INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "wallpaper_manager_db"
                )
                .addMigrations(MIGRATION_3_6)
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
