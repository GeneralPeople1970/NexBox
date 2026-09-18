package com.onebitmonochrome.nexbox.view.fake

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.onebitmonochrome.nexbox.data.FakeLocationRepository

class FakeLocationFactory(private val fakeLocationRepository: FakeLocationRepository) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return FakeLocationViewModel(fakeLocationRepository) as T
    }
}
