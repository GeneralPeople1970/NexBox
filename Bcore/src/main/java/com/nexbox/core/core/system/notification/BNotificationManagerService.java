package com.nexbox.core.core.system.notification;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.app.NotificationManager;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Build;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import black.android.app.BRNotificationChannel;
import black.android.app.BRNotificationChannelGroup;
import black.android.app.BRNotificationO;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.system.BProcessManagerService;
import com.nexbox.core.core.system.ISystemService;
import com.nexbox.core.core.system.ProcessRecord;
import com.nexbox.core.core.system.pm.BPackageManagerService;
import com.nexbox.core.core.system.user.BUserInfo;
import com.nexbox.core.core.system.user.BUserManagerService;
import com.nexbox.core.core.system.user.BUserStatus;
import com.nexbox.core.core.system.user.UserResourceNamespace;
import com.nexbox.core.core.system.xposed.XposedCallerGuard;
import com.nexbox.core.fake.service.ServiceContractDiagnostics;
import com.nexbox.core.utils.Slog;

/** OS records retain reversible package/user-generation ownership after server death. */
public class BNotificationManagerService extends IBNotificationManagerService.Stub implements ISystemService {
    private static final BNotificationManagerService INSTANCE = new BNotificationManagerService();
    private static long permissionLogWindow;
    private static int permissionLogCount;
    public static final String CHANNEL_NAMESPACE = UserResourceNamespace.CHANNEL_MARKER;
    public static final String GROUP_NAMESPACE = UserResourceNamespace.GROUP_MARKER;
    private final NotificationManager real = NexBoxCore.getContext().getSystemService(NotificationManager.class);
    private final java.util.Map<Integer, ForegroundIdentity> foregroundIds = new java.util.HashMap<>();
    public static BNotificationManagerService get() { return INSTANCE; }
    @Override public void systemReady() { NotificationChannelManager.get(); }

