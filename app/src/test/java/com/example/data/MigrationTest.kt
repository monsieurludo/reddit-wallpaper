package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Builds a real version-6 database exactly as the shipped app's Room schema defined it. */
    private fun createV6(name: String) {
        context.deleteDatabase(name)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(6) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE favorite_subreddits (name TEXT NOT NULL, displayName TEXT NOT NULL, addedAt INTEGER NOT NULL, PRIMARY KEY(name))")
                        db.execSQL("CREATE TABLE favorite_images (id TEXT NOT NULL, title TEXT NOT NULL, subreddit TEXT NOT NULL, url TEXT NOT NULL, thumbnailUrl TEXT NOT NULL, addedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                        db.execSQL(
                            "CREATE TABLE settings (id INTEGER NOT NULL, isRotationEnabled INTEGER NOT NULL, intervalHours INTEGER NOT NULL, " +
                                "onlyWifi INTEGER NOT NULL, onlyLightBackgrounds INTEGER NOT NULL, wallpaperTarget INTEGER NOT NULL, " +
                                "lastUpdateTime INTEGER NOT NULL, currentWallpaperUrl TEXT NOT NULL, currentWallpaperSubreddit TEXT NOT NULL, " +
                                "themePreference INTEGER NOT NULL, wallpaperSource INTEGER NOT NULL, historyUrls TEXT NOT NULL, " +
                                "blockedUrls TEXT NOT NULL, preferredScheduleHour INTEGER NOT NULL, preferredScheduleMinute INTEGER NOT NULL, PRIMARY KEY(id))"
                        )
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val db = helper.writableDatabase
        db.execSQL("INSERT INTO favorite_subreddits VALUES ('earthporn','EarthPorn',1)")
        db.execSQL("INSERT INTO favorite_images VALUES ('img1','Title','earthporn','https://i.redd.it/a.jpg','https://i.redd.it/t.jpg',5)")
        db.execSQL(
            "INSERT INTO settings VALUES (1,1,6,0,1,2,123,'https://i.redd.it/a.jpg','earthporn',2,1,'h1,h2','b1',9,30)"
        )
        db.close()
        helper.close()
    }

    @Test fun `migrating v6 to v7 preserves settings and saved pictures and adds new fields`() = runBlocking {
        val name = "migration_test_db"
        createV6(name)
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_6_7)
            .allowMainThreadQueries()
            .build()
        try {
            val s = db.settingsDao().getSettings()!!
            assertTrue(s.isRotationEnabled)
            assertEquals(6, s.intervalHours)
            assertEquals("h1,h2", s.historyUrls)
            assertEquals("b1", s.blockedUrls)
            assertEquals(9, s.preferredScheduleHour)
            assertEquals(30, s.preferredScheduleMinute)
            assertEquals(2, s.wallpaperTarget)
            assertEquals("https://i.redd.it/a.jpg", s.currentWallpaperUrl)
            assertTrue("allowLandscape defaults to true", s.allowLandscape)

            val img = db.imageDao().getFavoriteImagesList().single()
            assertEquals("img1", img.id)
            assertEquals("https://i.redd.it/a.jpg", img.url)
            assertEquals("", img.authorName)
            assertEquals("", img.authorUrl)
            assertEquals("", img.downloadLocationUrl)

            assertTrue(db.categoryDao().getFavoriteCategoriesList().isEmpty())

            val cursor = db.openHelper.writableDatabase.query(
                "SELECT name FROM sqlite_master WHERE type='table' AND name='favorite_subreddits'"
            )
            assertEquals("legacy subreddit table is dropped", 0, cursor.count)
            cursor.close()
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}
