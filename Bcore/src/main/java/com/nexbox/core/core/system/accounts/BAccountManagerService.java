package com.nexbox.core.core.system.accounts;

import android.accounts.AbstractAccountAuthenticator;
import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AuthenticatorDescription;
import android.accounts.IAccountAuthenticator;
import android.accounts.IAccountAuthenticatorResponse;
import android.accounts.IAccountManagerResponse;
import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.PackageInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.content.res.XmlResourceParser;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.RemoteException;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.Log;
import android.util.Xml;

import androidx.annotation.NonNull;
import androidx.core.util.AtomicFile;
import androidx.core.util.Preconditions;

import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import black.com.android.internal.BRRstyleable;
import black.com.android.internal.RstyleableStatic;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.env.BEnvironment;
import com.nexbox.core.core.env.MetadataParcel;
import com.nexbox.core.core.system.BProcessManagerService;
import com.nexbox.core.core.system.ISystemService;
import com.nexbox.core.core.system.ProcessRecord;
import com.nexbox.core.core.system.pm.BPackageManagerService;
import com.nexbox.core.core.system.pm.PackageMonitor;
import com.nexbox.core.core.system.user.BUserInfo;
import com.nexbox.core.core.system.user.BUserManagerService;
import com.nexbox.core.utils.BzArrayUtils;
import com.nexbox.core.utils.CloseUtils;
import com.nexbox.core.utils.BzFileUtils;
import com.nexbox.core.utils.Slog;
import com.nexbox.core.utils.compat.AccountManagerCompat;


@SuppressLint("InlinedApi")
public class BAccountManagerService extends IBAccountManagerService.Stub implements ISystemService , PackageMonitor {
    private static final String TAG = "AccountManagerService";
    private static final String GOOGLE_ACCOUNT_TYPE = "com.google";
    private final Object mAccountsLock = BUserAccounts.REGISTRY_LOCK;
    private final ThreadLocal<Session> mAccountCallback = new ThreadLocal<>();
    private final ThreadLocal<ProcessRecord> mResumedCaller = new ThreadLocal<>();
    private final Map<IBinder, AccountInteraction> mAccountInteractions = new HashMap<>();

    private static BAccountManagerService sService = new BAccountManagerService();

    private static final Account[] EMPTY_ACCOUNT_ARRAY = new Account[]{};

    
    private static final long AUTHENTICATOR_TIMEOUT_MS = 60_000L;
    private static final long INTERACTIVE_TIMEOUT_MS = 10 * 60_000L;

    private final BPackageManagerService mPms;
    private final Map<Integer, BUserAccounts> mUserAccountsMap = new HashMap<>();
    private volatile IllegalStateException mAccountsLoadError;
    private final Map<Integer, AuthenticatorCache> mAuthenticatorCaches = new HashMap<>();
    private long mAuthenticatorRevision;

    private final LinkedList<TokenCache> mTokenCaches = new LinkedList<>();
    private final LinkedHashMap<String, Session> mSessions = new LinkedHashMap<String, Session>();
    private final AccountSessionStore mPendingAccountSessions = new AccountSessionStore();
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private final Context mContext;

    public static BAccountManagerService get() {
        return sService;
    }

    public BAccountManagerService() {
        mContext = NexBoxCore.getContext();
        mPms = BPackageManagerService.get();
    }

    @Override
    public void systemReady() {
        loadAccounts();
        loadAuthenticatorCache(null);
        if (mAccountsLoadError != null) throw mAccountsLoadError;
        migrateLegacyAccountBindings();
        mPms.addPackageMonitor(this);
    }

    @Override
    public void onPackageUninstalled(String packageName, boolean isRemove, int userId) {
        packageAccountStateChanged(packageName, userId, true);
    }

    @Override
    public void onPackageInstalled(String packageName, int userId) {
        packageAccountStateChanged(packageName, userId, false);
    }


    private void packageAccountStateChanged(String packageName, int userId, boolean removed) {
        Set<String> ownerTypes = new HashSet<>();
        synchronized (mAuthenticatorCaches) {
            AuthenticatorCache cache = mAuthenticatorCaches.get(userId);
            if (cache != null) cache.authenticators.forEach((type, info) -> {
                if (packageName.equals(info.serviceInfo.packageName)) ownerTypes.add(type);
            });
        }
        loadAuthenticatorCache(packageName);
        String signer = removed ? null : accountSigner(packageName, userId);
        synchronized (mAccountsLock) {
            BUserAccounts accounts = mUserAccountsMap.get(userId);
            if (accounts != null) {
                List<BAccount> original = new ArrayList<>(accounts.accounts);
                Map<BAccount, Map<String, String>> metadata = new HashMap<>();
                Map<BAccount, Map<String, Integer>> visibility = new HashMap<>();
                for (BAccount account : original) {
                    metadata.put(account, new HashMap<>(account.accountUserData));
                    visibility.put(account, new HashMap<>(account.visibility));
                    String owner = account.accountUserData.get(AccountCredentialPolicy.OWNER_PACKAGE);
                    if (packageName.equals(owner) || (owner == null && ownerTypes.contains(account.account.type))) {
                        ownerTypes.add(account.account.type);
                        if (removed) { accounts.accounts.remove(account); continue; }
                    }
                    String grantedSigner = account.accountUserData.get(AccountCredentialPolicy.visibilityKey(packageName));
                    if (removed || !Objects.equals(signer, grantedSigner)) {
                        account.visibility.remove(packageName);
                        AccountCredentialPolicy.removePackageGrants(account.accountUserData, packageName);
                    }
                }
                boolean changed = !accounts.accounts.equals(original);
                for (BAccount account : accounts.accounts) {
                    changed |= !account.accountUserData.equals(metadata.get(account)) || !account.visibility.equals(visibility.get(account));
                }
                if (changed && !saveAllAccounts()) {
                    accounts.accounts.clear(); accounts.accounts.addAll(original);
                    for (BAccount account : original) {
                        account.accountUserData.clear(); account.accountUserData.putAll(metadata.get(account));
                        account.visibility.clear(); account.visibility.putAll(visibility.get(account));
                    }
                    throw new IllegalStateException("Could not update account state after package change");
                }
                if (changed) notifyAccountsChanged(accounts);
            }
        }
        synchronized (mTokenCaches) {
            mTokenCaches.removeIf(token -> token.userId == userId
                    && (packageName.equals(token.packageName) || ownerTypes.contains(token.account.type)));
        }
        List<Session> sessions;
        synchronized (mSessions) { sessions = new ArrayList<>(mSessions.values()); }
        for (Session session : sessions) {
            AuthenticatorInfo owner = session.mBoundAuthenticator;
            if (session.mAccounts.userId == userId && ((owner != null && packageName.equals(owner.serviceInfo.packageName))
                    || (session.mRequestor != null && packageName.equals(session.mRequestor.getPackageName())))) {
                session.mInvalidated = true;
                mHandler.post(() -> session.onError(AccountManager.ERROR_CODE_CANCELED, "Account package changed"));
            }
        }
        List<AccountInteraction> requests;
        synchronized (mAccountInteractions) { requests = new ArrayList<>(mAccountInteractions.values()); }
        for (AccountInteraction request : requests) {
            if (request.accounts.userId == userId && (packageName.equals(request.packageName)
                    || request.ownerPackages.contains(packageName))) {
                request.invalidated = true;
                mHandler.post(() -> request.abort("Account package changed"));
            }
        }
    }

    private void migrateLegacyAccountBindings() {
        synchronized (mAccountsLock) {
            Map<BAccount, Map<String, String>> previous = new HashMap<>();
            for (BUserAccounts accounts : mUserAccountsMap.values()) {
                BUserInfo user = BUserManagerService.get().getUserInfo(accounts.userId);
                if (user == null) continue;
                accounts.userGeneration = user.createTime;
                Map<String, AuthenticatorInfo> authenticators = getAuthenticators(accounts.userId);
                for (BAccount account : accounts.accounts) {
                    previous.put(account, new HashMap<>(account.accountUserData));
                    if (!account.accountUserData.containsKey(AccountCredentialPolicy.OWNER_PACKAGE)) {
                        AuthenticatorInfo owner = authenticators.get(account.account.type);
                        account.accountUserData.put(AccountCredentialPolicy.OWNER_PACKAGE,
                                owner == null ? "" : owner.serviceInfo.packageName);
                        account.accountUserData.put(AccountCredentialPolicy.OWNER_SIGNER,
                                owner == null ? "" : accountSigner(owner.serviceInfo.packageName, accounts.userId));
                    }
                    for (String packageName : account.visibility.keySet()) {
                        if (AccountManager.PACKAGE_NAME_KEY_LEGACY_VISIBLE.equals(packageName)
                                || AccountManager.PACKAGE_NAME_KEY_LEGACY_NOT_VISIBLE.equals(packageName)) continue;
                        String key = AccountCredentialPolicy.visibilityKey(packageName);
                        if (account.accountUserData.containsKey(key)) continue;
                        PackageInfo app = mPms.getPackageInfo(packageName, 0, accounts.userId);
                        account.accountUserData.put(key, app == null ? "" : accountSigner(packageName, accounts.userId));
                    }
                }
            }
            boolean changed = false;
            for (Map.Entry<BAccount, Map<String, String>> entry : previous.entrySet()) {
                changed |= !entry.getKey().accountUserData.equals(entry.getValue());
            }
            if (changed && !saveAllAccounts()) {
                previous.forEach((account, values) -> { account.accountUserData.clear(); account.accountUserData.putAll(values); });
                mAccountsLoadError = new IllegalStateException("Account ownership migration could not be saved");
                throw mAccountsLoadError;
            }
        }
    }

    public void removeUser(int userId) {
        cancelAccountInteractions(userId, false);
        mPendingAccountSessions.removeUser(userId);
        synchronized (mAuthenticatorCaches) {
            mAuthenticatorRevision++;
            mAuthenticatorCaches.remove(userId);
        }
        List<Session> sessions;
        synchronized (mSessions) {
            sessions = new ArrayList<>(mSessions.values());
        }
        for (Session session : sessions) {
            if (session.mAccounts.userId == userId) session.close();
        }
        synchronized (mTokenCaches) { mTokenCaches.removeIf(token -> token.userId == userId); }
        synchronized (mAccountsLock) {
            BUserAccounts previous = mUserAccountsMap.remove(userId);
            if (!saveAllAccounts()) {
                if (previous != null) mUserAccountsMap.put(userId, previous);
                throw new IllegalStateException("Could not clear user accounts");
            }
        }
    }

    @Override
    public boolean isAccountServiceProcess(int pid, int uid) {
        return Binder.getCallingUid() == android.os.Process.myUid()
                && pid == android.os.Process.myPid() && uid == android.os.Process.myUid();
    }

    public boolean beginGoogleAccountReset(int userId, long generation) {
        requirePackageLifecycleLock();
        boolean started = false;
        try {
            List<Session> sessions = new ArrayList<>();
            synchronized (mAccountsLock) {
                BUserInfo user = BUserManagerService.get().getUserInfo(userId);
                if (userId < 0 || generation <= 0 || user == null
                        || user.createTime != generation) return false;
                BUserAccounts accounts = getOrCreateUserAccounts(userId);
                if (accounts.googleResetInProgress) return false;
                if (accounts.googleResetEpoch == Long.MAX_VALUE) {
                    throw new IllegalStateException("Account reset generation exhausted");
                }
                accounts.googleResetEpoch++;
                accounts.googleResetInProgress = true;
                started = true;
                synchronized (mSessions) {
                    for (Session session : mSessions.values()) {
                        if (session.mAccounts == accounts
                                && GOOGLE_ACCOUNT_TYPE.equals(session.mAccountType)) {
                            sessions.add(session);
                        }
                    }
                }
            }
            for (Session session : sessions) {
                session.cancelForReset();
            }
            mPendingAccountSessions.removeGoogleAccounts(userId);
            cancelAccountInteractions(userId, true);
            Slog.i(TAG, "Google account reset started: user=" + userId
                    + ", generation=" + generation + ", sessions=" + sessions.size());
            return true;
        } catch (RuntimeException | Error failure) {
            if (started) endGoogleAccountReset(userId, generation);
            throw failure;
        }
    }

    public boolean clearGoogleAccountsForReset(int userId, long generation) {
        requirePackageLifecycleLock();
        BUserAccounts accounts;
        int removed;
        synchronized (mAccountsLock) {
            if (mAccountsLoadError != null) throw mAccountsLoadError;
            BUserInfo user = BUserManagerService.get().getUserInfo(userId);
            accounts = mUserAccountsMap.get(userId);
            if (user == null || generation <= 0 || user.createTime != generation
                    || accounts == null || accounts.userGeneration != generation
                    || !accounts.googleResetInProgress) return false;
            List<BAccount> previous = new ArrayList<>(accounts.accounts);
            accounts.accounts.removeIf(entry -> GOOGLE_ACCOUNT_TYPE.equals(entry.account.type));
            removed = previous.size() - accounts.accounts.size();
            if (!saveAllAccounts()) {
                accounts.accounts.clear();
                accounts.accounts.addAll(previous);
                return false;
            }
            synchronized (mTokenCaches) {
                mTokenCaches.removeIf(token -> token.userId == userId
                        && GOOGLE_ACCOUNT_TYPE.equals(token.account.type));
            }
        }
        if (removed > 0) notifyAccountsChanged(accounts);
        Slog.i(TAG, "Google account reset persisted: user=" + userId
                + ", generation=" + generation + ", accounts=" + removed);
        return true;
    }

    public void endGoogleAccountReset(int userId, long generation) {
        synchronized (mAccountsLock) {
            BUserAccounts accounts = mUserAccountsMap.get(userId);
            if (accounts != null && accounts.userGeneration == generation) {
                accounts.googleResetInProgress = false;
            }
        }
    }

    public boolean hasGoogleAccountsForUser(int userId, long generation) {
        synchronized (mAccountsLock) {
            if (mAccountsLoadError != null) throw mAccountsLoadError;
            BUserInfo user = BUserManagerService.get().getUserInfo(userId);
            if (userId < 0 || generation <= 0 || user == null
                    || user.createTime != generation) return false;
            BUserAccounts accounts = mUserAccountsMap.get(userId);
            if (accounts == null) return false;
            if (accounts.userGeneration != 0 && accounts.userGeneration != generation) {
                throw new IllegalStateException("Account registry belongs to a different user generation");
            }
            for (BAccount account : accounts.accounts) {
                if (GOOGLE_ACCOUNT_TYPE.equals(account.account.type)) return true;
            }
            return false;
        }
    }

