package com.nexbox.app.debug

import org.json.JSONArray
import org.json.JSONObject

internal object DebugCommandJson {
    fun optionalPackage(payload: JSONObject): String? =
        if (payload.isNull("packageName")) null else payload.optString("packageName").trim().takeIf { it.isNotEmpty() }

    fun requiredPackage(payload: JSONObject): String = payload.optString("packageName").trim().also {
        require(it.isNotEmpty()) { "packageName is required" }
    }

    fun scopeAppJson(packageName: String, label: String, versionName: String?): JSONObject = JSONObject()
        .put("packageName", packageName).put("name", label).put("versionName", versionName ?: JSONObject.NULL)

    fun stringSet(payload: JSONObject, key: String): Set<String> {
        val array = payload.optJSONArray(key)
        if (array != null) return buildSet {
            for (index in 0 until array.length()) add(array.getString(index).trim())
        }.filterTo(linkedSetOf()) { it.isNotEmpty() }
        return payload.optString(key).split(',').map(String::trim).filter { it.isNotEmpty() }.toSet()
    }

    fun stringSetJson(values: Set<String>?): Any = values?.let(::jsonArray) ?: JSONObject.NULL

    fun jsonArray(values: Iterable<*>): JSONArray = JSONArray().apply { values.forEach { put(it) } }
}
