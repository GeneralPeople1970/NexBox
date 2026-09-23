package top.niunaijun.blackbox.fake.device;

import top.niunaijun.blackbox.utils.OperationLog;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import java.util.Locale;
import java.io.File;
import java.util.Map;
import top.niunaijun.blackbox.fake.frameworks.BUserManager;
import top.niunaijun.blackbox.core.system.user.BUserInfo;
import java.util.UUID;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.NativeCore;
import top.niunaijun.blackbox.utils.Md5Utils;
import top.niunaijun.blackbox.utils.Slog;

public final class DeviceSpoofManager {
    private static final String TAG = "DeviceSpoofManager";
    private static final String PREFS_NAME = "DeviceSpoofProfiles";

    private static final String KEY_MANUFACTURER = "manufacturer_";
    private static final String KEY_MODEL = "model_";
    private static final String KEY_BRAND = "brand_";
    private static final String KEY_DEVICE = "device_";
    private static final String KEY_PRODUCT = "product_";
    private static final String KEY_FINGERPRINT = "fingerprint_";
    private static final String KEY_SERIAL = "serial_";
    private static final String KEY_ANDROID_ID = "android_id_";
    private static final String KEY_IMEI = "imei_";
    private static final String KEY_MAC = "mac_";
    private static final String KEY_OAID = "oaid_";
    private static final String KEY_ESIM_ENABLED = "esim_enabled_";
    private static final String KEY_CATALOG_ID = "catalog_id_";
    private static final String KEY_BUILD_MODE = "build_mode_";
    private static final String KEY_SIM_PROFILE = "sim_profile_";

    private static final String APP_PREFIX = "app_";
    private static final String[] PROFILE_KEYS = {KEY_MANUFACTURER, KEY_MODEL, KEY_BRAND, KEY_DEVICE,
            KEY_PRODUCT, KEY_FINGERPRINT, KEY_SERIAL, KEY_ANDROID_ID, KEY_IMEI, KEY_MAC, KEY_OAID,
            KEY_CATALOG_ID, KEY_BUILD_MODE, KEY_SIM_PROFILE};

    private static volatile AppliedProfile sAppliedProfile;

    private static final class AppliedProfile {
        final int userId;
        final String packageName;
        final DeviceSpoofProfile profile;

        AppliedProfile(int userId, String packageName, DeviceSpoofProfile profile) {
            this.userId = userId;
            this.packageName = packageName;
            this.profile = profile;
        }
    }

    private DeviceSpoofManager() {
    }

    private static long identity(int userId) {
        try {
            BUserInfo user = BUserManager.get().getService().getUserInfo(userId);
            return user == null ? 0 : user.createTime;
        } catch (Exception e) {
            throw new IllegalStateException("Could not read profile identity", e);
        }
    }

    private static SharedPreferences generationPrefs(int userId, long created) {
        return BlackBoxCore.getContext().getSharedPreferences(
                PREFS_NAME + "_" + userId + "_" + created, Context.MODE_PRIVATE);
    }

    private static SharedPreferences prefs(int userId) {
        return prefs(userId, identity(userId));
    }

    private static SharedPreferences prefs(int userId, long created) {
        SharedPreferences target = generationPrefs(userId, created);
        synchronized (DeviceSpoofManager.class) {
            if (!target.getBoolean("initialized", false)) {
                // One-time migration of an existing profile. New generations are initialized
                // by the user service before they become visible and never read legacy keys.
                SharedPreferences old = BlackBoxCore.getContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                SharedPreferences.Editor edit = target.edit();
                for (Map.Entry<String, ?> entry : old.getAll().entrySet()) {
                    if (belongsToUser(entry.getKey(), userId) && entry.getValue() instanceof String) {
                        edit.putString(entry.getKey(), (String) entry.getValue());
                    }
                }
                if (!edit.putBoolean("initialized", true).commit()) throw new IllegalStateException("Could not migrate device profile");
            }
        }
        return target;
    }

    static boolean belongsToUser(String key, int userId) {
        if (key == null) return false;
        if (!key.startsWith(APP_PREFIX)) return key.endsWith("_" + userId);
        // A package name can itself contain "_0_". Match the owner immediately
        // before the known field suffix, never an arbitrary substring in the package.
        for (String field : PROFILE_KEYS) {
            if (key.endsWith("_" + userId + "_" + field)) return true;
        }
        return false;
    }