    private void requirePackageLifecycleLock() {
        if (!Thread.holdsLock(mPms.getLifecycleLock())) {
            throw new IllegalStateException("Account reset requires the package lifecycle lock");
        }
    }

    private void notifyAccountsChanged(BUserAccounts accounts) {
        BUserInfo user = BUserManagerService.get().getUserInfo(accounts.userId);
        synchronized (mAccountsLock) {
            if (user == null || mUserAccountsMap.get(accounts.userId) != accounts) return;
        }
        mHandler.post(() -> {
            try {
                com.nexbox.core.core.system.am.BActivityManagerService.get().sendSystemBroadcast(
                        new Intent(AccountManager.LOGIN_ACCOUNTS_CHANGED_ACTION), accounts.userId, user.createTime);
            } catch (RuntimeException failure) {
                Slog.w(TAG, "Could not deliver virtual account update event", failure);
            }
        });
    }

    private ProcessRecord accountCaller(int userId) {
        ProcessRecord resumed = mResumedCaller.get();
        if (resumed != null) {
            BUserInfo user = BUserManagerService.get().getUserInfo(userId);
            if (resumed.userId != userId || user == null || resumed.userGeneration != user.createTime
                    || BProcessManagerService.get().findProcessByPid(resumed.pid) != resumed
                    || resumed.bActivityThread == null || !resumed.bActivityThread.asBinder().isBinderAlive()) {
                throw new SecurityException("Account request caller is no longer current");
            }
            return resumed;
        }
        int pid = Binder.getCallingPid();
        if (pid == android.os.Process.myPid() && Binder.getCallingUid() == android.os.Process.myUid()) return null;
        ProcessRecord caller = BProcessManagerService.get().findProcessByPid(pid);
        BUserInfo user = BUserManagerService.get().getUserInfo(userId);
        if (Binder.getCallingUid() != android.os.Process.myUid() || caller == null || caller.info == null
                || caller.userId != userId || user == null || caller.userGeneration != user.createTime
                || caller.bActivityThread == null || !caller.bActivityThread.asBinder().isBinderAlive()) {
            throw new SecurityException("Account caller does not belong to the current profile");
        }
        return caller;
    }

    private boolean sameAccountSigner(String first, String second, int userId) {
        if (TextUtils.isEmpty(first) || TextUtils.isEmpty(second)) return false;
        PackageInfo a = mPms.getPackageInfo(first, PackageManager.GET_SIGNATURES, userId);
        PackageInfo b = mPms.getPackageInfo(second, PackageManager.GET_SIGNATURES, userId);
        return a != null && b != null && a.signatures != null && a.signatures.length > 0
                && b.signatures != null && Arrays.equals(a.signatures, b.signatures);
    }

    private String accountSigner(String packageName, int userId) {
        PackageInfo info = mPms.getPackageInfo(packageName, PackageManager.GET_SIGNATURES, userId);
        if (info == null || info.signatures == null || info.signatures.length == 0) {
            throw new SecurityException("Account package has no verified signer");
        }
        try {
            List<String> signers = new ArrayList<>();
            for (android.content.pm.Signature signature : info.signatures) {
                byte[] hash = MessageDigest.getInstance("SHA-256").digest(signature.toByteArray());
                StringBuilder text = new StringBuilder(hash.length * 2);
                for (byte value : hash) text.append(String.format(java.util.Locale.ROOT, "%02x", value & 0xff));
                signers.add(text.toString());
            }
            Collections.sort(signers);
            return TextUtils.join(":", signers);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is unavailable", unavailable);
        }
    }


    private boolean ownsAccountType(String accountType, String packageName, int userId) {
        AuthenticatorInfo owner = getAuthenticators(userId).get(accountType);
        return owner != null && sameAccountSigner(packageName, owner.serviceInfo.packageName, userId);
    }

    private void enforceAuthenticatorOwner(String accountType, int userId) {
        ProcessRecord caller = accountCaller(userId);
        if (caller != null && !ownsAccountType(accountType, caller.getPackageName(), userId)) {
            throw new SecurityException("Only this profile's authenticator may access account credentials");
        }
    }

    private String queryPackage(String requested, String accountType, int userId) {
        ProcessRecord caller = accountCaller(userId);
        if (caller == null) return requested == null ? NexBoxCore.getHostPkg() : requested;
        if (requested == null || requested.equals(caller.getPackageName())) return caller.getPackageName();
        PackageInfo target = mPms.getPackageInfo(requested, 0, userId);
        if (target != null && target.applicationInfo != null && (target.applicationInfo.uid == caller.buid
                || (accountType != null && ownsAccountType(accountType, caller.getPackageName(), userId)))) return requested;
        throw new SecurityException("Account query package does not belong to its caller");
    }

    private BAccount requireStoredAccount(BUserAccounts accounts, Account account) {
        requireAccountStateAvailableLocked(accounts);
        BAccount stored = accounts.getAccount(account);
        if (stored == null) throw new IllegalArgumentException("Account is not registered in this profile");
        AuthenticatorInfo owner = getAuthenticators(accounts.userId).get(account.type);
        if (owner == null) throw new IllegalStateException("Account authenticator is not installed");
        String signer = accountSigner(owner.serviceInfo.packageName, accounts.userId);
        String savedPackage = stored.accountUserData.get(AccountCredentialPolicy.OWNER_PACKAGE);
        String savedSigner = stored.accountUserData.get(AccountCredentialPolicy.OWNER_SIGNER);
        if (savedPackage == null && savedSigner == null) {
            // Migrate legacy records against their currently installed authenticator without changing Parcel format.
            stored.accountUserData.put(AccountCredentialPolicy.OWNER_PACKAGE, owner.serviceInfo.packageName);
            stored.accountUserData.put(AccountCredentialPolicy.OWNER_SIGNER, signer);
            if (!saveAllAccounts()) {
                stored.accountUserData.remove(AccountCredentialPolicy.OWNER_PACKAGE);
                stored.accountUserData.remove(AccountCredentialPolicy.OWNER_SIGNER);
                throw new IllegalStateException("Cannot persist account ownership");
            }
        } else if (!owner.serviceInfo.packageName.equals(savedPackage) || !signer.equals(savedSigner)) {
            throw new SecurityException("Account authenticator identity changed");
        }
        return stored;
    }

    private void clearCachedTokens(int userId, Account account) {
        synchronized (mTokenCaches) {
            mTokenCaches.removeIf(token -> token.userId == userId && (account == null || token.account.equals(account)));
        }
    }

    private static boolean visibleAccount(int visibility) {
        return visibility == AccountManager.VISIBILITY_VISIBLE || visibility == AccountManager.VISIBILITY_USER_MANAGED_VISIBLE;
    }

    private boolean requireVisibleAccount(IAccountManagerResponse response, BUserAccounts accounts, Account account)
            throws RemoteException {
        String caller = queryPackage(null, account.type, accounts.userId);
        synchronized (accounts.lock) {
            requireStoredAccount(accounts, account);
            if (visibleAccount(resolveAccountVisibility(account, caller, accounts))) return true;
        }
        response.onError(AccountManagerCompat.ERROR_CODE_USER_RESTRICTED, "Account is not visible to this application");
        return false;
    }


    private interface AccountAction<T> { T run() throws RemoteException; }

    private <T> T resumeAccountCaller(ProcessRecord caller, AccountAction<T> action) throws RemoteException {
        if (caller == null) throw new SecurityException("A virtual account request is required");
        ProcessRecord previous = mResumedCaller.get();
        Session previousCallback = mAccountCallback.get();
        mResumedCaller.set(caller);
        mAccountCallback.remove();
        try {
            accountCaller(caller.userId);
            return action.run();
        } finally {
            if (previous == null) mResumedCaller.remove(); else mResumedCaller.set(previous);
            if (previousCallback == null) mAccountCallback.remove(); else mAccountCallback.set(previousCallback);
        }
    }

    private boolean hasTokenGrant(BUserAccounts accounts, BAccount account, String packageName, String tokenType) {
        return ownsAccountType(account.account.type, packageName, accounts.userId)
                || accountSigner(packageName, accounts.userId).equals(account.accountUserData.get(
                        AccountCredentialPolicy.grantKey(packageName, tokenType)));
    }

    private void grantAccountAccess(BUserAccounts accounts, Account account, String packageName, String tokenType,
                                    boolean allow, boolean exposeAccount) {
        grantAccountAccess(accounts, account, Collections.singletonList(packageName), tokenType, allow, exposeAccount);
    }

    private void grantAccountAccess(BUserAccounts accounts, Account account, List<String> packageNames, String tokenType,
                                    boolean allow, boolean exposeAccount) {
        Map<String, String> signers = new LinkedHashMap<>();
        for (String name : packageNames) signers.put(name, accountSigner(name, accounts.userId));
        synchronized (accounts.lock) {
            BAccount stored = requireStoredAccount(accounts, account);
            Map<String, String> metadata = new HashMap<>(stored.accountUserData);
            Map<String, Integer> visibility = new HashMap<>(stored.visibility);
            for (Map.Entry<String, String> entry : signers.entrySet()) {
                String name = entry.getKey();
                if (exposeAccount && allow) {
                    stored.visibility.put(name, AccountManager.VISIBILITY_USER_MANAGED_VISIBLE);
                    stored.accountUserData.put(AccountCredentialPolicy.visibilityKey(name), entry.getValue());
                }
                if (tokenType != null) {
                    String key = AccountCredentialPolicy.grantKey(name, tokenType);
                    if (allow) stored.accountUserData.put(key, entry.getValue()); else stored.accountUserData.remove(key);
                }
            }
            if (!saveAllAccounts()) {
                stored.accountUserData.clear(); stored.accountUserData.putAll(metadata);
                stored.visibility.clear(); stored.visibility.putAll(visibility);
                throw new IllegalStateException("Could not save account permission");
            }
            if (!allow) clearCachedTokens(accounts.userId, account);
        }
        notifyAccountsChanged(accounts);
    }

    private AccountInteraction interaction(IBinder capability) {
        com.nexbox.core.core.system.xposed.XposedCallerGuard.enforceHostManager();
        synchronized (mAccountInteractions) {
            AccountInteraction interaction = mAccountInteractions.get(capability);
            if (interaction == null) throw new IllegalArgumentException("Account request expired");
            return interaction;
        }
    }

    @Override
    public Bundle getAccountInteraction(IBinder capability, IBinder uiLifetime) throws RemoteException {
        AccountInteraction interaction = interaction(capability);
        interaction.attachUi(uiLifetime);
        return resumeAccountCaller(interaction.caller, interaction::state);
    }

    @Override
    public Bundle completeAccountInteraction(IBinder capability, int choice) throws RemoteException {
        AccountInteraction interaction = interaction(capability);
        return resumeAccountCaller(interaction.caller, () -> interaction.choose(choice));
    }

    @Override
    public void cancelAccountInteraction(IBinder capability) {
        interaction(capability).abort("Account request canceled");
    }

    private void cancelAccountInteractions(int userId, boolean googleOnly) {
        List<AccountInteraction> pending;
        synchronized (mAccountInteractions) { pending = new ArrayList<>(mAccountInteractions.values()); }
        for (AccountInteraction request : pending) {
            if (request.accounts.userId == userId && (!googleOnly || request.hasGoogleAccount())) {
                request.abort("Account environment changed");
            }
        }
    }

    private final class AccountInteraction extends Binder {
        final BUserAccounts accounts;
        final ProcessRecord caller;
        final String packageName;
        final String signer;
        final long generation;
        final long resetEpoch;
        final Account[] candidates;
        final BAccount[] records;
        final Set<String> ownerPackages = new HashSet<>();
        private volatile boolean invalidated;
        final String tokenType;
        final IAccountManagerResponse response;
        final AccountAction<Void> granted;
        final long expiresAt = SystemClock.elapsedRealtime() + INTERACTIVE_TIMEOUT_MS;
        final Runnable timeout = () -> abort("Account request expired");
        final IBinder.DeathRecipient death = () -> abort("Account request caller died");
        private boolean closed;
        private boolean linked;
        private IBinder uiLifetime;
        private final IBinder.DeathRecipient uiDeath = () -> abort("Account window closed");

        AccountInteraction(BUserAccounts accounts, ProcessRecord caller, String packageName, Account[] candidates,
                           String tokenType, IAccountManagerResponse response, AccountAction<Void> granted) throws RemoteException {
            this.accounts = accounts;
            this.caller = Objects.requireNonNull(caller, "virtual caller required");
            this.packageName = packageName;
            this.signer = accountSigner(packageName, accounts.userId);
            this.generation = accounts.userGeneration;
            this.resetEpoch = accounts.googleResetEpoch;
            this.candidates = candidates.clone();
            this.records = new BAccount[candidates.length];
            this.tokenType = tokenType;
            this.response = response;
            this.granted = granted;
            synchronized (accounts.lock) {
                for (int i = 0; i < candidates.length; i++) {
                    records[i] = requireStoredAccount(accounts, candidates[i]);
                    ownerPackages.add(records[i].accountUserData.get(AccountCredentialPolicy.OWNER_PACKAGE));
                }
            }
            synchronized (mAccountInteractions) {
                if (mAccountInteractions.size() >= 32) throw new IllegalStateException("Too many account requests");
                mAccountInteractions.put(this, this);
            }
            try {
                response.asBinder().linkToDeath(death, 0);
                synchronized (this) {
                    if (closed) response.asBinder().unlinkToDeath(death, 0); else linked = true;
                }
                mHandler.postDelayed(timeout, INTERACTIVE_TIMEOUT_MS);
            } catch (RemoteException failure) {
                close();
                throw failure;
            }
        }

        boolean hasGoogleAccount() {
            for (Account account : candidates) if (GOOGLE_ACCOUNT_TYPE.equals(account.type)) return true;
            return false;
        }

        synchronized void attachUi(IBinder token) throws RemoteException {
            if (closed || token == null) throw new IllegalArgumentException("Account window is unavailable");
            if (uiLifetime == token) return;
            token.linkToDeath(uiDeath, 0);
            if (uiLifetime != null) uiLifetime.unlinkToDeath(uiDeath, 0);
            uiLifetime = token;
        }

        private void validate() {
            if (closed || invalidated || SystemClock.elapsedRealtime() >= expiresAt || accounts.userGeneration != generation
                    || (hasGoogleAccount() && accounts.googleResetEpoch != resetEpoch)
                    || !signer.equals(accountSigner(packageName, accounts.userId))) {
                throw new IllegalStateException("Account request is no longer current");
            }
            requireAccountStateAvailableLocked(accounts);
            for (int i = 0; i < candidates.length; i++) {
                if (accounts.getAccount(candidates[i]) != records[i]
                        || resolveAccountVisibility(candidates[i], packageName, accounts) == AccountManager.VISIBILITY_NOT_VISIBLE) {
                    throw new IllegalStateException("Account choices changed");
                }
                requireStoredAccount(accounts, candidates[i]);
            }
        }

