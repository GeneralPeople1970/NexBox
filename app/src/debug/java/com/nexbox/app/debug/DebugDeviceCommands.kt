package com.nexbox.app.debug

import com.nexbox.app.data.DeviceRepository
import com.nexbox.app.debug.DebugCommandJson.optionalPackage
import com.nexbox.app.debug.DebugCommandJson.stringSet
import com.nexbox.app.debug.DebugCommandJson.stringSetJson
import com.nexbox.app.debug.DebugCommandTargets.target
import com.nexbox.core.fake.device.DeviceSpoofProfile
import com.nexbox.core.fake.device.SimProfile
import org.json.JSONObject

internal class DebugDeviceCommands {
    fun deviceGet(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        val profile = if (packageName == null) DeviceRepository.getProfile(target.userId, target.createTime)
        else DeviceRepository.getAppProfile(packageName, target.userId, target.createTime)
        return profileJson(profile).put("userId", target.userId).put("createTime", target.createTime)
            .put("packageName", packageName ?: JSONObject.NULL)
            .put("scopePackages", stringSetJson(DeviceRepository.getScopePackages(target.userId, target.createTime)))
    }

    fun deviceSave(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        val profileObject = if (payload.has("profile")) payload.getJSONObject("profile") else payload
        val base = if (packageName == null) DeviceRepository.getProfile(target.userId, target.createTime)
        else DeviceRepository.getAppProfile(packageName, target.userId, target.createTime)
        val profile = profileFromJson(base, profileObject, target.userId)
        if (packageName == null) DeviceRepository.saveUserProfile(target.userId, target.createTime, profile)
        else DeviceRepository.saveAppProfile(packageName, target.userId, target.createTime, profile)
        return deviceGet(JSONObject().put("userId", target.userId).put("createTime", target.createTime)
            .put("packageName", packageName ?: JSONObject.NULL))
    }

    fun deviceRandomize(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        val part = payload.optString("part", "all")
        val profile = if (packageName != null && part == "all") {
            DeviceRepository.randomizeAppProfile(packageName, target.userId, target.createTime)
        } else {
            val base = if (packageName == null) DeviceRepository.getProfile(target.userId, target.createTime)
            else DeviceRepository.getAppProfile(packageName, target.userId, target.createTime)
            val next = when (part) {
                "ids" -> DeviceRepository.randomizeIdentifiers(base)
                "model" -> DeviceRepository.randomizeModel(base)
                "sim" -> {
                    require(base.simProfile.enabled && base.simProfile.cards.isNotEmpty()) {
                        "Enable at least one virtual SIM before randomizing SIM fields"
                    }
                    base.withSimProfile(base.simProfile.randomizedCards())
                }
                "all" -> DeviceRepository.randomizeAll(base)
                else -> error("part must be all, ids, model, or sim")
            }
            if (packageName == null) DeviceRepository.saveUserProfile(target.userId, target.createTime, next)
            else DeviceRepository.saveAppProfile(packageName, target.userId, target.createTime, next)
            next
        }
        return profileJson(profile).put("userId", target.userId).put("createTime", target.createTime)
            .put("packageName", packageName ?: JSONObject.NULL).put("part", part)
    }

    fun deviceReset(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        if (packageName == null) DeviceRepository.resetToDefaults(target.userId, target.createTime)
        else DeviceRepository.resetAppProfile(packageName, target.userId, target.createTime)
        return deviceGet(JSONObject().put("userId", target.userId).put("createTime", target.createTime)
            .put("packageName", packageName ?: JSONObject.NULL))
    }

    fun deviceScopeGet(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        return JSONObject().put("userId", target.userId).put("createTime", target.createTime)
            .put("packages", stringSetJson(DeviceRepository.getScopePackages(target.userId, target.createTime)))
    }

    fun deviceScopeSet(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        DeviceRepository.saveScopePackages(target.userId, target.createTime, stringSet(payload, "packages"))
        return deviceScopeGet(JSONObject().put("userId", target.userId).put("createTime", target.createTime))
    }

    fun deviceEsimGet(): JSONObject = JSONObject().put("enabled", DeviceRepository.initializeGlobalEsimSpoofSetting())

    fun deviceEsimSet(payload: JSONObject): JSONObject {
        require(payload.has("enabled")) { "enabled is required" }
        DeviceRepository.setGlobalEsimSpoofEnabled(payload.getBoolean("enabled"))
        return deviceEsimGet()
    }

    fun simGet(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        val profile = if (packageName == null) DeviceRepository.getProfile(target.userId, target.createTime)
        else DeviceRepository.getAppProfile(packageName, target.userId, target.createTime)
        return JSONObject().put("userId", target.userId).put("createTime", target.createTime)
            .put("packageName", packageName ?: JSONObject.NULL)
            .put("simProfile", JSONObject(profile.simProfile.toJson()))
    }

