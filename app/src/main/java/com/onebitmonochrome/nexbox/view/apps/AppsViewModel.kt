package com.onebitmonochrome.nexbox.view.apps

import androidx.lifecycle.MutableLiveData
import com.onebitmonochrome.nexbox.bean.AppInfo
import com.onebitmonochrome.nexbox.data.AppsRepository
import com.onebitmonochrome.nexbox.view.base.BaseViewModel

class AppsViewModel(private val mRepo: AppsRepository) : BaseViewModel() {

    val mAppsLiveData = MutableLiveData<List<AppInfo>>()

    fun getVmInstallList(userId: Int) {
        mRepo.getVmInstallList(userId, mAppsLiveData)
    }
}
