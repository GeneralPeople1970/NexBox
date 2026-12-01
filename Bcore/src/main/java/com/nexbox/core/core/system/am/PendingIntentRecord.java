package com.nexbox.core.core.system.am;

import java.util.Objects;


public class PendingIntentRecord {
    public int appId;
    public String packageName;
    public int userId;
    public long userGeneration;

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PendingIntentRecord)) return false;
        PendingIntentRecord that = (PendingIntentRecord) o;
        return appId == that.appId && userId == that.userId && userGeneration == that.userGeneration
                && Objects.equals(packageName, that.packageName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(appId, packageName, userId, userGeneration);
    }
}
