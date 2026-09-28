package com.nexbox.core.core.system.location;

import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.AtomicFile;
import android.util.SparseArray;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import black.android.location.BRILocationListenerStub;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.env.BEnvironment;
import com.nexbox.core.core.env.MetadataParcel;
import com.nexbox.core.core.system.ISystemService;
import com.nexbox.core.core.system.user.BUserInfo;
import com.nexbox.core.core.system.user.BUserManagerService;
import com.nexbox.core.entity.location.BCell;
import com.nexbox.core.entity.location.BLocation;
import com.nexbox.core.entity.location.BLocationConfig;
import com.nexbox.core.fake.frameworks.BLocationManager;
import com.nexbox.core.utils.compat.LocationListenerCompat;
import com.nexbox.core.utils.CloseUtils;
import com.nexbox.core.utils.BzFileUtils;
import com.nexbox.core.utils.Slog;
import com.nexbox.core.utils.ActiveSubscriptions;
import com.nexbox.core.utils.IdleScheduler;


public class BLocationManagerService extends IBLocationManagerService.Stub implements ISystemService {
    public static final String TAG = "BLocationManagerService";

    private static final BLocationManagerService sService = new BLocationManagerService();
    private final SparseArray<HashMap<String, BLocationConfig>> mLocationConfigs = new SparseArray<>();
    private BLocationConfig mGlobalConfig = new BLocationConfig();
    private final ScheduledThreadPoolExecutor mLocationScheduler = IdleScheduler.create("nexbox-location");
    private final ActiveSubscriptions<IBinder, Subscription> mLocationListeners =
            new ActiveSubscriptions<>(() -> {
                var task = mLocationScheduler.scheduleWithFixedDelay(this::dispatchLocations, 0, 1, TimeUnit.SECONDS);
                return () -> task.cancel(false);
            });
    private boolean mConfigLoaded;
    private RuntimeException mConfigLoadError;

    public static BLocationManagerService get() {
        return sService;
    }

    private BLocationConfig getOrCreateConfig(int userId, String pkg) {
        synchronized (mLocationConfigs) {
            if (mConfigLoadError != null) throw mConfigLoadError;
            HashMap<String, BLocationConfig> pkgs = mLocationConfigs.get(userId);
            if (pkgs == null) {
                pkgs = new HashMap<>();
                mLocationConfigs.put(userId, pkgs);
            }
            BLocationConfig config = pkgs.get(pkg);
            if (config == null) {
                config = new BLocationConfig();
                config.pattern = BLocationManager.CLOSE_MODE;
                pkgs.put(pkg, config);
            }
            return config;
        }
    }

    public int getPattern(int userId, String pkg) {
        synchronized (mLocationConfigs) {
            BLocationConfig config = getOrCreateConfig(userId, pkg);
            return config.pattern;
        }
    }

    @Override
    public void setPattern(int userId, String pkg, int pattern) {
        synchronized (mLocationConfigs) {
            getOrCreateConfig(userId, pkg).pattern = pattern;
            save();
        }
    }

    @Override
    public void setCell(int userId, String pkg, BCell cell) {
        synchronized (mLocationConfigs) {
            getOrCreateConfig(userId, pkg).cell = cell;
            save();
        }
    }

    @Override
    public void setAllCell(int userId, String pkg, List<BCell> cells) {
        synchronized (mLocationConfigs) {
            getOrCreateConfig(userId, pkg).allCell = cells;
            save();
        }
    }

    @Override
    public void setNeighboringCell(int userId, String pkg, List<BCell> cells) {
        synchronized (mLocationConfigs) {
            getOrCreateConfig(userId, pkg).allCell = cells;
            save();
        }
    }

    @Override
    public List<BCell> getNeighboringCell(int userId, String pkg) {
        synchronized (mLocationConfigs) {
            return getOrCreateConfig(userId, pkg).allCell;
        }
    }

    @Override
    public void setGlobalCell(BCell cell) {
        synchronized (mLocationConfigs) {
            mGlobalConfig.cell = cell;
            save();
        }
    }

    @Override
    public void setGlobalAllCell(List<BCell> cells) {
        synchronized (mLocationConfigs) {
            mGlobalConfig.allCell = cells;
            save();
        }
    }