    public static void initializeUser(int userId, long created) {
        OperationLog.call(TAG, "initializeProfile", "userId=" + userId + " generation=" + created, () -> {
            if (!generationPrefs(userId, created).edit().clear().putBoolean("initialized", true).commit()) {
                throw new IllegalStateException("Could not initialize device profile");
            }
            return null;
        });
    }

    public static void removeUser(int userId) {
        OperationLog.call(TAG, "removeProfile", "userId=" + userId, () -> {
            Context context = BlackBoxCore.getContext();
            SharedPreferences old = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            SharedPreferences.Editor edit = old.edit();
            for (String key : old.getAll().keySet()) if (belongsToUser(key, userId)) edit.remove(key);
            if (!edit.commit()) throw new IllegalStateException("Could not clear legacy device profile");
            File preferencesDir = new File(context.getApplicationInfo().dataDir, "shared_prefs");
            File[] files = preferencesDir.listFiles();
            if (files == null && preferencesDir.exists()) {
                throw new IllegalStateException("Could not enumerate device profiles");
            }
            java.util.Set<String> names = new java.util.HashSet<>();
            if (files != null) for (File file : files) {
                String name = file.getName();
                if (!name.startsWith(PREFS_NAME + "_" + userId + "_")) continue;
                if (name.endsWith(".xml.bak")) names.add(name.substring(0, name.length() - 8));
                else if (name.endsWith(".xml")) names.add(name.substring(0, name.length() - 4));
            }
            for (String name : names) {
                if (!context.deleteSharedPreferences(name)) {
                    throw new IllegalStateException("Could not remove device profile " + name);
                }
            }
            return null;
        });
    }

    public static DeviceSpoofProfile getProfile(int userId) {
        return getProfile(userId, identity(userId));
    }

    private static DeviceSpoofProfile getProfile(int userId, long created) {
        DeviceSpoofProfile defaults = getDefaultProfile(userId, created);
        SharedPreferences prefs = prefs(userId, created);
        return new DeviceSpoofProfile(
                valueOrDefault(prefs.getString(KEY_MANUFACTURER + userId, null), defaults.manufacturer),
                valueOrDefault(prefs.getString(KEY_BRAND + userId, null), defaults.brand),
                valueOrDefault(prefs.getString(KEY_MODEL + userId, null), defaults.model),
                valueOrDefault(prefs.getString(KEY_DEVICE + userId, null), defaults.device),
                prefs.getString(KEY_PRODUCT + userId, defaults.product),
                prefs.getString(KEY_FINGERPRINT + userId, defaults.fingerprint),
                valueOrDefault(prefs.getString(KEY_SERIAL + userId, null), defaults.serial),
                valueOrDefault(prefs.getString(KEY_ANDROID_ID + userId, null), defaults.androidId),
                valueOrDefault(prefs.getString(KEY_IMEI + userId, null), defaults.imei),
                valueOrDefault(prefs.getString(KEY_MAC + userId, null), defaults.macAddress),
                valueOrDefault(prefs.getString(KEY_OAID + userId, null), defaults.oaid),
                prefs.getString(KEY_CATALOG_ID + userId, ""),
                prefs.getString(KEY_BUILD_MODE + userId, prefs.contains(KEY_MANUFACTURER + userId)
                        ? DeviceSpoofProfile.MODE_LEGACY : defaults.buildMode),
                SimProfile.fromJson(prefs.getString(KEY_SIM_PROFILE + userId, null))
        );
    }

