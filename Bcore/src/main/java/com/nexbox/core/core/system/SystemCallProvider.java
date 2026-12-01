package com.nexbox.core.core.system;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nexbox.core.utils.NexBoxIpcKeys;
import com.nexbox.core.utils.Slog;
import com.nexbox.core.utils.compat.BundleCompat;


public class SystemCallProvider extends ContentProvider {
    public static final String TAG = "SystemCallProvider";
    private volatile boolean mSystemReady;

    @Override
    public boolean onCreate() {
        try {
            Slog.d(TAG, "SystemCallProvider onCreate called");
            mSystemReady = initSystem();
            return mSystemReady;
        } catch (Exception e) {
            Slog.e(TAG, "Error in SystemCallProvider onCreate", e);
            return false;
        }
    }

    private boolean initSystem() {
        try {
            Slog.d(TAG, "Initializing NexBox system...");
            NexBoxSystem.getSystem().startup();
            Slog.d(TAG, "NexBox system initialized successfully");
            return true;
        } catch (Exception e) {
            Slog.e(TAG, "Failed to initialize NexBox system", e);
            return false;
        }
    }

    @Nullable
    @Override
    public Bundle call(@NonNull String method, @Nullable String arg, @Nullable Bundle extras) {
        try {
            Slog.d(TAG, "stage=call method=" + ("VM".equals(method) ? "VM" : "other"));
            String serviceName = requireServiceName(method, arg, extras);
            int callingUid = Binder.getCallingUid();
            int callingPid = Binder.getCallingPid();
            BProcessManagerService.get().authorizeCoreServiceRequest(callingUid, callingPid);
            if (!mSystemReady) return null;

            Bundle bundle = new Bundle();
            IBinder service = ServiceManager.getService(serviceName);
            if (service != null) {
                BundleCompat.putBinder(bundle, NexBoxIpcKeys.SYSTEM_SERVICE_BINDER, service);
                Slog.d(TAG, "stage=serviceLookup result=available");
            } else {
                Slog.w(TAG, "stage=serviceLookup result=unavailable");
            }
            return bundle;
        } catch (SecurityException rejected) {
            throw rejected;
        } catch (Exception e) {
            Slog.e(TAG, "stage=call result=failed exceptionType=" + e.getClass().getSimpleName());
            
            Bundle errorBundle = new Bundle();
            errorBundle.putString("error", "internal-error");
            return errorBundle;
        }
    }

    private static String requireServiceName(String method, String arg, Bundle extras) {
        if (!"VM".equals(method) || arg != null || extras == null || extras.size() != 1
                || !extras.containsKey(NexBoxIpcKeys.SYSTEM_SERVICE_NAME)) {
            throw new SecurityException("Invalid NexBox core service request");
        }
        String serviceName = extras.getString(NexBoxIpcKeys.SYSTEM_SERVICE_NAME);
        if (!ServiceManager.isSupportedServiceName(serviceName)) {
            throw new SecurityException("Unsupported NexBox core service request");
        }
        return serviceName;
    }

    @Nullable
    @Override
    public Cursor query(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection, @Nullable String[] selectionArgs, @Nullable String sortOrder) {
        return null;
    }

    @Nullable
    @Override
    public String getType(@NonNull Uri uri) {
        return null;
    }

    @Nullable
    @Override
    public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) {
        return null;
    }

    @Override
    public int delete(@NonNull Uri uri, @Nullable String selection, @Nullable String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(@NonNull Uri uri, @Nullable ContentValues values, @Nullable String selection, @Nullable String[] selectionArgs) {
        return 0;
    }
}
