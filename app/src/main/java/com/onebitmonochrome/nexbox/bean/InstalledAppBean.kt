package com.onebitmonochrome.nexbox.bean

import android.graphics.drawable.Drawable

data class InstalledAppBean(
    val name: String,
    val icon: Drawable?,
    val packageName: String,
    val sourceDir: String? = null,
    val isInstalled: Boolean = false
) {
    constructor(name: String, packageName: String, icon: Drawable?) : this(name, icon, packageName, null, false)
}
