package com.onebitmonochrome.nexbox.widget

import android.content.Context
import com.imuxuan.floatingview.FloatingMagnetView

class EnFloatView(mContext: Context) : FloatingMagnetView(mContext) {

    private var mListener: LocationListener? = null

    fun setListener(listener: LocationListener) {
        this.mListener = listener
    }
}

typealias LocationListener = (angle: Float, distance: Float) -> Unit
