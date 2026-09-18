package com.onebitmonochrome.nexbox.view.list

import androidx.lifecycle.MutableLiveData
import com.onebitmonochrome.nexbox.bean.InstalledAppBean
import com.onebitmonochrome.nexbox.data.AppsRepository
import com.onebitmonochrome.nexbox.view.base.BaseViewModel

class ListViewModel(private val repo: AppsRepository) : BaseViewModel() {

    val installedLiveData = MutableLiveData<List<InstalledAppBean>>()

    fun previewInstalledList() {
        repo.getInstalledAppList(0, loadingLiveData, installedLiveData)
    }

    fun getInstalledAppList(userId: Int) {
        repo.getInstalledAppList(userId, loadingLiveData, installedLiveData)
    }
}