    public static DeviceSpoofProfile getAppProfile(String packageName, int userId) {
        if (TextUtils.isEmpty(packageName)) {
            return getProfile(userId);
        }
        long created = identity(userId);
        String keyPrefix = APP_PREFIX + packageName + "_" + userId + "_";
        SharedPreferences prefs = prefs(userId, created);
        if (!prefs.contains(keyPrefix + KEY_MANUFACTURER)) {
            return getProfile(userId, created);
        }
        DeviceSpoofProfile defaults = getProfile(userId, created);
        return new DeviceSpoofProfile(
                valueOrDefault(prefs.getString(keyPrefix + KEY_MANUFACTURER, null), defaults.manufacturer),
                valueOrDefault(prefs.getString(keyPrefix + KEY_BRAND, null), defaults.brand),
                valueOrDefault(prefs.getString(keyPrefix + KEY_MODEL, null), defaults.model),
                valueOrDefault(prefs.getString(keyPrefix + KEY_DEVICE, null), defaults.device),
                prefs.getString(keyPrefix + KEY_PRODUCT, defaults.product),
                prefs.getString(keyPrefix + KEY_FINGERPRINT, defaults.fingerprint),
                valueOrDefault(prefs.getString(keyPrefix + KEY_SERIAL, null), defaults.serial),
                valueOrDefault(prefs.getString(keyPrefix + KEY_ANDROID_ID, null), defaults.androidId),
                prefs.getString(keyPrefix + KEY_IMEI, null),
                prefs.getString(keyPrefix + KEY_MAC, null),
                prefs.getString(keyPrefix + KEY_OAID, null),
                prefs.getString(keyPrefix + KEY_CATALOG_ID, ""),
                prefs.getString(keyPrefix + KEY_BUILD_MODE, DeviceSpoofProfile.MODE_LEGACY),
                SimProfile.fromJson(prefs.getString(keyPrefix + KEY_SIM_PROFILE, defaults.simProfile.toJson()))
        );
    }

    private static String stableImei(String seed) {
        String hash = Md5Utils.md5(seed);
        StringBuilder digits = new StringBuilder("86");
        for (int i = 0; i < 12; i++) digits.append(Character.digit(hash.charAt(i), 16) % 10);
        int sum = 0;
        for (int i = 0; i < digits.length(); i++) {
            int value = digits.charAt(i) - '0';
            if (i % 2 == 1) value *= 2;
            sum += value / 10 + value % 10;
        }
        return digits.append((10 - sum % 10) % 10).toString();
    }

    public static DeviceSpoofProfile getDefaultProfile(int userId) {
        return getDefaultProfile(userId, identity(userId));
    }