    @Override
    public void setGlobalNeighboringCell(List<BCell> cells) {
        synchronized (mLocationConfigs) {
            mGlobalConfig.neighboringCellInfo = cells;
            save();
        }
    }

    @Override
    public List<BCell> getGlobalNeighboringCell() {
        synchronized (mLocationConfigs) {
            return mGlobalConfig.neighboringCellInfo;
        }
    }

    @Override
    public BCell getCell(int userId, String pkg) {
        synchronized (mLocationConfigs) {
            BLocationConfig config = getOrCreateConfig(userId, pkg);
            switch (config.pattern) {
                case BLocationManager.OWN_MODE:
                    return config.cell;
                case BLocationManager.GLOBAL_MODE:
                    return mGlobalConfig.cell;
                case BLocationManager.CLOSE_MODE:
                default:
                    return null;
            }
        }
    }

    @Override
    public List<BCell> getAllCell(int userId, String pkg) {
        synchronized (mLocationConfigs) {
            BLocationConfig config = getOrCreateConfig(userId, pkg);
            switch (config.pattern) {
                case BLocationManager.OWN_MODE:
                    return config.allCell;
                case BLocationManager.GLOBAL_MODE:
                    return mGlobalConfig.allCell;
                case BLocationManager.CLOSE_MODE:
                default:
                    return null;
            }
        }
    }

    @Override
    public void setLocation(int userId, String pkg, BLocation location) {
        synchronized (mLocationConfigs) {
            getOrCreateConfig(userId, pkg).location = location;
            save();
            Slog.i(TAG, "setLocation userId=" + userId + " pkg=" + pkg + " loc=" + (location != null ? location.toString() : "null"));
        }
    }

    @Override
    public BLocation getLocation(int userId, String pkg) {
        synchronized (mLocationConfigs) {
            BLocationConfig config = getOrCreateConfig(userId, pkg);
            switch (config.pattern) {
                case BLocationManager.OWN_MODE:
                    return config.location;
                case BLocationManager.GLOBAL_MODE:
                    return mGlobalConfig.location;
                case BLocationManager.CLOSE_MODE:
                default:
                    return null;
            }
        }
    }

    @Override
    public BLocation getOwnLocation(int userId, String pkg) {
        synchronized (mLocationConfigs) {
            return getOrCreateConfig(userId, pkg).location;
        }
    }

    @Override
    public void setLocationAndPattern(int userId, long userCreateTime, String pkg,
                                      BLocation location, int pattern) {
        if (pkg == null || pkg.isEmpty() || pattern < BLocationManager.CLOSE_MODE ||
                pattern > BLocationManager.OWN_MODE) {
            throw new IllegalArgumentException("Invalid location target or mode");
        }
        if (location != null && (!Double.isFinite(location.getLatitude()) ||
                !Double.isFinite(location.getLongitude()) || Math.abs(location.getLatitude()) > 90 ||
                Math.abs(location.getLongitude()) > 180)) {
            throw new IllegalArgumentException("Invalid location coordinates");
        }
        // Use the same lock order as user creation/deletion. An old UI/joystick callback must
        // never write into a new profile that happens to reuse its numeric userId.
        synchronized (BUserManagerService.get().mUserLock) {
            BUserInfo user = BUserManagerService.get().getUserInfo(userId);
            if (user == null || userCreateTime <= 0 || user.createTime != userCreateTime) {
                throw new IllegalStateException("Location user identity changed");
            }
            loadConfig();
            synchronized (mLocationConfigs) {
                if (mConfigLoadError != null) throw mConfigLoadError;
                BLocationConfig config = getOrCreateConfig(userId, pkg);
                BLocation previousLocation = config.location;
                int previousPattern = config.pattern;
                config.location = location;
                config.pattern = pattern;
                if (!save()) {
                    config.location = previousLocation;
                    config.pattern = previousPattern;
                    throw new IllegalStateException("Could not persist location configuration");
                }
            }
        }
    }