        synchronized Bundle state() {
            synchronized (accounts.lock) {
                validate();
                Bundle state = new Bundle();
                String[] names = new String[candidates.length];
                for (int i = 0; i < names.length; i++) names[i] = candidates[i].name;
                state.putStringArray(AccountInteractionContract.ACCOUNT_NAMES, names);
                state.putString(AccountInteractionContract.CALLER_PACKAGE, packageName);
                state.putBoolean(AccountInteractionContract.GRANT_TOKEN, tokenType != null);
                return state;
            }
        }

        Bundle choose(int index) throws RemoteException {
            Bundle result = new Bundle();
            synchronized (this) {
                synchronized (accounts.lock) {
                    validate();
                    if (index < 0 || index >= candidates.length) throw new IllegalArgumentException("Invalid account choice");
                    grantAccountAccess(accounts, candidates[index], packageName, tokenType, true, true);
                    result.putString(AccountManager.KEY_ACCOUNT_NAME, candidates[index].name);
                    result.putString(AccountManager.KEY_ACCOUNT_TYPE, candidates[index].type);
                    close();
                }
            }
            try {
                if (granted != null) granted.run(); else response.onResult(result);
            } catch (RemoteException | RuntimeException failure) {
                try { response.onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION, "Account request could not continue"); }
                catch (RemoteException ignored) { }
                throw failure;
            }
            return result;
        }

        private synchronized void close() {
            if (closed) return;
            closed = true;
            synchronized (mAccountInteractions) { mAccountInteractions.remove(this); }
            mHandler.removeCallbacks(timeout);
            if (linked) response.asBinder().unlinkToDeath(death, 0);
            linked = false;
            if (uiLifetime != null) uiLifetime.unlinkToDeath(uiDeath, 0);
            uiLifetime = null;
        }

        void abort(String message) {
            synchronized (this) { if (closed) return; close(); }
            mHandler.post(() -> {
                try { response.onError(AccountManager.ERROR_CODE_CANCELED, message); }
                catch (RemoteException ignored) { /* The original caller may have gone away. */ }
            });
        }

