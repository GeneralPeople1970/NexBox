package com.onebitmonochrome.nexbox.app

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.onebitmonochrome.nexbox.view.main.NexBoxLoader

object AppManager {
    private const val TAG = "AppManager"

    @JvmStatic
    val mNexBoxLoader by lazy {
        try {
            NexBoxLoader()
        } catch (e: Exception) {
            Log.e(TAG, "Error creating NexBoxLoader: ${e.message}")
            NexBoxLoader() 
        }
    }

    @JvmStatic
    val mBlackBoxCore by lazy {
        try {
            mNexBoxLoader.getBlackBoxCore()
        } catch (e: Exception) {
            Log.e(TAG, "Error getting BlackBoxCore: ${e.message}")
            throw e 
        }
    }

    @JvmStatic
    val mRemarkSharedPreferences: SharedPreferences by lazy {
        try {
            App.getContext().getSharedPreferences("UserRemark", Context.MODE_PRIVATE)
        } catch (e: Exception) {
            Log.e(TAG, "Error creating SharedPreferences: ${e.message}")
            throw e 
        }
    }

    fun doAttachBaseContext(context: Context) {
        try {
            mNexBoxLoader.attachBaseContext(context)
            mNexBoxLoader.addLifecycleCallback()
        } catch (e: Exception) {
            Log.e(TAG, "Error in doAttachBaseContext: ${e.message}")
        }
    }

    fun doOnCreate(context: Context) {
        try {
            mNexBoxLoader.doOnCreate(context)
            initThirdService(context)
        } catch (e: Exception) {
            Log.e(TAG, "Error in doOnCreate: ${e.message}")
        }
    }

    private fun initThirdService(context: Context) {
        try {
        } catch (e: Exception) {
            Log.e(TAG, "Error in initThirdService: ${e.message}")
        }
    }
}
