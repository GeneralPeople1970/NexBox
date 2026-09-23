package top.niunaijun.blackbox.core.system.user;

import top.niunaijun.blackbox.utils.Slog;

import android.os.Parcel;
import top.niunaijun.blackbox.core.system.accounts.BAccountManagerService;
import top.niunaijun.blackbox.core.system.am.BActivityManagerService;
import top.niunaijun.blackbox.fake.device.DeviceSpoofManager;
import android.os.RemoteException;

import androidx.core.util.AtomicFile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.env.UserDataFiles;
import top.niunaijun.blackbox.core.system.ISystemService;
import top.niunaijun.blackbox.core.system.location.BLocationManagerService;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.core.system.xposed.BXposedManagerService;
import top.niunaijun.blackbox.utils.CloseUtils;
import top.niunaijun.blackbox.utils.BzFileUtils;


public class BUserManagerService extends IBUserManagerService.Stub implements ISystemService {
    private static BUserManagerService sService = new BUserManagerService();
    public final HashMap<Integer, BUserInfo> mUsers = new HashMap<>();
    public final Object mUserLock = new Object();
    // Persisted after the user list so ids cannot reuse an identity after clock rollback/restart.
    private long mLastCreateTime;
    private volatile IllegalStateException mUserLoadError;

    private void ensureUserRegistryReadable() {
        IllegalStateException failure = mUserLoadError;
        if (failure != null) throw failure;
    }

    public static BUserManagerService get() {
        return sService;
    }

    @Override
    public void systemReady() {
        scanUserL();
    }

    @Override
    public BUserInfo getUserInfo(int userId) {
        ensureUserRegistryReadable();
        synchronized (mUsers) {
            return snapshot(mUsers.get(userId));
        }
    }

    private static BUserInfo snapshot(BUserInfo user) {
        if (user == null) return null;
        BUserInfo copy = new BUserInfo();
        copy.id = user.id;
        copy.status = user.status;
        copy.name = user.name;
        copy.createTime = user.createTime;
        return copy;
    }

    @Override
    public boolean exists(int userId) {
        ensureUserRegistryReadable();
        synchronized (mUsers) {
            return mUsers.get(userId) != null;
        }
    }

    @Override
    public BUserInfo createUser(int userId) throws RemoteException {
        ensureUserRegistryReadable();
        synchronized (BPackageManagerService.get().getLifecycleLock()) {
            synchronized (mUserLock) {
                if (exists(userId)) return getUserInfo(userId);
                return createUserLocked(userId);
            }
        }
    }

    @Override
    public List<BUserInfo> getUsers() {
        ensureUserRegistryReadable();
        synchronized (mUsers) {
            ArrayList<BUserInfo> bUsers = new ArrayList<>();
            for (BUserInfo value : mUsers.values()) {
                if (value.id >= 0) {
                    bUsers.add(snapshot(value));
                }
            }
            return bUsers;
        }
    }

    public List<BUserInfo> getAllUsers() {
        ensureUserRegistryReadable();
        synchronized (mUsers) {
            ArrayList<BUserInfo> users = new ArrayList<>();
            for (BUserInfo user : mUsers.values()) users.add(snapshot(user));
            return users;
        }
    }

    @Override
    public void deleteUser(int userId) throws RemoteException {
        ensureUserRegistryReadable();
        synchronized (BPackageManagerService.get().getLifecycleLock()) {
            BUserInfo user = getUserInfo(userId);
            if (user != null) deleteUserIfMatches(userId, user.createTime, false);
        }
    }

    @Override
    public boolean renameUser(int userId, long createTime, String name) {
        ensureUserRegistryReadable();
        String trimmed = name == null ? "" : name.trim();
        if (userId < 0 || createTime <= 0 || trimmed.isEmpty() || trimmed.length() > 32) return false;
        synchronized (mUserLock) {
            synchronized (mUsers) {
                BUserInfo user = mUsers.get(userId);
                if (user == null || user.createTime != createTime) return false;
                String old = user.name;
                user.name = trimmed;
                if (saveUserInfoLocked()) return true;
                user.name = old;
                return false;
            }
        }
    }

    @Override
    public boolean deleteUserIfMatches(int userId, long createTime, boolean onlyIfEmpty) throws RemoteException {
        ensureUserRegistryReadable();
        if (userId < 0 || createTime <= 0) return false;
        synchronized (BPackageManagerService.get().getLifecycleLock()) {
            synchronized (mUserLock) {
                BUserInfo previous = mUsers.get(userId);
                if (previous == null || previous.createTime != createTime) return false;
                if (onlyIfEmpty && BPackageManagerService.get().hasAnyInstalledPackage(userId)) {
                    return false;
                }
                BPackageManagerService.get().deleteUser(userId);
                clearEnvironment(userId);
                synchronized (mUsers) {
                    mUsers.remove(userId);
                    if (!saveUserInfoLocked()) {
                        mUsers.put(userId, previous);
                        throw new IllegalStateException("Could not persist user deletion");
                    }
                }
                return true;
            }
        }
    }

