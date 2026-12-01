package com.nexbox.core.core.system.am;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.Signature;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import androidx.core.content.PermissionChecker;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.system.BProcessManagerService;
import com.nexbox.core.core.system.ProcessRecord;
import com.nexbox.core.core.system.pm.BPackage;
import com.nexbox.core.core.system.pm.BPackageSettings;
import com.nexbox.core.core.system.pm.BPackageManagerService;
import com.nexbox.core.core.system.pm.PackageMonitor;
import com.nexbox.core.core.system.user.BUserInfo;
import com.nexbox.core.core.system.user.BUserManagerService;
import com.nexbox.core.entity.am.PendingResultData;
import com.nexbox.core.entity.am.ReceiverData;
import com.nexbox.core.utils.Slog;
import com.nexbox.core.utils.compat.PackageSignaturesCompat;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

/** Owns host carrier results and individual virtual receiver lifetimes. */
public final class BroadcastManager implements PackageMonitor {
    public static final int TIMEOUT = 9000;
    private static final int PRIVATE_BATCH_TIMEOUT = 55_000;
    private static BroadcastManager instance;
    private final BPackageManagerService packages;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private final Handler dispatch;
    private final String carrierAction = NexBoxCore.getHostPkg() + ".broadcast." + UUID.randomUUID();
    private final Map<String, Request> tickets = new HashMap<>();
    private final Map<String, List<BroadcastReceiver>> registrations = new HashMap<>();
    private final Map<IBinder, Dynamic> dynamic = new HashMap<>();
    private final Map<IBinder, Delivery> deliveries = new HashMap<>();
    private final Set<Batch> batches = new HashSet<>();
    private final MicrophoneMuteSignalRelay microphoneMuteSignal = new MicrophoneMuteSignalRelay();
    private long logWindow;
    private int logCount;

    public static synchronized BroadcastManager startSystem(BActivityManagerService ams, BPackageManagerService pm) {
        if (instance == null) instance = new BroadcastManager(pm);
        return instance;
    }

    private BroadcastManager(BPackageManagerService pm) {
        packages = pm;
        HandlerThread thread = new HandlerThread("NexBoxBroadcasts");
        thread.start();
        dispatch = new Handler(thread.getLooper());
    }

