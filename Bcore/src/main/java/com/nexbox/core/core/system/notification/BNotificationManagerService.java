package com.nexbox.core.core.system.notification;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Binder;
import android.os.RemoteException;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import black.android.app.BRNotificationChannel;
import black.android.app.BRNotificationChannelGroup;
import black.android.app.BRNotificationO;
import black.android.app.NotificationChannelContext;
import black.android.app.NotificationChannelGroupContext;
import black.android.app.NotificationOContext;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.system.BProcessManagerService;
import com.nexbox.core.core.system.ISystemService;
import com.nexbox.core.core.system.ProcessRecord;
import com.nexbox.core.core.system.user.BUserInfo;
import com.nexbox.core.core.system.user.BUserManagerService;
import com.nexbox.core.core.system.user.UserResourceNamespace;


public class BNotificationManagerService extends IBNotificationManagerService.Stub implements ISystemService {
    private final static BNotificationManagerService sService = new BNotificationManagerService();
    public static final String CHANNEL_BLACK = UserResourceNamespace.CHANNEL_MARKER;
    public static final String GROUP_BLACK = UserResourceNamespace.GROUP_MARKER;

    private NotificationChannelManager mNotificationChannelManager;
    private final Map<String, NotificationRecord> mNotificationRecords = new HashMap<>();

    private final NotificationManager mRealNotificationManager =
            (NotificationManager) NexBoxCore.getContext().getSystemService(Context.NOTIFICATION_SERVICE);

    public static BNotificationManagerService get() {
        return sService;
    }

    @Override
    public void systemReady() {
        mNotificationChannelManager = NotificationChannelManager.get();
    }


    private NotificationRecord getNotificationRecord(String packageName, int userId) {
        String key = packageName + "-" + userId;
        synchronized (mNotificationRecords) {
            NotificationRecord notificationRecord = mNotificationRecords.get(key);
            if (notificationRecord == null) {
                notificationRecord = new NotificationRecord();
                mNotificationRecords.put(key, notificationRecord);
            }
            return notificationRecord;
        }
    }

    private void removeNotificationRecord(String packageName, int userId) {
        String key = packageName + "-" + userId;
        synchronized (mNotificationRecords) {
            mNotificationRecords.remove(key);
        }
    }

    @Override
    public NotificationChannel getNotificationChannel(String channelId, int userId) throws RemoteException {
        int callingPid = getCallingPid();
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
        if (processByPid == null)
            return null;
        NotificationRecord notificationRecord = getNotificationRecord(processByPid.getPackageName(), userId);
        synchronized (notificationRecord.mNotificationChannels) {
            return notificationRecord.mNotificationChannels.get(channelId);
        }
    }

    @Override
    public List<NotificationChannel> getNotificationChannels(String packageName, int userId) throws RemoteException {
        NotificationRecord notificationRecord = getNotificationRecord(packageName, userId);
        synchronized (notificationRecord.mNotificationChannels) {
            return new ArrayList<>(notificationRecord.mNotificationChannels.values());
        }
    }

    @Override
    public List<NotificationChannelGroup> getNotificationChannelGroups(String packageName, int userId) throws RemoteException {
        NotificationRecord notificationRecord = getNotificationRecord(packageName, userId);
        synchronized (notificationRecord.mNotificationChannelGroups) {
            return new ArrayList<>(notificationRecord.mNotificationChannelGroups.values());
        }
    }

    @Override
    public void createNotificationChannel(NotificationChannel notificationChannel, int userId) {
        int callingPid = getCallingPid();
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
        if (processByPid == null)
            return;
        handleNotificationChannel(notificationChannel, userId);
        mRealNotificationManager.createNotificationChannel(notificationChannel);

        resetNotificationChannel(notificationChannel);
        NotificationRecord notificationRecord = getNotificationRecord(processByPid.getPackageName(), userId);
        synchronized (notificationRecord.mNotificationChannels) {
            notificationRecord.mNotificationChannels.put(notificationChannel.getId(), notificationChannel);
        }
    }

    @Override
    public void deleteNotificationChannel(String channelId, int userId) {
        int callingPid = getCallingPid();
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
        if (processByPid == null)
            return;
        NotificationRecord notificationRecord = getNotificationRecord(processByPid.getPackageName(), userId);
        synchronized (notificationRecord.mNotificationChannels) {
            NotificationChannel remove = notificationRecord.mNotificationChannels.remove(channelId);
            if (remove != null) {
                String containerChannelId = getContainerChannelId(remove.getId(), userId);
                mRealNotificationManager.deleteNotificationChannel(containerChannelId);
            }
        }
    }

