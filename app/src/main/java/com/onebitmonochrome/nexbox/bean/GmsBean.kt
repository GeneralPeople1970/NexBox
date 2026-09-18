package com.onebitmonochrome.nexbox.bean

data class GmsBean(
    val userId: Int,
    val userName: String,
    val isInstalled: Boolean,
    val hasTraces: Boolean
) {
    val userID: Int get() = userId
    val isInstalledGms: Boolean get() = isInstalled
    val hasGmsTraces: Boolean get() = hasTraces
}

data class GmsInstallBean(
    val userId: Int,
    val success: Boolean,
    val msg: String
) {
    constructor(userId: Int, success: Boolean, msg: String, extra1: Any? = null, extra2: Any? = null) : this(userId, success, msg)
}
