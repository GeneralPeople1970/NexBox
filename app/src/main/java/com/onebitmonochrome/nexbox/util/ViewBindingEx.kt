package com.onebitmonochrome.nexbox.util

import android.view.LayoutInflater
import androidx.appcompat.app.AppCompatActivity
import androidx.viewbinding.ViewBinding

inline fun <reified VB : ViewBinding> AppCompatActivity.inflate(): Lazy<VB> = lazy {
    val method = VB::class.java.getMethod("inflate", LayoutInflater::class.java)
    method.invoke(null, layoutInflater) as VB
}
