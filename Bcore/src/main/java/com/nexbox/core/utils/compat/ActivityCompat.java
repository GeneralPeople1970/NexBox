package com.nexbox.core.utils.compat;

import com.nexbox.core.utils.Slog;


import android.app.Activity;
import android.app.WallpaperManager;
import android.content.res.TypedArray;
import android.view.Window;
import android.view.WindowManager;

import black.android.app.BRActivity;
import black.com.android.internal.BRRstyleable;


public class ActivityCompat {

    public static void fix(Activity activity) {
        
        BRActivity.get(activity).mActivityInfo();

        try {
            TypedArray typedArray = activity.obtainStyledAttributes((BRRstyleable.get().Window()));
            if (typedArray != null) {
                try {
                    boolean showWallpaper = typedArray.getBoolean(BRRstyleable.get().Window_windowShowWallpaper(),
                            false);
                    if (showWallpaper) {
                        activity.getWindow().setBackgroundDrawable(WallpaperManager.getInstance(activity).getDrawable());
                    }
                    boolean fullscreen = typedArray.getBoolean(BRRstyleable.get().Window_windowFullscreen(), false);
                    if (fullscreen) applyThemeFullscreen(activity.getWindow());
                } finally {
                    typedArray.recycle();
                }
            }
        } catch (Throwable e) {
            Slog.e("ActivityCompat", "Container operation failed", e);
        }

        TaskDescriptionCompat.update(activity, true);
    }

    // Mirror the guest's legacy windowFullscreen theme flag, including its layout
    // semantics. Hiding insets alone does not reproduce a WindowManager flag.
    @SuppressWarnings("deprecation")
    private static void applyThemeFullscreen(Window window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
    }
}
