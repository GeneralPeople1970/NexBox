package com.nexbox.app.debug

import android.content.Context
import com.nexbox.app.data.FakeLocationAppSnapshot
import com.nexbox.app.data.FakeLocationRepository
import com.nexbox.app.data.FakeLocationScopeSnapshot
import com.nexbox.app.data.MapTilePreferences
import com.nexbox.app.data.MapTileProvider
import com.nexbox.app.data.MapTileSettings
import com.nexbox.app.debug.DebugCommandJson.jsonArray
import com.nexbox.app.debug.DebugCommandJson.optionalPackage
import com.nexbox.app.debug.DebugCommandJson.requiredPackage
import com.nexbox.app.debug.DebugCommandJson.scopeAppJson
import com.nexbox.app.debug.DebugCommandJson.stringSet
import com.nexbox.app.debug.DebugCommandTargets.target
import org.json.JSONArray
import org.json.JSONObject

internal class DebugLocationCommands(private val context: Context) {
    private val locations = FakeLocationRepository()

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
        val provider = MapTileProvider.fromPreference(payload.optString("provider", "carto"))
        val settings = MapTileSettings(provider, payload.optString("template"), payload.optString("attribution"))
        check(MapTilePreferences(context).save(settings)) { "Map source was not saved" }
        return mapSourceJson(settings)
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
        .put("enabled", snapshot.enabled).put("point", pointJson(snapshot.point))

    private fun pointJson(point: Pair<Double, Double>?): Any = point?.let {
        JSONObject().put("latitude", it.first).put("longitude", it.second)
    } ?: JSONObject.NULL

    private fun mapSourceJson(settings: MapTileSettings): JSONObject = JSONObject()
        .put("provider", settings.provider.preferenceValue).put("template", settings.customTemplate)
        .put("attribution", settings.customAttribution)
}
