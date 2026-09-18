package com.onebitmonochrome.nexbox.view.gms

import androidx.lifecycle.MutableLiveData
import com.onebitmonochrome.nexbox.bean.GmsBean
import com.onebitmonochrome.nexbox.bean.GmsInstallBean
import com.onebitmonochrome.nexbox.data.GmsRepository
import com.onebitmonochrome.nexbox.view.base.BaseViewModel

class GmsViewModel(private val mRepo: GmsRepository) : BaseViewModel() {

    val mInstalledLiveData = MutableLiveData<List<GmsBean>>()
    val mUpdateGmsLiveData = MutableLiveData<GmsInstallBean>()

    fun getGmsInstalledList() {
        mRepo.getGmsInstalledList(mInstalledLiveData)
    }
}
