package com.nexbox.app.data

import android.content.Context
import com.nexbox.app.util.NexLog
import java.net.URI
import java.security.MessageDigest

enum class MapTileProvider(val preferenceValue: String) {
    CARTO("carto"), OPEN_STREET_MAP("osm"), CUSTOM("custom");

    companion object {
        fun fromPreference(value: String?) = entries.firstOrNull { it.preferenceValue == value } ?: CARTO
    }
}

/** Every supported source uses XYZ Web Mercator tiles with WGS-84 geographic coordinates. */
data class MapTileSettings(
    val provider: MapTileProvider = MapTileProvider.CARTO,
    val customTemplate: String = "",
    val customAttribution: String = ""
) {
    fun isValid(): Boolean = provider != MapTileProvider.CUSTOM ||
        (isValidXyzTemplate(customTemplate) && customAttribution.isNotBlank() && customAttribution.length <= 250)

    fun source(darkTheme: Boolean = false): XyzMapSource = when (provider) {
        MapTileProvider.CARTO -> XyzMapSource(
            template = if (darkTheme) "https://basemaps.cartocdn.com/dark_all/{z}/{x}/{y}.png"
                else "https://basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}.png",
            attribution = "© OpenStreetMap contributors · © CARTO",
            maxZoom = 20
        )
        MapTileProvider.OPEN_STREET_MAP -> XyzMapSource(
            template = "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
            attribution = "© OpenStreetMap contributors",
            maxZoom = 19
        )
        MapTileProvider.CUSTOM -> {
            require(isValid()) { "A valid HTTPS WGS-84 XYZ source and attribution are required" }
            XyzMapSource(customTemplate.trim(), customAttribution.trim(), maxZoom = 19)
        }
    }
}

data class XyzMapSource(val template: String, val attribution: String, val maxZoom: Int) {
    // Separate persistent cache namespaces when the provider, style, or custom endpoint changes.
    // Do not put a custom URL (which may contain a provider token) into cache names or logs.
    val cacheName: String = "NexBox-XYZ-" + MessageDigest.getInstance("SHA-256")
        .digest(template.toByteArray(Charsets.UTF_8)).take(12)
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun tileUrl(zoom: Int, x: Int, y: Int): String {
        require(zoom in 0..maxZoom && x in 0 until (1 shl zoom) && y in 0 until (1 shl zoom))
        return template.replace("{z}", zoom.toString()).replace("{x}", x.toString()).replace("{y}", y.toString())
    }
}

fun isValidXyzTemplate(template: String): Boolean {
    if (template.length !in 1..2048 || template != template.trim()) return false
    if (!listOf("{z}", "{x}", "{y}").all(template::contains)) return false
    val sample = template.replace("{z}", "0").replace("{x}", "0").replace("{y}", "0")
    if ('{' in sample || '}' in sample) return false
    return runCatching {
        val uri = URI(sample)
        uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null && uri.rawFragment == null && uri.port in -1..65535 && uri.port != 0
    }.getOrDefault(false)
}

/** No coordinate transformation: Android locations and these tile sources agree on WGS-84. */
fun parseWgs84Point(latitude: String, longitude: String): Pair<Double, Double>? {
    val lat = latitude.trim().toDoubleOrNull() ?: return null
    val lon = longitude.trim().toDoubleOrNull() ?: return null
    return if (lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) lat to lon else null
}

class MapTilePreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("map_tiles", Context.MODE_PRIVATE)

    fun read(): MapTileSettings = runCatching {
        val values = preferences.all
        MapTileSettings(
            MapTileProvider.fromPreference(values["provider"] as? String),
            values["custom_template"] as? String ?: "",
            values["custom_attribution"] as? String ?: ""
        ).takeIf(MapTileSettings::isValid) ?: MapTileSettings()
    }.onFailure { NexLog.w("Map", "action=loadTileSettings fallback=default", it) }.getOrDefault(MapTileSettings())

    fun save(settings: MapTileSettings): Boolean {
        if (!settings.isValid()) {
            NexLog.w("Map", "action=saveTileSettings rejected=invalid_template provider=${settings.provider}")
            return false
        }
        return runCatching {
            preferences.edit().putString("provider", settings.provider.preferenceValue)
                .putString("custom_template", settings.customTemplate)
                .putString("custom_attribution", settings.customAttribution).commit()
        }.onFailure { NexLog.e("Map", "action=saveTileSettings failed", it) }
            .getOrDefault(false).also { saved ->
                val message = "action=saveTileSettings provider=${settings.provider} success=$saved"
                if (saved) NexLog.i("Map", message) else NexLog.w("Map", message)
            }
    }
}
