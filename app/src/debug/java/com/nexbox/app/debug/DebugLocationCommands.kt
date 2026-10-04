package com.nexbox.app.debug

import android.content.Context
import com.nexbox.app.data.FakeLocationAppSnapshot
import com.nexbox.app.data.FakeLocationRepository
import com.nexbox.app.data.FakeLocationScopeSnapshot
import com.nexbox.app.data.HostLocationRepository
import com.nexbox.app.data.LocationFavorite
import com.nexbox.app.data.LocationFavoritesRepository
import com.nexbox.app.data.MapTilePreferences
import com.nexbox.app.data.MapTileProvider
import com.nexbox.app.data.MapTileSettings
import com.nexbox.app.data.isValidWgs84Point
import com.nexbox.app.debug.DebugCommandJson.jsonArray
import com.nexbox.app.debug.DebugCommandJson.optionalPackage
import com.nexbox.app.debug.DebugCommandJson.requiredPackage
import com.nexbox.app.debug.DebugCommandJson.scopeAppJson
import com.nexbox.app.debug.DebugCommandJson.stringSet
import com.nexbox.app.debug.DebugCommandTargets.target
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

internal class DebugLocationCommands(private val context: Context) {
    private val locations = FakeLocationRepository()
    private val favorites = LocationFavoritesRepository(context)

    fun currentLocation(): JSONObject {
        val host = HostLocationRepository(context)
        val fix = runBlocking(Dispatchers.IO) { host.locate() }
        val point = fix?.let { it.latitude to it.longitude }
        val cached = if (fix == null) host.cachedLocation() else null
        val display = fix ?: cached
        val permission = host.hasPermission()
        return JSONObject().put("permissionGranted", permission).put("available", fix != null)
            .put("approximate", display?.approximate ?: JSONObject.NULL)
            .put("point", pointJson(point))
            .put("displayPoint", pointJson(display?.let { it.latitude to it.longitude }
                ?: (HostLocationRepository.DEFAULT_LATITUDE to HostLocationRepository.DEFAULT_LONGITUDE)))
            .put("timestampMillis", display?.timestampMillis ?: JSONObject.NULL)
            .put("source", when { fix != null -> "device"; cached != null -> "cache"; else -> "default" })
            .put("reason", when {
                !permission -> "permission_required"
                fix == null -> "location_unavailable"
                else -> JSONObject.NULL
            })
    }

    fun favoritesList(): JSONObject = favoritesJson(runBlocking(Dispatchers.IO) { favorites.load() })

    fun favoriteAdd(payload: JSONObject): JSONObject {
        val name = favoriteName(payload)
        val latitude = payload.optDouble("latitude", Double.NaN)
        val longitude = payload.optDouble("longitude", Double.NaN)
        require(isValidWgs84Point(latitude, longitude)) { "Valid latitude and longitude are required" }
        val saved = runBlocking(Dispatchers.IO) { favorites.save(null, name, latitude, longitude) }
        return JSONObject().put("favorite", favoriteJson(saved.first { it.matches(latitude, longitude) }))
    }

    fun favoriteRename(payload: JSONObject): JSONObject {
        val place = favorite(payload)
        val name = favoriteName(payload)
        val saved = runBlocking(Dispatchers.IO) { favorites.save(place.id, name, place.latitude, place.longitude) }
        return JSONObject().put("favorite", favoriteJson(saved.first { it.id == place.id }))
    }

    fun favoriteDelete(payload: JSONObject): JSONObject {
        require(payload.optBoolean("confirm")) { "Favorite deletion requires confirm=true" }
        val place = favorite(payload)
        val remaining = runBlocking(Dispatchers.IO) { favorites.delete(place.id) }
        return favoritesJson(remaining).put("favoriteId", place.id).put("deleted", true)
    }

    fun favoriteApply(payload: JSONObject, saveOnly: Boolean): JSONObject {
        val owner = target(payload, destructive = true)
        val place = favorite(payload)
        val request = JSONObject().put("userId", owner.userId).put("createTime", owner.createTime)
            .put("latitude", place.latitude).put("longitude", place.longitude)
        optionalPackage(payload)?.let { request.put("packageName", it) }
        return locationApply(request, saveOnly).put("favoriteId", place.id)
    }

    private fun favorite(payload: JSONObject): LocationFavorite {
        val id = (payload.opt("favoriteId") as? String)?.trim().orEmpty()
        require(id.isNotEmpty()) { "favoriteId is required" }
        return checkNotNull(runBlocking(Dispatchers.IO) { favorites.load().firstOrNull { it.id == id } }) {
            "Favorite no longer exists"
        }
    }

    private fun favoriteName(payload: JSONObject): String {
        val name = (payload.opt("name") as? String)?.trim().orEmpty()
        require(name.isNotEmpty() && name.length <= LocationFavoritesRepository.MAX_NAME_LENGTH) {
            "name must contain 1 to ${LocationFavoritesRepository.MAX_NAME_LENGTH} characters"
        }
        return name
    }

