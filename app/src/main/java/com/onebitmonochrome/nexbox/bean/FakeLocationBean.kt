package com.onebitmonochrome.nexbox.bean

import android.graphics.drawable.Drawable
import top.niunaijun.blackbox.entity.location.BLocation

data class FakeLocationBean(
    val userId: Int = 0,
    val name: String,
    val icon: Drawable?,
    val packageName: String,
    val pattern: Int = 0,
    val location: BLocation? = null
) {
    constructor(name: String, packageName: String, icon: Drawable?) : this(0, name, icon, packageName, 0, null)
}