    @Override
    public void createNotificationChannelGroup(NotificationChannelGroup notificationChannelGroup, int userId) {
        int callingPid = getCallingPid();
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
        if (processByPid == null)
            return;
        handleNotificationGroup(notificationChannelGroup, userId);
        mRealNotificationManager.createNotificationChannelGroup(notificationChannelGroup);

        resetNotificationGroup(notificationChannelGroup);
        NotificationRecord notificationRecord = getNotificationRecord(processByPid.getPackageName(), userId);
        synchronized (notificationRecord.mNotificationChannelGroups) {
            notificationRecord.mNotificationChannelGroups.put(notificationChannelGroup.getId(), notificationChannelGroup);
        }
    }

    @Override
    public void deleteNotificationChannelGroup(String groupId, int userId) {
        int callingPid = getCallingPid();
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
        if (processByPid == null)
            return;
        NotificationRecord notificationRecord = getNotificationRecord(processByPid.getPackageName(), userId);
        synchronized (notificationRecord.mNotificationChannelGroups) {
            NotificationChannelGroup remove = notificationRecord.mNotificationChannelGroups.remove(groupId);
            if (remove != null) {
                String containerGroupId = getContainerGroupId(remove.getId(), userId);
                mRealNotificationManager.deleteNotificationChannelGroup(containerGroupId);
            }
        }
    }

    @Override
    public void enqueueNotificationWithTag(int id, String tag, Notification notification, int userId) {
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(Binder.getCallingPid());
        if (processByPid == null)
            return;
        int notificationId = getNotificationId(userId, id, processByPid.getPackageName());

        NotificationOContext notificationOContext = BRNotificationO.get(notification);

        if (notificationOContext._check_mChannelId() != null) {
            String containerChannelId = getContainerChannelId(notificationOContext.mChannelId(), userId);
            notificationOContext._set_mChannelId(containerChannelId);
        }

        if (notificationOContext._check_mGroupKey() != null) {
            String containerGroupId = getContainerGroupId(notificationOContext.mGroupKey(), userId);
            notificationOContext._set_mGroupKey(containerGroupId);
        }
        NotificationRecord notificationRecord = getNotificationRecord(processByPid.getPackageName(), userId);
        synchronized (notificationRecord.mIds) {
            notificationRecord.mIds.add(notificationId);
        }
        mRealNotificationManager.notify(notificationTag(userId), notificationId, notification);
    }

    @Override
    public void cancelNotificationWithTag(int id, String tag, int userId) throws RemoteException {
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(Binder.getCallingPid());
        if (processByPid == null)
            return;
        int notificationId = getNotificationId(userId, id, processByPid.getPackageName());
        mRealNotificationManager.cancel(notificationTag(userId), notificationId);

        NotificationRecord notificationRecord = getNotificationRecord(processByPid.getPackageName(), userId);
        synchronized (notificationRecord.mIds) {
            notificationRecord.mIds.remove(notificationId);
        }
    }

    private void handleNotificationChannel(NotificationChannel notificationChannel, int userId) {
        NotificationChannelContext channelContext = BRNotificationChannel.get(notificationChannel);
        String channelId = channelContext.mId();
        String containerChannelId = getContainerChannelId(channelId, userId);
        channelContext._set_mId(containerChannelId);

        notificationChannel.setGroup(getContainerGroupId(notificationChannel.getGroup(), userId));
    }

    private void resetNotificationChannel(NotificationChannel notificationChannel) {
        NotificationChannelContext channelContext = BRNotificationChannel.get(notificationChannel);
        String channelId = channelContext.mId();
        String realChannelId = getRealChannelId(channelId);
        channelContext._set_mId(realChannelId);
        notificationChannel.setGroup(getRealGroupId(notificationChannel.getGroup()));
    }

    private void handleNotificationGroup(NotificationChannelGroup notificationChannelGroup, int userId) {
        NotificationChannelGroupContext groupContext = BRNotificationChannelGroup.get(notificationChannelGroup);
        String groupId = groupContext.mId();
        String containerGroupId = getContainerGroupId(groupId, userId);
        groupContext._set_mId(containerGroupId);

        List<NotificationChannel> notificationChannels = groupContext.mChannels();
        if (notificationChannels != null) {
            for (NotificationChannel notificationChannel : notificationChannels) {
                createNotificationChannel(notificationChannel, userId);
            }
        }
    }