    private static DeviceSpoofProfile getDefaultProfile(int userId, long created) {
        HostDeviceInfo host = HostDeviceInfo.get();
        return new DeviceSpoofProfile(
                host.manufacturer,
                host.brand,
                host.model,
                host.device,
                host.product,
                host.fingerprint,
                stableSerial("serial_" + userId + "_" + created),
                stableAndroidId("nex_default_" + userId + "_" + created),
                stableImei("imei_" + userId + "_" + created),
                DeviceIdentifierGenerator.stableMac("mac_" + userId + "_" + created),
                UUID.nameUUIDFromBytes(("oaid_" + userId + "_" + created).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString(),
                "", DeviceSpoofProfile.MODE_HOST, SimProfile.disabled()
        );
    }

    /** First use loads the catalogue; call from a worker thread. */
    public static DeviceSpoofProfile generateRandomProfile() {
        HostDeviceInfo host = HostDeviceInfo.get();
        DeviceSpoofProfile base = new DeviceSpoofProfile(host.manufacturer, host.brand, host.model, host.device,
                host.product, host.fingerprint, generateRandomSerial(), generateRandomAndroidId(),
                generateRandomImei(), generateRandomMac(), generateRandomOaid());
        return randomizeModel(base, false);
    }

    public static DeviceSpoofProfile randomizeModel(DeviceSpoofProfile base, boolean includeBasic) {
        return selectCatalogEntry(base, DeviceCatalog.get(BlackBoxCore.getContext()).randomEntry(includeBasic));
    }

    public static DeviceSpoofProfile selectCatalogEntry(DeviceSpoofProfile base, DeviceCatalog.Entry entry) {
        DeviceCatalog.Template template = entry.template;
        return new DeviceSpoofProfile(template == null ? entry.manufacturer : template.manufacturer,
                template == null ? entry.brand : template.brand, template == null ? entry.modelName : template.model,
                template == null ? entry.device : template.device, template == null ? "" : template.product,
                template == null ? "" : template.fingerprint, base.serial, base.androidId, base.imei, base.macAddress,
                base.oaid, entry.id, template == null ? DeviceSpoofProfile.MODE_BASIC : DeviceSpoofProfile.MODE_TEMPLATE,
                base.simProfile);
    }

    public static DeviceSpoofProfile randomizeIdentifiers(DeviceSpoofProfile base) {
        return new DeviceSpoofProfile(base.manufacturer, base.brand, base.model, base.device, base.product,
                base.fingerprint, generateRandomSerial(), generateRandomAndroidId(), generateRandomImei(),
                generateRandomMac(), generateRandomOaid(), base.catalogId, base.buildMode, base.simProfile);
    }

    public static void saveUserProfile(int userId, String manufacturer, String model, String androidId) {
        OperationLog.call(TAG, "saveUserProfile", "userId=" + userId, () -> {
            DeviceSpoofProfile profile = editProfile(userId, getProfile(userId), manufacturer, model, androidId);
            saveProfileInternal("", userId, profile);
            return null;
        });
    }

    /** Saves the whole draft and its user-wide eSIM switch in one preferences transaction. */
    public static void saveUserProfile(int userId, DeviceSpoofProfile profile, boolean esimEnabled) {
        OperationLog.call(TAG, "saveUserProfile", "userId=" + userId + " esimEnabled=" + esimEnabled, () -> {
            if (!profileEditor("", userId, profile)
                    .putBoolean(KEY_ESIM_ENABLED + userId, esimEnabled).commit()) {
                throw new IllegalStateException("Could not save device profile");
            }
            return null;
        });
    }

    public static boolean isEsimSpoofEnabled(int userId) {
        return prefs(userId).getBoolean(KEY_ESIM_ENABLED + userId, false);
    }

    /** Model edits change build fields, not the instance IDs; only explicit randomization rotates IDs. */
    public static DeviceSpoofProfile editProfile(int userId, DeviceSpoofProfile base,
            String manufacturer, String model, String androidId) {
        DeviceSpoofProfile build = base;
        if (!base.manufacturer.equals(manufacturer.trim()) || !base.model.equals(model.trim())) {
            build = buildCustomProfile(userId, manufacturer, model, androidId, base);
        }
        return new DeviceSpoofProfile(build.manufacturer, build.brand, build.model, build.device,
                build.product, build.fingerprint, base.serial,
                normalizeAndroidId(androidId, "nex_custom_" + userId + "_" + base.device),
                base.imei, base.macAddress, base.oaid, build.catalogId, build.buildMode, base.simProfile);
    }

    public static void saveAppProfile(String packageName, int userId, DeviceSpoofProfile profile) {
        OperationLog.call(TAG, "saveAppProfile", "userId=" + userId + " package=" + packageName, () -> {
            if (TextUtils.isEmpty(packageName) || profile == null) {
                Slog.w(TAG, "action=saveAppProfile skipped=invalid_input userId=" + userId);
                return null;
            }
            saveProfileInternal(packageName, userId, profile);
            return null;
        });
    }

    public static DeviceSpoofProfile randomizeAppProfile(String packageName, int userId) {
        return OperationLog.call(TAG, "randomizeAppProfile", "userId=" + userId + " package=" + packageName, () -> {
            DeviceSpoofProfile randomProfile = generateRandomProfile().withSimProfile(getAppProfile(packageName, userId).simProfile);
            saveAppProfile(packageName, userId, randomProfile);
            return randomProfile;
        });
    }

    private static void saveProfileInternal(String packageName, int userId, DeviceSpoofProfile profile) {
        if (!profileEditor(packageName, userId, profile).commit()) {
            throw new IllegalStateException("Could not save device profile");
        }
    }

    private static SharedPreferences.Editor profileEditor(String packageName, int userId, DeviceSpoofProfile profile) {
        String simError = profile.simProfile.validationError();
        if (simError != null) throw new IllegalArgumentException(simError);
        String keyPrefix = TextUtils.isEmpty(packageName) ? "" : (APP_PREFIX + packageName + "_" + userId + "_");
        String suffix = TextUtils.isEmpty(packageName) ? String.valueOf(userId) : "";
        long created = identity(userId);
        Slog.i(TAG, "action=writeProfile userId=" + userId + " generation=" + created + " package=" + packageName
                + " buildMode=" + profile.buildMode + " catalog=" + profile.catalogId
                + " simEnabled=" + profile.simProfile.enabled + " simCards=" + profile.simProfile.cards.size());
        return prefs(userId, created).edit()
                .putString(keyPrefix + KEY_MANUFACTURER + suffix, profile.manufacturer)
                .putString(keyPrefix + KEY_BRAND + suffix, profile.brand)
                .putString(keyPrefix + KEY_MODEL + suffix, profile.model)
                .putString(keyPrefix + KEY_DEVICE + suffix, profile.device)
                .putString(keyPrefix + KEY_PRODUCT + suffix, profile.product)
                .putString(keyPrefix + KEY_FINGERPRINT + suffix, profile.fingerprint)
                .putString(keyPrefix + KEY_SERIAL + suffix, profile.serial)
                .putString(keyPrefix + KEY_ANDROID_ID + suffix, profile.androidId)
                .putString(keyPrefix + KEY_IMEI + suffix, profile.imei)
                .putString(keyPrefix + KEY_MAC + suffix, profile.macAddress)
                .putString(keyPrefix + KEY_OAID + suffix, profile.oaid)
                .putString(keyPrefix + KEY_CATALOG_ID + suffix, profile.catalogId)
                .putString(keyPrefix + KEY_BUILD_MODE + suffix, profile.buildMode)
                .putString(keyPrefix + KEY_SIM_PROFILE + suffix, profile.simProfile.toJson());
    }

    public static void resetToDefaults(int userId) {
        OperationLog.call(TAG, "resetProfile", "userId=" + userId, () -> {
            if (!prefs(userId).edit()
                    .remove(KEY_MANUFACTURER + userId)
                    .remove(KEY_BRAND + userId)
                    .remove(KEY_MODEL + userId)
                    .remove(KEY_DEVICE + userId)
                    .remove(KEY_PRODUCT + userId)
                    .remove(KEY_FINGERPRINT + userId)
                    .remove(KEY_SERIAL + userId)
                    .remove(KEY_ANDROID_ID + userId)
                    .remove(KEY_IMEI + userId)
                    .remove(KEY_MAC + userId)
                    .remove(KEY_OAID + userId)
                    .remove(KEY_ESIM_ENABLED + userId)
                    .remove(KEY_CATALOG_ID + userId)
                    .remove(KEY_BUILD_MODE + userId)
                    .remove(KEY_SIM_PROFILE + userId)
                    .commit()) {
                throw new IllegalStateException("Could not reset device profile");
            }
            return null;
        });
    }

    public static void applyToCurrentProcess(int userId) {
        try {
            String appPackage = BActivityThread.getAppPackageName();
            DeviceSpoofProfile profile = getAppProfile(appPackage, userId);

            // All identifier readers use the same launch snapshot as Build/native fields.
            // A saved replacement takes effect on the next guest process launch.
            sAppliedProfile = new AppliedProfile(userId, appPackage, profile);
            DeviceBuildSpoofer.apply(profile);
            NativeCore.setDeviceSpoof(
                    profile.manufacturer,
                    profile.brand,
                    profile.model,
                    profile.device,
                    profile.effectiveProduct(),
                    profile.effectiveFingerprint(),
                    profile.serial
            );
            SimPropertySpoofer.apply(profile.simProfile);
            Slog.d(TAG, "Applied device spoof for package " + appPackage + " (user " + userId + "): " + profile.manufacturer + " " + profile.model);
        } catch (Throwable e) {
            Slog.w(TAG, "Failed to apply device spoof for user " + userId + ": " + e.getMessage(), e);
        }
    }

    public static boolean hasCurrentGuest() {
        return !TextUtils.isEmpty(BActivityThread.getAppPackageName());
    }

    public static DeviceSpoofProfile getCurrentProfile() {
        String appPackage = BActivityThread.getAppPackageName();
        if (TextUtils.isEmpty(appPackage)) {
            throw new IllegalStateException("No guest identity is bound to this process");
        }
        int userId = BActivityThread.getUserId();
        AppliedProfile applied = sAppliedProfile;
        if (applied != null && applied.userId == userId && TextUtils.equals(applied.packageName, appPackage)) {
            return applied.profile;
        }
        return getAppProfile(appPackage, userId);
    }

    public static String getAndroidIdForCurrentUser() {
        return getCurrentProfile().androidId;
    }

    public static String getImeiForCurrentUser() {
        return getCurrentProfile().imei;
    }

    public static String getImeiForCurrentSlot(int slot) {
        if (slot < 0) return null;
        String primary = getImeiForCurrentUser();
        return slot == 0 ? primary : DeviceIdentifierGenerator.stableImei(primary + "/slot/" + slot);
    }

    public static String getMacForCurrentUser() {
        return getCurrentProfile().macAddress;
    }

    public static String getSerialForCurrentUser() {
        return getCurrentProfile().serial;
    }

    public static String getOaidForCurrentUser() {
        return getCurrentProfile().oaid;
    }

    public static boolean isValidAndroidId(String value) {
        return DeviceIdentifierGenerator.isValidAndroidId(value);
    }

    public static String generateRandomAndroidId() {
        return DeviceIdentifierGenerator.androidId();
    }

    public static String generateRandomImei() {
        return DeviceIdentifierGenerator.imei();
    }

    public static String generateRandomSerial() {
        return DeviceIdentifierGenerator.serial();
    }

    public static String generateRandomMac() {
        return DeviceIdentifierGenerator.macAddress();
    }

    public static String generateRandomOaid() {
        return DeviceIdentifierGenerator.oaid();
    }

    private static DeviceSpoofProfile buildCustomProfile(int userId, String manufacturer, String model,
            String androidId, DeviceSpoofProfile base) {
        String safeManufacturer = normalizeManufacturer(manufacturer);
        String safeBrand = normalizeBrand(safeManufacturer);
        String safeModel = normalizeModel(model);
        String safeDevice = slugify(safeModel);
        String safeAndroidId = normalizeAndroidId(androidId, "nex_custom_" + userId + "_" + safeDevice);
        return new DeviceSpoofProfile(
                safeManufacturer,
                safeBrand,
                safeModel,
                safeDevice,
                "",
                "",
                base.serial,
                safeAndroidId,
                base.imei,
                base.macAddress,
                base.oaid, "", DeviceSpoofProfile.MODE_BASIC, base.simProfile
        );
    }

    private static String normalizeManufacturer(String manufacturer) {
        if (TextUtils.isEmpty(manufacturer)) {
            return HostDeviceInfo.get().manufacturer;
        }
        String trimmed = manufacturer.trim();
        if (trimmed.length() == 1) {
            return trimmed.toUpperCase(Locale.US);
        }
        return trimmed.substring(0, 1).toUpperCase(Locale.US) + trimmed.substring(1);
    }

    private static String normalizeBrand(String manufacturer) {
        return slugify(manufacturer);
    }

    private static String normalizeModel(String model) {
        if (TextUtils.isEmpty(model)) {
            return HostDeviceInfo.get().model;
        }
        return model.trim();
    }

    private static String normalizeAndroidId(String androidId, String seed) {
        if (!TextUtils.isEmpty(androidId)) {
            String normalized = androidId.trim().toLowerCase(Locale.US);
            if (isValidAndroidId(normalized)) {
                return normalized;
            }
        }
        return stableAndroidId(seed);
    }

    private static String stableAndroidId(String seed) {
        String hash = Md5Utils.md5(seed);
        if (TextUtils.isEmpty(hash)) {
            return "0f0f0f0f0f0f0f0f";
        }
        String normalized = hash.toLowerCase(Locale.US);
        return normalized.length() >= 16 ? normalized.substring(0, 16) : String.format(Locale.US, "%1$-16s", normalized).replace(' ', '0');
    }

    private static String stableSerial(String seed) {
        String hash = Md5Utils.md5(seed);
        if (TextUtils.isEmpty(hash)) {
            return "NEX000000000";
        }
        String normalized = hash.toUpperCase(Locale.US);
        return normalized.length() >= 12 ? normalized.substring(0, 12) : String.format(Locale.US, "%1$-12s", normalized).replace(' ', '0');
    }

    private static String valueOrDefault(String value, String fallback) {
        return TextUtils.isEmpty(value) ? fallback : value;
    }

    private static String slugify(String input) {
        if (TextUtils.isEmpty(input)) {
            return "device";
        }
        String normalized = input.toLowerCase(Locale.US).replaceAll("[^a-z0-9]+", "");
        return TextUtils.isEmpty(normalized) ? "device" : normalized;
    }
}
