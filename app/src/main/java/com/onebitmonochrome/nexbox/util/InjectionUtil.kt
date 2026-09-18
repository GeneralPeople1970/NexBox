package com.onebitmonochrome.nexbox.util

import com.onebitmonochrome.nexbox.data.AppsRepository
import com.onebitmonochrome.nexbox.data.FakeLocationRepository
import com.onebitmonochrome.nexbox.data.GmsRepository
import com.onebitmonochrome.nexbox.view.apps.AppsFactory
import com.onebitmonochrome.nexbox.view.fake.FakeLocationFactory
import com.onebitmonochrome.nexbox.view.gms.GmsFactory
import com.onebitmonochrome.nexbox.view.list.ListFactory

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
