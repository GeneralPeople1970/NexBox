package com.nexbox.app.view.fake

import androidx.lifecycle.MutableLiveData
import com.nexbox.app.bean.FakeLocationBean
import com.nexbox.app.data.FakeLocationRepository
import com.nexbox.app.view.base.BaseViewModel

class FakeLocationViewModel(private val repo: FakeLocationRepository) : BaseViewModel() {

    val locationLiveData = MutableLiveData<List<FakeLocationBean>>()

    fun loadInstalledApps(userId: Int) {
        repo.getFakeLocationList(userId, locationLiveData)
    }

    fun getFakeLocationList(userId: Int) {
        repo.getFakeLocationList(userId, locationLiveData)
    }
}
