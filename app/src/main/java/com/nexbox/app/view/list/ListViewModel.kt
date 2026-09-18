package com.nexbox.app.view.list

import androidx.lifecycle.MutableLiveData
import com.nexbox.app.bean.InstalledAppBean
import com.nexbox.app.data.AppsRepository
import com.nexbox.app.view.base.BaseViewModel

class ListViewModel(private val repo: AppsRepository) : BaseViewModel() {

    val installedLiveData = MutableLiveData<List<InstalledAppBean>>()

    fun previewInstalledList() {
        repo.getInstalledAppList(0, loadingLiveData, installedLiveData)
    }

    fun getInstalledAppList(userId: Int) {
        repo.getInstalledAppList(userId, loadingLiveData, installedLiveData)
    }
}
