package com.nexbox.app.view.gallery

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import com.nexbox.core.media.SharedMediaMigrationJournal

/** Pure in-memory database fixtures; never opens the host gallery or any user directories. */
@RunWith(AndroidJUnit4::class)
class SharedGalleryMigrationTest {
    @Test fun successfulMigrationKeepsTheOriginalIdAndDoesNotReplayAfterDeletion() {
        fixture().use { database ->
            SharedMediaMigrationJournal.commit(database, "legacy/photo.jpg", "shared/photo.jpg") {
                database.execSQL("UPDATE media_fixture SET user_id=-1, path='shared/photo.jpg' WHERE _id=37")
            }
            assertTrue(SharedMediaMigrationJournal.contains(database, "legacy/photo.jpg"))
            database.rawQuery("SELECT _id,user_id,path FROM media_fixture", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(37L, cursor.getLong(0))
                assertEquals(-1, cursor.getInt(1))
                assertEquals("shared/photo.jpg", cursor.getString(2))
            }
            database.delete("media_fixture", null, null)
            SharedMediaMigrationJournal.commit(database, "legacy/photo.jpg", "shared/photo.jpg") {
                fail("A retained legacy backup must not resurrect a deleted shared item")
            }
            database.rawQuery("SELECT COUNT(*) FROM media_fixture", null).use { cursor ->
                cursor.moveToFirst()
                assertEquals(0, cursor.getInt(0))
            }
        }
    }

    @Test fun failedIndexUpdateRollsBackAndCanBeRetried() {
        fixture().use { database ->
            try {
                SharedMediaMigrationJournal.commit(database, "legacy/photo.jpg", "shared/photo.jpg") {
                    database.execSQL("UPDATE media_fixture SET user_id=-1 WHERE _id=37")
                    throw IOException("Simulated index failure")
                }
                fail("Failure must propagate")
            } catch (_: IOException) { }
            assertFalse(SharedMediaMigrationJournal.contains(database, "legacy/photo.jpg"))
            database.rawQuery("SELECT user_id FROM media_fixture WHERE _id=37", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(3, cursor.getInt(0))
            }
            SharedMediaMigrationJournal.commit(database, "legacy/photo.jpg", "shared/photo.jpg") {
                database.execSQL("UPDATE media_fixture SET user_id=-1 WHERE _id=37")
            }
            assertTrue(SharedMediaMigrationJournal.contains(database, "legacy/photo.jpg"))
        }
    }

    private fun fixture(): SQLiteDatabase = SQLiteDatabase.create(null).apply {
        SharedMediaMigrationJournal.createSchema(this)
        execSQL("CREATE TABLE media_fixture (_id INTEGER PRIMARY KEY, user_id INTEGER, path TEXT)")
        execSQL("INSERT INTO media_fixture VALUES (37,3,'legacy/photo.jpg')")
    }
}
