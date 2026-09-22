package com.nexbox.app.util

import com.nexbox.app.data.AppsRepository
import com.nexbox.app.data.GmsRepository
import com.nexbox.app.view.apps.AppsFactory
import com.nexbox.app.view.gms.GmsFactory
import com.nexbox.app.view.list.ListFactory

object InjectionUtil {

    private val appsRepository = AppsRepository()
    private val gmsRepository = GmsRepository()

    fun getAppsFactory(): AppsFactory {
        return AppsFactory(appsRepository)
    }

    fun getListFactory(): ListFactory {
        return ListFactory(appsRepository)
    }

    fun getGmsFactory(): GmsFactory {
        return GmsFactory(gmsRepository)
    }
}
