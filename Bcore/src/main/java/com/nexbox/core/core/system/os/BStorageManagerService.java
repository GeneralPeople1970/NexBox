package com.nexbox.core.core.system.os;

import android.net.Uri;
import android.os.Process;
import android.os.Bundle;
import android.os.RemoteException;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.content.Context;

import java.io.File;
import java.util.List;

import black.android.os.storage.BRStorageManager;
import black.android.os.storage.BRStorageVolume;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.env.BEnvironment;
import com.nexbox.core.core.system.ISystemService;
import com.nexbox.core.core.system.user.BUserHandle;
import com.nexbox.core.fake.provider.FileProvider;
import com.nexbox.core.proxy.ProxyManifest;
import com.nexbox.core.core.system.xposed.XposedCallerGuard;
import com.nexbox.core.media.ConditionalMedia;


public class BStorageManagerService extends IBStorageManagerService.Stub implements ISystemService {
    private static final BStorageManagerService sService = new BStorageManagerService();

    public static BStorageManagerService get() {
        return sService;
    }

    public BStorageManagerService() {
    }

    @Override
    public Bundle importVerifiedMedia(String content, long length, String sha256, String mime, String requestId) {
        XposedCallerGuard.enforceHostManager();
        return ConditionalMedia.importVerified(content, length, sha256, mime, requestId);
    }

    @Override
    public Bundle deleteMediaIfVersion(long mediaId, String version, String owner, String sha256, String requestId) {
        XposedCallerGuard.enforceHostManager();
        return ConditionalMedia.deleteIfVersion(mediaId, version, owner, sha256, requestId);
    }

    @Override
    public Bundle getMediaExportSnapshot(long mediaId, String version, String owner, String sha256, String requestId) {
        XposedCallerGuard.enforceHostManager();
        return ConditionalMedia.exportSnapshot(mediaId, version, owner, sha256, requestId);
    }

    @Override
    public StorageVolume[] getVolumeList(int uid, String packageName, int flags, int userId) throws RemoteException {
        StorageVolume[] storageVolumes = null;
        try {
            if (BRStorageManager.get().getVolumeList(0, 0) != null) {
                storageVolumes = BRStorageManager.get().getVolumeList(BUserHandle.getUserId(Process.myUid()), 0);
            }
        } catch (Throwable ignored) {
        }

        if (storageVolumes == null) {
            try {
                Context context = NexBoxCore.getContext();
                StorageManager storageManager = (StorageManager) context.getSystemService(Context.STORAGE_SERVICE);
                if (storageManager != null) {
                    List<StorageVolume> volumes = storageManager.getStorageVolumes();
                    if (volumes != null) {
                        storageVolumes = volumes.toArray(new StorageVolume[0]);
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        if (storageVolumes == null) {
            return new StorageVolume[]{};
        }

        try {
            for (StorageVolume storageVolume : storageVolumes) {
                BRStorageVolume.get(storageVolume)._set_mPath(BEnvironment.getExternalUserDir(userId));
                BRStorageVolume.get(storageVolume)._set_mInternalPath(BEnvironment.getExternalUserDir(userId));
            }
        } catch (Throwable ignored) {
        }
        return storageVolumes;
    }

    @Override
    public Uri getUriForFile(String file) throws RemoteException {
        return FileProvider.getUriForFile(NexBoxCore.getContext(), ProxyManifest.getProxyFileProvider(), new File(file));
    }

    @Override
    public void systemReady() {

    }
}
