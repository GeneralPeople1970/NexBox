package com.onebitmonochrome.nexbox.view.fake

import androidx.lifecycle.MutableLiveData
import com.onebitmonochrome.nexbox.bean.FakeLocationBean
import com.onebitmonochrome.nexbox.data.FakeLocationRepository
import com.onebitmonochrome.nexbox.view.base.BaseViewModel

class FakeLocationViewModel(private val repo: FakeLocationRepository) : BaseViewModel() {

    val locationLiveData = MutableLiveData<List<FakeLocationBean>>()

    fun loadInstalledApps(userId: Int) {
        repo.getFakeLocationList(userId, locationLiveData)
    }

    fun getFakeLocationList(userId: Int) {
        repo.getFakeLocationList(userId, locationLiveData)
    }
}
