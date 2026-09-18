package com.nexbox.app.view.apps

import androidx.lifecycle.MutableLiveData
import com.nexbox.app.bean.AppInfo
import com.nexbox.app.data.AppsRepository
import com.nexbox.app.view.base.BaseViewModel

class AppsViewModel(private val mRepo: AppsRepository) : BaseViewModel() {

    val mAppsLiveData = MutableLiveData<List<AppInfo>>()

    fun getVmInstallList(userId: Int) {
        mRepo.getVmInstallList(userId, mAppsLiveData)
    }
}