    /** Called by the user lifecycle, including creation after an older build reused an id. */
    public boolean removeUser(int userId) {
        loadConfig();
        synchronized (mLocationConfigs) {
            if (mConfigLoadError != null) return false;
            HashMap<String, BLocationConfig> previous = mLocationConfigs.get(userId);
            if (previous != null) {
                mLocationConfigs.remove(userId);
                if (!save()) {
                    mLocationConfigs.put(userId, previous);
                    return false;
                }
            }
            for (Subscription subscription : mLocationListeners.removeMatching(value -> value.userId == userId)) {
                subscription.unlink();
            }
            return true;
        }
    }

    @Override
    public void setGlobalLocation(BLocation location) {
        synchronized (mLocationConfigs) {
            mGlobalConfig.location = location;
            save();
            Slog.i(TAG, "setGlobalLocation loc=" + (location != null ? location.toString() : "null"));
        }
    }

    @Override
    public BLocation getGlobalLocation() {
        synchronized (mLocationConfigs) {
            return mGlobalConfig.location;
        }
    }

    @Override
    public void requestLocationUpdates(IBinder listener, String packageName, int userId) throws RemoteException {
        if (listener == null || packageName == null || !listener.isBinderAlive()) return;
        synchronized (BUserManagerService.get().mUserLock) {
            BUserInfo user = BUserManagerService.get().getUserInfo(userId);
            if (user == null) return;
            Subscription subscription = new Subscription(listener, packageName, userId, user.createTime);
            listener.linkToDeath(subscription, 0);
            if (!mLocationListeners.add(listener, subscription)) {
                subscription.unlink();
            } else if (subscription.dead || !listener.isBinderAlive()) {
                subscription.binderDied();
            }
        }
    }

    @Override
    public void removeUpdates(IBinder listener) throws RemoteException {
        if (listener == null) return;
        Subscription subscription = mLocationListeners.remove(listener);
        if (subscription != null) subscription.unlink();
    }

    private final class Subscription implements IBinder.DeathRecipient {
        final IBinder binder;
        final IInterface callback;
        final String packageName;
        final int userId;
        final long userCreateTime;
        final AtomicBoolean deliveryPending = new AtomicBoolean();
        volatile boolean dead;
        BLocation lastLocation;
        long lastSentAt;

        Subscription(IBinder binder, String packageName, int userId, long userCreateTime) {
            this.binder = binder;
            this.callback = BRILocationListenerStub.get().asInterface(binder);
            this.packageName = packageName;
            this.userId = userId;
            this.userCreateTime = userCreateTime;
        }

        @Override public void binderDied() {
            dead = true;
            mLocationListeners.remove(binder, this);
            unlink();
        }

        void unlink() {
            dead = true;
            try { binder.unlinkToDeath(this, 0); } catch (RuntimeException ignored) { }
        }
    }

    private void dispatchLocations() {
        Map<String, BLocation> locations = new HashMap<>();
        long now = System.nanoTime() / 1_000_000L;
        for (Map.Entry<IBinder, Subscription> entry : mLocationListeners.snapshot()) {
            Subscription subscription = entry.getValue();
            try {
                if (subscription.dead || !subscription.binder.isBinderAlive()) {
                    subscription.binderDied();
                    continue;
                }
                BLocation location;
                synchronized (BUserManagerService.get().mUserLock) {
                    BUserInfo user = BUserManagerService.get().getUserInfo(subscription.userId);
                    if (user == null || user.createTime != subscription.userCreateTime) {
                        subscription.binderDied();
                        continue;
                    }
                    String key = subscription.userId + ":" + subscription.packageName;
                    if (!locations.containsKey(key)) {
                        locations.put(key, getLocation(subscription.userId, subscription.packageName));
                    }
                    location = locations.get(key);
                }
                if (location == null) {
                    subscription.lastLocation = null;
                    continue;
                }
                if (location == subscription.lastLocation && now - subscription.lastSentAt < 3000) continue;
                if (!subscription.deliveryPending.compareAndSet(false, true)) continue;
                subscription.lastLocation = location;
                subscription.lastSentAt = now;
                boolean posted = NexBoxCore.get().getHandler().post(() -> {
                    try {
                        // Cancellation/re-registration and a new position invalidate already queued callbacks.
                        if (isDeliveryCurrent(subscription, location)) {
                            LocationListenerCompat.dispatchLocationChanged(subscription.callback, location.convert2SystemLocation());
                        }
                    } finally {
                        subscription.deliveryPending.set(false);
                    }
                });
                if (!posted) subscription.deliveryPending.set(false);
            } catch (RuntimeException error) {
                Slog.w(TAG, "Location dispatch failed", error);
            }
        }
    }