    private void resetNotificationGroup(NotificationChannelGroup notificationChannelGroup) {
        NotificationChannelGroupContext groupContext = BRNotificationChannelGroup.get(notificationChannelGroup);
        String groupId = groupContext.mId();
        String realGroupId = getRealGroupId(groupId);
        groupContext._set_mId(realGroupId);
        // handleNotificationGroup delegates each channel to createNotificationChannel,
        // which already restores its original ID. Decoding twice could strip an
        // application-controlled suffix that merely resembles our namespace.
    }

    public void removeUser(int userId) {
        if (userId < 0) return;
        // These resources survive our backend process. An empty in-memory record map is
        // not evidence that the user's OS-owned resources are gone.
        StatusBarNotification[] active = Objects.requireNonNull(mRealNotificationManager.getActiveNotifications());
        for (StatusBarNotification notification : active) {
            boolean ownedTag = UserResourceNamespace.notificationTagBelongsToUser(notification.getTag(), userId);
            boolean legacyChannel = notification.getTag() == null && notification.getNotification() != null &&
                    UserResourceNamespace.belongsToUser(notification.getNotification().getChannelId(), CHANNEL_BLACK, userId);
            if (ownedTag || legacyChannel) mRealNotificationManager.cancel(notification.getTag(), notification.getId());
        }
        for (NotificationChannel channel : Objects.requireNonNull(mRealNotificationManager.getNotificationChannels())) {
            if (UserResourceNamespace.belongsToUser(channel.getId(), CHANNEL_BLACK, userId)) {
                mRealNotificationManager.deleteNotificationChannel(channel.getId());
            }
        }
        for (NotificationChannelGroup group : Objects.requireNonNull(mRealNotificationManager.getNotificationChannelGroups())) {
            if (UserResourceNamespace.belongsToUser(group.getId(), GROUP_BLACK, userId)) {
                mRealNotificationManager.deleteNotificationChannelGroup(group.getId());
            }
        }
        synchronized (mNotificationRecords) {
            String suffix = "-" + userId;
            mNotificationRecords.keySet().removeIf(key -> key.endsWith(suffix));
        }
    }

    public void deletePackageNotification(String packageName, int userId) {
        NotificationRecord notificationRecord = getNotificationRecord(packageName, userId);
        for (NotificationChannelGroup value : notificationRecord.mNotificationChannelGroups.values()) {
            String containerGroupId = getContainerGroupId(value.getId(), userId);
            mRealNotificationManager.deleteNotificationChannelGroup(containerGroupId);
        }
        for (NotificationChannel value : notificationRecord.mNotificationChannels.values()) {
            String containerChannelId = getContainerChannelId(value.getId(), userId);
            mRealNotificationManager.deleteNotificationChannel(containerChannelId);
        }
        for (Integer id : notificationRecord.mIds) {
            mRealNotificationManager.cancel(notificationTag(userId), id);
        }
        removeNotificationRecord(packageName, userId);
    }

    private String getContainerChannelId(String channelId, int userId) {
        if (channelId == null) return null;
        return UserResourceNamespace.scopedId(channelId, CHANNEL_BLACK, userId, userGeneration(userId));
    }

    private String getRealChannelId(String channelId) {
        return UserResourceNamespace.originalId(channelId, CHANNEL_BLACK);
    }

    private String getContainerGroupId(String groupId, int userId) {
        if (groupId == null) return null;
        return UserResourceNamespace.scopedId(groupId, GROUP_BLACK, userId, userGeneration(userId));
    }

    private String getRealGroupId(String groupId) {
        return UserResourceNamespace.originalId(groupId, GROUP_BLACK);
    }

    private String notificationTag(int userId) {
        return UserResourceNamespace.notificationTag(userId, userGeneration(userId));
    }

    private long userGeneration(int userId) {
        BUserInfo user = BUserManagerService.get().getUserInfo(userId);
        if (user == null || user.createTime <= 0) throw new IllegalStateException("Virtual user no longer exists");
        return user.createTime;
    }

    public static int getNotificationId(int userId, int notificationId, String packageName) {
        return (packageName + userId + notificationId).hashCode();
    }
}
