package com.nexbox.core.media

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** In-memory index fixtures only; never reads, migrates or deletes the real shared gallery. */
@RunWith(AndroidJUnit4::class)
class NexBoxMediaOwnerSchemaTest {
    private val indexClass = Class.forName("com.nexbox.core.media.SharedMediaIndex")
    private val databaseClass = Class.forName("com.nexbox.core.media.SharedMediaDatabase")

    @Test fun ownerlessVersionTwoRowKeepsItsIdSharedScopeAndUnknownOwner() {
        SQLiteDatabase.create(null).use { database ->
            // The owner migration only depends on these pre-existing indexed columns.
            database.execSQL("CREATE TABLE media_entries (_id INTEGER PRIMARY KEY, user_id INTEGER," +
                "media_type INTEGER, canonical_path TEXT, _display_name TEXT)")
            database.execSQL("INSERT INTO media_entries VALUES (37,-1,1,'fixture/photo.png','photo.png')")
            database.version = 2
            ensureSchema(database)
            assertEquals(3, database.version)
            database.rawQuery("SELECT _id,user_id,_display_name,owner_package_name,owner_user_id," +
                "owner_user_generation FROM media_entries", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(37L, cursor.getLong(0))
                assertEquals(-1, cursor.getInt(1))
                assertEquals("photo.png", cursor.getString(2))
                assertTrue(cursor.isNull(3))
                assertTrue(cursor.isNull(4))
                assertTrue(cursor.isNull(5))
            }
            ensureSchema(database)
            assertEquals(3, database.version)
        }
    }

    @Test fun requestedOwnerProjectionIsStoredAndDoesNotFallBackToAllColumns() {
        val projection = arrayOf("_display_name", "relative_path", "owner_package_name")
        val normalize = indexClass.getDeclaredMethod("normalizeProjection", Array<String>::class.java)
        normalize.isAccessible = true
        assertSame(projection, normalize.invoke(null, projection as Any))
    }

    @Test fun freshSchemaReadsRecordedOwnerAndMetadataUpdatesKeepIt() {
        SQLiteDatabase.create(null).use { database ->
            ensureSchema(database)
            val values = ContentValues().apply {
                put("user_id", -1)
                put("media_type", 1)
                put("_display_name", "fixture.png")
                put("relative_path", "Pictures/Fixture/")
                put("_data", "fixture/photo.png")
                put("canonical_path", "fixture/photo.png")
                put("root_path", "fixture")
            }
            val owner = NexBoxMediaOwner.guest("com.nexbox.probe", 0, 17L)
            putOwner(values, owner)
            val id = database.insertOrThrow("media_entries", null, values)
            database.update("media_entries", ContentValues().apply { put("is_pending", 0) }, "_id=?", arrayOf(id.toString()))
            database.rawQuery("SELECT * FROM media_entries WHERE _id=?", arrayOf(id.toString())).use { cursor ->
                assertTrue(cursor.moveToFirst())
                val readEntry = indexClass.getDeclaredMethod("readEntry", android.database.Cursor::class.java)
                    .apply { isAccessible = true }
                val entry = readEntry.invoke(null, cursor) as NexBoxMediaEntry
                assertEquals(-1, entry.userId)
                assertEquals("com.nexbox.probe", entry.ownerPackageName)
                assertNotNull(entry.owner)
                assertEquals(17L, entry.owner.userGeneration)
                val compatValue = indexClass.getDeclaredMethod("valueForColumn",
                    NexBoxMediaEntry::class.java, String::class.java).apply { isAccessible = true }
                assertEquals("com.nexbox.probe", compatValue.invoke(null, entry, "owner_package_name"))
            }
        }
    }

    @Test fun trustedCreatorReplacesUntrustedProvenanceFields() {
        val values = forgedOwnerValues()
        putOwner(values, NexBoxMediaOwner.guest("com.nexbox.probe", 0, 17L))
        assertEquals("com.nexbox.probe", values.getAsString("owner_package_name"))
        assertEquals(0, values.getAsInteger("owner_user_id").toInt())
        assertEquals(17L, values.getAsLong("owner_user_generation").toLong())
    }

    @Test fun hostCreatorDoesNotInheritGuestProvenanceFields() {
        val values = forgedOwnerValues()
        putOwner(values, NexBoxMediaOwner.host("com.nexbox.app"))
        assertEquals("com.nexbox.app", values.getAsString("owner_package_name"))
        assertNull(values.getAsInteger("owner_user_id"))
        assertNull(values.getAsLong("owner_user_generation"))
    }

    @Test fun unknownCreatorDoesNotInheritUntrustedProvenanceFields() {
        val values = forgedOwnerValues()
        putOwner(values, null)
        for (column in arrayOf("owner_package_name", "owner_user_id", "owner_user_generation")) {
            assertTrue(values.containsKey(column))
            assertNull(values.get(column))
        }
    }

    private fun forgedOwnerValues() = ContentValues().apply {
        put("owner_package_name", "untrusted.writer")
        put("owner_user_id", 9)
        put("owner_user_generation", 999L)
    }

    private fun putOwner(values: ContentValues, owner: NexBoxMediaOwner?) {
        indexClass.getDeclaredMethod("putCreationOwner",
            ContentValues::class.java, NexBoxMediaOwner::class.java)
            .apply { isAccessible = true }.invoke(null, values, owner)
    }

    private fun ensureSchema(database: SQLiteDatabase) {
        databaseClass.getDeclaredMethod("ensureSchemaLocked", SQLiteDatabase::class.java)
            .apply { isAccessible = true }.invoke(null, database)
    }
}