    public void startup() {
        BroadcastReceiver carrier = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                Request request;
                synchronized (BroadcastManager.this) { request = tickets.remove(intent.getStringExtra("ticket")); }
                if (request == null || !valid(request.userId, request.generation)
                        || request.origin == null || !live(request.origin)) return;
                enqueueHost(request, this, null);
            }
        };
        Context context = NexBoxCore.getContext();
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(carrier, new IntentFilter(carrierAction), Context.RECEIVER_NOT_EXPORTED);
        else context.registerReceiver(carrier, new IntentFilter(carrierAction));
        packages.addPackageMonitor(this);
        for (BPackageSettings setting : packages.getBPackageSettings()) dispatch.post(() -> refreshPackage(setting.pkg.packageName));
    }

    private boolean valid(int userId, long generation) {
        BUserInfo user = BUserManagerService.get().getUserInfo(userId);
        return user != null && generation > 0 && user.createTime == generation;
    }

    private ProcessRecord caller() {
        ProcessRecord process = BProcessManagerService.get().findProcessByPid(Binder.getCallingPid());
        if (Binder.getCallingUid() != NexBoxCore.getHostUid() || process == null || !live(process)) throw new SecurityException("Invalid broadcast caller");
        return process;
    }

    private boolean live(ProcessRecord process) {
        return process.bActivityThread != null && process.bActivityThread.asBinder().isBinderAlive()
                && BProcessManagerService.get().findProcessByPid(process.pid) == process
                && valid(process.userId, process.userGeneration)
                && packages.getPackageInfo(process.getPackageName(), 0, process.userId) != null;
    }

    public Intent prepare(Intent intent, String type, String[] permissions, String[] excludedPermissions, String[] excludedPackages, int userId) {
        ProcessRecord sender = caller();
        if (userId != sender.userId || intent == null) throw new SecurityException("Broadcast user mismatch");
        if (isProtected(intent.getAction())) throw new SecurityException("Protected broadcast");
        Request request = new Request(intent, type, permissions, sender.userId, sender.userGeneration, sender.getPackageName(), excludedPermissions, excludedPackages);
        request.origin = sender;
        String ticket = UUID.randomUUID().toString();
        synchronized (this) {
            if (tickets.size() >= 256) throw new IllegalStateException("Too many pending broadcasts");
            tickets.put(ticket, request);
        }
        timer.postDelayed(() -> { synchronized (BroadcastManager.this) { tickets.remove(ticket); } }, TIMEOUT);
        return new Intent(carrierAction).setPackage(NexBoxCore.getHostPkg()).putExtra("ticket", ticket);
    }

    public int send(Intent intent, String type, String[] permissions, String[] excludedPermissions,
            String[] excludedPackages, PendingResultData initial, IBinder resultReceiver, int userId)
            throws RemoteException {
        ProcessRecord sender = caller();
        if (sender.userId != userId || intent == null || initial == null) {
            throw new SecurityException("Broadcast user or initial result is invalid");
        }
        if (isProtected(intent.getAction())) throw new SecurityException("Protected broadcast");
        Request request = new Request(intent, type, permissions, sender.userId,
                sender.userGeneration, sender.getPackageName(), excludedPermissions, excludedPackages);
        request.origin = sender;
        request.resultReceiver = resultReceiver;
        PendingResultData pending = new PendingResultData();
        // Never trust a caller-supplied completion token, abort state, receiver type or sender.
        pending.mOrderedHint = initial.mOrderedHint;
        pending.mResultCode = initial.mResultCode;
        pending.mResultData = initial.mResultData;
        pending.mResultExtras = initial.mResultExtras == null ? null : new Bundle(initial.mResultExtras);
        pending.mSendingUser = sender.userId;
        pending.mUserGeneration = sender.userGeneration;
        pending.mFlags = intent.getFlags();
        enqueueResolved(request, pending, null, null);
        logLifecycle(() -> "action=sendBroadcast stage=accepted userId=" + userId
                + " generation=" + sender.userGeneration + " package=" + sender.getPackageName()
                + " ordered=" + pending.mOrderedHint + " finalReceiver=" + (resultReceiver != null));
        return 0; // ActivityManager.BROADCAST_SUCCESS: accepted, not receiver completion.
    }

    private boolean isProtected(String action) {
        try {
            Class<?> globals = Class.forName("android.app.AppGlobals", false, IBinder.class.getClassLoader());
            Class<?> manager = Class.forName("android.content.pm.IPackageManager", false, IBinder.class.getClassLoader());
            java.lang.reflect.Method getManager = platformMethod(globals, "getPackageManager");
            java.lang.reflect.Method query = platformMethod(manager, "isProtectedBroadcast", String.class);
            Object pm = getManager.invoke(null);
            if (pm == null || query.getReturnType() != boolean.class) {
                throw new IllegalStateException("Broadcast protection service unavailable");
            }
            return Boolean.TRUE.equals(query.invoke(pm, action));
        } catch (ReflectiveOperationException failure) {
            throw new SecurityException("Cannot verify broadcast protection", failure);
        }
    }

    private static java.lang.reflect.Method platformMethod(Class<?> type, String name, Class<?>... args)
            throws ReflectiveOperationException {
        java.lang.reflect.Method method;
        try {
            method = type.getMethod(name, args);
            method.setAccessible(true);
            return method;
        } catch (NoSuchMethodException | RuntimeException hidden) {
            method = HiddenApiBypass.getDeclaredMethod(type, name, args);
        }
        method.setAccessible(true);
        return method;
    }

    public void registerDynamic(IBinder binder, IntentFilter filter, String permission, int flags) throws RemoteException {
        ProcessRecord process = caller();
        if (binder == null || filter == null) throw new IllegalArgumentException("Missing receiver");
        if (binder.equals(process.bActivityThread.asBinder())) {
            throw new IllegalArgumentException("An application-thread Binder is not a registered receiver");
        }
        if ((flags & (Context.RECEIVER_EXPORTED | Context.RECEIVER_NOT_EXPORTED))
                == (Context.RECEIVER_EXPORTED | Context.RECEIVER_NOT_EXPORTED) || (flags & ~7) != 0) {
            throw new IllegalArgumentException("Invalid receiver export flags");
        }
        if (MicrophoneMuteSignalRelay.observes(filter)) {
            if (!isProtected(android.media.AudioManager.ACTION_MICROPHONE_MUTE_CHANGED)) {
                throw new SecurityException("Microphone state signal is not protected by this platform");
            }
            // Never hold the dynamic registry monitor while registering with system_server.
            microphoneMuteSignal.ensureRegistered(dispatch, this::microphoneMuteChanged);
        }
        synchronized (this) {
            Dynamic current = dynamic.get(binder);
            if (current != null) {
                if (current.owner != process) throw new SecurityException("Receiver owner mismatch");
                for (Filter previous : current.filters) {
                    if (previous.flags == flags && Objects.equals(previous.permission, permission)
                            && sameFilter(previous.intent, filter)) return;
                }
                if (current.filters.size() >= 128) throw new IllegalStateException("Too many receiver filters");
                current.filters.add(new Filter(filter, permission, flags));
                return;
            }
            Dynamic registration = new Dynamic(binder, process);
            if (dynamic.size() >= 1024 || dynamic.values().stream().filter(entry -> entry.owner == process).count() >= 256) {
                throw new IllegalStateException("Too many registered broadcast receivers");
            }
            registration.filters.add(new Filter(filter, permission, flags));
            registration.death = () -> retireDynamic(registration);
            binder.linkToDeath(registration.death, 0);
            registration.processBinder = process.bActivityThread.asBinder();
            try {
                registration.processBinder.linkToDeath(registration.death, 0);
            } catch (RemoteException | RuntimeException failure) {
                binder.unlinkToDeath(registration.death, 0);
                throw failure;
            }
            dynamic.put(binder, registration);
        }
    }

    private void microphoneMuteChanged() {
        Set<ProcessRecord> owners = new HashSet<>();
        synchronized (this) {
            for (Dynamic registration : dynamic.values()) {
                for (Filter filter : registration.filters) {
                    if (MicrophoneMuteSignalRelay.observes(filter.intent)) {
                        owners.add(registration.owner);
                        break;
                    }
                }
            }
        }
        Map<Integer, Long> recipients = new HashMap<>();
        for (ProcessRecord owner : owners) {
            if (live(owner)) recipients.put(owner.userId, owner.userGeneration);
        }
        // Registered-only prevents creating guest processes or delivering this signal to a
        // manifest receiver. The existing queue rechecks exact Dynamic/ProcessRecord lifetimes.
        for (Map.Entry<Integer, Long> recipient : recipients.entrySet()) {
            if (!valid(recipient.getKey(), recipient.getValue())) continue;
            enqueue(new Request(MicrophoneMuteSignalRelay.signal(), null, null,
                    recipient.getKey(), recipient.getValue(), null), new PendingResultData(), null);
        }
    }

    void dispatchPending(Intent intent, int userId, long generation, String creator, BroadcastReceiver receiver) {
        if (!valid(userId, generation) || isProtected(intent.getAction())) throw new SecurityException("Invalid pending broadcast");
        Request request = new Request(intent, intent.getType(), null, userId, generation, creator);
        request.pendingReceipt = receiver != null;
        if (receiver == null) enqueue(request, new PendingResultData(), null);
        else enqueueHost(request, receiver, null);
    }

    private void retireDynamic(Dynamic registration) {
        synchronized (this) {
            if (dynamic.get(registration.binder) != registration) return;
            dynamic.remove(registration.binder);
            unlinkDynamic(registration);
            for (Delivery delivery : new ArrayList<>(deliveries.values())) {
                if (delivery.target.dynamic == registration) complete(delivery, null, "receiverDied");
            }
        }
    }

    private static void unlinkDynamic(Dynamic registration) {
        registration.binder.unlinkToDeath(registration.death, 0);
        if (registration.processBinder != null) registration.processBinder.unlinkToDeath(registration.death, 0);
    }

    private static boolean sameFilter(IntentFilter first, IntentFilter second) {
        Parcel a = Parcel.obtain();
        Parcel b = Parcel.obtain();
        try {
            first.writeToParcel(a, 0);
            second.writeToParcel(b, 0);
            return Arrays.equals(a.marshall(), b.marshall());
        } finally {
            a.recycle();
            b.recycle();
        }
    }

    public void unregisterDynamic(IBinder binder) {
        ProcessRecord process = caller();
        synchronized (this) {
            Dynamic registration = dynamic.get(binder);
            if (registration != null && registration.owner != process) throw new SecurityException("Receiver owner mismatch");
            dynamic.remove(binder);
            if (registration != null) unlinkDynamic(registration);
            for (Delivery delivery : new ArrayList<>(deliveries.values())) {
                // Already-dispatched goAsync results retain their own lifetime until finish/death.
                if (registration != null && delivery.target.dynamic == registration && delivery.owner == null) {
                    complete(delivery, null, "unregistered");
                }
            }
        }
    }

    boolean hasPermission(String packageName, String permission, int userId) {
        if (permission == null) return true;
        if (!guestDeclaresPermission(packageName, permission, userId)) return false;
        PermissionInfo platformPermission = platformPermission(permission);
        if (platformPermission != null) {
            if (NexBoxCore.getPackageManager().checkPermission(permission, NexBoxCore.getHostPkg())
                    == PackageManager.PERMISSION_GRANTED) return true;
            if ("android".equals(platformPermission.packageName)) return false;
        }
        return hasVirtualPermission(packageName, permission, userId, platformPermission);
    }

    private boolean guestDeclaresPermission(String packageName, String permission, int userId) {
        PackageInfo info = packages.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS, userId);
        return info != null && info.requestedPermissions != null
                && Arrays.asList(info.requestedPermissions).contains(permission);
    }

    private PermissionInfo platformPermission(String permission) {
        try {
            return NexBoxCore.getPackageManager().getPermissionInfo(permission, 0);
        } catch (PackageManager.NameNotFoundException virtualPermission) {
            return null;
        }
    }

    private boolean hasVirtualPermission(String packageName, String permission, int userId,
            PermissionInfo platformPermission) {
        for (BPackageSettings owner : packages.getBPackageSettings()) {
            if (!owner.getInstalled(userId)) continue;
            PackageInfo issuer = packages.getPackageInfo(owner.pkg.packageName,
                    PackageManager.GET_PERMISSIONS | PackageSignaturesCompat.LEGACY_QUERY_FLAG, userId);
            if (issuer == null || issuer.permissions == null) continue;
            for (PermissionInfo declared : issuer.permissions) {
                if (!permission.equals(declared.name)) continue;
                Signature[] issuerSignatures = PackageSignaturesCompat.readLegacy(issuer);
                if (platformPermission != null) {
                    // A cloned permission owner may grant its own signature permission inside
                    // the group, but another guest cannot squat on a host permission name.
                    if (!issuer.packageName.equals(platformPermission.packageName)
                            || declared.getProtection() != platformPermission.getProtection()
                            || declared.getProtectionFlags() != platformPermission.getProtectionFlags()) continue;
                    try {
                        PackageInfo realIssuer = NexBoxCore.getPackageManager().getPackageInfo(
                                issuer.packageName, PackageManager.GET_SIGNING_CERTIFICATES);
                        if (issuerSignatures == null || issuerSignatures.length == 0
                                || !Arrays.equals(issuerSignatures,
                                        PackageSignaturesCompat.platformLegacyView(realIssuer.signingInfo))) return false;
                    } catch (PackageManager.NameNotFoundException missingIssuer) { return false; }
                }
                int protection = declared.getProtection();
                if (protection == PermissionInfo.PROTECTION_NORMAL) return true;
                if (protection == PermissionInfo.PROTECTION_SIGNATURE) {
                    PackageInfo recipient = packages.getPackageInfo(packageName, PackageSignaturesCompat.LEGACY_QUERY_FLAG, userId);
                    Signature[] recipientSignatures = PackageSignaturesCompat.readLegacy(recipient);
                    return recipient != null && issuerSignatures != null && issuerSignatures.length > 0
                            && recipientSignatures != null && Arrays.equals(issuerSignatures, recipientSignatures);
                }
                return false; // No synthetic dangerous/privileged grants.
            }
        }
        return false;
    }

    boolean hasPermission(ProcessRecord caller, String permission, int userId) {
        if (caller == null || caller.userId != userId || caller.uid != NexBoxCore.getHostUid()) return false;
        if (permission == null) return true;
        if (!guestDeclaresPermission(caller.getPackageName(), permission, userId)) return false;
        PermissionInfo platformPermission = platformPermission(permission);
        if (platformPermission == null || !"android".equals(platformPermission.packageName)) {
            return hasVirtualPermission(caller.getPackageName(), permission, userId, platformPermission);
        }
        if (NexBoxCore.getPackageManager().checkPermission(permission, NexBoxCore.getHostPkg())
                != PackageManager.PERMISSION_GRANTED) return false;
        Context context = NexBoxCore.getContext();
        if (context == null || !NexBoxCore.getHostPkg().equals(context.getPackageName())) return false;
        return PermissionChecker.checkPermission(context, permission, caller.pid,
                NexBoxCore.getHostUid(), NexBoxCore.getHostPkg()) == PermissionChecker.PERMISSION_GRANTED;
    }

    private boolean permitted(Request request, String targetPackage, boolean exported, String permission) {
        if (request.excludedPackages != null && Arrays.asList(request.excludedPackages).contains(targetPackage)) return false;
        if (request.excludedPermissions != null) for (String excluded : request.excludedPermissions) {
            if (excluded != null && hasPermission(targetPackage, excluded, request.userId)) return false;
        }
        if (request.sender == null) return true; // Only local service/system bridges create these.
        if (!request.sender.equals(targetPackage) && (!exported || !hasPermission(request.sender, permission, request.userId))) return false;
        if (request.permissions != null) for (String required : request.permissions) {
            if (!hasPermission(targetPackage, required, request.userId)) return false;
        }
        return true;
    }

    private void enqueue(Request request, PendingResultData pending, ComponentName only) {
        enqueue(request, pending, only, null);
    }

    private void enqueueHost(Request request, BroadcastReceiver receiver, ComponentName only) {
        HostBroadcastResult host = new HostBroadcastResult(receiver.goAsync());
        PendingResultData pending;
        try {
            pending = host.snapshot();
        } catch (RuntimeException | Error failure) {
            finishHost(host, null, "snapshotFailed");
            Slog.e("BroadcastManager", "action=deliverBroadcast stage=hostSnapshot result=failed", failure);
            return;
        }
        enqueue(request, pending, only, host);
    }

    private void enqueue(Request request, PendingResultData pending, ComponentName only, HostBroadcastResult host) {
        boolean queued = false;
        try {
            enqueueResolved(request, pending, only, host);
            queued = true;
        } catch (RuntimeException | android.os.RemoteException failure) {
            Slog.e("BroadcastManager", "Cannot resolve virtual broadcast", failure);
        } finally {
            if (!queued) finishHost(host, pending, "enqueueFailed",
                    request.pendingReceipt ? request.intent : null, false);
        }
    }

    private void enqueueResolved(Request request, PendingResultData pending, ComponentName only,
                                 HostBroadcastResult host) throws android.os.RemoteException {
        ArrayList<Target> targets = new ArrayList<>();
        if (valid(request.userId, request.generation)) {
            List<ResolveInfo> resolved = (request.intent.getFlags() & Intent.FLAG_RECEIVER_REGISTERED_ONLY) != 0
                    ? java.util.Collections.emptyList()
                    : packages.queryBroadcastReceivers(request.intent, PackageManager.GET_META_DATA, request.type, request.userId);
            Set<ComponentName> seen = new HashSet<>();
            for (ResolveInfo resolve : resolved) {
                ActivityInfo info = resolve.activityInfo;
                if (info == null) continue;
                ComponentName component = new ComponentName(info.packageName, info.name);
                if ((only != null && !only.equals(component)) || !seen.add(component)
                        || !permitted(request, info.packageName, info.exported, info.permission)) continue;
                targets.add(new Target(info, null, resolve.priority));
            }
            if (only == null && request.intent.getComponent() == null) {
                Map<Dynamic, List<Filter>> snapshot = new HashMap<>();
                synchronized (this) {
                    for (Dynamic receiver : dynamic.values()) snapshot.put(receiver, new ArrayList<>(receiver.filters));
                }
                for (Map.Entry<Dynamic, List<Filter>> entry : snapshot.entrySet()) {
                    Dynamic receiver = entry.getKey();
                    if (receiver.owner.userId != request.userId || receiver.owner.userGeneration != request.generation
                            || (request.intent.getPackage() != null && !request.intent.getPackage().equals(receiver.owner.getPackageName()))) continue;
                    Integer priority = null;
                    for (Filter filter : entry.getValue()) {
                        if (filter.intent.match(request.intent.getAction(), request.type, request.intent.getScheme(), request.intent.getData(), request.intent.getCategories(), "NexBox") >= 0
                                && permitted(request, receiver.owner.getPackageName(), (filter.flags & Context.RECEIVER_EXPORTED) != 0, filter.permission)) {
                            priority = priority == null ? filter.intent.getPriority() : Math.max(priority, filter.intent.getPriority());
                        }
                    }
                    if (priority != null) targets.add(new Target(null, receiver, priority));
                }
            }
        }
        targets.sort((a, b) -> Integer.compare(b.priority, a.priority));
        if (targets.size() > 1024) throw new IllegalStateException("Too many broadcast targets");
        Batch batch = new Batch(request, pending, targets, host);
        synchronized (this) {
            if (batches.size() >= 256) throw new IllegalStateException("Too many active broadcasts");
            batches.add(batch);
        }
        if (!timer.postDelayed(batch.timeout, host == null ? PRIVATE_BATCH_TIMEOUT : TIMEOUT)) {
            synchronized (this) { batches.remove(batch); }
            throw new IllegalStateException("Broadcast timer unavailable");
        }
        if (!dispatch.post(() -> advance(batch))) {
            timer.removeCallbacks(batch.timeout);
            synchronized (this) { batches.remove(batch); }
            throw new IllegalStateException("Broadcast dispatch queue unavailable");
        }
    }

    private void advance(Batch batch) {
        ArrayList<Delivery> ready = new ArrayList<>();
        boolean shouldClose;
        synchronized (this) {
            if (batch.finished) return;
            shouldClose = !valid(batch.request.userId, batch.request.generation);
            if (!shouldClose) for (int index : batch.sequence.take(batch.pending.mAbortBroadcast)) {
                Target target = index == BroadcastQueueState.FINAL
                        ? new Target(new Dynamic(batch.request.resultReceiver, batch.request.origin))
                        : batch.targets.get(index);
                Delivery delivery = new Delivery(batch, target, index);
                deliveries.put(delivery.token, delivery);
                batch.active.add(delivery);
                ready.add(delivery);
            }
            shouldClose |= batch.sequence.finished();
        }
        if (shouldClose) { close(batch); return; }
        for (Delivery delivery : ready) deliver(delivery);
    }

    private void deliver(Delivery delivery) {
        Request request = delivery.batch.request;
        try {
            synchronized (this) {
                if (delivery.batch.finished || deliveries.get(delivery.token) != delivery) return;
                if (delivery.target.dynamic != null && !delivery.target.finalReceiver
                        && dynamic.get(delivery.target.dynamic.binder) != delivery.target.dynamic) {
                    complete(delivery, null);
                    return;
                }
            }
            if (!timer.postDelayed(delivery.timeout, TIMEOUT)) {
                throw new IllegalStateException("Broadcast delivery timer unavailable");
            }
            ActivityInfo receiverInfo = delivery.target.info;
            synchronized (packages.getLifecycleLock()) {
                if (!valid(request.userId, request.generation)) { complete(delivery, null); return; }
                if (receiverInfo != null) {
                    receiverInfo = resolveDeliveryReceiver(request, receiverInfo);
                    if (receiverInfo == null) { complete(delivery, null); return; }
                }
            }

            ProcessRecord process = delivery.target.dynamic == null
                    ? BProcessManagerService.get().startProcessLocked(receiverInfo.packageName,
                    receiverInfo.processName, request.userId, -1, android.os.Process.myPid(), request.generation)
                    : delivery.target.dynamic.owner;

            ReceiverData data = new ReceiverData();
            synchronized (packages.getLifecycleLock()) {
                if (!valid(request.userId, request.generation)) { complete(delivery, null); return; }
                // Manifest permissions and receiver definitions may change while the
                // process connects. The queue token alone does not authorize a stale target.
                if (receiverInfo != null) {
                    receiverInfo = resolveDeliveryReceiver(request, receiverInfo);
                    if (receiverInfo == null || process == null
                            || !Objects.equals(receiverInfo.processName, process.processName)) {
                        complete(delivery, null);
                        return;
                    }
                }
                synchronized (this) {
                    if (delivery.batch.finished || deliveries.get(delivery.token) != delivery) return;
                    if (delivery.target.dynamic != null && !delivery.target.finalReceiver
                            && (dynamic.get(delivery.target.dynamic.binder) != delivery.target.dynamic
                            || !dynamicDeliveryPermitted(request, delivery.target.dynamic))) {
                        complete(delivery, null);
                        return;
                    }
                    if (process == null || process.userId != request.userId
                            || process.userGeneration != request.generation || !live(process)) {
                        complete(delivery, null);
                        return;
                    }
                    delivery.owner = process;
                    delivery.processBinder = process.bActivityThread.asBinder();
                    delivery.death = () -> complete(delivery, null, "processDied");
                    delivery.processBinder.linkToDeath(delivery.death, 0);
                    data.intent = new Intent(request.intent);
                    data.activityInfo = receiverInfo;
                    data.data = delivery.batch.pending.copyForReceiver(delivery.token);
                    // abortBroadcast only suppresses ordinary receivers, never the final result.
                    if (delivery.target.finalReceiver) data.data.mAbortBroadcast = false;
                    if (delivery.target.finalReceiver) data.data.mOrderedHint = false;
                    data.data.mSendingUser = request.userId;
                    data.data.mUserGeneration = request.generation;
                    delivery.resultId = data.data.mBToken;
                }
            }
            if (delivery.target.dynamic == null) process.bActivityThread.scheduleReceiver(data);
            else process.bActivityThread.scheduleRegisteredReceiver(delivery.target.dynamic.binder, data);
        } catch (Throwable failure) {
            Slog.w("BroadcastManager", "action=deliverBroadcast stage=dispatch result=failed reason="
                    + failure.getClass().getSimpleName());
            complete(delivery, null, "dispatchFailed");
        }
    }

    private ActivityInfo resolveDeliveryReceiver(Request request, ActivityInfo expected) throws RemoteException {
        ComponentName component = new ComponentName(expected.packageName, expected.name);
        for (ResolveInfo candidate : packages.queryBroadcastReceivers(request.intent,
                PackageManager.GET_META_DATA, request.type, request.userId)) {
            ActivityInfo info = candidate == null ? null : candidate.activityInfo;
            if (info != null && component.equals(new ComponentName(info.packageName, info.name))) {
                return permitted(request, info.packageName, info.exported, info.permission) ? info : null;
            }
        }
        return null;
    }

    private boolean dynamicDeliveryPermitted(Request request, Dynamic receiver) {
        for (Filter filter : receiver.filters) {
            if (filter.intent.match(request.intent.getAction(), request.type, request.intent.getScheme(),
                    request.intent.getData(), request.intent.getCategories(), "NexBox") >= 0
                    && permitted(request, receiver.owner.getPackageName(),
                    (filter.flags & Context.RECEIVER_EXPORTED) != 0, filter.permission)) return true;
        }
        return false;
    }

    public void finish(PendingResultData result) {
        if (result == null || !result.mFinished) return;
        ProcessRecord caller = BProcessManagerService.get().findProcessByPid(Binder.getCallingPid());
        if (Binder.getCallingUid() != NexBoxCore.getHostUid() || caller == null || !live(caller)) return;
        synchronized (this) {
            Delivery delivery = deliveries.get(result.mToken);
            if (delivery == null || delivery.owner != caller
                    || !Objects.equals(delivery.resultId, result.mBToken)
                    || result.mUserGeneration != caller.userGeneration
                    || !valid(caller.userId, caller.userGeneration)) return;
            complete(delivery, result);
        }
    }

    public boolean isDeliveryCurrent(IBinder token, String resultId, long generation) {
        ProcessRecord process = caller();
        synchronized (this) {
            Delivery delivery = deliveries.get(token);
            return delivery != null && delivery.owner == process && !delivery.batch.finished
                    && Objects.equals(delivery.resultId, resultId)
                    && process.userGeneration == generation
                    && delivery.batch.request.generation == generation;
        }
    }

    private void complete(Delivery delivery, PendingResultData result) {
        complete(delivery, result, result == null ? "skipped"
                : result.mDeliveryFailed ? "deliveryFailed"
                : result.mDeliverySkipped ? "unregistered" : "receiverFinished");
    }

    private synchronized void complete(Delivery delivery, PendingResultData result, String outcome) {
        if (deliveries.remove(delivery.token) != delivery) return;
        timer.removeCallbacks(delivery.timeout);
        if (delivery.processBinder != null && delivery.death != null) delivery.processBinder.unlinkToDeath(delivery.death, 0);
        Batch batch = delivery.batch;
        batch.active.remove(delivery);
        batch.sequence.complete(delivery.index);
        if ("receiverTimeout".equals(outcome) || "processDied".equals(outcome)
                || "receiverDied".equals(outcome) || "dispatchFailed".equals(outcome)
                || "deliveryFailed".equals(outcome)) batch.unconfirmed = true;
        if (result != null && batch.pending.mOrderedHint && !delivery.target.finalReceiver) {
            batch.pending.mResultCode = result.mResultCode;
            batch.pending.mResultData = result.mResultData;
            batch.pending.mResultExtras = result.mResultExtras == null ? null : new Bundle(result.mResultExtras);
            batch.pending.mAbortBroadcast = result.mAbortBroadcast && (batch.request.intent.getFlags() & Intent.FLAG_RECEIVER_NO_ABORT) == 0;
        }
        logLifecycle(() -> "action=finishBroadcast stage=receiverReleased userId="
                + batch.request.userId + " generation=" + batch.request.generation
                + " kind=" + (delivery.target.finalReceiver ? "final" : delivery.target.dynamic == null ? "manifest" : "dynamic")
                + " outcome=" + outcome);
        if (batch.pending.mOrderedHint || batch.active.isEmpty()) {
            if (!dispatch.post(() -> advance(batch))) {
                // HandlerThread is process-owned and never intentionally stopped. Failure is
                // unconfirmed; retain the host deadline rather than call Binder while locked.
                Slog.w("BroadcastManager", "action=finishBroadcast stage=queueUnavailable result=unconfirmed");
            }
        }
    }

    private void logLifecycle(java.util.function.Supplier<String> message) {
        if (!Slog.isLoggable("BroadcastManager", android.util.Log.DEBUG)) return;
        synchronized (this) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - logWindow >= 60_000) { logWindow = now; logCount = 0; }
            if (logCount++ >= 60) return;
        }
        Slog.dLazy("BroadcastManager", message);
    }

    private void close(Batch batch) {
        boolean receiptConfirmed;
        synchronized (this) {
            if (batch.finished) return;
            receiptConfirmed = batch.sequence.finished() && batch.active.isEmpty()
                    && valid(batch.request.userId, batch.request.generation)
                    && !batch.unconfirmed;
            batch.finished = true;
            batch.sequence.close();
            batches.remove(batch);
            timer.removeCallbacks(batch.timeout);
            for (Delivery delivery : new ArrayList<>(batch.active)) {
                deliveries.remove(delivery.token);
                timer.removeCallbacks(delivery.timeout);
                if (delivery.processBinder != null && delivery.death != null) delivery.processBinder.unlinkToDeath(delivery.death, 0);
            }
            batch.active.clear();
        }
        // The OS Binder call must not hold the virtual broadcast registry lock.
        finishHost(batch.host, batch.pending, "batchClosed",
                batch.request.pendingReceipt ? batch.request.intent : null, receiptConfirmed);
    }

    private static void finishHost(HostBroadcastResult host, PendingResultData state, String reason) {
        finishHost(host, state, reason, null, true);
    }

    private static void finishHost(HostBroadcastResult host, PendingResultData state, String reason,
            Intent dispatched, boolean confirmed) {
        if (host == null) return;
        try {
            if (host.finish(state, dispatched, confirmed)) {
                Slog.dLazy("BroadcastManager", () -> "action=finishBroadcast stage=hostFinishRequested reason=" + reason);
            }
        } catch (Throwable failure) {
            Slog.e("BroadcastManager", "action=finishBroadcast stage=hostFinish reason=" + reason + " result=failed", failure);
        }
    }

    /** Local server entry; deliberately absent from the Binder interface. */
    public void sendSystemBroadcast(Intent intent, int userId, long generation) {
        if (valid(userId, generation)) enqueue(new Request(intent, intent.getType(), null, userId, generation, null), new PendingResultData(), null);
    }

    private void registerPackage(BPackageSettings setting) {
        unregisterPackage(setting.pkg.packageName);
        List<BroadcastReceiver> list = new ArrayList<>();
        registrations.put(setting.pkg.packageName, list);
        for (BUserInfo user : BUserManagerService.get().getUsers()) {
            if (!setting.getInstalled(user.id)) continue;
            for (BPackage.Activity receiver : setting.pkg.receivers) {
                ActivityInfo info = packages.getReceiverInfo(new ComponentName(setting.pkg.packageName, receiver.info.name), 0, user.id);
                if (info == null) continue;
                final Set<String> protectedActions = new HashSet<>();
                for (BPackage.ActivityIntentInfo filter : receiver.intents) {
                    for (int i = 0; i < filter.intentFilter.countActions(); i++) {
                        String action = filter.intentFilter.getAction(i);
                        if (Build.VERSION.SDK_INT < 33 && !info.exported && isProtected(action)) protectedActions.add(action);
                    }
                }
                if (Build.VERSION.SDK_INT < 33 && !info.exported && protectedActions.isEmpty()) continue;
                final ComponentName target = new ComponentName(info.packageName, info.name);
                // Reusing one receiver binder lets Android deduplicate overlapping filters.
                BroadcastReceiver proxy = new BroadcastReceiver() {
                    @Override public void onReceive(Context context, Intent intent) {
                        if (!valid(user.id, user.createTime)) return;
                        // Before Android 13 the OS has no NOT_EXPORTED registration flag;
                        // only protected system actions can safely cross this boundary.
                        if (Build.VERSION.SDK_INT < 33 && !info.exported && !protectedActions.contains(intent.getAction())) return;
                        enqueueHost(new Request(intent, intent.getType(), null, user.id, user.createTime, null), this, target);
                    }
                };
                boolean registered = false;
                for (BPackage.ActivityIntentInfo filter : receiver.intents) {
                    boolean hasProtected = false;
                    for (int i = 0; i < filter.intentFilter.countActions(); i++) {
                        if (protectedActions.contains(filter.intentFilter.getAction(i))) hasProtected = true;
                    }
                    if (Build.VERSION.SDK_INT < 33 && !info.exported && !hasProtected) continue;
                    IntentFilter system = new IntentFilter(filter.intentFilter);
                    Context context = NexBoxCore.getContext();
                    try {
                        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(proxy, system, info.permission, null,
                                info.exported ? Context.RECEIVER_EXPORTED : Context.RECEIVER_NOT_EXPORTED);
                        else context.registerReceiver(proxy, system, info.permission, null);
                        if (!registered) { list.add(proxy); registered = true; }
                    } catch (RuntimeException failure) { Slog.e("BroadcastManager", "Cannot register system receiver", failure); }
                }
            }
        }
    }

    private void unregisterPackage(String packageName) {
        List<BroadcastReceiver> old = registrations.remove(packageName);
        if (old == null) return;
        for (BroadcastReceiver receiver : old) {
            try { NexBoxCore.getContext().unregisterReceiver(receiver); }
            catch (IllegalArgumentException alreadyRemoved) { Slog.w("BroadcastManager", "Receiver already removed"); }
        }
    }

    @Override public void onPackageInstalled(String packageName, int userId) {
        dispatch.post(() -> refreshPackage(packageName));
    }
    @Override public void onPackageUninstalled(String packageName, boolean removeApp, int userId) {
        dispatch.post(() -> refreshPackage(packageName));
    }
    private void refreshPackage(String packageName) {
        unregisterPackage(packageName);
        BPackageSettings setting = packages.getBPackageSetting(packageName);
        if (setting != null) {
            try { registerPackage(setting); }
            catch (RuntimeException failure) { Slog.e("BroadcastManager", "Cannot refresh broadcast registrations", failure); }
        }
    }

    private static final class Request {
        final Intent intent; final String type; final String[] permissions; final int userId; final long generation; final String sender;
        final String[] excludedPermissions; final String[] excludedPackages;
        ProcessRecord origin; // Captured server-side; never taken from caller-supplied extras.
        IBinder resultReceiver;
        boolean pendingReceipt;
        Request(Intent intent, String type, String[] permissions, int userId, long generation, String sender) {
            this(intent, type, permissions, userId, generation, sender, null, null);
        }
        Request(Intent intent, String type, String[] permissions, int userId, long generation, String sender, String[] excludedPermissions, String[] excludedPackages) {
            this.intent = new Intent(intent); this.type = type; this.permissions = permissions == null ? null : permissions.clone();
            this.userId = userId; this.generation = generation; this.sender = sender;
            this.excludedPermissions = excludedPermissions == null ? null : excludedPermissions.clone();
            this.excludedPackages = excludedPackages == null ? null : excludedPackages.clone();
        }
    }
    private static final class Filter {
        final IntentFilter intent; final String permission; final int flags;
        Filter(IntentFilter intent, String permission, int flags) { this.intent = new IntentFilter(intent); this.permission = permission; this.flags = flags; }
    }
    private static final class Dynamic {
        final IBinder binder; final ProcessRecord owner; final List<Filter> filters = new ArrayList<>();
        IBinder processBinder;
        IBinder.DeathRecipient death;
        Dynamic(IBinder binder, ProcessRecord owner) { this.binder = binder; this.owner = owner; }
    }
    private static final class Target {
        final ActivityInfo info; final Dynamic dynamic; final int priority;
        final boolean finalReceiver;
        Target(ActivityInfo info, Dynamic dynamic, int priority) { this.info = info; this.dynamic = dynamic; this.priority = priority; finalReceiver = false; }
        Target(Dynamic result) { info = null; dynamic = result; priority = 0; finalReceiver = true; }
    }
    private final class Batch {
        final Request request; final PendingResultData pending; final List<Target> targets; final Set<Delivery> active = new HashSet<>();
        final HostBroadcastResult host;
        final BroadcastQueueState sequence;
        volatile boolean finished;
        boolean unconfirmed;
        final Runnable timeout;
        Batch(Request request, PendingResultData pending, List<Target> targets, HostBroadcastResult host) {
            this.request = request; this.pending = pending; this.targets = targets;
            this.host = host;
            sequence = new BroadcastQueueState(targets.size(), pending.mOrderedHint, request.resultReceiver != null);
            timeout = () -> {
                Slog.w("BroadcastManager", "action=finishBroadcast stage=batchDeadline result=unconfirmed"
                        + " route=" + (host == null ? "virtual" : "host")
                        + " userId=" + request.userId + " generation=" + request.generation);
                close(this);
            };
        }
    }
    private final class Delivery {
        final IBinder token = new Binder(); final Batch batch; final Target target;
        final int index;
        final Runnable timeout;
        ProcessRecord owner; IBinder processBinder; IBinder.DeathRecipient death; String resultId;
        Delivery(Batch batch, Target target, int index) {
            this.batch = batch; this.target = target; this.index = index;
            timeout = () -> {
                synchronized (BroadcastManager.this) {
                    if (deliveries.get(token) != this) return;
                    Slog.w("BroadcastManager", "action=finishBroadcast stage=receiverTimeout result=unconfirmed"
                            + " userId=" + batch.request.userId + " generation=" + batch.request.generation);
                    complete(this, null, "receiverTimeout");
                }
            };
        }
    }
}