        void deliver() throws RemoteException {
            Bundle result = new Bundle();
            result.putParcelable(AccountManager.KEY_INTENT, AccountInteractionContract.createIntent(this));
            try { response.onResult(result); }
            catch (RemoteException failure) { close(); throw failure; }
        }
    }

    private Bundle accountOptions(Bundle supplied, int userId) {
        ProcessRecord caller = accountCaller(userId);
        Bundle options = supplied == null ? new Bundle() : new Bundle(supplied);
        String packageName = caller == null ? NexBoxCore.getHostPkg() : caller.getPackageName();
        String requested = options.getString(AccountManager.KEY_ANDROID_PACKAGE_NAME);
        if (requested != null && !packageName.equals(requested)) {
            PackageInfo owner = mPms.getPackageInfo(requested, 0, userId);
            if (caller == null || owner == null || owner.applicationInfo == null || owner.applicationInfo.uid != caller.buid) {
                throw new SecurityException("Account request package does not belong to its caller");
            }
            packageName = requested;
        }
        options.putString(AccountManager.KEY_ANDROID_PACKAGE_NAME, packageName);
        options.putInt(AccountManager.KEY_CALLER_UID, caller == null ? NexBoxCore.getHostUid() : caller.buid);
        options.putInt(AccountManager.KEY_CALLER_PID, caller == null ? android.os.Process.myPid() : caller.pid);
        return options;
    }

    /** Must be checked inside the shared registry lock before touching account state. */
    private void requireAccountStateAvailableLocked(BUserAccounts accounts) {
        BUserInfo user = BUserManagerService.get().getUserInfo(accounts.userId);
        if (mAccountsLoadError != null) throw mAccountsLoadError;
        if (user == null || user.createTime != accounts.userGeneration
                || mUserAccountsMap.get(accounts.userId) != accounts
                || accounts.googleResetInProgress) {
            throw new IllegalStateException("The account environment is changing");
        }
        Session callback = mAccountCallback.get();
        if (callback != null && (callback.mAccounts != accounts || !callback.isActive())) {
            throw new IllegalStateException("The account callback is no longer current");
        }
        if (callback == null) accountCaller(accounts.userId);
    }

    private void loadAccounts() {
        Parcel parcel = Parcel.obtain();
        InputStream is = null;
        try {
            File userInfoConf = BEnvironment.getAccountsConf();
            if (!userInfoConf.exists() && !new File(userInfoConf.getPath() + ".bak").exists()) {
                return;
            }
            byte[] bytes = MetadataParcel.readBytes(userInfoConf);
            parcel.unmarshall(bytes, 0, bytes.length);
            parcel.setDataPosition(0);

            HashMap<Integer, BUserAccounts> accountsMap;
            try (MetadataParcel metadata = MetadataParcel.open(userInfoConf, parcel)) {
                accountsMap = metadata.readMap(Integer.class, BUserAccounts.class, BUserAccounts.CREATOR);
                for (Map.Entry<Integer, BUserAccounts> entry : accountsMap.entrySet()) {
                    if (entry.getKey() != entry.getValue().userId) {
                        throw new IOException("Account registry user identity mismatch");
                    }
                }
                metadata.finish(userInfoConf, bytes);
            }
            synchronized (mAccountsLock) {
                mUserAccountsMap.clear();
                mUserAccountsMap.putAll(accountsMap);
            }
            mAccountsLoadError = null;
        } catch (Exception e) {
            mAccountsLoadError = new IllegalStateException("Account registry needs recovery", e);
            Slog.e("BAccountManagerService", "Container operation failed", e);
        } finally {
            parcel.recycle();
            CloseUtils.close(is);
        }
    }

    private boolean saveAllAccounts() {
        synchronized (mAccountsLock) {
            if (mAccountsLoadError != null) return false;
            Parcel parcel = Parcel.obtain();
            AtomicFile atomicFile = new AtomicFile(BEnvironment.getAccountsConf());
            FileOutputStream fileOutputStream = null;
            try {
                parcel.writeMap(mUserAccountsMap);
                try {
                    fileOutputStream = atomicFile.startWrite();
                    BzFileUtils.writeParcelToOutput(parcel, fileOutputStream);
                    atomicFile.finishWrite(fileOutputStream);
                    return true;
                } catch (IOException e) {
                    Slog.e("BAccountManagerService", "Container operation failed", e);
                    atomicFile.failWrite(fileOutputStream);
                    return false;
                } finally {
                    CloseUtils.close(fileOutputStream);
                }
            } finally {
                parcel.recycle();
            }
        }
    }

    @Override
    public String getPassword(Account account, int userId) {
        Objects.requireNonNull(account, "account cannot be null");
        enforceAuthenticatorOwner(account.type, userId);
        BUserAccounts accounts = getUserAccounts(userId);
        synchronized (accounts.lock) { return requireStoredAccount(accounts, account).password; }
    }

    @Override
    public String getUserData(Account account, String key, int userId) {
        Objects.requireNonNull(account, "account cannot be null");
        Objects.requireNonNull(key, "key cannot be null");
        enforceAuthenticatorOwner(account.type, userId);
        if (AccountCredentialPolicy.isInternal(key)) return null;
        BUserAccounts accounts = getUserAccounts(userId);
        synchronized (accounts.lock) { return requireStoredAccount(accounts, account).accountUserData.get(key); }
    }

    @Override
    public AuthenticatorDescription[] getAuthenticatorTypes(int userId) throws RemoteException {
        getUserAccounts(userId);
        List<AuthenticatorDescription> authenticatorDescriptions = new ArrayList<>();
        for (AuthenticatorInfo authenticator : getAuthenticators(userId).values()) {
            authenticatorDescriptions.add(authenticator.desc);
        }
        return authenticatorDescriptions.toArray(new AuthenticatorDescription[]{});
    }

    @Override
    public Account[] getAccountsForPackage(String packageName, int uid, int userId) {
        String target = queryPackage(packageName, null, userId);
        PackageInfo info = mPms.getPackageInfo(target, 0, userId);
        if (info == null || info.applicationInfo == null || info.applicationInfo.uid != uid) {
            throw new SecurityException("Account query UID does not match the package");
        }
        return getAccountsFromCache(getUserAccounts(userId), null, target, false);
    }

    @Override
    public Account[] getAccountsByTypeForPackage(String type, String packageName, int userId) {
        return getAccountsFromCache(getUserAccounts(userId), type, queryPackage(packageName, type, userId), false);
    }

    @Override
    public Account[] getAccountsAsUser(String accountType, int userId) {
        return getAccountsFromCache(getUserAccounts(userId), accountType, queryPackage(null, accountType, userId), false);
    }

    @Override
    public void getAccountByTypeAndFeatures(IAccountManagerResponse response, String accountType, String[] features, int userId) throws RemoteException {
        if (response == null) throw new IllegalArgumentException("response is null");
        if (accountType == null) throw new IllegalArgumentException("accountType is null");

        String opPackageName = queryPackage(null, accountType, userId);
        ProcessRecord requestor = accountCaller(userId);

        BUserAccounts userAccounts = getUserAccounts(userId);
        if (BzArrayUtils.isEmpty(features)) {
            Account[] accountsWithManagedNotVisible = getAccountsFromCache(
                    userAccounts, accountType, opPackageName,
                    true );
            handleGetAccountsResult(
                    response, accountsWithManagedNotVisible, opPackageName, userId, requestor);
            return;
        }

        IAccountManagerResponse retrieveAccountsResponse =
                new IAccountManagerResponse.Stub() {
                    @Override
                    public void onResult(Bundle value) throws RemoteException {
                        Parcelable[] parcelables = value.getParcelableArray(
                                AccountManager.KEY_ACCOUNTS);
                        Account[] accounts = new Account[parcelables.length];
                        for (int i = 0; i < parcelables.length; i++) {
                            accounts[i] = (Account) parcelables[i];
                        }
                        handleGetAccountsResult(
                                response, accounts, opPackageName, userId, requestor);
                    }

                    @Override
                    public void onError(int errorCode, String errorMessage)
                            throws RemoteException {
                        response.onError(errorCode, errorMessage);
                    }
                };
        new GetAccountsByTypeAndFeatureSession(
                userAccounts,
                retrieveAccountsResponse,
                accountType,
                features,
                userId,
                opPackageName,
                true ).bind();
    }

    @Override
    public void getAccountsByFeatures(IAccountManagerResponse response, String type, String[] features, int userId) throws RemoteException {
        if (response == null) throw new IllegalArgumentException("response is null");
        if (type == null) throw new IllegalArgumentException("accountType is null");

        String opPackageName = getCallingPackageName();
        
        BUserAccounts userAccounts = getUserAccounts(userId);
        if (features == null || features.length == 0) {
            Account[] accounts = getAccountsFromCache(userAccounts, type,
                    opPackageName, false);
            Bundle result = new Bundle();
            result.putParcelableArray(AccountManager.KEY_ACCOUNTS, accounts);
            onResult(response, result);
            return;
        }
        new GetAccountsByTypeAndFeatureSession(
                userAccounts,
                response,
                type,
                features,
                userId,
                opPackageName,
                false ).bind();
    }

    @Override
    public boolean addAccountExplicitly(Account account, String password, Bundle extras, int userId) throws RemoteException {
        return addAccountExplicitlyWithVisibility(account, password, extras, null, userId);
    }

    @Override
    public void removeAccountAsUser(IAccountManagerResponse response, Account account, boolean expectActivityLaunch, int userId) throws RemoteException {
        Preconditions.checkArgument(account != null, "account cannot be null");
        Preconditions.checkArgument(response != null, "response cannot be null");
        enforceAuthenticatorOwner(account.type, userId);
        BUserAccounts accounts = getUserAccounts(userId);
        new RemoveAccountSession(accounts, response, account, expectActivityLaunch).bind();
    }

    @Override
    public boolean removeAccountExplicitly(Account account, int userId) {
        Objects.requireNonNull(account, "account cannot be null");
        enforceAuthenticatorOwner(account.type, userId);
        return removeAccountInternal(getUserAccounts(userId), account);
    }

    @Override
    public void copyAccountToUser(IAccountManagerResponse response, Account account, int userFrom, int userTo) throws RemoteException {
        Objects.requireNonNull(response, "response cannot be null");
        // Virtual groups are independent environments, not Android managed profiles.
        response.onError(AccountManagerCompat.ERROR_CODE_USER_RESTRICTED, "Account copying between profiles is not allowed");
    }

    @Override
    public void invalidateAuthToken(String accountType, String authToken, int userId) {
        Objects.requireNonNull(accountType, "account type cannot be null");
        Objects.requireNonNull(authToken, "auth token cannot be null");
        BUserAccounts accounts = getUserAccounts(userId);
        synchronized (accounts.lock) {
            requireAccountStateAvailableLocked(accounts);
            Map<BAccount, Map<String, String>> previous = new HashMap<>();
            for (BAccount account : accounts.accounts) {
                if (!accountType.equals(account.account.type) || !account.authTokens.containsValue(authToken)) continue;
                previous.put(account, new HashMap<>(account.authTokens));
                account.authTokens.values().removeIf(authToken::equals);
            }
            if (!previous.isEmpty() && !saveAllAccounts()) {
                previous.forEach((account, values) -> { account.authTokens.clear(); account.authTokens.putAll(values); });
                throw new IllegalStateException("Could not invalidate the account token");
            }
            synchronized (mTokenCaches) {
                mTokenCaches.removeIf(token -> token.userId == userId && accountType.equals(token.account.type)
                        && authToken.equals(token.authToken));
            }
        }
    }

    @Override
    public String peekAuthToken(Account account, String authTokenType, int userId) {
        Objects.requireNonNull(account, "account cannot be null");
        Objects.requireNonNull(authTokenType, "token type cannot be null");
        enforceAuthenticatorOwner(account.type, userId);
        BUserAccounts accounts = getUserAccounts(userId);
        synchronized (accounts.lock) { return requireStoredAccount(accounts, account).authTokens.get(authTokenType); }
    }

    @Override
    public void setAuthToken(Account account, String authTokenType, String authToken, int userId) {
        Objects.requireNonNull(account, "account cannot be null");
        Objects.requireNonNull(authTokenType, "token type cannot be null");
        enforceAuthenticatorOwner(account.type, userId);
        if (!saveAuthTokenToDatabase(getUserAccounts(userId), account, authTokenType, authToken)) {
            throw new IllegalStateException("Could not save the account token");
        }
    }

    @Override
    public void setPassword(Account account, String password, int userId) {
        Objects.requireNonNull(account, "account cannot be null");
        enforceAuthenticatorOwner(account.type, userId);
        BUserAccounts accounts = getUserAccounts(userId);
        synchronized (accounts.lock) {
            BAccount stored = requireStoredAccount(accounts, account);
            if (!Objects.equals(stored.password, password) || !stored.authTokens.isEmpty()) {
                String previousPassword = stored.password;
                Map<String, String> previousTokens = new HashMap<>(stored.authTokens);
                stored.password = password;
                stored.authTokens.clear();
                if (!saveAllAccounts()) {
                    stored.password = previousPassword;
                    stored.authTokens.putAll(previousTokens);
                    throw new IllegalStateException("Could not save account credentials");
                }
            }
            // Even an identical password is an explicit cache-invalidation operation.
            clearCachedTokens(userId, account);
        }
        notifyAccountsChanged(accounts);
    }

    @Override
    public void clearPassword(Account account, int userId) throws RemoteException {
        setPassword(account, null, userId);
    }

    @Override
    public void setUserData(Account account, String key, String value, int userId) {
        Objects.requireNonNull(account, "account cannot be null");
        Objects.requireNonNull(key, "key cannot be null");
        if (AccountCredentialPolicy.isInternal(key)) throw new SecurityException("Reserved account metadata");
        enforceAuthenticatorOwner(account.type, userId);
        BUserAccounts accounts = getUserAccounts(userId);
        synchronized (accounts.lock) {
            Map<String, String> data = requireStoredAccount(accounts, account).accountUserData;
            boolean existed = data.containsKey(key);
            String previous = data.get(key);
            if (!AccountWritePolicy.changesValue(existed, previous, value)) return;
            if (value == null) data.remove(key); else data.put(key, value);
            if (!saveAllAccounts()) {
                if (existed) data.put(key, previous); else data.remove(key);
                throw new IllegalStateException("Could not save account data");
            }
        }
    }

    @Override
    public void updateAppPermission(Account account, String authTokenType, int uid, boolean value) throws RemoteException {
        Objects.requireNonNull(account, "account cannot be null");
        Objects.requireNonNull(authTokenType, "token type cannot be null");
        ProcessRecord caller = BProcessManagerService.get().findProcessByPid(Binder.getCallingPid());
        if (caller == null) throw new SecurityException("A virtual authenticator is required");
        enforceAuthenticatorOwner(account.type, caller.userId);
        String[] packages = mPms.getPackagesForUid(uid, caller.userId);
        if (packages == null || packages.length == 0) throw new IllegalArgumentException("Unknown token recipient UID");
        BUserAccounts accounts = getUserAccounts(caller.userId);
        for (String packageName : packages) {
            PackageInfo target = mPms.getPackageInfo(packageName, 0, caller.userId);
            if (target == null || target.applicationInfo == null || target.applicationInfo.uid != uid) {
                throw new SecurityException("Token recipient belongs to another profile");
            }
        }
        grantAccountAccess(accounts, account, Arrays.asList(packages), authTokenType, value, value);
    }

    @Override
    public void getAuthToken(IAccountManagerResponse response, Account account, String authTokenType, boolean notifyOnAuthFailure, boolean expectActivityLaunch, Bundle suppliedOptions, int userId) throws RemoteException {
        Preconditions.checkArgument(response != null, "response cannot be null");
        try {
            if (account == null) {
                Slog.w(TAG, "getAuthToken called with null account");
                response.onError(AccountManager.ERROR_CODE_BAD_ARGUMENTS, "account is null");
                return;
            }
            if (authTokenType == null) {
                Slog.w(TAG, "getAuthToken called with null authTokenType");
                response.onError(AccountManager.ERROR_CODE_BAD_ARGUMENTS, "authTokenType is null");
                return;
            }
        } catch (RemoteException e) {
            Slog.w(TAG, "Failed to report error back to the client." + e);
            return;
        }
        final BUserAccounts accounts = getUserAccounts(userId);
        final Bundle loginOptions = accountOptions(suppliedOptions, userId);
        AuthenticatorInfo authenticatorInfo = getAuthenticators(userId).get(account.type);

        final boolean customTokens =
                authenticatorInfo != null && authenticatorInfo.desc.customTokens;

        
        final String callerPkg = loginOptions.getString(AccountManager.KEY_ANDROID_PACKAGE_NAME);
        final ProcessRecord requestor = accountCaller(userId);
        final String requestSigner = accountSigner(callerPkg, userId);
        synchronized (accounts.lock) {
            BAccount stored = requireStoredAccount(accounts, account);
            int visibility = resolveAccountVisibility(account, callerPkg, accounts);
            if (visibility == AccountManager.VISIBILITY_NOT_VISIBLE) {
                response.onError(AccountManager.ERROR_CODE_BAD_ARGUMENTS, "Account is not available to this application");
                return;
            }
            if (!visibleAccount(visibility) || (!customTokens && !hasTokenGrant(accounts, stored, callerPkg, authTokenType))) {
                new AccountInteraction(accounts, requestor, callerPkg, new Account[]{account}, authTokenType, response,
                        () -> { getAuthToken(response, account, authTokenType, notifyOnAuthFailure,
                                expectActivityLaunch, loginOptions, userId); return null; }).deliver();
                return;
            }
        }

        
        if (notifyOnAuthFailure) {
            loginOptions.putBoolean(AccountManagerCompat.KEY_NOTIFY_ON_FAILURE, true);
        }

        
        
        if (!customTokens) {
            String authToken = readAuthTokenInternal(accounts, account, authTokenType);
            if (authToken != null) {
                Bundle result = new Bundle();
                result.putString(AccountManager.KEY_AUTHTOKEN, authToken);
                result.putString(AccountManager.KEY_ACCOUNT_NAME, account.name);
                result.putString(AccountManager.KEY_ACCOUNT_TYPE, account.type);
                onResult(response, result);
                return;
            }
        }

        if (customTokens) {
            
            String token = readCachedTokenInternal(
                    accounts,
                    account,
                    authTokenType,
                    callerPkg);
            if (token != null) {
                if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                    Slog.v(TAG, "getAuthToken: cache hit ofr custom token authenticator.");
                }
                Bundle result = new Bundle();
                result.putString(AccountManager.KEY_AUTHTOKEN, token);
                result.putString(AccountManager.KEY_ACCOUNT_NAME, account.name);
                result.putString(AccountManager.KEY_ACCOUNT_TYPE, account.type);
                onResult(response, result);
                return;
            }
        }

        new Session(
                accounts,
                response,
                account.type,
                expectActivityLaunch,
                false ,
                account.name,
                false ) {
            @Override
            protected String toDebugString(long now) {
                return super.toDebugString(now) + ", getAuthToken"
                        + ", user=" + userId
                        + ", authTokenType " + authTokenType
                        + ", notifyOnAuthFailure " + notifyOnAuthFailure;
            }

            @Override
            public void run() throws RemoteException {
                
                
                mAuthenticator.getAuthToken(this, account, authTokenType, loginOptions);
            }

            @Override
            public void onResult(Bundle result) {
                if (!isActive()) return;
                if (result == null || result.containsKey(AccountManager.KEY_INTENT)
                        || result.getInt(AccountManager.KEY_ERROR_CODE, 0) > 0) {
                    super.onResult(result);
                    return;
                }
                String token = result.getString(AccountManager.KEY_AUTHTOKEN);
                if (token != null) {
                    if (token.isEmpty() || !account.name.equals(result.getString(AccountManager.KEY_ACCOUNT_NAME))
                            || !account.type.equals(result.getString(AccountManager.KEY_ACCOUNT_TYPE))) {
                        onError(AccountManager.ERROR_CODE_INVALID_RESPONSE, "Authenticator returned a different account");
                        return;
                    }
                    synchronized (mAccounts.lock) {
                        BAccount stored = requireStoredAccount(mAccounts, account);
                        if (!requestSigner.equals(accountSigner(callerPkg, userId))
                                || !visibleAccount(resolveAccountVisibility(account, callerPkg, mAccounts))
                                || (!customTokens && !hasTokenGrant(mAccounts, stored, callerPkg, authTokenType))) {
                            onError(AccountManager.ERROR_CODE_CANCELED, "Account permission changed");
                            return;
                        }
                        if (!customTokens && !saveAuthTokenToDatabase(mAccounts, account, authTokenType, token)) {
                            onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION, "Could not save the account token");
                            return;
                        }
                        long expiry = result.getLong(AbstractAccountAuthenticator.KEY_CUSTOM_TOKEN_EXPIRY, 0L);
                        if (customTokens && expiry > System.currentTimeMillis()) {
                            saveCachedToken(mAccounts, account, callerPkg, authTokenType, token, expiry);
                        }
                    }
                }
                super.onResult(result);
            }
        }.bind();
    }

    @Override
    public void addAccount(IAccountManagerResponse response, String accountType, String authTokenType, String[] requiredFeatures, boolean expectActivityLaunch, Bundle optionsIn, int userId) throws RemoteException {
        if (response == null) throw new IllegalArgumentException("response is null");
        if (accountType == null) throw new IllegalArgumentException("accountType is null");



        final Bundle options = accountOptions(optionsIn, userId);



        BUserAccounts accounts = getUserAccounts(userId);
        new Session(accounts, response, accountType, expectActivityLaunch,
                true , null ,
                false , true ) {
            @Override
            public void run() throws RemoteException {
                mAuthenticator.addAccount(this, mAccountType, authTokenType, requiredFeatures,
                        options);
            }

            @Override
            protected String toDebugString(long now) {
                return super.toDebugString(now) + ", addAccount"
                        + ", accountType " + accountType
                        + ", requiredFeatures " + Arrays.toString(requiredFeatures);
            }
        }.bind();
    }

    @Override
    public void addAccountAsUser(IAccountManagerResponse response, String accountType, String authTokenType, String[] requiredFeatures, boolean expectActivityLaunch, Bundle options, int userId) throws RemoteException {
        addAccount(response, accountType, authTokenType, requiredFeatures, expectActivityLaunch, options, userId);
    }

    @Override
    public void startAddAccountSession(IAccountManagerResponse response, String accountType, String authTokenType,
                                       String[] features, boolean expectActivity, Bundle options, int userId) {
        Objects.requireNonNull(response, "response cannot be null");
        Objects.requireNonNull(accountType, "account type cannot be null");
        Bundle request = accountOptions(options, userId);
        BUserAccounts accounts = getUserAccounts(userId);
        String signer = accountSigner(request.getString(AccountManager.KEY_ANDROID_PACKAGE_NAME), userId);
        new StartAccountSession(accounts, response, accountType, null, expectActivity, request, signer) {
            @Override
            public void run() throws RemoteException {
                mAuthenticator.startAddAccountSession(this, accountType, authTokenType, features, request);
            }
        }.bind();
    }

    @Override
    public void startUpdateCredentialsSession(IAccountManagerResponse response, Account account, String authTokenType,
                                              boolean expectActivity, Bundle options, int userId) throws RemoteException {
        Objects.requireNonNull(response, "response cannot be null");
        Objects.requireNonNull(account, "account cannot be null");
        Bundle request = accountOptions(options, userId);
        BUserAccounts accounts = getUserAccounts(userId);
        if (!requireVisibleAccount(response, accounts, account)) return;
        String signer = accountSigner(request.getString(AccountManager.KEY_ANDROID_PACKAGE_NAME), userId);
        new StartAccountSession(accounts, response, account.type, account.name, expectActivity, request, signer) {
            @Override
            public void run() throws RemoteException {
                mAuthenticator.startUpdateCredentialsSession(this, account, authTokenType, request);
            }
        }.bind();
    }

    @Override
    public void finishSessionAsUser(IAccountManagerResponse response, Bundle sessionBundle,
                                    boolean expectActivity, Bundle appInfo, int userId) throws RemoteException {
        Objects.requireNonNull(response, "response cannot be null");
        Bundle identity = accountOptions(appInfo, userId);
        BUserAccounts accounts = getUserAccounts(userId);
        String callerPackage = identity.getString(AccountManager.KEY_ANDROID_PACKAGE_NAME);
        AccountSessionStore.Entry pending;
        try {
            synchronized (accounts.lock) {
                requireAccountStateAvailableLocked(accounts);
                pending = mPendingAccountSessions.take(sessionBundle, userId, accounts.userGeneration,
                        accounts.googleResetEpoch, callerPackage, accountSigner(callerPackage, userId));
                if (pending.targetAccount != null && accounts.getAccount(pending.targetAccount.account) != pending.targetAccount) {
                    throw new IllegalArgumentException("Account changed after the session was created");
                }
            }
            AuthenticatorInfo authenticator = getAuthenticators(userId).get(pending.accountType);
            if (authenticator == null || !pending.authenticatorPackage.equals(authenticator.serviceInfo.packageName)
                    || !pending.authenticatorSigner.equals(accountSigner(pending.authenticatorPackage, userId))) {
                throw new IllegalArgumentException("Account authenticator changed");
            }
        } catch (IllegalArgumentException | SecurityException invalidSession) {
            response.onError(AccountManager.ERROR_CODE_BAD_ARGUMENTS, "Account session is no longer valid");
            return;
        }
        Bundle request = pending.credentials.deepCopy();
        request.putString(AccountManager.KEY_ANDROID_PACKAGE_NAME, callerPackage);
        request.putInt(AccountManager.KEY_CALLER_UID, identity.getInt(AccountManager.KEY_CALLER_UID));
        request.putInt(AccountManager.KEY_CALLER_PID, identity.getInt(AccountManager.KEY_CALLER_PID));
        request.putString(AccountManager.KEY_ACCOUNT_TYPE, pending.accountType);
        new Session(accounts, response, pending.accountType, expectActivity, true, null, false, true) {
            @Override
            public void run() throws RemoteException {
                mAuthenticator.finishSession(this, pending.accountType, request);
            }
        }.bind();
    }

    @Override
    public void isCredentialsUpdateSuggested(IAccountManagerResponse response, Account account,
                                             String statusToken, int userId) throws RemoteException {
        Objects.requireNonNull(response, "response cannot be null");
        Objects.requireNonNull(account, "account cannot be null");
        BUserAccounts accounts = getUserAccounts(userId);
        if (!requireVisibleAccount(response, accounts, account)) return;
        new Session(accounts, response, account.type, false, true, account.name, false) {
            @Override
            public void run() throws RemoteException {
                mAuthenticator.isCredentialsUpdateSuggested(this, account, statusToken);
            }
        }.bind();
    }

    @Override
    public void updateCredentials(IAccountManagerResponse response, Account account, String authTokenType, boolean expectActivityLaunch, Bundle suppliedOptions, int userId) throws RemoteException {
        if (response == null) throw new IllegalArgumentException("response is null");
        if (account == null) throw new IllegalArgumentException("account is null");
        final Bundle loginOptions = accountOptions(suppliedOptions, userId);
        BUserAccounts accounts = getUserAccounts(userId);
        if (!requireVisibleAccount(response, accounts, account)) return;
        new Session(accounts, response, account.type, expectActivityLaunch,
                true , account.name,
                false , true ) {
            @Override
            public void run() throws RemoteException {
                mAuthenticator.updateCredentials(this, account, authTokenType, loginOptions);
            }
            @Override
            protected String toDebugString(long now) {
                return super.toDebugString(now) + ", updateCredentials"
                        + ", user=" + userId
                        + ", authTokenType " + authTokenType;
            }
        }.bind();
    }

    @Override
    public void editProperties(IAccountManagerResponse response, String accountType, boolean expectActivityLaunch, int userId) throws RemoteException {
        if (response == null) throw new IllegalArgumentException("response is null");
        if (accountType == null) throw new IllegalArgumentException("accountType is null");
        enforceAuthenticatorOwner(accountType, userId);

        BUserAccounts accounts = getUserAccounts(userId);
        new Session(accounts, response, accountType, expectActivityLaunch,
                true , null ,
                false ) {
            @Override
            public void run() throws RemoteException {
                mAuthenticator.editProperties(this, mAccountType);
            }
            @Override
            protected String toDebugString(long now) {
                return super.toDebugString(now) + ", editProperties"
                        + ", accountType " + accountType;
            }
        }.bind();
    }

    @Override
    public void confirmCredentialsAsUser(IAccountManagerResponse response, Account account, Bundle options, boolean expectActivityLaunch, int userId) throws RemoteException {
        Objects.requireNonNull(response, "response cannot be null");
        Objects.requireNonNull(account, "account cannot be null");
        BUserAccounts accounts = getUserAccounts(userId);
        if (!requireVisibleAccount(response, accounts, account)) return;
        Bundle request = accountOptions(options, userId);
        new Session(accounts, response, account.type, expectActivityLaunch,
                true, account.name, true, true) {
            @Override
            public void run() throws RemoteException {
                mAuthenticator.confirmCredentials(this, account, request);
            }
        }.bind();
    }

    @Override
    public boolean accountAuthenticated(Account account, int userId) {
        Objects.requireNonNull(account, "account cannot be null");
        enforceAuthenticatorOwner(account.type, userId);
        return updateLastAuthenticatedTime(getUserAccounts(userId), account);
    }

    @Override
    public void getAuthTokenLabel(IAccountManagerResponse response, String accountType, String authTokenType, int userId) throws RemoteException {
        Preconditions.checkArgument(accountType != null, "accountType cannot be null");
        Preconditions.checkArgument(authTokenType != null, "authTokenType cannot be null");



        BUserAccounts accounts = getUserAccounts(userId);
        new Session(accounts, response, accountType, false ,
                false ,  null ,
                false ) {
            @Override
            protected String toDebugString(long now) {
                return super.toDebugString(now) + ", getAuthTokenLabel"
                        + ", " + accountType
                        + ", authTokenType " + authTokenType;
            }

            @Override
            public void run() throws RemoteException {
                mAuthenticator.getAuthTokenLabel(this, authTokenType);
            }

            @Override
            public void onResult(Bundle result) {
                if (!isActive()) return;
                if (result != null) {
                    String label = result.getString(AccountManager.KEY_AUTH_TOKEN_LABEL);
                    Bundle bundle = new Bundle();
                    bundle.putString(AccountManager.KEY_AUTH_TOKEN_LABEL, label);
                    super.onResult(bundle);
                } else {
                    super.onResult(result);
                }
            }
        }.bind();
    }

    @Override
    public Map getPackagesAndVisibilityForAccount(Account account, int userId) {
        Objects.requireNonNull(account, "account cannot be null");
        enforceAuthenticatorOwner(account.type, userId);
        BUserAccounts accounts = getUserAccounts(userId);
        synchronized (accounts.lock) { return new HashMap<>(requireStoredAccount(accounts, account).visibility); }
    }

    protected void saveCachedToken(BUserAccounts accounts, Account account, String callerPkg,
                                   String tokenType, String token, long expiryMillis) {
        synchronized (accounts.lock) {
            BAccount stored = requireStoredAccount(accounts, account);
            TokenCache cache = new TokenCache(accounts.userId, account, callerPkg, tokenType, token, expiryMillis);
            cache.userGeneration = accounts.userGeneration;
            cache.resetEpoch = accounts.googleResetEpoch;
            cache.callerSigner = accountSigner(callerPkg, accounts.userId);
            cache.authenticatorSigner = stored.accountUserData.get(AccountCredentialPolicy.OWNER_SIGNER);
            synchronized (mTokenCaches) {
                mTokenCaches.removeIf(old -> old.expiryEpochMillis <= System.currentTimeMillis()
                        || (old.userId == accounts.userId && old.account.equals(account)
                        && old.packageName.equals(callerPkg) && old.authTokenType.equals(tokenType)));
                if (mTokenCaches.size() >= 256) mTokenCaches.removeFirst();
                mTokenCaches.add(cache);
            }
        }
    }

    protected boolean saveAuthTokenToDatabase(BUserAccounts accounts, Account account,
                                               String authTokenType, String authToken) {
        synchronized (accounts.lock) {
            BAccount stored = requireStoredAccount(accounts, account);
            boolean existed = stored.authTokens.containsKey(authTokenType);
            String previous = stored.authTokens.get(authTokenType);
            if (!AccountWritePolicy.changesValue(existed, previous, authToken)) return true;
            if (authToken == null) stored.authTokens.remove(authTokenType); else stored.authTokens.put(authTokenType, authToken);
            if (saveAllAccounts()) return true;
            if (existed) stored.authTokens.put(authTokenType, previous); else stored.authTokens.remove(authTokenType);
            return false;
        }
    }

    protected String readCachedTokenInternal(BUserAccounts accounts, Account account, String tokenType,
                                               String callingPackage) {
        synchronized (accounts.lock) {
            BAccount stored = requireStoredAccount(accounts, account);
            String callerSigner = accountSigner(callingPackage, accounts.userId);
            synchronized (mTokenCaches) {
                Iterator<TokenCache> iterator = mTokenCaches.iterator();
                while (iterator.hasNext()) {
                    TokenCache token = iterator.next();
                    if (token.userId != accounts.userId || !token.account.equals(account)
                            || !token.authTokenType.equals(tokenType) || !token.packageName.equals(callingPackage)) continue;
                    if (token.userGeneration == accounts.userGeneration
                            && (!GOOGLE_ACCOUNT_TYPE.equals(account.type) || token.resetEpoch == accounts.googleResetEpoch)
                            && callerSigner.equals(token.callerSigner)
                            && Objects.equals(token.authenticatorSigner, stored.accountUserData.get(AccountCredentialPolicy.OWNER_SIGNER))
                            && token.expiryEpochMillis > System.currentTimeMillis()) return token.authToken;
                    iterator.remove();
                }
            }
            return null;
        }
    }

    protected String readAuthTokenInternal(BUserAccounts accounts, Account account, String authTokenType) {
        synchronized (accounts.lock) { return requireStoredAccount(accounts, account).authTokens.get(authTokenType); }
    }





    @Override
    public boolean addAccountExplicitlyWithVisibility(Account account, String password,
                                                      Bundle extras, Map packageToVisibility, int userId) {
        
        
        Objects.requireNonNull(account, "account cannot be null");
        enforceAuthenticatorOwner(account.type, userId);
        BUserAccounts accounts = getUserAccounts(userId);
        return addAccountInternal(accounts, account, password, extras,
                (Map<String, Integer>) packageToVisibility);
    }

    @Override
    public boolean setAccountVisibility(Account account, String packageName, int newVisibility, int userId) {
        Objects.requireNonNull(account, "account cannot be null");
        enforceAuthenticatorOwner(account.type, userId);
        BUserAccounts accounts = getUserAccounts(userId);
        synchronized (accounts.lock) {
            BAccount stored = requireStoredAccount(accounts, account);
            Map<String, Integer> previous = new HashMap<>(stored.visibility);
            Map<String, String> metadata = new HashMap<>(stored.accountUserData);
            if (!setAccountVisibility(account, packageName, newVisibility, accounts)) return false;
            boolean changed = !previous.equals(stored.visibility) || !metadata.equals(stored.accountUserData);
            if (changed && !saveAllAccounts()) {
                stored.visibility.clear(); stored.visibility.putAll(previous);
                stored.accountUserData.clear(); stored.accountUserData.putAll(metadata);
                return false;
            }
            clearCachedTokens(userId, account);
        }
        notifyAccountsChanged(accounts);
        return true;
    }

    @Override
    public int getAccountVisibility(Account account, String packageName, int userId) {
        Objects.requireNonNull(account, "account cannot be null");
        Objects.requireNonNull(packageName, "package cannot be null");
        BUserAccounts accounts = getUserAccounts(userId);
        if (AccountManager.PACKAGE_NAME_KEY_LEGACY_VISIBLE.equals(packageName)
                || AccountManager.PACKAGE_NAME_KEY_LEGACY_NOT_VISIBLE.equals(packageName)) {
            enforceAuthenticatorOwner(account.type, userId);
            synchronized (accounts.lock) {
                BAccount stored = requireStoredAccount(accounts, account);
                return stored.visibility.getOrDefault(packageName,
                        AccountManager.PACKAGE_NAME_KEY_LEGACY_VISIBLE.equals(packageName)
                        ? AccountManager.VISIBILITY_USER_MANAGED_VISIBLE : AccountManager.VISIBILITY_USER_MANAGED_NOT_VISIBLE);
            }
        }
        return resolveAccountVisibility(account, queryPackage(packageName, account.type, userId), accounts);
    }

    @Override
    public Map getAccountsAndVisibilityForPackage(String packageName, String accountType, int userId) {
        String target = queryPackage(packageName, accountType, userId);
        BUserAccounts accounts = getUserAccounts(userId);
        Map<Account, Integer> result = new LinkedHashMap<>();
        synchronized (accounts.lock) {
            requireAccountStateAvailableLocked(accounts);
            for (BAccount stored : accounts.accounts) {
                if (accountType != null && !accountType.equals(stored.account.type)) continue;
                int visibility = resolveAccountVisibility(stored.account, target, accounts);
                if (visibility != AccountManager.VISIBILITY_NOT_VISIBLE) result.put(stored.account, visibility);
            }
        }
        return result;
    }

    @Override
    public void registerAccountListener(String[] accountTypes, String opPackageName, int userId) {
        queryPackage(opPackageName, null, userId);
        getUserAccounts(userId);
        // Android's AccountManager registers its receiver; the virtual broadcast service
        // delivers LOGIN_ACCOUNTS_CHANGED_ACTION and subsequent reads enforce visibility.
    }

    @Override
    public void unregisterAccountListener(String[] accountTypes, String opPackageName, int userId) {
        queryPackage(opPackageName, null, userId);
    }

    private boolean addAccountInternal(BUserAccounts accounts, Account account, String password,
                                       Bundle extras, Map<String, Integer> packageToVisibility) {
        if (accounts == null) return false;
        AuthenticatorInfo owner = getAuthenticators(accounts.userId).get(account.type);
        if (owner == null) throw new IllegalStateException("Account authenticator is not installed");
        BAccount prepared = new BAccount();
        prepared.account = account;
        prepared.password = password;
        prepared.accountUserData.put(AccountCredentialPolicy.OWNER_PACKAGE, owner.serviceInfo.packageName);
        prepared.accountUserData.put(AccountCredentialPolicy.OWNER_SIGNER, accountSigner(owner.serviceInfo.packageName, accounts.userId));
        if (extras != null) for (String key : extras.keySet()) {
            if (AccountCredentialPolicy.isInternal(key)) throw new SecurityException("Reserved account metadata");
            prepared.insertExtra(key, extras.getString(key));
        }
        if (packageToVisibility != null) for (Map.Entry<String, Integer> entry : packageToVisibility.entrySet()) {
            String packageName = entry.getKey();
            Integer visibility = entry.getValue();
            if (TextUtils.isEmpty(packageName) || visibility == null || visibility < AccountManager.VISIBILITY_UNDEFINED
                    || visibility > AccountManager.VISIBILITY_USER_MANAGED_NOT_VISIBLE) {
                throw new IllegalArgumentException("Invalid account visibility");
            }
            if (!AccountManager.PACKAGE_NAME_KEY_LEGACY_VISIBLE.equals(packageName)
                    && !AccountManager.PACKAGE_NAME_KEY_LEGACY_NOT_VISIBLE.equals(packageName)) {
                prepared.accountUserData.put(AccountCredentialPolicy.visibilityKey(packageName), accountSigner(packageName, accounts.userId));
            }
            prepared.visibility.put(packageName, visibility);
        }
        synchronized (accounts.lock) {
            requireAccountStateAvailableLocked(accounts);
            if (accounts.getAccount(account) != null) return false;
            accounts.accounts.add(prepared);
            if (!saveAllAccounts()) { accounts.accounts.remove(prepared); return false; }
        }
        notifyAccountsChanged(accounts);
        return true;
    }

    private boolean setAccountVisibility(Account account, String packageName, int newVisibility, BUserAccounts accounts) {
        if (TextUtils.isEmpty(packageName) || newVisibility < AccountManager.VISIBILITY_UNDEFINED
                || newVisibility > AccountManager.VISIBILITY_USER_MANAGED_NOT_VISIBLE) {
            throw new IllegalArgumentException("Invalid account visibility");
        }
        synchronized (accounts.lock) {
            requireAccountStateAvailableLocked(accounts);
            BAccount stored = accounts.getAccount(account);
            if (stored == null) return false;
            boolean legacy = AccountManager.PACKAGE_NAME_KEY_LEGACY_VISIBLE.equals(packageName)
                    || AccountManager.PACKAGE_NAME_KEY_LEGACY_NOT_VISIBLE.equals(packageName);
            if (!legacy) {
                String signer = accountSigner(packageName, accounts.userId);
                stored.accountUserData.put(AccountCredentialPolicy.visibilityKey(packageName), signer);
                if (!visibleAccount(newVisibility)) AccountCredentialPolicy.removePackageGrants(stored.accountUserData, packageName);
            }
            if (newVisibility == AccountManager.VISIBILITY_UNDEFINED) stored.visibility.remove(packageName);
            else stored.visibility.put(packageName, newVisibility);
            return true;
        }
    }

    protected Account[] getAccountsFromCache(BUserAccounts userAccounts, String accountType, String callingPackage, boolean includeManagedNotVisible) {
        synchronized (userAccounts.lock) {
            requireAccountStateAvailableLocked(userAccounts);
            Account[] accounts = accountType == null ? userAccounts.toAccounts()
                    : userAccounts.getAccountsByType(accountType);
            return filterAccounts(userAccounts, accounts, callingPackage, includeManagedNotVisible);
        }
    }

    @NonNull
    private Account[] filterAccounts(BUserAccounts accounts, Account[] unfiltered, String callingPackage, boolean includeManagedNotVisible) {
        Map<Account, Integer> firstPass = new LinkedHashMap<>();
        for (Account account : unfiltered) {
            int visibility = resolveAccountVisibility(account, callingPackage, accounts);
            if ((visibility == AccountManager.VISIBILITY_VISIBLE
                    || visibility == AccountManager.VISIBILITY_USER_MANAGED_VISIBLE)
                    || (includeManagedNotVisible
                    && (visibility
                    == AccountManager.VISIBILITY_USER_MANAGED_NOT_VISIBLE))) {
                firstPass.put(account, visibility);
            }
        }





        return firstPass.keySet().toArray(new Account[]{});
    }

    
    private Integer resolveAccountVisibility(Account account, @NonNull String packageName, BUserAccounts accounts) {
        synchronized (accounts.lock) {
            requireAccountStateAvailableLocked(accounts);
            BAccount stored = accounts.getAccount(account);
            if (stored == null) return AccountManager.VISIBILITY_NOT_VISIBLE;
            PackageInfo app = mPms.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS, accounts.userId);
            if (app == null || app.applicationInfo == null) return AccountManager.VISIBILITY_NOT_VISIBLE;
            String ownerPackage = stored.accountUserData.get(AccountCredentialPolicy.OWNER_PACKAGE);
            String ownerSigner = stored.accountUserData.get(AccountCredentialPolicy.OWNER_SIGNER);
            if (ownerPackage != null && (mPms.getPackageInfo(ownerPackage, 0, accounts.userId) == null
                    || !Objects.equals(ownerSigner, accountSigner(ownerPackage, accounts.userId)))) {
                return AccountManager.VISIBILITY_NOT_VISIBLE;
            }
            if (ownsAccountType(account.type, packageName, accounts.userId)) return AccountManager.VISIBILITY_VISIBLE;
            Integer explicit = stored.visibility.get(packageName);
            if (explicit != null && explicit != AccountManager.VISIBILITY_UNDEFINED) {
                String signer = stored.accountUserData.get(AccountCredentialPolicy.visibilityKey(packageName));
                if (signer == null || signer.equals(accountSigner(packageName, accounts.userId))) return explicit;
                return AccountManager.VISIBILITY_USER_MANAGED_NOT_VISIBLE;
            }
            boolean legacyAccess = false;
            if (app.applicationInfo.targetSdkVersion < 26 && app.requestedPermissions != null
                    && app.requestedPermissionsFlags != null) {
                for (int i = 0; i < app.requestedPermissions.length && i < app.requestedPermissionsFlags.length; i++) {
                    if ("android.permission.GET_ACCOUNTS".equals(app.requestedPermissions[i])
                            && (app.requestedPermissionsFlags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0) legacyAccess = true;
                }
            }
            String key = legacyAccess ? AccountManager.PACKAGE_NAME_KEY_LEGACY_VISIBLE
                    : AccountManager.PACKAGE_NAME_KEY_LEGACY_NOT_VISIBLE;
            return stored.visibility.getOrDefault(key, legacyAccess ? AccountManager.VISIBILITY_USER_MANAGED_VISIBLE
                    : AccountManager.VISIBILITY_USER_MANAGED_NOT_VISIBLE);
        }
    }

    
    private int getAccountVisibilityFromCache(Account account, String packageName,
                                              BUserAccounts accounts) {
        synchronized (accounts.lock) {
            requireAccountStateAvailableLocked(accounts);
            Map<String, Integer> accountVisibility =
                    getPackagesAndVisibilityForAccountLocked(account, accounts);
            Integer visibility = accountVisibility.get(packageName);
            return visibility != null ? visibility : AccountManager.VISIBILITY_UNDEFINED;
        }
    }

    private @NonNull
    Map<String, Integer> getPackagesAndVisibilityForAccountLocked(Account account,
                                                                  BUserAccounts accounts) {
        return accounts.getVisibility(account);
    }

    private void handleGetAccountsResult(IAccountManagerResponse response, Account[] candidates,
                                         String callingPackage, int userId, ProcessRecord requestor) throws RemoteException {
        resumeAccountCaller(requestor, () -> {
            BUserAccounts accounts = getUserAccounts(userId);
            if (candidates.length == 0) { response.onResult(new Bundle()); return null; }
            boolean choose = candidates.length > 1
                    || !visibleAccount(resolveAccountVisibility(candidates[0], callingPackage, accounts));
            if (choose) {
                new AccountInteraction(accounts, requestor, callingPackage, candidates, null, response, null).deliver();
            } else {
                synchronized (accounts.lock) { requireStoredAccount(accounts, candidates[0]); }
                Bundle result = new Bundle();
                result.putString(AccountManager.KEY_ACCOUNT_NAME, candidates[0].name);
                result.putString(AccountManager.KEY_ACCOUNT_TYPE, candidates[0].type);
                response.onResult(result);
            }
            return null;
        });
    }


    private String readUserDataInternal(BUserAccounts accounts, Account account, String key) {
        if (accounts == null)
            return null;
        synchronized (accounts.lock) {
            requireAccountStateAvailableLocked(accounts);
            Map<String, String> accountUserData = accounts.getAccountUserData(account);
            return accountUserData.get(key);
        }
    }

    public String readPasswordInternal(BUserAccounts accounts, Account account) {
        if (accounts == null)
            return null;
        synchronized (accounts.lock) {
            requireAccountStateAvailableLocked(accounts);
            BAccount bAccount = accounts.getAccount(account);
            if (bAccount == null)
                return null;
            return bAccount.password;
        }
    }

    public BUserAccounts getUserAccounts(int userId) {
        synchronized (mAccountsLock) {
            BUserAccounts accounts = getOrCreateUserAccounts(userId);
            requireAccountStateAvailableLocked(accounts);
            return accounts;
        }
    }

    private BUserAccounts getOrCreateUserAccounts(int userId) {
        if (mAccountsLoadError != null) throw mAccountsLoadError;
        synchronized (mAccountsLock) {
            BUserInfo user = BUserManagerService.get().getUserInfo(userId);
            if (user == null || user.createTime <= 0) throw new IllegalStateException("Account user no longer exists");
            BUserAccounts bUserAccounts = mUserAccountsMap.get(userId);
            if (bUserAccounts == null) {
                bUserAccounts = new BUserAccounts();
                bUserAccounts.userId = userId;
                mUserAccountsMap.put(userId, bUserAccounts);
            }
            if (bUserAccounts.userGeneration == 0) bUserAccounts.userGeneration = user.createTime;
            if (bUserAccounts.userGeneration != user.createTime) {
                throw new IllegalStateException("Account registry belongs to a different user generation");
            }
            return bUserAccounts;
        }
    }

    private boolean isAccountPresentForCaller(String accountName, String accountType, int userId) {
        if (TextUtils.isEmpty(accountName) || TextUtils.isEmpty(accountType)) return false;
        BUserAccounts userAccounts = getUserAccounts(userId);
        if (userAccounts != null) {
            BAccount account = userAccounts.getAccount(new Account(accountName, accountType));
            return account != null;
        }
        return false;
    }

    private boolean removeAccountInternal(BUserAccounts accounts, Account account) {
        boolean deleted;
        synchronized (accounts.lock) {
            requireAccountStateAvailableLocked(accounts);
            BAccount previous = accounts.getAccount(account);
            int index = accounts.accounts.indexOf(previous);
            deleted = accounts.delAccount(account);
            if (deleted && !saveAllAccounts()) {
                accounts.accounts.add(index, previous);
                return false;
            }
            if (deleted) {
                synchronized (mTokenCaches) {
                    mTokenCaches.removeIf(token -> token.userId == accounts.userId && token.account.equals(account));
                }
            }
        }
        if (deleted) notifyAccountsChanged(accounts);
        return deleted;
    }

    private class RemoveAccountSession extends Session {
        final Account mAccount;
        public RemoveAccountSession(BUserAccounts accounts, IAccountManagerResponse response,
                                    Account account, boolean expectActivityLaunch) {
            super(accounts, response, account.type, expectActivityLaunch,
                    true , account.name,
                    false );
            mAccount = account;
        }

        @Override
        protected String toDebugString(long now) {
            return super.toDebugString(now) + ", removeAccount"
                    + ", user=" + mAccounts.userId;
        }

        @Override
        public void run() throws RemoteException {
            mAuthenticator.getAccountRemovalAllowed(this, mAccount);
        }

        @Override
        public void onResult(Bundle result) {
            if (!isActive()) return;
            if (result != null && result.containsKey(AccountManager.KEY_BOOLEAN_RESULT)
                    && !result.containsKey(AccountManager.KEY_INTENT)) {
                final boolean removalAllowed = result.getBoolean(AccountManager.KEY_BOOLEAN_RESULT);
                if (removalAllowed) {
                    removeAccountInternal(mAccounts, mAccount);
                }
                IAccountManagerResponse response = getResponseAndClose();
                if (response != null) {
                    if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                        Slog.v(TAG, getClass().getSimpleName() + " calling onResult() on response "
                                + response);
                    }
                    try {
                        response.onResult(result);
                    } catch (RemoteException e) {
                        Slog.e(TAG, "Error calling onResult()", e);
                    }
                }
            }
            super.onResult(result);
        }
    }

    private class GetAccountsByTypeAndFeatureSession extends Session {
        private final String[] mFeatures;
        private volatile Account[] mAccountsOfType = null;
        private volatile ArrayList<Account> mAccountsWithFeatures = null;
        private volatile int mCurrentAccount = 0;
        private final int mUserId;
        private final String mPackageName;
        private final boolean mIncludeManagedNotVisible;

        public GetAccountsByTypeAndFeatureSession(
                BUserAccounts accounts,
                IAccountManagerResponse response,
                String type,
                String[] features,
                int userId,
                String packageName,
                boolean includeManagedNotVisible) {
            super(accounts, response, type, false ,
                    true , null ,
                    false );
            mUserId = userId;
            mFeatures = features;
            mPackageName = packageName;
            mIncludeManagedNotVisible = includeManagedNotVisible;
        }

        @Override
        public void run() throws RemoteException {
            mAccountsOfType = getAccountsFromCache(mAccounts, mAccountType, mPackageName, mIncludeManagedNotVisible);
            
            mAccountsWithFeatures = new ArrayList<>(mAccountsOfType.length);
            mCurrentAccount = 0;

            checkAccount();
        }

        public void checkAccount() {
            if (mCurrentAccount >= mAccountsOfType.length) {
                sendResult();
                return;
            }

            final IAccountAuthenticator accountAuthenticator = mAuthenticator;
            if (accountAuthenticator == null) {
                
                
                
                
                if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                    Slog.v(TAG, "checkAccount: aborting session since we are no longer"
                            + " connected to the authenticator, " + toDebugString());
                }
                return;
            }
            try {
                accountAuthenticator.hasFeatures(this, mAccountsOfType[mCurrentAccount], mFeatures);
            } catch (RemoteException e) {
                onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION, "remote exception");
            }
        }

        @Override
        public void onResult(Bundle result) {
            if (!isActive()) return;
            mNumResults++;
            if (result == null) {
                onError(AccountManager.ERROR_CODE_INVALID_RESPONSE, "null bundle");
                return;
            }
            if (result.getBoolean(AccountManager.KEY_BOOLEAN_RESULT, false)) {
                mAccountsWithFeatures.add(mAccountsOfType[mCurrentAccount]);
            }
            mCurrentAccount++;
            checkAccount();
        }

        public void sendResult() {
            IAccountManagerResponse response = getResponseAndClose();
            if (response != null) {
                try {
                    Account[] accounts = new Account[mAccountsWithFeatures.size()];
                    for (int i = 0; i < accounts.length; i++) {
                        accounts[i] = mAccountsWithFeatures.get(i);
                    }
                    if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                        Slog.v(TAG, getClass().getSimpleName() + " calling onResult() on response "
                                + response);
                    }
                    Bundle result = new Bundle();
                    result.putParcelableArray(AccountManager.KEY_ACCOUNTS, accounts);
                    response.onResult(result);
                } catch (RemoteException e) {
                    
                    if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                        Slog.v(TAG, "failure while notifying response", e);
                    }
                }
            }
        }

        @Override
        protected String toDebugString(long now) {
            return super.toDebugString(now) + ", getAccountsByTypeAndFeatures"
                    + ", " + (mFeatures != null ? TextUtils.join(",", mFeatures) : null);
        }
    }

    private static final class AuthenticatorInfo {
        final AuthenticatorDescription desc;
        final ServiceInfo serviceInfo;

        AuthenticatorInfo(AuthenticatorDescription desc, ServiceInfo info) {
            this.desc = desc;
            this.serviceInfo = info;
        }
    }

    private static final class AuthenticatorCache {
        final long userGeneration;
        final Map<String, AuthenticatorInfo> authenticators;

        AuthenticatorCache(long userGeneration, Map<String, AuthenticatorInfo> authenticators) {
            this.userGeneration = userGeneration;
            this.authenticators = Collections.unmodifiableMap(new LinkedHashMap<>(authenticators));
        }
    }

    private static AuthenticatorDescription parseAuthenticatorDescription(Resources resources, String packageName,
                                                                          AttributeSet attributeSet) {
        RstyleableStatic rstyleableStatic = BRRstyleable.get();
        TypedArray array = resources.obtainAttributes(attributeSet, rstyleableStatic.AccountAuthenticator());
        try {
            String accountType = array.getString(rstyleableStatic.AccountAuthenticator_accountType());
            int label = array.getResourceId(rstyleableStatic.AccountAuthenticator_label(), 0);
            int icon = array.getResourceId(rstyleableStatic.AccountAuthenticator_icon(), 0);
            int smallIcon = array.getResourceId(rstyleableStatic.AccountAuthenticator_smallIcon(), 0);
            int accountPreferences = array.getResourceId(rstyleableStatic.AccountAuthenticator_accountPreferences(), 0);
            boolean customTokens = array.getBoolean(rstyleableStatic.AccountAuthenticator_customTokens(), false);
            if (TextUtils.isEmpty(accountType)) {
                return null;
            }
            return new AuthenticatorDescription(accountType, packageName, label, icon, smallIcon, accountPreferences,
                    customTokens);
        } finally {
            array.recycle();
        }
    }

    public void loadAuthenticatorCache(String packageName) {
        if (packageName != null) mPendingAccountSessions.packageChanged(packageName);
        // A package change invalidates the entire discovery snapshot, not just that package.
        synchronized (mAuthenticatorCaches) {
            mAuthenticatorRevision++;
            mAuthenticatorCaches.clear();
        }
    }

    private Map<String, AuthenticatorInfo> getAuthenticators(int userId) {
        for (int attempt = 0; attempt < 2; attempt++) {
            BUserInfo user = BUserManagerService.get().getUserInfo(userId);
            if (user == null) throw new IllegalStateException("Account user no longer exists");
            long revision;
            synchronized (mAuthenticatorCaches) {
                AuthenticatorCache cached = mAuthenticatorCaches.get(userId);
                if (cached != null && cached.userGeneration == user.createTime) return cached.authenticators;
                revision = mAuthenticatorRevision;
            }
            Map<String, AuthenticatorInfo> discovered = new LinkedHashMap<>();
            Intent intent = new Intent(AccountManager.ACTION_AUTHENTICATOR_INTENT);
            List<ResolveInfo> services = mPms.queryIntentServices(intent, PackageManager.GET_META_DATA, userId);
            generateServicesMap(services, discovered, new RegisteredServicesParser(), userId);
            BUserInfo current = BUserManagerService.get().getUserInfo(userId);
            if (current == null || current.createTime != user.createTime) {
                throw new IllegalStateException("Account user changed during authenticator discovery");
            }
            synchronized (mAuthenticatorCaches) {
                if (revision != mAuthenticatorRevision) continue;
                AuthenticatorCache cache = new AuthenticatorCache(user.createTime, discovered);
                mAuthenticatorCaches.put(userId, cache);
                return cache.authenticators;
            }
        }
        throw new IllegalStateException("Authenticator packages changed during discovery");
    }

    private void generateServicesMap(List<ResolveInfo> services, Map<String, AuthenticatorInfo> map,
                                     RegisteredServicesParser accountParser, int userId) {
        if (services == null) throw new IllegalStateException("Authenticator service query failed");
        Set<String> ambiguousTypes = new HashSet<>();
        for (ResolveInfo info : services) {
            if (info == null || info.serviceInfo == null || !info.serviceInfo.enabled
                    || info.serviceInfo.applicationInfo == null || !info.serviceInfo.applicationInfo.enabled) continue;
            XmlResourceParser parser = accountParser.getParser(mContext, info.serviceInfo,
                    AccountManager.AUTHENTICATOR_META_DATA_NAME);
            if (parser != null) {
                try {
                    AttributeSet attributeSet = Xml.asAttributeSet(parser);
                    int type;
                    while ((type = parser.next()) != XmlPullParser.END_DOCUMENT && type != XmlPullParser.START_TAG) {
                        
                    }
                    if (AccountManager.AUTHENTICATOR_ATTRIBUTES_NAME.equals(parser.getName())) {
                        AuthenticatorDescription desc = parseAuthenticatorDescription(
                                accountParser.getResources(mContext, info.serviceInfo.applicationInfo),
                                info.serviceInfo.packageName, attributeSet);
                        if (desc != null && !ambiguousTypes.contains(desc.type)) {
                            AuthenticatorInfo previous = map.get(desc.type);
                            if (previous == null) {
                                map.put(desc.type, new AuthenticatorInfo(desc, info.serviceInfo));
                            } else if (!sameAccountSigner(previous.serviceInfo.packageName, info.serviceInfo.packageName, userId)) {
                                map.remove(desc.type);
                                ambiguousTypes.add(desc.type);
                                Slog.w(TAG, "Ambiguous authenticator type in user=" + userId);
                            }
                        }
                    }
                } catch (Exception e) {
                    Slog.e("BAccountManagerService", "Container operation failed", e);
                } finally {
                    parser.close();
                }
            }
        }
    }

    private abstract class Session extends IAccountAuthenticatorResponse.Stub
            implements IBinder.DeathRecipient, ServiceConnection {
        volatile IAccountManagerResponse mResponse;
        final String mAccountType;
        final boolean mExpectActivityLaunch;
        final long mCreationTime;
        final String mAccountName;
        
        final boolean mAuthDetailsRequired;
        
        
        
        
        final boolean mUpdateLastAuthenticatedTime;

        public int mNumResults = 0;
        private int mNumRequestContinued = 0;
        private int mNumErrors = 0;

        volatile IAccountAuthenticator mAuthenticator;

        private final boolean mStripAuthTokenFromResult;
        protected final BUserAccounts mAccounts;
        private final long mGoogleResetEpoch;
        private volatile boolean mClosed;
        private volatile boolean mInvalidated;
        private boolean mBound;
        private boolean mResponseLinked;
        private final ProcessRecord mRequestor;
        protected final BAccount mTargetAccount;
        private volatile AuthenticatorInfo mBoundAuthenticator;
        private volatile String mAuthenticatorSigner;
        private volatile ProcessRecord mAuthenticatorProcess;
        private final Runnable mTimeout = this::onTimedOut;
        private long mTimeoutAt;

        public Session(BUserAccounts accounts, IAccountManagerResponse response, String accountType,
                       boolean expectActivityLaunch, boolean stripAuthTokenFromResult, String accountName,
                       boolean authDetailsRequired) {
            this(accounts, response, accountType, expectActivityLaunch, stripAuthTokenFromResult,
                    accountName, authDetailsRequired, false );
        }

        public Session(BUserAccounts accounts, IAccountManagerResponse response, String accountType,
                       boolean expectActivityLaunch, boolean stripAuthTokenFromResult, String accountName,
                       boolean authDetailsRequired, boolean updateLastAuthenticatedTime) {
            super();
            
            if (accountType == null) throw new IllegalArgumentException("accountType is null");
            mAccounts = accounts;
            mStripAuthTokenFromResult = stripAuthTokenFromResult;
            mResponse = response;
            mAccountType = accountType;
            mExpectActivityLaunch = expectActivityLaunch;
            mCreationTime = SystemClock.elapsedRealtime();
            mAccountName = accountName;
            mAuthDetailsRequired = authDetailsRequired;
            mUpdateLastAuthenticatedTime = updateLastAuthenticatedTime;
            mRequestor = accountCaller(accounts.userId);

            synchronized (accounts.lock) {
                requireAccountStateAvailableLocked(accounts);
                mGoogleResetEpoch = accounts.googleResetEpoch;
                mTargetAccount = accountName == null ? null : accounts.getAccount(new Account(accountName, accountType));
                synchronized (mSessions) {
                    mSessions.put(toString(), this);
                }
            }
            if (response != null) {
                try {
                    response.asBinder().linkToDeath(this, 0 );
                    boolean closed;
                    synchronized (mSessions) {
                        closed = mClosed;
                        if (!closed) mResponseLinked = true;
                    }
                    if (closed) response.asBinder().unlinkToDeath(this, 0);
                } catch (RemoteException e) {
                    mResponse = null;
                    binderDied();
                }
            }
        }

        protected final boolean isActive() {
            synchronized (mAccounts.lock) {
                BUserInfo user = BUserManagerService.get().getUserInfo(mAccounts.userId);
                return !mClosed && !mInvalidated && user != null && user.createTime == mAccounts.userGeneration
                        && mUserAccountsMap.get(mAccounts.userId) == mAccounts
                        && (mTargetAccount == null || mAccounts.getAccount(mTargetAccount.account) == mTargetAccount)
                        && (mRequestor == null || (mRequestor.userGeneration == user.createTime
                        && BProcessManagerService.get().findProcessByPid(mRequestor.pid) == mRequestor
                        && mRequestor.bActivityThread != null && mRequestor.bActivityThread.asBinder().isBinderAlive()))
                        && (!GOOGLE_ACCOUNT_TYPE.equals(mAccountType)
                        || (!mAccounts.googleResetInProgress && mGoogleResetEpoch == mAccounts.googleResetEpoch));
            }
        }

        @Override
        public boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == AccountAuthenticatorTransport.UNWRAP_LOCAL_RESPONSE) return false;
            if (code == AccountAuthenticatorTransport.OPEN_CALLBACK_CHANNEL
                    || code == AccountAuthenticatorTransport.CHECK_AUTHENTICATOR_SESSION) {
                if ((flags & IBinder.FLAG_ONEWAY) != 0 || reply == null) {
                    throw new SecurityException("Account session authentication must be synchronous");
                }
                data.enforceInterface(AccountAuthenticatorTransport.SESSION_DESCRIPTOR);
                IBinder processToken = data.readStrongBinder();
                if (data.dataAvail() != 0) throw new IllegalArgumentException("Unexpected account session data");
                ProcessRecord caller = BProcessManagerService.get().findProcessByPid(Binder.getCallingPid());
                boolean active = isActive();
                boolean verified = active && Binder.getCallingUid() == android.os.Process.myUid()
                        && caller != null && processToken == caller && isCurrentAuthenticator(caller);
                if (code == AccountAuthenticatorTransport.CHECK_AUTHENTICATOR_SESSION) {
                    reply.writeNoException();
                    reply.writeInt(verified && caller == mAuthenticatorProcess ? 1 : 0);
                } else {
                    if (active && !verified) {
                        throw new SecurityException("Account callback channel does not belong to the authenticator");
                    }
                    reply.writeNoException();
                    reply.writeStrongBinder(active ? new CallbackChannel(caller) : null);
                }
                return true;
            }
            if (code < IBinder.FIRST_CALL_TRANSACTION || code > IBinder.LAST_CALL_TRANSACTION) {
                return super.onTransact(code, data, reply, flags);
            }
            return dispatchCallback(code, data, reply, flags,
                    BProcessManagerService.get().findProcessByPid(Binder.getCallingPid()));
        }

        private boolean isCurrentAuthenticator(ProcessRecord caller) {
            AuthenticatorInfo authenticator = mBoundAuthenticator;
            return caller != null && caller.info != null && authenticator != null
                    && caller.userId == mAccounts.userId && caller.userGeneration == mAccounts.userGeneration
                    && BProcessManagerService.get().findProcessByPid(caller.pid) == caller
                    && caller.bActivityThread != null && caller.bActivityThread.asBinder().isBinderAlive()
                    && Objects.equals(mAuthenticatorSigner, accountSigner(authenticator.serviceInfo.packageName, mAccounts.userId))
                    && Objects.equals(mAuthenticatorSigner, accountSigner(caller.getPackageName(), mAccounts.userId));
        }

        private boolean dispatchCallback(int code, Parcel data, Parcel reply, int flags, ProcessRecord caller)
                throws RemoteException {
            if (!isActive()) {
                if (reply != null) reply.writeNoException();
                return true;
            }
            if (Binder.getCallingUid() != android.os.Process.myUid() || !isCurrentAuthenticator(caller)) {
                throw new SecurityException("Account callback does not belong to this profile's authenticator");
            }
            Session previous = mAccountCallback.get();
            ProcessRecord previousCaller = mResumedCaller.get();
            // Keep the authenticated account owner in the scoped context while framework
            // cleanup/IPC runs as the core, not with the oneway transaction's missing PID.
            long identity = Binder.clearCallingIdentity();
            mAccountCallback.set(this);
            mResumedCaller.set(caller);
            try {
                return super.onTransact(code, data, reply, flags);
            } catch (RuntimeException invalidResult) {
                Slog.w(TAG, "Invalid authenticator callback: user=" + mAccounts.userId
                        + ", failure=" + invalidResult.getClass().getSimpleName());
                onError(AccountManager.ERROR_CODE_INVALID_RESPONSE, "Invalid authenticator response");
                if (reply != null) reply.writeNoException();
                return true;
            } finally {
                if (previous == null) mAccountCallback.remove();
                else mAccountCallback.set(previous);
                if (previousCaller == null) mResumedCaller.remove();
                else mResumedCaller.set(previousCaller);
                Binder.restoreCallingIdentity(identity);
            }
        }

        private final class CallbackChannel extends Binder {
            private final ProcessRecord caller;

            CallbackChannel(ProcessRecord caller) {
                this.caller = caller;
                attachInterface(null, AccountAuthenticatorTransport.RESPONSE_DESCRIPTOR);
            }

            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                if (code == INTERFACE_TRANSACTION) return super.onTransact(code, data, reply, flags);
                // IAccountAuthenticatorResponse has only onResult/onRequestContinued/onError.
                if (code < FIRST_CALL_TRANSACTION || code > FIRST_CALL_TRANSACTION + 2
                        || (flags & FLAG_ONEWAY) == 0 || Binder.getCallingPid() != 0) {
                    throw new SecurityException("Invalid account callback channel transaction");
                }
                // The private channel is bound to the actual process/token verified above,
                // not to the shared Linux UID or a caller-supplied PID. Recheck its lifetime.
                return dispatchCallback(code, data, reply, flags, caller);
            }
        }

        void cancelForReset() {
            IAccountManagerResponse response = getResponseAndClose();
            if (response != null) mHandler.post(() -> {
                try {
                    response.onError(AccountManager.ERROR_CODE_CANCELED, "The Google environment was reset");
                } catch (RemoteException ignored) {
                    // The caller may already have been stopped by the reset coordinator.
                }
            });
        }

        IAccountManagerResponse getResponseAndClose() {
            IAccountManagerResponse response = mResponse;
            close();
            return response;
        }

        
        protected boolean checkKeyIntent(int authUid, Intent intent) {
            
            
            if (intent.getClipData() == null) {
                intent.setClipData(ClipData.newPlainText(null, null));
            }
            intent.setFlags(intent.getFlags() & ~(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION));
            long bid = Binder.clearCallingIdentity();
            try {
                ResolveInfo resolveInfo = mPms.resolveActivity(intent, 0, null, mAccounts.userId);
                AuthenticatorInfo authenticator = mBoundAuthenticator;
                if (resolveInfo == null || resolveInfo.activityInfo == null || authenticator == null
                        || intent.getSelector() != null) return false;
                if (!sameAccountSigner(resolveInfo.activityInfo.packageName,
                        authenticator.serviceInfo.packageName, mAccounts.userId)) return false;
                intent.setComponent(new ComponentName(resolveInfo.activityInfo.packageName, resolveInfo.activityInfo.name));
                return true;
            } finally {
                Binder.restoreCallingIdentity(bid);
            }
        }

        private void close() {
            IAccountManagerResponse response;
            boolean linked;
            synchronized (mSessions) {
                if (mClosed) return;
                mClosed = true;
                mSessions.remove(toString());
                response = mResponse;
                mResponse = null;
                linked = mResponseLinked;
                mResponseLinked = false;
            }
            if (response != null && linked) response.asBinder().unlinkToDeath(this, 0);
            cancelTimeout();
            unbind();
        }

        @Override
        public void binderDied() {
            mResponse = null;
            close();
        }

        protected String toDebugString() {
            return toDebugString(SystemClock.elapsedRealtime());
        }

        protected String toDebugString(long now) {
            return "Session: expectLaunch " + mExpectActivityLaunch
                    + ", connected " + (mAuthenticator != null)
                    + ", stats (" + mNumResults + "/" + mNumRequestContinued
                    + "/" + mNumErrors + ")"
                    + ", lifetime " + ((now - mCreationTime) / 1000.0);
        }

        void bind() {
            if (!isActive()) return;
            if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                Slog.v(TAG, "initiating bind to authenticator type " + mAccountType);
            }
            scheduleTimeout(AUTHENTICATOR_TIMEOUT_MS);
            try {
                if (!bindToAuthenticator(mAccountType)) {
                    onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION, "Authenticator binding failed");
                }
            } catch (RuntimeException failure) {
                Slog.w(TAG, "Authenticator binding failed: user=" + mAccounts.userId, failure);
                onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION, "Authenticator binding failed");
            }
        }

        private void unbind() {
            mAuthenticator = null;
            mAuthenticatorProcess = null;
            boolean bound;
            synchronized (this) {
                bound = mBound;
                mBound = false;
            }
            if (bound) mContext.unbindService(this);
        }

        public void cancelTimeout() {
            synchronized (mSessions) {
                mTimeoutAt = 0L;
                mHandler.removeCallbacks(mTimeout);
            }
        }

        private void scheduleTimeout(long duration) {
            synchronized (mSessions) {
                if (mClosed) return;
                mTimeoutAt = SystemClock.elapsedRealtime() + duration;
                mHandler.removeCallbacks(mTimeout);
                mHandler.postDelayed(mTimeout, duration);
            }
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            if (!isActive()) { unbind(); return; }
            try {
                AuthenticatorInfo authenticator = mBoundAuthenticator;
                if (authenticator == null || !new ComponentName(authenticator.serviceInfo.packageName,
                        authenticator.serviceInfo.name).equals(name) || service == null
                        || !"android.accounts.IAccountAuthenticator".equals(service.getInterfaceDescriptor())) {
                    onError(AccountManager.ERROR_CODE_INVALID_RESPONSE, "Unexpected authenticator service");
                    return;
                }
                mAuthenticatorProcess = BProcessManagerService.get().findProcessRecord(
                        authenticator.serviceInfo.packageName, authenticator.serviceInfo.processName, mAccounts.userId);
                if (!isCurrentAuthenticator(mAuthenticatorProcess)) {
                    onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION, "Authenticator process is no longer current");
                    return;
                }
                mAuthenticator = AccountAuthenticatorTransport.connect(service, asBinder());
                Slog.d(TAG, "stage=authenticatorConnected userId=" + mAccounts.userId
                        + " package=" + authenticator.serviceInfo.packageName);
                run();
            } catch (RemoteException | RuntimeException e) {
                Slog.w(TAG, "stage=authenticatorConnectFailed userId=" + mAccounts.userId
                        + " failure=" + e.getClass().getSimpleName());
                onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION,
                        "remote exception");
            }
        }

        @Override
        public void onNullBinding(ComponentName name) {
            onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION, "Authenticator returned no Binder");
        }

        @Override
        public void onBindingDied(ComponentName name) {
            onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION, "Authenticator binding died");
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            mAuthenticator = null;
            IAccountManagerResponse response = getResponseAndClose();
            if (response != null) {
                try {
                    response.onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION,
                            "disconnected");
                } catch (RemoteException e) {
                    if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                        Slog.v(TAG, "Session.onServiceDisconnected: "
                                + "caught RemoteException while responding", e);
                    }
                }
            }
        }

        public abstract void run() throws RemoteException;

        public void onTimedOut() {
            synchronized (mSessions) {
                if (mClosed || mTimeoutAt == 0L) return;
                long remaining = mTimeoutAt - SystemClock.elapsedRealtime();
                if (remaining > 0L) {
                    mHandler.postDelayed(mTimeout, remaining);
                    return;
                }
            }
            Slog.w(TAG, "stage=authenticatorTimeout userId=" + mAccounts.userId
                    + " expectActivity=" + mExpectActivityLaunch);
            IAccountManagerResponse response = getResponseAndClose();
            if (response != null) {
                try {
                    response.onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION,
                            "timeout");
                } catch (RemoteException e) {
                    if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                        Slog.v(TAG, "Session.onTimedOut: caught RemoteException while responding",
                                e);
                    }
                }
            }
        }

        @Override
        public void onResult(Bundle result) {
            if (!isActive()) return;
            mNumResults++;
            Slog.d(TAG, "stage=authenticatorResult userId=" + mAccounts.userId
                    + " hasIntent=" + (result != null && result.containsKey(AccountManager.KEY_INTENT)));
            Intent intent = null;
            if (result != null) {
                boolean isSuccessfulConfirmCreds = result.getBoolean(
                        AccountManager.KEY_BOOLEAN_RESULT, false);
                boolean isSuccessfulUpdateCredsOrAddAccount =
                        result.containsKey(AccountManager.KEY_ACCOUNT_NAME)
                                && result.containsKey(AccountManager.KEY_ACCOUNT_TYPE);
                
                
                
                boolean needUpdate = mUpdateLastAuthenticatedTime
                        && (isSuccessfulConfirmCreds || isSuccessfulUpdateCredsOrAddAccount);
                if (needUpdate || mAuthDetailsRequired) {
                    boolean accountPresent = isAccountPresentForCaller(mAccountName, mAccountType, mAccounts.userId);
                    if (needUpdate && accountPresent) {
                        updateLastAuthenticatedTime(mAccounts, new Account(mAccountName, mAccountType));
                    }
                    if (mAuthDetailsRequired) {
                        long lastAuthenticatedTime = -1;
                        if (accountPresent) {
                            lastAuthenticatedTime = mAccounts
                                    .findAccountLastAuthenticatedTime(
                                            new Account(mAccountName, mAccountType));
                        }
                        result.putLong(AccountManager.KEY_LAST_AUTHENTICATED_TIME,
                                lastAuthenticatedTime);
                    }
                }
            }
            if (result != null
                    && (intent = result.getParcelable(AccountManager.KEY_INTENT)) != null) {
                if (!checkKeyIntent(
                        Binder.getCallingUid(),
                        intent)) {
                    onError(AccountManager.ERROR_CODE_INVALID_RESPONSE,
                            "invalid intent in bundle returned");
                    return;
                }
            }
            if (result != null
                    && !TextUtils.isEmpty(result.getString(AccountManager.KEY_AUTHTOKEN))) {
                String accountName = result.getString(AccountManager.KEY_ACCOUNT_NAME);
                String accountType = result.getString(AccountManager.KEY_ACCOUNT_TYPE);
                if (!TextUtils.isEmpty(accountName) && !TextUtils.isEmpty(accountType)) {
                    Account account = new Account(accountName, accountType);


                }
            }
            IAccountManagerResponse response;
            if (mExpectActivityLaunch && result != null
                    && result.containsKey(AccountManager.KEY_INTENT)) {
                scheduleTimeout(INTERACTIVE_TIMEOUT_MS);
                response = mResponse;
            } else {
                response = getResponseAndClose();
            }
            if (response != null) {
                try {
                    if (result == null) {
                        if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                            Slog.v(TAG, getClass().getSimpleName()
                                    + " calling onError() on response " + response);
                        }
                        response.onError(AccountManager.ERROR_CODE_INVALID_RESPONSE,
                                "null bundle returned");
                    } else {
                        if (mStripAuthTokenFromResult) {
                            result.remove(AccountManager.KEY_AUTHTOKEN);
                        }
                        if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                            Slog.v(TAG, getClass().getSimpleName()
                                    + " calling onResult() on response " + response);
                        }
                        if ((result.getInt(AccountManager.KEY_ERROR_CODE, -1) > 0) &&
                                (intent == null)) {
                            
                            response.onError(result.getInt(AccountManager.KEY_ERROR_CODE),
                                    result.getString(AccountManager.KEY_ERROR_MESSAGE));
                        } else {
                            response.onResult(result);
                        }
                    }
                } catch (RemoteException e) {
                    
                    if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                        Slog.v(TAG, "failure while notifying response", e);
                    }
                }
            }
        }

        @Override
        public void onRequestContinued() {
            mNumRequestContinued++;
        }

        @Override
        public void onError(int errorCode, String errorMessage) {
            mNumErrors++;
            Slog.w(TAG, "stage=authenticatorError userId=" + mAccounts.userId + " code=" + errorCode);
            IAccountManagerResponse response = getResponseAndClose();
            if (response != null) {
                if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                    Slog.v(TAG, getClass().getSimpleName()
                            + " calling onError() on response " + response);
                }
                try {
                    response.onError(errorCode, errorMessage);
                } catch (RemoteException e) {
                    if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                        Slog.v(TAG, "Session.onError: caught RemoteException while responding", e);
                    }
                }
            } else {
                if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                    Slog.v(TAG, "Session.onError: already closed");
                }
            }
        }

        
        private boolean bindToAuthenticator(String authenticatorType) {
            AuthenticatorInfo authenticatorInfo = getAuthenticators(mAccounts.userId).get(authenticatorType);
            if (authenticatorInfo == null) {
                if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                    Slog.v(TAG, "there is no authenticator for " + authenticatorType
                            + ", bailing out");
                }
                return false;
            }
            mBoundAuthenticator = authenticatorInfo;
            mAuthenticatorSigner = accountSigner(authenticatorInfo.serviceInfo.packageName, mAccounts.userId);








            Intent intent = new Intent();
            intent.setAction(AccountManager.ACTION_AUTHENTICATOR_INTENT);
            ComponentName componentName = new ComponentName(authenticatorInfo.serviceInfo.packageName, authenticatorInfo.serviceInfo.name);
            intent.setComponent(componentName);
            
            intent.putExtra("_B_|_UserId", mAccounts.userId);

            if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                Slog.v(TAG, "performing bindService to " + componentName);
            }
            int flags = Context.BIND_AUTO_CREATE;



            boolean bound = mContext.bindService(intent, this, flags);
            synchronized (this) { mBound = bound; }
            if (mClosed) { unbind(); return false; }
            if (!bound) {
                if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                    Slog.v(TAG, "bindService to " + componentName + " failed");
                }
                return false;
            }

            return true;
        }
    }

    private abstract class StartAccountSession extends Session {
        private final String callerPackage;
        private final String callerSigner;
        private boolean sessionIssued;

        StartAccountSession(BUserAccounts accounts, IAccountManagerResponse response, String accountType,
                            String accountName, boolean expectActivity, Bundle options, String signer) {
            super(accounts, response, accountType, expectActivity, true, accountName, false);
            callerPackage = options.getString(AccountManager.KEY_ANDROID_PACKAGE_NAME);
            callerSigner = signer;
        }

        @Override
        public void onResult(Bundle result) {
            if (!isActive()) return;
            if (result == null || result.containsKey(AccountManager.KEY_INTENT)
                    || result.getInt(AccountManager.KEY_ERROR_CODE, 0) > 0) {
                super.onResult(result);
                return;
            }
            Bundle credentials = result.getBundle(AccountManager.KEY_ACCOUNT_SESSION_BUNDLE);
            if (credentials == null) {
                onError(AccountManager.ERROR_CODE_INVALID_RESPONSE, "Authenticator returned no account session");
                return;
            }
            Bundle outgoing = new Bundle(result);
            synchronized (mAccounts.lock) {
                requireAccountStateAvailableLocked(mAccounts);
                if (sessionIssued) return;
                AuthenticatorInfo authenticator = getAuthenticators(mAccounts.userId).get(mAccountType);
                if (authenticator == null || !callerSigner.equals(accountSigner(callerPackage, mAccounts.userId))) {
                    onError(AccountManager.ERROR_CODE_CANCELED, "Account session owner changed");
                    return;
                }
                Bundle frozen = credentials.deepCopy();
                frozen.putString(AccountManager.KEY_ACCOUNT_TYPE, mAccountType);
                outgoing.putBundle(AccountManager.KEY_ACCOUNT_SESSION_BUNDLE, mPendingAccountSessions.put(
                        new AccountSessionStore.Entry(mAccounts.userId, mAccounts.userGeneration,
                                mAccounts.googleResetEpoch, callerPackage, callerSigner, mAccountType,
                                authenticator.serviceInfo.packageName,
                                accountSigner(authenticator.serviceInfo.packageName, mAccounts.userId), frozen, mTargetAccount)));
                sessionIssued = true;
            }
            mHandler.postDelayed(mPendingAccountSessions::prune, AccountSessionStore.LIFETIME_MS);
            outgoing.remove(AccountManager.KEY_PASSWORD);
            outgoing.remove(AccountManager.KEY_AUTHTOKEN);
            super.onResult(outgoing);
        }
    }

    private void onResult(IAccountManagerResponse response, Bundle result) {
        if (result == null) {
            Slog.e(TAG, "the result is unexpectedly null", new Exception());
        }
        if (Slog.isLoggable(TAG, Log.VERBOSE)) {
            Slog.v(TAG, getClass().getSimpleName() + " calling onResult() on response "
                    + response);
        }
        try {
            response.onResult(result);
        } catch (RemoteException e) {
            
            
            if (Slog.isLoggable(TAG, Log.VERBOSE)) {
                Slog.v(TAG, "failure while notifying response", e);
            }
        }
    }


    private boolean updateLastAuthenticatedTime(BUserAccounts userAccounts, Account account) {
        synchronized (userAccounts.lock) {
            BAccount stored = requireStoredAccount(userAccounts, account);
            long previous = stored.updateLastAuthenticatedTime;
            userAccounts.updateLastAuthenticatedTime(account);
            if (saveAllAccounts()) return true;
            stored.updateLastAuthenticatedTime = previous;
            return false;
        }
    }

    private String getCallingPackageName() {
        int callingPid = Binder.getCallingPid();
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
        if (processByPid == null)
            throw new IllegalArgumentException("ProcessRecord is null, PID: " + callingPid);
        return processByPid.getPackageName();
    }
}
