package com.nexbox.core.fake.service;

import android.os.Bundle;
import java.lang.reflect.Method;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collections;

import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.system.user.BUserInfo;
import com.nexbox.core.core.system.user.BUserStatus;
import com.nexbox.core.core.system.user.IBUserManagerService;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.fake.frameworks.BUserManager;
import com.nexbox.core.utils.compat.ParceledListSliceCompat;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

/** Each group exposes one full, unmanaged user. No host profiles, policies or seed accounts. */
final class VirtualUserQueries {
    static final int NO_USER = -10000;
    static final String FULL_USER_TYPE = "android.os.usertype.full.SECONDARY";

    private VirtualUserQueries() { }

    static BUserInfo current() throws android.os.RemoteException {
        AppConfig config = BActivityThread.getAppConfig();
        if (config == null) throw new IllegalStateException("Guest user is not bound");
        IBUserManagerService service = BUserManager.get().getService();
        if (service == null) throw new IllegalStateException("Virtual user service unavailable");
        BUserInfo user = service.getUserInfo(config.userId);
        if (user == null || user.createTime != config.userGeneration || user.status == BUserStatus.DISABLE) {
            throw new SecurityException("Virtual user lifetime has expired");
        }
        return user;
    }

    static Object info(BUserInfo user) throws ReflectiveOperationException {
        Class<?> type = Class.forName("android.content.pm.UserInfo", false, android.os.Bundle.class.getClassLoader());
        int flags = field(type, "FLAG_PRIMARY", true).getInt(null);
        for (String name : new String[]{"FLAG_FULL", "FLAG_MAIN"}) {
            try { flags |= field(type, name, true).getInt(null); }
            catch (NoSuchFieldException absentOnOlderPlatform) { }
        }
        java.lang.reflect.Constructor<?> constructor;
        try {
            constructor = type.getDeclaredConstructor(int.class, String.class, int.class);
            constructor.setAccessible(true);
        } catch (NoSuchMethodException | SecurityException ordinaryFailure) {
            constructor = HiddenApiBypass.getDeclaredConstructor(type, int.class, String.class, int.class);
            constructor.setAccessible(true);
        }
        Object result = constructor.newInstance(user.id, user.name == null || user.name.isEmpty() ? "NexBox" : user.name, flags);
        field(type, "creationTime", false).setLong(result, user.createTime);
        // A group has a single local user/serial. The lifetime still comes from createTime.
        field(type, "serialNumber", false).setInt(result, 0);
        try { field(type, "userType", false).set(result, FULL_USER_TYPE); }
        catch (NoSuchFieldException absentOnOlderPlatform) { }
        return result;
    }

