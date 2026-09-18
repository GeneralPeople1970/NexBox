package com.onebitmonochrome.nexbox.data

import android.content.Context
import android.content.pm.ApplicationInfo

class AppsSortComparator(val sortList: List<String>? = null) : Comparator<ApplicationInfo> {
    override fun compare(o1: ApplicationInfo, o2: ApplicationInfo): Int {
        if (sortList != null) {
            val idx1 = sortList.indexOf(o1.packageName)
            val idx2 = sortList.indexOf(o2.packageName)
            if (idx1 != -1 && idx2 != -1) return idx1.compareTo(idx2)
        }
        return o1.packageName.compareTo(o2.packageName, ignoreCase = true)
    }
}
