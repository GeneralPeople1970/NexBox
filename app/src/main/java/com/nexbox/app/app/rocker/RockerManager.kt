package com.nexbox.app.app.rocker

import com.nexbox.app.util.NexLog

import android.app.Activity
import android.app.Application
import android.content.Context
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.RelativeLayout
import com.imuxuan.floatingview.FloatingMagnetView
import com.imuxuan.floatingview.FloatingView
import kotlin.math.cos
import kotlin.math.sin
import top.niunaijun.blackbox.entity.location.BLocation
import top.niunaijun.blackbox.fake.frameworks.BLocationManager
import com.nexbox.app.app.App
import androidx.core.content.ContextCompat
import com.nexbox.app.widget.EnFloatView



object RockerManager {

    private const val TAG = "RockerManager"
    private var isInitialized = false


    private const val Ea = 6378137.0
    private const val Eb = 6356725.0

    fun init(application: Application?, userId: Int) {
        try {
            if (isInitialized) {
                NexLog.d(TAG, "RockerManager already initialized, skipping...")
                return
            }

            if (application == null) {
                NexLog.w(TAG, "Application is null, cannot initialize RockerManager")
                return
            }


            if (!checkPermissions(application)) {
                NexLog.w(TAG, "Required permissions not granted, RockerManager cannot initialize")
                NexLog.w(TAG, "Please grant: ${getRequiredPermissions().joinToString(", ")}")
                return
            }

            if (!BLocationManager.isFakeLocationEnable()) {
                NexLog.d(TAG, "Fake location is not enabled, RockerManager will not initialize")
                return
            }

            NexLog.d(TAG, "Initializing RockerManager for userId: $userId")

            val enFloatView = initFloatView()
            if (enFloatView is EnFloatView) {
                enFloatView.setListener { angle: Float, distance: Float ->
                    changeLocation(distance, angle, application.packageName, userId)
                }
                NexLog.d(TAG, "Floating view initialized successfully")
            } else {
                NexLog.w(TAG, "Failed to initialize floating view")
                return
            }


            application.registerActivityLifecycleCallbacks(
                    object : BaseActivityLifecycleCallback() {
                        override fun onActivityStarted(activity: Activity) {
                            super.onActivityStarted(activity)
                            try {
                                FloatingView.get().attach(activity)
                                NexLog.d(
                                        TAG,
                                        "Floating view attached to activity: ${activity.javaClass.simpleName}"
                                )
                            } catch (e: Exception) {
                                NexLog.e(
                                        TAG,
                                        "Error attaching floating view to activity: ${e.message}", e
                                )
                            }
                        }

                        override fun onActivityStopped(activity: Activity) {
                            super.onActivityStopped(activity)
                            try {
                                FloatingView.get().detach(activity)
                                NexLog.d(
                                        TAG,
                                        "Floating view detached from activity: ${activity.javaClass.simpleName}"
                                )
                            } catch (e: Exception) {
                                NexLog.e(
                                        TAG,
                                        "Error detaching floating view from activity: ${e.message}", e
                                )
                            }
                        }
                    }
            )

            isInitialized = true
            NexLog.d(
                    TAG,
                    "RockerManager initialized successfully - Floating GPS joystick is now active!"
            )
        } catch (e: Exception) {
            NexLog.e(TAG, "Error initializing RockerManager: ${e.message}", e)
            NexLog.e(TAG, "Stack trace: ", e)
        }
    }

    private fun initFloatView(): FloatingMagnetView? {
        return try {
            val params =
                    FrameLayout.LayoutParams(
                            RelativeLayout.LayoutParams.WRAP_CONTENT,
                            RelativeLayout.LayoutParams.WRAP_CONTENT
                    )

            params.gravity = Gravity.START or Gravity.CENTER
            val view = EnFloatView(App.getContext())
            view.layoutParams = params

            FloatingView.get().customView(view)
            NexLog.d(TAG, "Floating view created successfully")

            FloatingView.get().view
        } catch (e: Exception) {
            NexLog.e(TAG, "Error creating floating view: ${e.message}", e)
            null
        }
    }

    private fun changeLocation(distance: Float, angle: Float, packageName: String, userId: Int) {
        try {
            val location = BLocationManager.get().getLocation(userId, packageName)
            if (location == null) {
                NexLog.w(TAG, "No current location found for package: $packageName, userId: $userId")
                return
            }

            NexLog.d(
                    TAG,
                    "Changing location - Distance: ${distance}m, Angle: ${angle}°, Current: ${location.latitude}, ${location.longitude}"
            )


            val dx = distance * sin(angle * Math.PI / 180.0)
            val dy = distance * cos(angle * Math.PI / 180.0)


            val ec = Eb + (Ea - Eb) * (90.0 - location.latitude) / 90.0
            val ed = ec * cos(location.latitude * Math.PI / 180)

            val newLng = (dx / ed + location.longitude * Math.PI / 180.0) * 180.0 / Math.PI
            val newLat = (dy / ec + location.latitude * Math.PI / 180.0) * 180.0 / Math.PI

            val newLocation = BLocation(newLat, newLng)


            BLocationManager.get().setLocation(userId, packageName, newLocation)

            NexLog.d(TAG, "Location updated - New: ${newLat}, ${newLng}")
        } catch (e: Exception) {
            NexLog.e(TAG, "Error changing location: ${e.message}", e)
            NexLog.e(TAG, "Stack trace: ", e)
        }
    }


    fun isActive(): Boolean {
        return isInitialized
    }


    fun checkPermissions(context: Context): Boolean {
        return try {

            val hasOverlayPermission = android.provider.Settings.canDrawOverlays(context)
            if (!hasOverlayPermission) {
                NexLog.w(
                        TAG,
                        "Overlay permission not granted - RockerManager cannot show floating view"
                )
                return false
            }


            val hasLocationPermission =
                    ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
                            android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!hasLocationPermission) {
                NexLog.w(TAG, "Location permission not granted - RockerManager cannot access location")
                return false
            }

            NexLog.d(TAG, "All required permissions are granted")
            true
        } catch (e: Exception) {
            NexLog.e(TAG, "Error checking permissions: ${e.message}", e)
            false
        }
    }


    fun getRequiredPermissions(): List<String> {
        return listOf(
                android.Manifest.permission.SYSTEM_ALERT_WINDOW,
                android.Manifest.permission.ACCESS_FINE_LOCATION,
                android.Manifest.permission.ACCESS_COARSE_LOCATION
        )
    }


    fun cleanup() {
        try {
            isInitialized = false
            NexLog.d(TAG, "RockerManager cleaned up")
        } catch (e: Exception) {
            NexLog.e(TAG, "Error during cleanup: ${e.message}", e)
        }
    }
}