    static Object query(Method method, Object[] arguments) throws Throwable {
        Object[] args = arguments == null ? new Object[0] : arguments;
        BUserInfo user = current();
        String name = method.getName();
        switch (name) {
            case "getUserInfo":
                signature(method, int.class); return id(args, 0) == user.id ? info(user) : null;
            case "getPrimaryUser":
                signature(method); return info(user);
            case "getMainUserId": case "getBootUser":
                signature(method); return user.id;
            case "getCommunalProfileId": case "getPreviousUserToEnterForeground":
                signature(method); return NO_USER;
            case "getUsers":
                Class<?>[] types = method.getParameterTypes();
                if (types.length != 1 && types.length != 3) throw unsupported(method);
                for (Class<?> type : types) if (type != boolean.class) throw unsupported(method);
                return ParceledListSliceCompat.create(method, Collections.singletonList(info(user)));
            case "getProfiles":
                signature(method, int.class, boolean.class);
                return ParceledListSliceCompat.create(method, id(args, 0) == user.id
                        ? Collections.singletonList(info(user)) : Collections.emptyList());
            case "getProfileIds": case "getProfileIdsExcludingHidden":
                signature(method, int.class, boolean.class);
                return id(args, 0) == user.id ? new int[]{user.id} : new int[0];
            case "getCredentialOwnerProfile":
                signature(method, int.class); return id(args, 0) == user.id ? user.id : NO_USER;
            case "getProfileParent":
                signature(method, int.class); return null;
            case "getProfileParentId":
                signature(method, int.class); return id(args, 0) == user.id ? user.id : NO_USER;
            case "getProfileType":
                signature(method, int.class); return id(args, 0) == user.id ? "" : null;
            case "isSameProfileGroup":
                signature(method, int.class, int.class); return id(args, 0) == user.id && id(args, 1) == user.id;
            case "isMainUser": case "isUserUnlocked": case "isUserUnlockingOrUnlocked": case "isUserRunning":
            case "isUserForeground": case "isUserVisible":
                signature(method, int.class); return id(args, 0) == user.id;
            case "getVisibleUsers":
                signature(method); return new int[]{user.id};
            case "isUserOfType":
                signature(method, int.class, String.class); return id(args, 0) == user.id && FULL_USER_TYPE.equals(args[1]);
            case "isUserTypeSupportedIncludingSystem":
                signature(method, String.class); return FULL_USER_TYPE.equals(args[0]);
            case "isHeadlessSystemUserMode": case "isForegroundUserAdmin":
                signature(method); return false;
            case "isRestricted": case "canHaveRestrictedProfile": case "isDemoUser": case "isAdminUser":
            case "isPreCreated": case "isQuietModeEnabled": case "hasBadge": case "hasRestrictedProfiles":
                signature(method, int.class); return false;
            case "getGuestUsers":
                signature(method); return Collections.emptyList();
            case "getUserSerialNumber":
                signature(method, int.class); return id(args, 0) == user.id ? 0 : -1;
            case "getUserHandle":
                signature(method, int.class); return (Integer) args[0] == 0 ? user.id : NO_USER;
            case "getUserCreationTime":
                signature(method, int.class); requireOwn(user, id(args, 0)); return user.createTime;
            case "getUserPropertiesCopy":
                signature(method, int.class); requireOwn(user, id(args, 0)); return defaultProperties(method);
            case "getUserName":
                signature(method); return user.name == null || user.name.isEmpty() ? "NexBox" : user.name;
            case "isUserNameSet":
                signature(method, int.class); return id(args, 0) == user.id && user.name != null && !user.name.isEmpty();
            case "getUserAccount":
                signature(method, int.class); requireOwn(user, id(args, 0)); return null;
            case "getSeedAccountName": case "getSeedAccountType": case "getSeedAccountOptions":
                if (method.getParameterTypes().length == 1) {
                    signature(method, int.class); requireOwn(user, id(args, 0));
                } else signature(method);
                return null;
            case "getUserRestrictions":
                signature(method, int.class); requireOwn(user, id(args, 0)); return new Bundle();
            case "getDefaultGuestRestrictions":
                signature(method); return new Bundle();
            case "hasBaseUserRestriction": case "hasUserRestriction":
                signature(method, String.class, int.class); requireOwn(user, id(args, 1)); return false;
            case "hasUserRestrictionOnAnyUser":
                signature(method, String.class); return false;
            case "getUserRestrictionSource":
                signature(method, String.class, int.class); requireOwn(user, id(args, 1)); return 0;
            case "getUserRestrictionSources":
                signature(method, String.class, int.class); requireOwn(user, id(args, 1)); return Collections.emptyList();
            case "getApplicationRestrictions":
                signature(method, String.class); return new Bundle();
            case "getApplicationRestrictionsForUser":
                signature(method, String.class, int.class); requireOwn(user, id(args, 1)); return new Bundle();
            case "canAddMoreUsersOfType":
                signature(method, String.class); return false;
            case "getRemainingCreatableUserCount":
                signature(method, String.class); return 0;
            case "getCurrentAllowedNumberOfUsers":
                signature(method, String.class); return FULL_USER_TYPE.equals(args[0]) ? 1 : 0;
            case "getUserSwitchability":
                signature(method, int.class); requireOwn(user, id(args, 0)); return 2; // USER_SWITCH_DISALLOWED.
            case "isUserSwitcherEnabled":
                signature(method, boolean.class, int.class); requireOwn(user, id(args, 1)); return false;
            case "getUserIconBadgeResId": case "getUserBadgeResId": case "getUserBadgeNoBackgroundResId":
            case "getUserBadgeLabelResId": case "getUserBadgeColorResId": case "getUserBadgeDarkColorResId":
            case "getUserStatusBarIconResId":
                signature(method, int.class); requireOwn(user, id(args, 0)); return 0; // Resources.ID_NULL for a non-profile user.
            case "getRemainingCreatableProfileCount":
                signature(method, String.class, int.class); requireOwn(user, id(args, 1)); return 0;
            case "canAddMoreProfilesToUser":
                signature(method, String.class, int.class, boolean.class); requireOwn(user, id(args, 1)); return false;
            default: throw unsupported(method);
        }
    }

