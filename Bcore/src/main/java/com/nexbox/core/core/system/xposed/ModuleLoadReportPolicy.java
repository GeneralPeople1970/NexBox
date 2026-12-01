package com.nexbox.core.core.system.xposed;

public final class ModuleLoadReportPolicy {
    private ModuleLoadReportPolicy() { }

    public static boolean isCurrentCaller(int callingUid, int hostUid, int callingPid,
            int processUid, int processPid, int processUserId, long processGeneration,
            int currentUserId, long currentGeneration, boolean userEnabled,
            boolean sameProcessRecord, boolean clientBinderAlive) {
        return callingUid == hostUid && hostUid >= 0 && callingPid > 0
                && processUid == hostUid && processPid == callingPid
                && processUserId >= 0 && processUserId == currentUserId
                && processGeneration > 0L && processGeneration == currentGeneration
                && userEnabled && sameProcessRecord && clientBinderAlive;
    }

    public static boolean matchesIssuedOwner(int processUserId, long processGeneration,
            String processPackage, int issuedUserId, long issuedGeneration,
            String issuedTargetPackage) {
        return processUserId >= 0 && processUserId == issuedUserId
                && processGeneration > 0L && processGeneration == issuedGeneration
                && processPackage != null && processPackage.equals(issuedTargetPackage);
    }

    public static String sanitizeDetail(String detail, int maxLength) {
        if (detail == null || detail.isEmpty() || maxLength <= 0) return "";
        StringBuilder sanitized = new StringBuilder(Math.min(detail.length(), maxLength));
        boolean pendingSeparator = false;
        for (int offset = 0; offset < detail.length();) {
            int codePoint = detail.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (Character.isISOControl(codePoint) || codePoint == 0x2028 || codePoint == 0x2029) {
                pendingSeparator = sanitized.length() > 0;
                continue;
            }
            int codePointLength = Character.charCount(codePoint);
            if (pendingSeparator) {
                if (sanitized.length() >= maxLength) break;
                sanitized.append(' ');
                pendingSeparator = false;
            }
            if (sanitized.length() + codePointLength > maxLength) break;
            sanitized.appendCodePoint(codePoint);
        }
        return sanitized.toString();
    }
}
