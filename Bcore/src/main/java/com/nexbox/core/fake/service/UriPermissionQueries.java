package com.nexbox.core.fake.service;

import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.system.am.IBActivityManagerService;
import com.nexbox.core.core.system.pm.IBPackageManagerService;
import com.nexbox.core.core.system.user.BUserHandle;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.media.NexBoxMediaContract;
import com.nexbox.core.media.PrivateDocuments;

/** Read actual virtual grants for this lifetime; system URI checks still use the real service. */
final class UriPermissionQueries {
    private UriPermissionQueries() { }

    static boolean handles(String name) {
        return "checkUriPermission".equals(name) || "checkUriPermissions".equals(name)
                || "checkContentUriPermissionFull".equals(name)
                || "grantUriPermission".equals(name) || "revokeUriPermission".equals(name);
    }

    static Object invoke(Object who, Method method, Object[] args) throws Throwable {
        AppConfig config = requireBoundGuest(BActivityThread.getAppConfig());
        VirtualUserQueries.current();
        if (method.getName().endsWith("UriPermission")
                && !method.getName().startsWith("check")) return change(who, method, args, config);
        boolean batch = "checkUriPermissions".equals(method.getName());
        Class<?>[] expected = "checkContentUriPermissionFull".equals(method.getName())
                ? new Class<?>[]{Uri.class, int.class, int.class, int.class, int.class}
                : new Class<?>[]{batch ? List.class : Uri.class, int.class, int.class, int.class, int.class, IBinder.class};
        if (!Arrays.equals(method.getParameterTypes(), expected) || args == null || args.length != expected.length
                || method.getReturnType() != (batch ? int[].class : int.class)) {
            throw unsupported(method, "unknown_query_signature");
        }
        if (!batch) requireUnqualifiedGuestQuery((Uri) args[0]);
        int pid = (Integer) args[1], uid = (Integer) args[2], modes = (Integer) args[3];
        boolean self = isCurrentGuestQueryTarget(pid, uid, (Integer) args[4], config.userId,
                config.buid, BUserHandle.getUid(config.userId, BUserHandle.getAppId(config.buid)),
                NexBoxCore.getHostUserId(), NexBoxCore.getHostUid(), Process.myPid());
        if (!self) {
            ServiceContractDiagnostics.record("UriPermission", method.getName(), "rejected",
                    "cross_guest_subject_query");
            if (!batch) return PackageManager.PERMISSION_DENIED;
            List<?> uris = (List<?>) args[0];
            int[] denied = new int[uris == null ? 0 : uris.size()];
            Arrays.fill(denied, PackageManager.PERMISSION_DENIED);
            return denied;
        }
        if (!batch) {
            Uri uri = (Uri) args[0];
            if (isVirtual(uri, config)) return virtualCheck(uri, modes, method.getName());
            return original(who, method, systemQuery(args));
        }
        List<?> uris = (List<?>) args[0];
        if (uris == null) return original(who, method, systemQuery(args));
        int[] result = new int[uris.size()];
        ArrayList<Uri> system = new ArrayList<>();
        ArrayList<Integer> indices = new ArrayList<>();
        for (int index = 0; index < uris.size(); index++) {
            Uri uri = (Uri) uris.get(index);
            requireUnqualifiedGuestQuery(uri);
            if (isVirtual(uri, config)) result[index] = virtualCheck(uri, modes, method.getName());
            else { system.add(uri); indices.add(index); }
        }
        if (!system.isEmpty()) {
            Object[] request = systemQuery(args);
            request[0] = system;
            int[] checked = (int[]) original(who, method, request);
            if (checked == null || checked.length != indices.size()) throw new IllegalStateException("Invalid system URI permission result");
            for (int index = 0; index < checked.length; index++) result[indices.get(index)] = checked[index];
        }
        return result;
    }

    static boolean isCurrentGuestQueryTarget(int pid, int uid, int requestedUserId,
            int guestUserId, int guestUid, int virtualUid, int hostUserId, int hostUid,
            int currentPid) {
        boolean userMatches = requestedUserId == guestUserId
                || requestedUserId == hostUserId;
        if (requestedUserId < 0 || guestUserId < 0 || hostUserId < 0
                || guestUid <= 0 || virtualUid <= 0 || hostUid <= 0 || currentPid <= 0) {
            return false;
        }
        boolean guestIdentityMatches = (uid == guestUid || uid == virtualUid)
                && (pid <= 0 || pid == currentPid);
        boolean hostIdentityMatches = uid == hostUid && pid == currentPid;
        return userMatches && (guestIdentityMatches || hostIdentityMatches);
    }

    private static boolean isVirtual(Uri uri, AppConfig config) throws android.os.RemoteException {
        if (uri == null || !"content".equals(uri.getScheme())) return false;
        String authority = uri.getAuthority();
        if (PrivateDocuments.authority().equals(authority) || NexBoxMediaContract.PUBLIC_AUTHORITY.equals(authority)
                || NexBoxMediaContract.getPrivateAuthority().equals(authority)) return true;
        IBPackageManagerService packages = NexBoxCore.getBPackageManager().getService();
        if (packages == null) throw new IllegalStateException("Virtual package service unavailable");
        return packages.resolveContentProvider(authority, 0, config.userId) != null;
    }