    private ProcessRecord caller(int userId) {
        int callingPid = Binder.getCallingPid();
        int callingUid = Binder.getCallingUid();
        ProcessRecord process = BProcessManagerService.get().findProcessByPid(callingPid);
        BUserInfo user = BUserManagerService.get().getUserInfo(userId);
        boolean userEnabled = user != null && user.status == BUserStatus.ENABLE;
        boolean processStillRegistered = process != null
                && BProcessManagerService.get().findProcessByPid(callingPid) == process;
        boolean clientBinderAlive = process != null && process.bActivityThread != null
                && process.bActivityThread.asBinder().isBinderAlive();
        if (!NotificationCallerPolicy.isCurrentGuest(callingUid, NexBoxCore.getHostUid(), callingPid,
                process == null ? -1 : process.uid, process == null ? -1 : process.pid,
                process == null ? -1 : process.userId, process == null ? 0L : process.userGeneration,
                userId, user == null ? -1 : user.id, user == null ? 0L : user.createTime,
                userEnabled, processStillRegistered, clientBinderAlive)) {
            ServiceContractDiagnostics.record("NotificationManager", "access", "rejected",
                    user != null && !userEnabled ? "guest_user_disabled" : "guest_caller_stale");
            throw new SecurityException("Stale notification caller");
        }
        return process;
    }
    private long generation(int userId) {
        // URI/channel/tag helpers can run after the first caller check. Never bind
        // that in-flight guest request to a newly created user with the same number.
        int pid = Binder.getCallingPid();
        if (pid != android.os.Process.myPid()) {
            ProcessRecord process = BProcessManagerService.get().findProcessByPid(pid);
            if (process != null) return caller(userId).userGeneration;
            XposedCallerGuard.enforceHostManagerOrCore();
        }
        BUserInfo user = BUserManagerService.get().getUserInfo(userId);
        if (user == null || user.createTime <= 0) throw new IllegalStateException("Virtual user no longer exists");
        return user.createTime;
    }
    private static String encode(String value) { return Base64.encodeToString(value.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP | Base64.URL_SAFE | Base64.NO_PADDING); }
    private static String decode(String value) { return new String(Base64.decode(value, Base64.NO_WRAP | Base64.URL_SAFE), StandardCharsets.UTF_8); }
    private static String packagePrefix(String pkg) { return "nexbox-app:" + encode(pkg) + ":"; }
    private String scoped(String id, String marker, String pkg, int userId) {
        return id == null ? null : UserResourceNamespace.scopedId(packagePrefix(pkg) + encode(id), marker, userId, generation(userId));
    }
    private String original(String id, String marker, String pkg, int userId) {
        if (id == null) return null;
        return original(id, marker, pkg, userId, generation(userId));
    }
    private static String original(String id, String marker, String pkg, int userId, long generation) {
        if (id == null || !id.endsWith(marker + userId + "." + generation)) return null;
        String bare = UserResourceNamespace.originalId(id, marker);
        String prefix = packagePrefix(pkg);
        if (!bare.startsWith(prefix)) return null;
        try { return decode(bare.substring(prefix.length())); }
        catch (IllegalArgumentException invalid) { return null; }
    }
    private String tagPrefix(String pkg, int userId) { return tagPrefix(pkg, userId, generation(userId)); }
    private static String tagPrefix(String pkg, int userId, long generation) { return UserResourceNamespace.notificationTag(userId, generation) + "|" + encode(pkg) + "|"; }
    private String tag(String tag, String pkg, int userId) { return tagPrefix(pkg, userId) + (tag == null ? "n" : "s" + encode(tag)); }
    private static <T extends Parcelable> T copy(T value, Parcelable.Creator<T> creator) {
        Parcel parcel = Parcel.obtain();
        try { value.writeToParcel(parcel, 0); parcel.setDataPosition(0); return creator.createFromParcel(parcel); }
        finally { parcel.recycle(); }
    }
    private NotificationChannel toGuest(NotificationChannel channel, String pkg, int userId) {
        NotificationChannel result = copy(channel, NotificationChannel.CREATOR);
        BRNotificationChannel.get(result)._set_mId(original(channel.getId(), CHANNEL_NAMESPACE, pkg, userId));
        result.setGroup(original(channel.getGroup(), GROUP_NAMESPACE, pkg, userId));
        return result;
    }
    @Override public NotificationChannel getNotificationChannel(String id, int userId) {
        String pkg = caller(userId).getPackageName();
        NotificationChannel channel = real.getNotificationChannel(scoped(id, CHANNEL_NAMESPACE, pkg, userId));
        return channel == null ? null : toGuest(channel, pkg, userId);
    }
    @Override public List<NotificationChannel> getNotificationChannels(String packageName, int userId) {
        String pkg = caller(userId).getPackageName();
        if (!pkg.equals(packageName)) throw new SecurityException("Notification package mismatch");
        List<NotificationChannel> result = new ArrayList<>();
        for (NotificationChannel channel : real.getNotificationChannels()) {
            if (original(channel.getId(), CHANNEL_NAMESPACE, pkg, userId) != null) result.add(toGuest(channel, pkg, userId));
        }
        return result;
    }
    @Override public void createNotificationChannel(NotificationChannel channel, int userId) {
        String pkg = caller(userId).getPackageName();
        NotificationChannel mapped = copy(channel, NotificationChannel.CREATOR);
        BRNotificationChannel.get(mapped)._set_mId(scoped(channel.getId(), CHANNEL_NAMESPACE, pkg, userId));
        mapped.setGroup(scoped(channel.getGroup(), GROUP_NAMESPACE, pkg, userId));
        real.createNotificationChannel(mapped);
    }
    @Override public void deleteNotificationChannel(String channelId, int userId) {
        String pkg = caller(userId).getPackageName();
        real.deleteNotificationChannel(scoped(channelId, CHANNEL_NAMESPACE, pkg, userId));
    }
    @Override public List<NotificationChannelGroup> getNotificationChannelGroups(String packageName, int userId) {
        String pkg = caller(userId).getPackageName();
        if (!pkg.equals(packageName)) throw new SecurityException("Notification package mismatch");
        List<NotificationChannelGroup> result = new ArrayList<>();
        for (NotificationChannelGroup group : real.getNotificationChannelGroups()) {
            String id = original(group.getId(), GROUP_NAMESPACE, pkg, userId);
            if (id == null) continue;
            NotificationChannelGroup mapped = copy(group, NotificationChannelGroup.CREATOR);
            BRNotificationChannelGroup.get(mapped)._set_mId(id);
            List<NotificationChannel> channels = BRNotificationChannelGroup.get(mapped).mChannels();
            if (channels != null) {
                List<NotificationChannel> originals = new ArrayList<>();
                for (NotificationChannel channel : channels) if (original(channel.getId(), CHANNEL_NAMESPACE, pkg, userId) != null) originals.add(toGuest(channel, pkg, userId));
                channels.clear(); channels.addAll(originals);
            }
            result.add(mapped);
        }
        return result;
    }
    @Override public void createNotificationChannelGroup(NotificationChannelGroup group, int userId) {
        String pkg = caller(userId).getPackageName();
        NotificationChannelGroup mapped = copy(group, NotificationChannelGroup.CREATOR);
        BRNotificationChannelGroup.get(mapped)._set_mId(scoped(group.getId(), GROUP_NAMESPACE, pkg, userId));
        List<NotificationChannel> channels = BRNotificationChannelGroup.get(mapped).mChannels();
        if (channels != null) channels.clear();
        real.createNotificationChannelGroup(mapped);
        for (NotificationChannel channel : group.getChannels()) createNotificationChannel(channel, userId);
    }
    @Override public void deleteNotificationChannelGroup(String id, int userId) {
        real.deleteNotificationChannelGroup(scoped(id, GROUP_NAMESPACE, caller(userId).getPackageName(), userId));
    }
    @Override public void enqueueNotificationWithTag(int id, String tag, Notification notification, int userId) {
        ProcessRecord owner = caller(userId);
        String pkg = owner.getPackageName();
        requireNotificationPermission(owner, userId, pkg);
        Notification mapped = notification.clone();
        BRNotificationO.get(mapped)._set_mChannelId(scoped(notification.getChannelId(), CHANNEL_NAMESPACE, pkg, userId));
        BRNotificationO.get(mapped)._set_mGroupKey(scoped(notification.getGroup(), GROUP_NAMESPACE, pkg, userId));
        real.notify(tag(tag, pkg, userId), id, mapped);
    }