    fun simSet(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        val profileObject = when {
            payload.has("simProfile") -> payload.getJSONObject("simProfile")
            payload.has("profile") -> payload.getJSONObject("profile")
            else -> payload
        }
        val base = if (packageName == null) DeviceRepository.getProfile(target.userId, target.createTime)
        else DeviceRepository.getAppProfile(packageName, target.userId, target.createTime)
        val next = base.withSimProfile(SimProfile.fromDraftJson(profileObject.toString()))
        if (packageName == null) DeviceRepository.saveUserProfile(target.userId, target.createTime, next)
        else DeviceRepository.saveAppProfile(packageName, target.userId, target.createTime, next)
        return simGet(JSONObject().put("userId", target.userId).put("createTime", target.createTime)
            .put("packageName", packageName ?: JSONObject.NULL))
    }

    fun simRandomize(payload: JSONObject): JSONObject =
        deviceRandomize(JSONObject(payload.toString()).put("part", "sim"))

    fun simReset(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        val base = if (packageName == null) DeviceRepository.getProfile(target.userId, target.createTime)
        else DeviceRepository.getAppProfile(packageName, target.userId, target.createTime)
        val next = base.withSimProfile(SimProfile.disabled())
        if (packageName == null) DeviceRepository.saveUserProfile(target.userId, target.createTime, next)
        else DeviceRepository.saveAppProfile(packageName, target.userId, target.createTime, next)
        return simGet(JSONObject().put("userId", target.userId).put("createTime", target.createTime)
            .put("packageName", packageName ?: JSONObject.NULL))
    }

    fun simToggle(payload: JSONObject, enabled: Boolean): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        val base = if (packageName == null) DeviceRepository.getProfile(target.userId, target.createTime)
        else DeviceRepository.getAppProfile(packageName, target.userId, target.createTime)
        val next = base.withSimProfile(base.simProfile.withEnabled(enabled))
        if (packageName == null) DeviceRepository.saveUserProfile(target.userId, target.createTime, next)
        else DeviceRepository.saveAppProfile(packageName, target.userId, target.createTime, next)
        return simGet(JSONObject().put("userId", target.userId).put("createTime", target.createTime)
            .put("packageName", packageName ?: JSONObject.NULL))
    }

    private fun profileJson(profile: DeviceSpoofProfile): JSONObject = JSONObject()
        .put("manufacturer", profile.manufacturer).put("brand", profile.brand).put("model", profile.model)
        .put("device", profile.device).put("product", profile.product).put("fingerprint", profile.fingerprint)
        .put("serial", profile.serial).put("androidId", profile.androidId).put("imei", profile.imei)
        .put("macAddress", profile.macAddress).put("oaid", profile.oaid).put("catalogId", profile.catalogId)
        .put("buildMode", profile.buildMode).put("simProfile", JSONObject(profile.simProfile.toJson()))

    private fun profileFromJson(base: DeviceSpoofProfile, json: JSONObject, userId: Int): DeviceSpoofProfile {
        val manufacturer = json.optStringOrDefault("manufacturer", base.manufacturer)
        val brand = json.optStringOrDefault("brand", base.brand)
        val model = json.optStringOrDefault("model", base.model)
        val device = json.optStringOrDefault("device", base.device)
        val product = json.optStringOrDefault("product", base.product)
        val fingerprint = json.optStringOrDefault("fingerprint", base.fingerprint)
        val androidId = json.optStringOrDefault("androidId", base.androidId)
        val build = if (json.has("brand") || json.has("device") || json.has("product") || json.has("fingerprint")) {
            DeviceSpoofProfile(manufacturer, brand, model, device, product, fingerprint,
                base.serial, androidId, base.imei, base.macAddress, base.oaid,
                json.optStringOrDefault("catalogId", base.catalogId),
                json.optStringOrDefault("buildMode", base.buildMode), base.simProfile)
        } else DeviceRepository.editProfile(userId, base, manufacturer, model, androidId)
        val sim = if (json.has("simProfile") && !json.isNull("simProfile"))
            SimProfile.fromDraftJson(json.getJSONObject("simProfile").toString()) else base.simProfile
        return DeviceSpoofProfile(
            build.manufacturer, build.brand, build.model, build.device, build.product, build.fingerprint,
            json.optStringOrDefault("serial", base.serial), androidId,
            json.optStringOrDefault("imei", base.imei), json.optStringOrDefault("macAddress", base.macAddress),
            json.optStringOrDefault("oaid", base.oaid), build.catalogId, build.buildMode, sim
        )
    }
}

private fun JSONObject.optStringOrDefault(key: String, fallback: String): String =
    if (has(key) && !isNull(key)) optString(key) else fallback