    /** A failed cleanup keeps the ID reserved; creation retries cleanup before publishing it. */
    private void clearEnvironment(int userId) {
        top.niunaijun.blackbox.core.system.BProcessManagerService.get().killUser(userId);
        top.niunaijun.blackbox.core.system.am.BJobManagerService.get().removeUser(userId);
        top.niunaijun.blackbox.core.system.notification.BNotificationManagerService.get().removeUser(userId);
        top.niunaijun.blackbox.media.BlackBoxMediaStore.removeUser(userId);
        if (!BLocationManagerService.get().removeUser(userId)) {
            throw new IllegalStateException("Could not clear user location settings");
        }
        BXposedManagerService.get().onUserDeleted(userId);
        BAccountManagerService.get().removeUser(userId);
        BActivityManagerService.get().removeUser(userId);
        DeviceSpoofManager.removeUser(userId);
        deleteChecked(BEnvironment.getUserDir(userId));
        deleteChecked(BEnvironment.getDeUserDir(userId));
        deleteChecked(BEnvironment.getExternalUserDir(userId));
    }

    private static void deleteChecked(File directory) {
        try { UserDataFiles.deleteTree(directory); }
        catch (IOException error) { throw new IllegalStateException("Could not remove " + directory, error); }
    }

    private BUserInfo createUserLocked(int userId) throws RemoteException {
        // Older builds could leave raw package flags for an absent id. Remove those
        // before publishing the replacement, not just its CE/DE/external directories.
        if (userId >= 0) BPackageManagerService.get().deleteUser(userId);
        clearEnvironment(userId);
        BUserInfo bUserInfo = new BUserInfo();
        bUserInfo.id = userId;
        bUserInfo.status = BUserStatus.ENABLE;
        bUserInfo.createTime = nextCreateTimeLocked();
        DeviceSpoofManager.initializeUser(userId, bUserInfo.createTime);
        synchronized (mUsers) {
            mUsers.put(userId, bUserInfo);
            if (!saveUserInfoLocked()) {
                mUsers.remove(userId);
                throw new IllegalStateException("Could not persist user identity");
            }
        }
        return snapshot(bUserInfo);
    }

    private long nextCreateTimeLocked() {
        if (mLastCreateTime == Long.MAX_VALUE) {
            throw new IllegalStateException("User identity timestamp exhausted");
        }
        mLastCreateTime = Math.max(Math.max(System.currentTimeMillis(), 1), mLastCreateTime + 1);
        return mLastCreateTime;
    }

    private boolean saveUserInfoLocked() {
        Parcel parcel = Parcel.obtain();
        AtomicFile atomicFile = new AtomicFile(BEnvironment.getUserInfoConf());
        FileOutputStream fileOutputStream = null;
        try {
            ArrayList<BUserInfo> bUsers = new ArrayList<>(mUsers.values());
            parcel.writeTypedList(bUsers);
            parcel.writeLong(mLastCreateTime);
            try {
                fileOutputStream = atomicFile.startWrite();
                BzFileUtils.writeParcelToOutput(parcel, fileOutputStream);
                atomicFile.finishWrite(fileOutputStream);
                return true;
            } catch (IOException e) {
                Slog.e("BUserManagerService", "Could not persist user registry", e);
                atomicFile.failWrite(fileOutputStream);
                return false;
            } finally {
                CloseUtils.close(fileOutputStream);
            }
        } finally {
            parcel.recycle();
        }
    }

    private void scanUserL() {
        synchronized (mUserLock) {
            Parcel parcel = Parcel.obtain();
            InputStream is = null;
            try {
                File userInfoConf = BEnvironment.getUserInfoConf();
                if (!userInfoConf.exists() && !new File(userInfoConf.getPath() + ".bak").exists()) {
                    return;
                }
                is = new AtomicFile(userInfoConf).openRead();
                byte[] bytes = BzFileUtils.toByteArray(is);
                if (bytes.length < Integer.BYTES) throw new IOException("Truncated user registry");
                parcel.unmarshall(bytes, 0, bytes.length);
                parcel.setDataPosition(0);

                ArrayList<BUserInfo> loadUsers = parcel.createTypedArrayList(BUserInfo.CREATOR);
                if (loadUsers == null) throw new IOException("Invalid user registry payload");
                synchronized (mUsers) {
                    mLastCreateTime = parcel.dataAvail() >= Long.BYTES ? Math.max(0, parcel.readLong()) : 0;
                    mUsers.clear();
                    for (BUserInfo loadUser : loadUsers) {
                        if (loadUser == null) continue;
                        mLastCreateTime = Math.max(mLastCreateTime, loadUser.createTime);
                        mUsers.put(loadUser.id, loadUser);
                    }
                    HashMap<Integer, Long> migrated = new HashMap<>();
                    for (BUserInfo user : mUsers.values()) {
                        if (user.createTime <= 0) {
                            migrated.put(user.id, user.createTime);
                            user.createTime = nextCreateTimeLocked();
                        }
                    }
                    // Legacy profiles get an identity once, not a fresh timestamp every launch.
                    // If storage rejects the migration, leave them unbound (fail-closed).
                    if (!migrated.isEmpty() && !saveUserInfoLocked()) {
                        for (Integer id : migrated.keySet()) mUsers.get(id).createTime = migrated.get(id);
                    }
                }
                mUserLoadError = null;
            } catch (Exception e) {
                // Never advertise a failed load as "no users": an absent-id install
                // would otherwise erase the old profile's still-existing package/data state.
                mUserLoadError = new IllegalStateException("User registry could not be read", e);
                Slog.e("BUserManagerService", "Could not load user registry", e);
            } finally {
                parcel.recycle();
                CloseUtils.close(is);
            }
        }
    }
}
