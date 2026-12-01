package com.nexbox.core.core.system.am;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.ProviderInfo;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;

import com.nexbox.core.core.system.BProcessManagerService;
import com.nexbox.core.core.system.ProcessRecord;
import com.nexbox.core.core.system.pm.BPackageManagerService;
import com.nexbox.core.core.system.user.BUserInfo;
import com.nexbox.core.core.system.user.BUserManagerService;
import com.nexbox.core.core.system.user.BUserStatus;
import com.nexbox.core.core.system.xposed.XposedCallerGuard;
import com.nexbox.core.utils.Slog;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Ephemeral group clipboard. Never obtains a platform clipboard Binder or URI grant. */
public final class VirtualClipboard {
    private static final Object LOCK = new Object();
    private static final int MAX_LISTENERS = 1024;
    private static final int MAX_PROCESS_LISTENERS = 64;
    private static final int MAX_CLIP_BYTES = 256 * 1024;
    private static final int MAX_CLIPBOARDS = 128;
    private static final long CONFIRMATION_TIMEOUT_MS = 2_000L;
    private static final Map<Integer, State> CLIPS = new HashMap<>();
    private static final Map<IBinder, Listener> LISTENERS = new HashMap<>();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final java.lang.reflect.Method INTENT_SENDER = intentSenderMethod();
    private static volatile java.lang.reflect.Method timestampMethod;
    private static final ThreadPoolExecutor CALLBACKS = new ThreadPoolExecutor(0, 1, 30,
            TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), task -> {
                Thread thread = new Thread(task, "NexBox-Clipboard");
                thread.setDaemon(true);
                return thread;
            });
    private static boolean draining;
    private static long logWindow;
    private static int logCount;

    private VirtualClipboard() { }

    public static Bundle operation(String action, Bundle request) {
        ProcessRecord caller = XposedCallerGuard.requireGuest();
        try {
            requireRequest(caller, request);
            if ("addListener".equals(action)) return register(caller, request);
            // Read focus before taking lifecycle/registry locks: ActivityStack uses the opposite order.
            boolean focused = !isRead(action) || BActivityManagerService.get().hasGuestTopResumedActivity(caller);
            Bundle result = new Bundle();
            synchronized (BPackageManagerService.get().getLifecycleLock()) {
                requireLiveLocked(caller);
                synchronized (LOCK) {
                    if ("confirmListener".equals(action)) {
                        Listener entry = ownedListener(caller, request);
                        if (entry.challenge != request.getLong("challenge")) {
                            throw new SecurityException("Clipboard listener challenge expired");
                        }
                        if (entry.dead || !entry.active && SystemClock.elapsedRealtime() >= entry.expiresAt) {
                            removeLocked(entry);
                            throw new SecurityException("Clipboard listener challenge expired");
                        }
                        entry.active = true;
                        if (entry.expiry != null) {
                            com.nexbox.core.NexBoxCore.get().getHandler().removeCallbacks(entry.expiry);
                            entry.expiry = null;
                        }
                        if (entry.pending) scheduleDrainLocked();
                        log("addListener", "registered", caller);
                    } else if ("removeListener".equals(action)) {
                        Listener entry = LISTENERS.get(request.getBinder("listener"));
                        if (entry != null) {
                            if (entry.owner != caller) throw new SecurityException("Clipboard listener is not owned");
                            removeLocked(entry);
                        }
                    } else if ("validateListener".equals(action)) {
                        Listener entry = ownedListener(caller, request);
                        result.putBoolean("valid", entry.active && !entry.dead
                                && entry.id == request.getLong("registrationId"));
                    } else if ("set".equals(action)) {
                        ClipData clip = canonicalClip(request.getParcelable("clip"), caller);
                        if (!CLIPS.containsKey(caller.userId) && CLIPS.size() >= MAX_CLIPBOARDS) {
                            throw new IllegalStateException("Virtual clipboard group capacity reached");
                        }
                        CLIPS.put(caller.userId, new State(caller, clip));
                        changedLocked(caller.userId, caller.userGeneration);
                    } else if ("clear".equals(action)) {
                        if (CLIPS.remove(caller.userId) != null) changedLocked(caller.userId, caller.userGeneration);
                    } else if (isRead(action)) {
                        State state = CLIPS.get(caller.userId);
                        if (state != null && state.generation != caller.userGeneration) {
                            CLIPS.remove(caller.userId);
                            changedLocked(caller.userId, caller.userGeneration);
                            state = null;
                        }
                        ClipData clip = focused && state != null ? state.clip : null;
                        if ("get".equals(action)) {
                            if (clip != null) requireUrisAccessible(clip, caller);
                            result.putParcelable("clip", clip == null ? null : copy(clip));
                        } else if ("description".equals(action)) result.putParcelable("description",
                                clip == null ? null : new ClipDescription(clip.getDescription()));
                        else if ("has".equals(action)) result.putBoolean("value", clip != null);
                        else result.putBoolean("value", clip != null && hasText(clip));
                    } else {
                        throw new UnsupportedOperationException("Unknown virtual clipboard operation");
                    }
                }
            }
            if (!isRead(action) && !"validateListener".equals(action)) log(action, "completed", caller);
            return result;
        } catch (RemoteException failure) {
            log("operation", "binderFailed", caller);
            throw new IllegalStateException("Virtual clipboard Binder operation failed", failure);
        } catch (RuntimeException failure) {
            log("operation", failure instanceof SecurityException ? "rejected" : "failed", caller);
            throw failure;
        }
    }

    static void requireRequest(ProcessRecord caller, Bundle request) {
        if (request == null || request.getBinder("processToken") == null
                || !caller.equals(request.getBinder("processToken"))
                || request.getLong("generation") != caller.userGeneration) {
            throw new SecurityException("Clipboard request does not own this process lifetime");
        }
    }

    private static boolean isRead(String action) {
        return "get".equals(action) || "description".equals(action)
                || "has".equals(action) || "hasText".equals(action);
    }

    private static Bundle register(ProcessRecord caller, Bundle request) throws RemoteException {
        IBinder binder = request.getBinder("listener");
        IBinder callbackToken = request.getBinder("callbackToken");
        if (binder == null || binder instanceof Binder || callbackToken == null || callbackToken instanceof Binder) {
            throw new IllegalArgumentException("Invalid virtual clipboard listener");
        }
        Listener prepared = new Listener(caller, binder, callbackToken);
        binder.linkToDeath(prepared, 0);
        boolean retained = false;
        try {
            synchronized (BPackageManagerService.get().getLifecycleLock()) {
                requireLiveLocked(caller);
                synchronized (LOCK) {
                    Listener existing = LISTENERS.get(binder);
                    if (existing != null) {
                        if (existing.owner != caller || existing.dead || !existing.callbackToken.equals(callbackToken)) {
                            throw new SecurityException("Clipboard listener lifetime is unavailable");
                        }
                        if (existing.active || SystemClock.elapsedRealtime() < existing.expiresAt) {
                            return registrationReceipt(existing);
                        }
                        removeLocked(existing);
                    }
                    int owned = 0;
                    for (Listener value : LISTENERS.values()) if (value.owner == caller) owned++;
                    if (LISTENERS.size() >= MAX_LISTENERS || owned >= MAX_PROCESS_LISTENERS) {
                        throw new IllegalStateException("Virtual clipboard listener capacity reached");
                    }
                    if (prepared.dead || !binder.isBinderAlive()) throw new SecurityException("Clipboard listener died");
                    LISTENERS.put(binder, prepared);
                    prepared.expiry = () -> {
                        synchronized (LOCK) {
                            if (LISTENERS.get(binder) != prepared || prepared.active) return;
                            removeLocked(prepared);
                        }
                        log("addListener", "ownershipExpired", caller);
                    };
                    if (!com.nexbox.core.NexBoxCore.get().getHandler().postDelayed(
                            prepared.expiry, CONFIRMATION_TIMEOUT_MS)) {
                        removeLocked(prepared);
                        throw new IllegalStateException("Clipboard ownership queue is unavailable");
                    }
                }
            }
            // The callback proves its PID in a later authenticated call. Never wait on a
            // guest Binder pool from addPrimaryClipChangedListener, which may run on main.
            long identity = Binder.clearCallingIdentity();
            try { prepared.callback.verifyOwner(prepared.challenge, prepared.callbackToken); }
            finally { Binder.restoreCallingIdentity(identity); }
            synchronized (LOCK) {
                if (LISTENERS.get(binder) != prepared || prepared.dead) {
                    throw new SecurityException("Clipboard listener lifetime expired");
                }
                retained = true;
                log("addListener", prepared.active ? "registered" : "ownershipPending", caller);
                return registrationReceipt(prepared);
            }
        } finally {
            if (!retained) {
                synchronized (LOCK) {
                    removeLocked(prepared);
                    retireLocked(prepared);
                }
            }
        }
    }

    private static Bundle registrationReceipt(Listener entry) {
        Bundle result = new Bundle();
        result.putLong("registrationId", entry.id);
        result.putBoolean("confirmed", entry.active);
        return result;
    }

    private static Listener ownedListener(ProcessRecord caller, Bundle request) {
        Listener entry = LISTENERS.get(request.getBinder("listener"));
        if (entry == null || entry.owner != caller) throw new SecurityException("Clipboard listener is not owned");
        return entry;
    }

    private static boolean liveLocked(ProcessRecord owner) {
        BUserInfo user = BUserManagerService.get().getUserInfo(owner.userId);
        ApplicationInfo app = BPackageManagerService.get().getApplicationInfo(owner.getPackageName(), 0, owner.userId);
        return user != null && user.status != BUserStatus.DISABLE && user.createTime == owner.userGeneration
                && owner.userGeneration > 0 && app != null && app.enabled && app.uid == owner.getVirtualUid()
                && Objects.equals(app.sourceDir, owner.info.sourceDir)
                && Arrays.equals(app.splitSourceDirs, owner.info.splitSourceDirs)
                && BProcessManagerService.get().findProcessByPid(owner.pid) == owner
                && owner.bActivityThread != null && owner.bActivityThread.asBinder().isBinderAlive();
    }

    private static void requireLiveLocked(ProcessRecord owner) {
        if (!liveLocked(owner)) throw new SecurityException("Clipboard process or user lifetime expired");
    }

    static ClipData canonicalClip(ClipData source, ProcessRecord owner) {
        if (source == null || source.getItemCount() < 1 || source.getItemCount() > 16) {
            throw new IllegalArgumentException("Invalid virtual clipboard item count");
        }
        ClipDescription description = source.getDescription();
        if (description == null || description.getMimeTypeCount() < 1 || description.getMimeTypeCount() > 16) {
            throw new IllegalArgumentException("Invalid virtual clipboard description");
        }
        String[] mimeTypes = new String[description.getMimeTypeCount()];
        for (int i = 0; i < mimeTypes.length; i++) {
            mimeTypes[i] = description.getMimeType(i);
            if (mimeTypes[i] == null || mimeTypes[i].length() > 256) throw new IllegalArgumentException("Invalid clipboard MIME type");
        }
        CharSequence label = description.getLabel();
        if (label != null && label.length() > 4096) throw new IllegalArgumentException("Clipboard label is too large");
        ClipDescription clean = new ClipDescription(label == null ? null : label.toString(), mimeTypes);
        stamp(clean);
        if (description.getExtras() != null) clean.setExtras(new android.os.PersistableBundle(description.getExtras()));
        ClipData result = null;
        for (int i = 0; i < source.getItemCount(); i++) {
            ClipData.Item item = source.getItemAt(i);
            // Intent capabilities and host/file URI grants have no virtual grant backend.
            if (item.getIntent() != null || hasIntentSender(item)) {
                throw new SecurityException("Clipboard Intent capabilities are unsupported");
            }
            CharSequence text = item.getText();
            String html = item.getHtmlText();
            if (text != null && text.length() > MAX_CLIP_BYTES || html != null && html.length() > MAX_CLIP_BYTES) {
                throw new IllegalArgumentException("Clipboard text is too large");
            }
            ClipData.Item copy = new ClipData.Item(text == null ? null : text.toString(), html, null, item.getUri());
            if (result == null) result = new ClipData(clean, copy); else result.addItem(copy);
        }
        requireUrisAccessible(result, owner);
        return copy(result);
    }

    private static java.lang.reflect.Method intentSenderMethod() {
        try {
            java.lang.reflect.Method method = ClipData.Item.class.getMethod("getIntentSender");
            if (method.getReturnType() != android.content.IntentSender.class
                    || java.lang.reflect.Modifier.isStatic(method.getModifiers())) {
                throw new IllegalStateException("Unsupported clipboard item capability contract");
            }
            return method;
        } catch (NoSuchMethodException absentOnPlatform) { return null; }
    }

    private static void stamp(ClipDescription description) {
        try {
            java.lang.reflect.Method method = timestampMethod;
            if (method == null) {
                method = org.lsposed.hiddenapibypass.HiddenApiBypass.getDeclaredMethod(
                        ClipDescription.class, "setTimestamp", long.class);
                if (method.getReturnType() != void.class || java.lang.reflect.Modifier.isStatic(method.getModifiers())) {
                    throw new NoSuchMethodException("Unsupported clipboard timestamp contract");
                }
                method.setAccessible(true);
                timestampMethod = method;
            }
            method.invoke(description, System.currentTimeMillis());
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Clipboard timestamp contract is unavailable");
        }
    }

    private static boolean hasIntentSender(ClipData.Item item) {
        if (INTENT_SENDER == null) return false;
        try { return INTENT_SENDER.invoke(item) != null; }
        catch (ReflectiveOperationException failure) {
            throw new SecurityException("Clipboard item capability could not be inspected");
        }
    }

    private static void requireUrisAccessible(ClipData clip, ProcessRecord owner) {
        for (int i = 0; i < clip.getItemCount(); i++) {
            Uri uri = clip.getItemAt(i).getUri();
            if (uri == null) continue;
            String authority = uri.getAuthority();
            if (owner == null || !"content".equals(uri.getScheme()) || authority == null
                    || authority.indexOf('@') >= 0 || uri.toString().length() > 8192) {
                throw new SecurityException("Clipboard URI requires a virtual provider");
            }
            if (com.nexbox.core.fake.delegate.ProviderRoutePolicy.isReservedSystemAuthority(authority)
                    || authority.equals(com.nexbox.core.NexBoxCore.getHostPkg())
                    || authority.startsWith(com.nexbox.core.NexBoxCore.getHostPkg() + ".")) {
                throw new SecurityException("Host clipboard URI access is unsupported");
            }
            ProviderInfo provider = BPackageManagerService.get().resolveContentProvider(authority, 0, owner.userId);
            if (!VirtualProviderAccess.canAccess(owner, provider, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)) {
                throw new SecurityException("Clipboard URI is not readable in this group");
            }
        }
    }

    private static ClipData copy(ClipData clip) {
        Parcel parcel = Parcel.obtain();
        try {
            clip.writeToParcel(parcel, 0);
            if (parcel.dataSize() > MAX_CLIP_BYTES) throw new IllegalArgumentException("Clipboard payload is too large");
            parcel.setDataPosition(0);
            return ClipData.CREATOR.createFromParcel(parcel);
        } finally { parcel.recycle(); }
    }

    static boolean hasText(ClipData clip) {
        CharSequence text = clip.getItemAt(0).getText();
        return text != null && text.length() > 0;
    }

    /** Runs after process-lock retirement; does not take lifecycle/ActivityStack locks. */
    public static void removeProcess(ProcessRecord owner) {
        synchronized (LOCK) {
            Iterator<Listener> values = LISTENERS.values().iterator();
            while (values.hasNext()) {
                Listener entry = values.next();
                if (entry.owner == owner) { values.remove(); retireLocked(entry); }
            }
        }
        log("removeProcess", "completed", owner);
    }

    public static void removeUser(int userId) {
        synchronized (LOCK) {
            CLIPS.remove(userId);
            Iterator<Listener> values = LISTENERS.values().iterator();
            while (values.hasNext()) {
                Listener entry = values.next();
                if (entry.owner.userId == userId) { values.remove(); retireLocked(entry); }
            }
        }
    }

    private static void removeLocked(Listener entry) {
        if (LISTENERS.get(entry.binder) != entry) return;
        LISTENERS.remove(entry.binder);
        retireLocked(entry);
    }

    private static void retireLocked(Listener entry) {
        entry.active = false;
        entry.pending = false;
        if (entry.expiry != null) {
            com.nexbox.core.NexBoxCore.get().getHandler().removeCallbacks(entry.expiry);
            entry.expiry = null;
        }
        if (entry.linked) {
            entry.linked = false;
            entry.binder.unlinkToDeath(entry, 0);
        }
    }

    private static void changedLocked(int userId, long generation) {
        boolean pending = false;
        for (Listener entry : LISTENERS.values()) {
            if (!entry.dead && entry.owner.userId == userId && entry.owner.userGeneration == generation) {
                entry.pending = true;
                pending |= entry.active;
            }
        }
        if (pending) scheduleDrainLocked();
    }

    private static void scheduleDrainLocked() {
        if (!draining) {
            draining = true;
            CALLBACKS.execute(VirtualClipboard::drainChanges);
        }
    }

    private static void drainChanges() {
        while (true) {
            ArrayList<Listener> pending = new ArrayList<>();
            synchronized (LOCK) {
                for (Listener entry : LISTENERS.values()) if (entry.active && entry.pending) { entry.pending = false; pending.add(entry); }
                if (pending.isEmpty()) { draining = false; return; }
            }
            for (Listener entry : pending) {
                try {
                    boolean focused = BActivityManagerService.get().hasGuestTopResumedActivity(entry.owner);
                    boolean deliver;
                    synchronized (BPackageManagerService.get().getLifecycleLock()) {
                        boolean live = liveLocked(entry.owner);
                        synchronized (LOCK) {
                            deliver = live && focused && entry.active && !entry.dead && LISTENERS.get(entry.binder) == entry;
                            if (!live || entry.dead) removeLocked(entry);
                        }
                    }
                    if (deliver) entry.callback.onPrimaryClipChanged(entry.id, entry.callbackToken);
                } catch (RemoteException | RuntimeException failure) {
                    synchronized (LOCK) { removeLocked(entry); }
                    log("dispatch", "listenerFailed", entry.owner);
                }
            }
        }
    }

    private static void log(String action, String stage, ProcessRecord owner) {
        synchronized (VirtualClipboard.class) {
            long now = SystemClock.elapsedRealtime();
            if (now - logWindow >= 60_000) { logWindow = now; logCount = 0; }
            if (logCount++ >= 60) return;
        }
        Slog.d("VirtualClipboard", "action=" + action + " stage=" + stage + " userId=" + owner.userId
                + " generation=" + owner.userGeneration + " package=" + owner.getPackageName() + " pid=" + owner.pid);
    }

    private static final class State {
        final long generation;
        final ClipData clip;
        State(ProcessRecord owner, ClipData clip) { this.generation = owner.userGeneration; this.clip = clip; }
    }

    private static final class Listener implements IBinder.DeathRecipient {
        final ProcessRecord owner;
        final IBinder binder;
        final IBinder callbackToken;
        final IBClipboardListener callback;
        final long challenge = RANDOM.nextLong();
        final long id = RANDOM.nextLong();
        final long expiresAt = SystemClock.elapsedRealtime() + CONFIRMATION_TIMEOUT_MS;
        volatile boolean dead;
        boolean active;
        boolean pending;
        boolean linked = true;
        Runnable expiry;
        Listener(ProcessRecord owner, IBinder binder, IBinder callbackToken) {
            this.owner = owner;
            this.binder = binder;
            this.callbackToken = callbackToken;
            callback = IBClipboardListener.Stub.asInterface(binder);
        }
        @Override public void binderDied() {
            dead = true;
            synchronized (LOCK) { removeLocked(this); }
        }
    }
}
