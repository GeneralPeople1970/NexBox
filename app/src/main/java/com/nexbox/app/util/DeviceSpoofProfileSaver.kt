package com.nexbox.app.util

import androidx.compose.runtime.saveable.listSaver
import top.niunaijun.blackbox.fake.device.DeviceSpoofProfile
import top.niunaijun.blackbox.fake.device.SimProfile

/** Keep the whole identity when a draft is restored, not just the three editable fields. */
val DeviceSpoofProfileSaver = listSaver<DeviceSpoofProfile, String>(
    save = { listOf(it.manufacturer, it.brand, it.model, it.device, it.product,
        it.fingerprint, it.serial, it.androidId, it.imei, it.macAddress, it.oaid,
        it.catalogId, it.buildMode, it.simProfile.toJson()) },
    restore = { DeviceSpoofProfile(it[0], it[1], it[2], it[3], it[4], it[5],
        it[6], it[7], it[8], it[9], it[10], it.getOrElse(11) { "" },
        it.getOrElse(12) { DeviceSpoofProfile.MODE_LEGACY }, SimProfile.fromJson(it.getOrNull(13))) }
)
