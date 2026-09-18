package com.nexbox.app.view.gms

import androidx.lifecycle.MutableLiveData
import com.nexbox.app.bean.GmsBean
import com.nexbox.app.bean.GmsInstallBean
import com.nexbox.app.data.GmsRepository
import com.nexbox.app.view.base.BaseViewModel

class GmsViewModel(private val mRepo: GmsRepository) : BaseViewModel() {

    val mInstalledLiveData = MutableLiveData<List<GmsBean>>()
    val mUpdateGmsLiveData = MutableLiveData<GmsInstallBean>()

    fun getGmsInstalledList() {
        mRepo.getGmsInstalledList(mInstalledLiveData)
    }
}