    private boolean isDeliveryCurrent(Subscription subscription, BLocation location) {
        synchronized (BUserManagerService.get().mUserLock) {
            BUserInfo user = BUserManagerService.get().getUserInfo(subscription.userId);
            return !subscription.dead && user != null && user.createTime == subscription.userCreateTime
                    && mLocationListeners.isCurrent(subscription.binder, subscription)
                    && getLocation(subscription.userId, subscription.packageName) == location;
        }
    }

    public boolean save() {
        synchronized (mLocationConfigs) {
            if (mConfigLoadError != null) return false;
            Parcel parcel = Parcel.obtain();
            AtomicFile atomicFile = new AtomicFile(BEnvironment.getFakeLocationConf());
            FileOutputStream fileOutputStream = null;
            try {
                mGlobalConfig.writeToParcel(parcel, 0);
                parcel.writeInt(mLocationConfigs.size());
                for (int i = 0; i < mLocationConfigs.size(); i++) {
                    int tmpUserId = mLocationConfigs.keyAt(i);
                    HashMap<String, BLocationConfig> configArrayMap = mLocationConfigs.valueAt(i);
                    parcel.writeInt(tmpUserId);
                    parcel.writeMap(configArrayMap);
                }
                parcel.setDataPosition(0);
                fileOutputStream = atomicFile.startWrite();
                BzFileUtils.writeParcelToOutput(parcel, fileOutputStream);
                atomicFile.finishWrite(fileOutputStream);
                return true;
            } catch (Exception e) {
                Slog.e("BLocationManagerService", "Container operation failed", e);
                atomicFile.failWrite(fileOutputStream);
                return false;
            } finally {
                parcel.recycle();
                CloseUtils.close(fileOutputStream);
            }
        }
    }

    public void loadConfig() {
        synchronized (mLocationConfigs) {
            if (mConfigLoaded) return;
            mConfigLoaded = true;
            Parcel parcel = Parcel.obtain();
            InputStream is = null;
            try {
                File fakeLocationConf = BEnvironment.getFakeLocationConf();
                if (!fakeLocationConf.exists() && !new File(fakeLocationConf.getPath() + ".bak").exists()) return;
                byte[] bytes = MetadataParcel.readBytes(fakeLocationConf);
                parcel.unmarshall(bytes, 0, bytes.length);
                parcel.setDataPosition(0);
                BLocationConfig global;
                SparseArray<HashMap<String, BLocationConfig>> loaded = new SparseArray<>();
                try (MetadataParcel metadata = MetadataParcel.open(fakeLocationConf, parcel)) {
                    global = new BLocationConfig(parcel);
                    int size = parcel.readInt();
                    if (size < 0 || size > 100000 || size > parcel.dataAvail() / 8) {
                        throw new IOException("Invalid location profile count");
                    }
                    for (int i = 0; i < size; i++) {
                        int userId = parcel.readInt();
                        if (loaded.indexOfKey(userId) >= 0) throw new IOException("Duplicate location user identity");
                        loaded.put(userId, metadata.readMap(String.class, BLocationConfig.class, BLocationConfig.CREATOR));
                    }
                    metadata.finish(fakeLocationConf, bytes);
                }
                mGlobalConfig = global;
                mLocationConfigs.clear();
                for (int i = 0; i < loaded.size(); i++) mLocationConfigs.put(loaded.keyAt(i), loaded.valueAt(i));
            } catch (Exception e) {
                Slog.e("BLocationManagerService", "Container operation failed", e);
                // Do not silently erase another profile's data when storage is unreadable.
                mConfigLoadError = new IllegalStateException("Could not load location configuration", e);
                Slog.d(TAG, "bad config; preserving original file");
            } finally {
                parcel.recycle();
                CloseUtils.close(is);
            }
        }
    }

    @Override
    public void systemReady() {
        loadConfig();
    }
}