    /** Called only after ActiveServices has checked the exact live service/process token. */
    public Notification prepareForegroundNotification(ProcessRecord owner, Notification source) {
        if (caller(owner.userId) != owner || source == null || source.getSmallIcon() == null) {
            throw new SecurityException("Foreground notification owner or icon is unavailable");
        }
        String channel = scoped(source.getChannelId(), CHANNEL_NAMESPACE, owner.getPackageName(), owner.userId);
        if (channel == null || real.getNotificationChannel(channel) == null) {
            throw new IllegalArgumentException("Foreground notification channel does not exist");
        }
        android.os.Bundle extras = source.extras == null ? android.os.Bundle.EMPTY : source.extras;
        // SystemUI cannot inflate guest resources under the host package. Use the host's
        // standard template and retain the notification's visible text and action capabilities.
        Notification.Builder builder = new Notification.Builder(NexBoxCore.getContext(), channel)
                .setSmallIcon(NexBoxCore.getContext().getApplicationInfo().icon)
                .setContentTitle(extras.getCharSequence(Notification.EXTRA_TITLE))
                .setContentText(extras.getCharSequence(Notification.EXTRA_TEXT))
                .setSubText(extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
                .setContentIntent(source.contentIntent)
                .setDeleteIntent(source.deleteIntent)
                .setCategory(source.category)
                .setWhen(source.when)
                .setShowWhen(extras.getBoolean(Notification.EXTRA_SHOW_WHEN, true))
                .setColor(source.color)
                .setVisibility(source.visibility)
                .setOnlyAlertOnce((source.flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0)
                .setOngoing(true);
        if (source.actions != null) for (Notification.Action action : source.actions) {
            // Guest resource icons cannot be loaded by SystemUI; labels and PendingIntents remain.
            Notification.Action.Builder mappedAction = new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(
                    NexBoxCore.getContext(), NexBoxCore.getContext().getApplicationInfo().icon),
                    action.title, action.actionIntent).addExtras(action.getExtras())
                    .setAllowGeneratedReplies(action.getAllowGeneratedReplies()).setSemanticAction(action.getSemanticAction())
                    .setContextual(action.isContextual()).setAuthenticationRequired(action.isAuthenticationRequired());
            if (action.getRemoteInputs() != null) for (android.app.RemoteInput input : action.getRemoteInputs()) mappedAction.addRemoteInput(input);
            if (action.getDataOnlyRemoteInputs() != null) for (android.app.RemoteInput input : action.getDataOnlyRemoteInputs()) mappedAction.addRemoteInput(input);
            builder.addAction(mappedAction.build());
        }
        Notification result = builder.build();
        BRNotificationO.get(result)._set_mGroupKey(scoped(source.getGroup(), GROUP_NAMESPACE,
                owner.getPackageName(), owner.userId));
        return result;
    }

    public boolean isUntaggedNotificationIdInUse(int id) {
        for (StatusBarNotification notification : real.getActiveNotifications()) {
            if (notification.getTag() == null && notification.getId() == id) return true;
        }
        return false;
    }

    public void rememberForeground(ProcessRecord owner, int systemId, int guestId, boolean detached) {
        if (systemId == 0 || guestId == 0) return;
        java.util.Map<Integer, ForegroundIdentity> replaced = new java.util.HashMap<>();
        synchronized (foregroundIds) {
            for (java.util.Map.Entry<Integer, ForegroundIdentity> entry : foregroundIds.entrySet()) {
                ForegroundIdentity old = entry.getValue();
                if (entry.getKey() != systemId && old.detached && !old.foreground
                        && old.guestId == guestId && old.belongsTo(owner)) replaced.put(entry.getKey(), old);
            }
        }
        // A guest reusing the same (tag=null, id) updates its old notification even
        // after DETACH. A different guest ID keeps the detached notification intact.
        for (Integer id : replaced.keySet()) real.cancel(null, id);
        synchronized (foregroundIds) {
            for (java.util.Map.Entry<Integer, ForegroundIdentity> entry : replaced.entrySet()) {
                foregroundIds.remove(entry.getKey(), entry.getValue());
            }
            foregroundIds.put(systemId, new ForegroundIdentity(owner, guestId, detached));
        }
    }

    public void requireForegroundCapacity() {
        java.util.Map<Integer, ForegroundIdentity> snapshot;
        synchronized (foregroundIds) {
            if (foregroundIds.size() < 128) return;
            snapshot = new java.util.HashMap<>(foregroundIds);
        }
        java.util.HashSet<Integer> active = new java.util.HashSet<>();
        for (StatusBarNotification value : real.getActiveNotifications()) if (value.getTag() == null) active.add(value.getId());
        long now = SystemClock.elapsedRealtime();
        synchronized (foregroundIds) {
            for (java.util.Map.Entry<Integer, ForegroundIdentity> entry : snapshot.entrySet()) {
                if (!entry.getValue().foreground && now - entry.getValue().createdAt > 30_000L && !active.contains(entry.getKey())) {
                    foregroundIds.remove(entry.getKey(), entry.getValue());
                }
            }
            if (foregroundIds.size() >= 2048) throw new IllegalStateException("Foreground notification ownership capacity reached");
        }
    }

    public void finishForeground(ProcessRecord owner, int systemId, int flags) {
        synchronized (foregroundIds) {
            ForegroundIdentity existing = foregroundIds.get(systemId);
            if (existing == null || existing.owner != owner) return;
            if (flags == 1) foregroundIds.remove(systemId);
            else {
                ForegroundIdentity retained = new ForegroundIdentity(owner, existing.guestId, flags == 2);
                retained.foreground = false;
                foregroundIds.put(systemId, retained);
            }
        }
    }

    public void cleanupForegroundProcess(ProcessRecord owner) {
        java.util.ArrayList<Integer> removed = new java.util.ArrayList<>();
        synchronized (foregroundIds) {
            java.util.Iterator<java.util.Map.Entry<Integer, ForegroundIdentity>> entries = foregroundIds.entrySet().iterator();
            while (entries.hasNext()) {
                java.util.Map.Entry<Integer, ForegroundIdentity> entry = entries.next();
                if (entry.getValue().owner == owner && !entry.getValue().detached) {
                    removed.add(entry.getKey()); entries.remove();
                }
            }
        }
        for (Integer id : removed) real.cancel(null, id);
    }

    private static final class ForegroundIdentity {
        final ProcessRecord owner;
        final int guestId;
        final boolean detached;
        final long createdAt = SystemClock.elapsedRealtime();
        boolean foreground = true;
        ForegroundIdentity(ProcessRecord owner, int guestId, boolean detached) {
            this.owner = owner; this.guestId = guestId; this.detached = detached;
        }
        boolean belongsTo(ProcessRecord caller) {
            return owner.userId == caller.userId && owner.userGeneration == caller.userGeneration
                    && owner.getPackageName().equals(caller.getPackageName());
        }
    }

    private void requireNotificationPermission(ProcessRecord owner, int userId, String packageName) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PackageInfo guestPackage = BPackageManagerService.get().getPackageInfo(
                    packageName, PackageManager.GET_PERMISSIONS, userId);
            if (guestPackage == null || !packageName.equals(guestPackage.packageName)
                    || guestPackage.applicationInfo == null || guestPackage.requestedPermissions == null
                    || !java.util.Arrays.asList(guestPackage.requestedPermissions)
                    .contains("android.permission.POST_NOTIFICATIONS")) {
                recordNotificationPermissionDenial(userId, "guest_permission_not_declared");
                throw new SecurityException("The guest has not declared POST_NOTIFICATIONS");
            }
            if (caller(userId) != owner) {
                recordNotificationPermissionDenial(userId, "caller_lifetime_changed");
                throw new SecurityException("The notification caller lifetime changed");
            }
        }
        if (!real.areNotificationsEnabled()) {
            recordNotificationPermissionDenial(userId, "host_notifications_not_allowed");
            throw new SecurityException("Host notification permission or AppOps is denied");
        }
    }

    private static void recordNotificationPermissionDenial(int userId, String reason) {
        try {
            synchronized (BNotificationManagerService.class) {
                long now = SystemClock.elapsedRealtime();
                if (now - permissionLogWindow >= 60_000L) {
                    permissionLogWindow = now;
                    permissionLogCount = 0;
                }
                if (permissionLogCount++ >= 60) return;
            }
            Slog.w("NotificationPermission", "action=post stage=rejected userId=" + userId
                    + " reason=" + reason);
        } catch (Throwable ignored) {
            // Diagnostics cannot replace the denied notification operation.
        }
    }
    @Override public void cancelNotificationWithTag(int id, String tag, int userId) {
        ProcessRecord owner = caller(userId);
        String pkg = owner.getPackageName();
        real.cancel(tag(tag, pkg, userId), id);
        if (tag == null) {
            java.util.ArrayList<Integer> matching = new java.util.ArrayList<>();
            synchronized (foregroundIds) {
                for (java.util.Map.Entry<Integer, ForegroundIdentity> entry : foregroundIds.entrySet()) {
                    if (entry.getValue().belongsTo(owner) && entry.getValue().guestId == id) matching.add(entry.getKey());
                }
            }
            // Android retains notifications belonging to a running FGS; detached entries can be removed.
            for (Integer systemId : matching) real.cancel(null, systemId);
        }
        // Retire only the legacy slot derived from this caller and original ID.
        real.cancel(UserResourceNamespace.notificationTag(userId, generation(userId)), getNotificationId(userId, id, pkg));
    }
    @Override public List<StatusBarNotification> getActiveNotifications(int userId) {
        ProcessRecord owner = caller(userId);
        String pkg = owner.getPackageName(), prefix = tagPrefix(pkg, userId);
        List<StatusBarNotification> result = new ArrayList<>();
        for (StatusBarNotification active : real.getActiveNotifications()) {
            if (active.getTag() == null) {
                ForegroundIdentity identity;
                synchronized (foregroundIds) { identity = foregroundIds.get(active.getId()); }
                if (identity != null && identity.belongsTo(owner)) {
                    Notification notification = active.getNotification().clone();
                    BRNotificationO.get(notification)._set_mChannelId(original(notification.getChannelId(), CHANNEL_NAMESPACE, pkg, userId));
                    BRNotificationO.get(notification)._set_mGroupKey(original(notification.getGroup(), GROUP_NAMESPACE, pkg, userId));
                    @SuppressWarnings("deprecation")
                    StatusBarNotification mapped = new StatusBarNotification(pkg, pkg, identity.guestId, null,
                            owner.getVirtualUid(), identity.owner.pid, 0, notification, active.getUser(), active.getPostTime());
                    result.add(mapped);
                }
                continue;
            }
            if (active.getTag() == null || !active.getTag().startsWith(prefix)) continue;
            String encoded = active.getTag().substring(prefix.length());
            if (!encoded.equals("n") && !encoded.startsWith("s")) continue;
            String originalTag;
            try { originalTag = encoded.equals("n") ? null : decode(encoded.substring(1)); }
            catch (IllegalArgumentException malformed) { continue; }
            Notification notification = active.getNotification().clone();
            BRNotificationO.get(notification)._set_mChannelId(original(notification.getChannelId(), CHANNEL_NAMESPACE, pkg, userId));
            BRNotificationO.get(notification)._set_mGroupKey(original(notification.getGroup(), GROUP_NAMESPACE, pkg, userId));
            // The newer field-based constructor is hidden; using Parcel instead would depend on
            // the platform's private wire layout. Keep this public guest-identity reconstruction.
            @SuppressWarnings("deprecation")
            StatusBarNotification mapped = new StatusBarNotification(pkg, pkg, active.getId(), originalTag,
                    owner.buid, owner.pid, 0, notification, active.getUser(), active.getPostTime());
            result.add(mapped);
        }
        return result;
    }
    @Override public void cancelAllNotifications(int userId) {
        ProcessRecord owner = caller(userId);
        String prefix = tagPrefix(owner.getPackageName(), userId);
        for (StatusBarNotification active : real.getActiveNotifications()) {
            if (active.getTag() != null && active.getTag().startsWith(prefix)) real.cancel(active.getTag(), active.getId());
            else if (active.getTag() == null) {
                ForegroundIdentity identity;
                synchronized (foregroundIds) { identity = foregroundIds.get(active.getId()); }
                if (identity != null && identity.belongsTo(owner)) real.cancel(null, active.getId());
            }
        }
    }
    public void removeUser(int userId) {
        if (userId < 0) return;
        synchronized (foregroundIds) { foregroundIds.entrySet().removeIf(entry -> entry.getValue().owner.userId == userId); }
        for (StatusBarNotification active : real.getActiveNotifications()) {
            if (UserResourceNamespace.notificationTagBelongsToUser(active.getTag(), userId) ||
                    (active.getTag() == null && UserResourceNamespace.belongsToUser(active.getNotification().getChannelId(), CHANNEL_NAMESPACE, userId))) real.cancel(active.getTag(), active.getId());
        }
        for (NotificationChannel channel : real.getNotificationChannels()) if (UserResourceNamespace.belongsToUser(channel.getId(), CHANNEL_NAMESPACE, userId)) real.deleteNotificationChannel(channel.getId());
        for (NotificationChannelGroup group : real.getNotificationChannelGroups()) if (UserResourceNamespace.belongsToUser(group.getId(), GROUP_NAMESPACE, userId)) real.deleteNotificationChannelGroup(group.getId());
    }
    /** Internal process retirement: use its captured owner, not a now-retired Binder caller. */
    public void deletePackageNotification(String packageName, int userId, long userGeneration) {
        if (packageName == null || packageName.isEmpty() || userId < 0 || userGeneration <= 0L) {
            throw new IllegalArgumentException("A captured notification owner is required");
        }
        String prefix = tagPrefix(packageName, userId, userGeneration);
        java.util.HashSet<Integer> foregroundSystemIds = new java.util.HashSet<>();
        synchronized (foregroundIds) {
            // Process retirement cleans live FGS by exact ProcessRecord separately. Package
            // cleanup must not erase another process's owner or a detached notification.
            for (java.util.Map.Entry<Integer, ForegroundIdentity> entry : foregroundIds.entrySet()) {
                ForegroundIdentity identity = entry.getValue();
                if (identity.owner.userId == userId && identity.owner.userGeneration == userGeneration
                        && identity.owner.getPackageName().equals(packageName)) foregroundSystemIds.add(entry.getKey());
            }
        }
        for (StatusBarNotification active : real.getActiveNotifications()) {
            if (active.getTag() != null && active.getTag().startsWith(prefix)) real.cancel(active.getTag(), active.getId());
        }
        // NMS can defer posting a newly promoted FGS. Absence from active notifications
        // is not proof that deleting its channel/group is safe.
        if (foregroundSystemIds.isEmpty()) {
            for (NotificationChannel channel : real.getNotificationChannels()) {
                if (original(channel.getId(), CHANNEL_NAMESPACE, packageName, userId, userGeneration) != null) real.deleteNotificationChannel(channel.getId());
            }
            for (NotificationChannelGroup group : real.getNotificationChannelGroups()) {
                if (original(group.getId(), GROUP_NAMESPACE, packageName, userId, userGeneration) != null) real.deleteNotificationChannelGroup(group.getId());
            }
        }
        Slog.dLazy("BNotificationManager", () -> "action=cleanupProcessNotifications stage=requestsDispatched package="
                + packageName + " userId=" + userId + " generation=" + userGeneration
                + " foregroundOwnersPreserved=" + foregroundSystemIds.size());
    }
    public static int getNotificationId(int userId, int id, String pkg) { return (pkg + userId + id).hashCode(); }
}
