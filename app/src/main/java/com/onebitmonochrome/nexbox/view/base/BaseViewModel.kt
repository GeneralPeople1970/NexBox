package com.onebitmonochrome.nexbox.view.base

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel

open class BaseViewModel : ViewModel() {
    val loadingLiveData = MutableLiveData<Boolean>()
}
