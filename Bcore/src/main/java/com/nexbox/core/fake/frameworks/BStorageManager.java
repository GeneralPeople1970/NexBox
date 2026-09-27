package com.nexbox.core.fake.frameworks;

import com.nexbox.core.utils.Slog;

import android.net.Uri;
import android.os.RemoteException;
import android.os.storage.StorageVolume;

import com.nexbox.core.core.system.ServiceManager;
import com.nexbox.core.core.system.os.IBStorageManagerService;


public class BStorageManager extends CoreServiceManager<IBStorageManagerService> {
    private static final BStorageManager sStorageManager = new BStorageManager();

    public static BStorageManager get() {
        return sStorageManager;
    }

    @Override
    protected String getServiceName() {
        return ServiceManager.STORAGE_MANAGER;
    }

    public StorageVolume[] getVolumeList(int uid, String packageName, int flags, int userId) {
        try {
            IBStorageManagerService service = getService();
            if (service == null) {
                return new StorageVolume[]{};
            }
            return service.getVolumeList(uid, packageName, flags, userId);
        } catch (RemoteException e) {
            Slog.e("BStorageManager", "Container operation failed", e);
        }
        return new StorageVolume[]{};
    }

    public Uri getUriForFile(String file) {
        try {
            return getService().getUriForFile(file);
        } catch (RemoteException e) {
            Slog.e("BStorageManager", "Container operation failed", e);
        }
        return null;
    }
}