    private static int virtualCheck(Uri uri, int modes, String operation) throws android.os.RemoteException {
        IBActivityManagerService activities = NexBoxCore.getBActivityManager().getService();
        if (activities == null) throw new IllegalStateException("Virtual activity service unavailable");
        Bundle request = new Bundle();
        request.putParcelable("uri", uri); request.putInt("flags", modes);
        request.putBoolean("full", "checkContentUriPermissionFull".equals(operation));
        Bundle result = activities.documentOperation("checkUri", request);
        if (result == null || !result.containsKey("granted")) throw new IllegalStateException("Virtual URI permission result unavailable");
        return result.getBoolean("granted") ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED;
    }

    private static Object[] systemQuery(Object[] args) {
        Object[] mapped = args.clone();
        mapped[2] = NexBoxCore.getHostUid(); mapped[4] = NexBoxCore.getHostUserId();
        return mapped;
    }

    private static Object change(Object who, Method method, Object[] args, AppConfig config) throws Throwable {
        Class<?>[] types = method.getParameterTypes();
        if (types.length != 5 || !"android.app.IApplicationThread".equals(types[0].getName())
                || types[1] != String.class || types[2] != Uri.class || types[3] != int.class
                || types[4] != int.class || method.getReturnType() != void.class || args == null || args.length != 5) {
            throw unsupported(method, "unknown_change_signature");
        }
        if ((Integer) args[4] != config.userId && (Integer) args[4] != NexBoxCore.getHostUserId())
            throw new SecurityException("Cross-group URI grant change denied");
        Uri uri = (Uri) args[2];
        requireUnqualifiedGuestUri(uri);
        String target = (String) args[1];
        boolean revoke = "revokeUriPermission".equals(method.getName());
        if (uri != null && PrivateDocuments.authority().equals(uri.getAuthority())) {
            Bundle request = new Bundle();
            request.putParcelable("uri", uri);
            request.putInt("flags", (Integer) args[3]);
            if (target != null) request.putString("targetPackage", target);
            IBActivityManagerService activities = NexBoxCore.getBActivityManager().getService();
            if (activities == null) {
                ServiceContractDiagnostics.record("UriPermission", method.getName(), "unavailable",
                        "private_document_read_grant_service_unavailable");
                throw new IllegalStateException("Virtual activity service unavailable");
            }
            Bundle result;
            try {
                result = activities.documentOperation(revoke ? "revokeRead" : "grantRead",
                        request);
                if (result == null || !result.getBoolean(revoke ? "revoked" : "granted")) {
                    throw new IllegalStateException(
                            "Private document URI permission update failed");
                }
            } catch (android.os.RemoteException | RuntimeException failure) {
                ServiceContractDiagnostics.record("UriPermission", method.getName(), "rejected",
                        revoke ? "private_document_read_grant_revoke_rejected"
                                : "private_document_read_grant_rejected");
                throw failure;
            }
            ServiceContractDiagnostics.record("UriPermission", method.getName(),
                    revoke ? "revoked" : "granted",
                    revoke ? "private_document_read_grant_revoked"
                            : "private_document_read_grant_created");
            return null;
        }
        if (revoke) {
            ServiceContractDiagnostics.record("UriPermission", method.getName(), "rejected",
                    "guest_revoke_owner_scope_unavailable");
            throw new SecurityException("A clone cannot revoke URI grants from the host identity");
        }
        IBPackageManagerService packages = NexBoxCore.getBPackageManager().getService();
        if (packages == null) throw new IllegalStateException("Virtual package service unavailable");
        boolean sharedMedia = uri != null && NexBoxMediaContract.isSupportedCollectionUri(uri);
        if ("grantUriPermission".equals(method.getName())) {
            boolean singleItem = sharedMedia && NexBoxMediaContract.getIdFromUri(uri) > 0;
            if (!allowsGuestUriGrant(sharedMedia, singleItem, (Integer) args[3])) {
                throw unsupported(method, sharedMedia
                        ? "shared_media_exports_one_read_only_item"
                        : "guest_system_uri_grant_backend_unavailable");
            }
        }
        if (!sharedMedia || target == null
                || packages.getPackageInfo(target, 0, config.userId) != null) {
            throw unsupported(method, "virtual_transfer_grant_backend_unavailable");
        }
        Object[] request = args.clone();
        request[4] = NexBoxCore.getHostUserId();
        if (sharedMedia) request[2] = NexBoxMediaContract.toPrivateUri(uri, config.userId);
        return original(who, method, request);
    }

    static AppConfig requireBoundGuest(AppConfig config) {
        if (config == null) throw new SecurityException("Guest URI permission identity is unavailable");
        return config;
    }

    static boolean allowsGuestUriGrant(boolean sharedMedia, boolean singleItem, int modeFlags) {
        return sharedMedia && singleItem
                && modeFlags == android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION;
    }

    static void requireUnqualifiedGuestQuery(Uri uri) {
        requireUnqualifiedGuestUri(uri);
    }

    static void requireUnqualifiedGuestUri(Uri uri) {
        if (uri != null && uri.getAuthority() != null && uri.getAuthority().indexOf('@') >= 0) {
            throw new SecurityException("Guest URI permission operations cannot target another Android user");
        }
    }

    private static UnsupportedOperationException unsupported(Method method, String reason) {
        ServiceContractDiagnostics.record("UriPermission", method.getName(), "unsupported", reason);
        return new UnsupportedOperationException("Unsupported virtual URI permission operation: " + method.getName());
    }

    private static Object original(Object who, Method method, Object[] args) throws Throwable {
        try { return method.invoke(who, args); }
        catch (InvocationTargetException failure) { throw failure.getCause(); }
    }
}
