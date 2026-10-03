package com.nexbox.app.data

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.abs

internal data class LocationFavorite(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double
) {
    fun matches(latitude: Double, longitude: Double): Boolean =
        abs(this.latitude - latitude) < 0.000001 && abs(this.longitude - longitude) < 0.000001
}

/** Host bookmarks are shared by editors, independent of guest profiles and simulated locations. */
internal class LocationFavoritesRepository(context: Context) {
    private val baseFile = File(context.applicationContext.filesDir, "location_favorites.json")
    private val file = AtomicFile(baseFile)

    suspend fun load(): List<LocationFavorite> = withContext(Dispatchers.IO) {
        synchronized(lock) { read() }
    }

    suspend fun save(
        id: String?,
        name: String,
        latitude: Double,
        longitude: Double
    ): List<LocationFavorite> = withContext(Dispatchers.IO) {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty() && trimmed.length <= MAX_NAME_LENGTH)
        require(isValidWgs84Point(latitude, longitude))
        synchronized(lock) {
            val current = read().toMutableList()
            val index = if (id == null) current.indexOfFirst { it.matches(latitude, longitude) }
                else current.indexOfFirst { it.id == id }.also { check(it >= 0) { "Favorite no longer exists" } }
            if (index >= 0) {
                current[index] = current[index].copy(name = trimmed)
            } else {
                current.add(0, LocationFavorite(UUID.randomUUID().toString(), trimmed, latitude, longitude))
            }
            write(current)
            revision.value++
            current.toList()
        }
    }

    suspend fun delete(id: String): List<LocationFavorite> = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val current = read()
            val remaining = current.filterNot { it.id == id }
            if (remaining.size != current.size) {
                write(remaining)
                revision.value++
            }
            remaining
        }
    }

    private fun read(): List<LocationFavorite> = try {
        readEntries()
    } catch (_: JSONException) {
        // JSON parser errors can contain names and coordinates; keep them out of CLI diagnostics.
        throw IllegalStateException("Favorites file is invalid")
    }

    private fun readEntries(): List<LocationFavorite> {
        if (!baseFile.exists() && !File(baseFile.path + ".bak").exists()) return emptyList()
        val document = JSONObject(file.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() })
        check(document.getInt("version") == 1) { "Unsupported favorites format" }
        val entries = document.getJSONArray("places")
        val ids = HashSet<String>()
        return List(entries.length()) { index ->
            val entry = entries.getJSONObject(index)
            LocationFavorite(
                entry.getString("id"), entry.getString("name"),
                entry.getDouble("latitude"), entry.getDouble("longitude")
            ).also {
                check(it.id.isNotBlank() && ids.add(it.id)) { "Invalid favorite identity" }
                check(it.name.isNotBlank() && it.name.length <= MAX_NAME_LENGTH) { "Invalid favorite name" }
                check(isValidWgs84Point(it.latitude, it.longitude)) { "Invalid favorite coordinates" }
            }
        }
    }

    private fun write(favorites: List<LocationFavorite>) {
        val entries = JSONArray()
        favorites.forEach { place ->
            entries.put(JSONObject().apply {
                put("id", place.id)
                put("name", place.name)
                put("latitude", place.latitude)
                put("longitude", place.longitude)
            })
        }
        val bytes = JSONObject().put("version", 1).put("places", entries).toString().toByteArray(Charsets.UTF_8)
        val output = file.startWrite()
        try {
            output.write(bytes)
            output.fd.sync()
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
        file.finishWrite(output)
        // AtomicFile logs rename failures rather than throwing them. Confirm the published content.
        check(file.readFully().contentEquals(bytes)) { "Favorites write could not be confirmed" }
    }

    companion object {
        const val MAX_NAME_LENGTH = 60
        private val lock = Any()
        private val revision = MutableStateFlow(0L)
        val changes = revision.asStateFlow()
    }
}