    private fun favoritesJson(places: List<LocationFavorite>): JSONObject = JSONObject()
        .put("favorites", JSONArray().apply { places.forEach { put(favoriteJson(it)) } }).put("count", places.size)

    private fun favoriteJson(place: LocationFavorite): JSONObject = JSONObject()
        .put("favoriteId", place.id).put("name", place.name)
        .put("latitude", place.latitude).put("longitude", place.longitude)

    fun locationGet(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        return scopeJson(locations.loadScope(target.userId))
            .put("userId", target.userId).put("createTime", target.createTime)
    }

    fun locationGetApp(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val snapshot = locations.loadAppLocation(target.userId, requiredPackage(payload), target.createTime)
        return appLocationJson(snapshot)
    }

    fun locationApply(payload: JSONObject, saveOnly: Boolean): JSONObject {
        val target = target(payload, destructive = false)
        val latitude = payload.getDouble("latitude")
        val longitude = payload.getDouble("longitude")
        val packageName = optionalPackage(payload)
        val success = if (packageName == null) {
            if (saveOnly) locations.saveGlobalPoint(target.userId, target.createTime, latitude, longitude)
            else locations.applyGlobalLocation(target.userId, latitude, longitude, target.createTime) >= 0
        } else {
            if (saveOnly) locations.saveAppPoint(target.userId, packageName, target.createTime, latitude, longitude)
            else locations.applyAppLocation(target.userId, packageName, target.createTime, latitude, longitude)
        }
        check(success) { "Location operation was not confirmed" }
        return if (packageName == null) locationGet(payload) else locationGetApp(payload)
    }

    fun locationDisable(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        val success = if (packageName == null) locations.clearGlobalLocation(target.userId, target.createTime)
        else locations.clearAppLocation(target.userId, packageName, target.createTime)
        check(success) { "Location disable was not confirmed" }
        return if (packageName == null) locationGet(payload) else locationGetApp(payload)
    }

    fun locationResetApp(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = requiredPackage(payload)
        check(locations.resetAppLocation(target.userId, packageName, target.createTime)) { "Location inheritance was not confirmed" }
        return locationGetApp(payload)
    }

    fun locationScopeGet(payload: JSONObject): JSONObject = locationGet(payload)

    fun locationScopeSet(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        check(locations.saveScope(target.userId, target.createTime, stringSet(payload, "packages"))) {
            "Location scope was not confirmed"
        }
        return locationGet(payload)
    }

    fun mapSourceGet(): JSONObject {
        val settings = MapTilePreferences(context).read()
        return mapSourceJson(settings)
    }

    fun mapSourceSet(payload: JSONObject): JSONObject {
        val provider = requireNotNull(MapTileProvider.entries.firstOrNull {
            it.preferenceValue == payload.optString("provider")
        }) { "provider must be osm_de, osm or custom" }
        val preferences = MapTilePreferences(context)
        val current = preferences.read()
        val settings = MapTileSettings(provider,
            payload.optString("template", current.customTemplate).trim(),
            payload.optString("attribution", current.customAttribution).trim())
        require(settings.isValid()) { "A valid HTTPS XYZ template and attribution are required" }
        check(preferences.save(settings)) { "Map source was not saved" }
        return mapSourceJson(preferences.read())
    }

    private fun scopeJson(snapshot: FakeLocationScopeSnapshot): JSONObject = JSONObject()
        .put("createTime", snapshot.createTime).put("enabled", snapshot.enabled)
        .put("point", pointJson(snapshot.point)).put("selectedPackages", jsonArray(snapshot.selectedPackages))
        .put("independentPackages", jsonArray(snapshot.independentPackages))
        .put("apps", JSONArray().apply { snapshot.apps.forEach { put(scopeAppJson(it.packageName, it.label, it.versionName)) } })

    private fun appLocationJson(snapshot: FakeLocationAppSnapshot): JSONObject = JSONObject()
        .put("createTime", snapshot.createTime).put("packageName", snapshot.app.packageName)
        .put("name", snapshot.app.label).put("versionName", snapshot.app.versionName ?: JSONObject.NULL)
        .put("selected", snapshot.selected).put("independent", snapshot.independent)
        .put("enabled", snapshot.enabled)
        .put("effectiveEnabled", snapshot.selected && snapshot.enabled && snapshot.point != null)
        .put("point", pointJson(snapshot.point))

    private fun pointJson(point: Pair<Double, Double>?): Any = point?.let {
        JSONObject().put("latitude", it.first).put("longitude", it.second)
    } ?: JSONObject.NULL

    private fun mapSourceJson(settings: MapTileSettings): JSONObject {
        val source = settings.source()
        return JSONObject().put("provider", settings.provider.preferenceValue).put("template", settings.customTemplate)
            .put("attribution", settings.customAttribution).put("activeTemplate", source.template)
            .put("activeAttribution", source.attribution).put("maxZoom", source.maxZoom)
            .put("availableProviders", jsonArray(MapTileProvider.entries.map { it.preferenceValue }))
    }
}
