package com.nexbox.app.util

import com.nexbox.app.data.AppsRepository
import com.nexbox.app.data.FakeLocationRepository
import com.nexbox.app.data.GmsRepository
import com.nexbox.app.view.apps.AppsFactory
import com.nexbox.app.view.fake.FakeLocationFactory
import com.nexbox.app.view.gms.GmsFactory
import com.nexbox.app.view.list.ListFactory

object InjectionUtil {

    private val appsRepository = AppsRepository()
    private val gmsRepository = GmsRepository()
    private val fakeLocationRepository = FakeLocationRepository()

    fun getAppsFactory() : AppsFactory {
        return AppsFactory(appsRepository)
    }

    fun getListFactory(): ListFactory {
        return ListFactory(appsRepository)
    }

    fun getGmsFactory(): GmsFactory {
        return GmsFactory(gmsRepository)
    }

    fun getFakeLocationFactory(): FakeLocationFactory {
        return FakeLocationFactory(fakeLocationRepository)
    }
}