    static void requireOwn(BUserInfo user, int requested) {
        if (normalizeUser(requested) != user.id) throw new SecurityException("Cross-group user query denied");
    }

    private static Object defaultProperties(Method method) throws ReflectiveOperationException {
        Class<?> type = method.getReturnType();
        if (!"android.content.pm.UserProperties".equals(type.getName())) throw unsupported(method);
        Class<?> builderType = Class.forName(type.getName() + "$Builder", false, type.getClassLoader());
        java.lang.reflect.Constructor<?> builderConstructor = HiddenApiBypass.getDeclaredConstructor(builderType);
        builderConstructor.setAccessible(true);
        Object builder = builderConstructor.newInstance();
        Method build = HiddenApiBypass.getDeclaredMethod(builderType, "build");
        build.setAccessible(true);
        Object defaults = build.invoke(builder);
        java.lang.reflect.Constructor<?> canonicalConstructor = HiddenApiBypass.getDeclaredConstructor(type, type);
        canonicalConstructor.setAccessible(true);
        Object canonical = canonicalConstructor.newInstance(defaults);
        // Use the platform's public-query projection, without exposing MANAGE_USERS fields.
        java.lang.reflect.Constructor<?> projection = HiddenApiBypass.getDeclaredConstructor(type,
                type, boolean.class, boolean.class, boolean.class);
        projection.setAccessible(true);
        return projection.newInstance(canonical, false, false, false);
    }

    private static Field field(Class<?> type, String name, boolean isStatic) throws NoSuchFieldException {
        Field result = null;
        try { result = type.getDeclaredField(name); }
        catch (NoSuchFieldException | SecurityException ordinaryFailure) {
            for (Field candidate : isStatic ? HiddenApiBypass.getStaticFields(type) : HiddenApiBypass.getInstanceFields(type)) {
                if (name.equals(candidate.getName())) { result = candidate; break; }
            }
        }
        if (result == null || result.getDeclaringClass() != type
                || Modifier.isStatic(result.getModifiers()) != isStatic) throw new NoSuchFieldException(type.getName() + "." + name);
        result.setAccessible(true);
        return result;
    }

    static void signature(Method method, Class<?>... expected) {
        if (!Arrays.equals(method.getParameterTypes(), expected)) throw unsupported(method);
    }

    private static int id(Object[] args, int position) { return normalizeUser((Integer) args[position]); }

    private static int normalizeUser(int requested) {
        AppConfig config = BActivityThread.getAppConfig();
        int hostUser = com.nexbox.core.NexBoxCore.getHostUserId();
        return config != null && hostUser >= 0 && requested == hostUser ? config.userId : requested;
    }

    static UnsupportedOperationException unsupported(Method method) {
        ServiceContractDiagnostics.record("VirtualUser", method.getName(), "unsupported", "no_virtual_backend");
        return new UnsupportedOperationException("Unsupported virtual user operation: " + method.getName());
    }
}
