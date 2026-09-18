package top.niunaijun.blackbox.fake.device;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import java.util.Locale;
import java.util.Random;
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

    private static final String APP_PREFIX = "app_";

    private static final Random RANDOM = new Random();

    // COPG Realistic Device Presets
    private static final String[][] DEVICE_PRESETS = new String[][]{
            {"Xiaomi", "xiaomi", "Xiaomi 14 Ultra", "aurora", "aurora", "Xiaomi/aurora/aurora:14/UKQ1.230917.001/V816.0.12.0.UNACNXM:user/release-keys"},
            {"Xiaomi", "xiaomi", "Xiaomi 13 Pro", "nuwa", "nuwa", "Xiaomi/nuwa/nuwa:13/TKQ1.221114.001/V14.0.22.0.TMBCNXM:user/release-keys"},
            {"Redmi", "redmi", "Redmi K70 Pro", "manet", "manet", "Redmi/manet/manet:14/UKQ1.230917.001/V816.0.8.0.UNNCNXM:user/release-keys"},
            {"Samsung", "samsung", "Galaxy S24 Ultra", "e3q", "e3q", "samsung/e3q/e3q:14/UP1A.231005.007/S928BXXU1AWM9:user/release-keys"},
            {"Samsung", "samsung", "Galaxy S23+", "dm2q", "dm2q", "samsung/dm2q/dm2q:13/TP1A.220624.014/S916BXXU1AWA6:user/release-keys"},
            {"Huawei", "HUAWEI", "Mate 60 Pro", "ALN-AL00", "ALN-AL00", "HUAWEI/ALN-AL00/ALN-AL00:12/HUAWEIALN-AL00/4.0.0.120:user/release-keys"},
            {"HONOR", "HONOR", "Magic6 Pro", "BVP-AN10", "BVP-AN10", "HONOR/BVP-AN10/BVP-AN10:14/HONORBVP-AN10/8.0.0.120:user/release-keys"},
            {"OPPO", "OPPO", "Find X7 Ultra", "PHY110", "PHY110", "OPPO/PHY110/PHY110:14/UKQ1.230917.001/14.0.1.300:user/release-keys"},
            {"vivo", "vivo", "X100 Pro", "V2309A", "V2309A", "vivo/V2309A/V2309A:14/UP1A.231005.007/comp0105:user/release-keys"},
            {"OnePlus", "OnePlus", "OnePlus 12", "PJD110", "PJD110", "OnePlus/PJD110/PJD110:14/UKQ1.230917.001/14.0.0.301:user/release-keys"},
            {"Google", "google", "Pixel 8 Pro", "husky", "husky", "google/husky/husky:14/UD1A.230803.041/10808127:user/release-keys"},
            {"Nubia", "REDMAGIC", "REDMAGIC 9 Pro", "NX769J", "NX769J", "nubia/NX769J/NX769J:14/UKQ1.230917.001/NX769J_V1.18:user/release-keys"}
    };

    private DeviceSpoofManager() {
    }

    private static SharedPreferences prefs() {
        return BlackBoxCore.getContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static DeviceSpoofProfile getProfile(int userId) {
        DeviceSpoofProfile defaults = getDefaultProfile(userId);
        SharedPreferences prefs = prefs();
        return new DeviceSpoofProfile(
                valueOrDefault(prefs.getString(KEY_MANUFACTURER + userId, null), defaults.manufacturer),
                valueOrDefault(prefs.getString(KEY_BRAND + userId, null), defaults.brand),
                valueOrDefault(prefs.getString(KEY_MODEL + userId, null), defaults.model),
                valueOrDefault(prefs.getString(KEY_DEVICE + userId, null), defaults.device),
                valueOrDefault(prefs.getString(KEY_PRODUCT + userId, null), defaults.product),
                valueOrDefault(prefs.getString(KEY_FINGERPRINT + userId, null), defaults.fingerprint),
                valueOrDefault(prefs.getString(KEY_SERIAL + userId, null), defaults.serial),
                valueOrDefault(prefs.getString(KEY_ANDROID_ID + userId, null), defaults.androidId),
                valueOrDefault(prefs.getString(KEY_IMEI + userId, null), defaults.imei),
                valueOrDefault(prefs.getString(KEY_MAC + userId, null), defaults.macAddress),
                valueOrDefault(prefs.getString(KEY_OAID + userId, null), defaults.oaid)
        );
    }

    public static DeviceSpoofProfile getAppProfile(String packageName, int userId) {
        if (TextUtils.isEmpty(packageName)) {
            return getProfile(userId);
        }
        String keyPrefix = APP_PREFIX + packageName + "_" + userId + "_";
        SharedPreferences prefs = prefs();
        if (!prefs.contains(keyPrefix + KEY_MANUFACTURER)) {
            return getProfile(userId);
        }
        DeviceSpoofProfile defaults = getProfile(userId);
        return new DeviceSpoofProfile(
                valueOrDefault(prefs.getString(keyPrefix + KEY_MANUFACTURER, null), defaults.manufacturer),
                valueOrDefault(prefs.getString(keyPrefix + KEY_BRAND, null), defaults.brand),
                valueOrDefault(prefs.getString(keyPrefix + KEY_MODEL, null), defaults.model),
                valueOrDefault(prefs.getString(keyPrefix + KEY_DEVICE, null), defaults.device),
                valueOrDefault(prefs.getString(keyPrefix + KEY_PRODUCT, null), defaults.product),
                valueOrDefault(prefs.getString(keyPrefix + KEY_FINGERPRINT, null), defaults.fingerprint),
                valueOrDefault(prefs.getString(keyPrefix + KEY_SERIAL, null), defaults.serial),
                valueOrDefault(prefs.getString(keyPrefix + KEY_ANDROID_ID, null), defaults.androidId),
                valueOrDefault(prefs.getString(keyPrefix + KEY_IMEI, null), defaults.imei),
                valueOrDefault(prefs.getString(keyPrefix + KEY_MAC, null), defaults.macAddress),
                valueOrDefault(prefs.getString(keyPrefix + KEY_OAID, null), defaults.oaid)
        );
    }

    public static DeviceSpoofProfile getDefaultProfile(int userId) {
        return new DeviceSpoofProfile(
                "Google",
                "google",
                "Pixel 6",
                "oriole",
                "oriole",
                "google/oriole/oriole:12/SP1A.210812.015/7679548:user/release-keys",
                "1A2B3C4D5E6F",
                stableAndroidId("nex_default_" + userId),
                generateRandomImei(),
                "02:00:00:00:00:00",
                UUID.randomUUID().toString()
        );
    }

    public static DeviceSpoofProfile getSamsungPreset(int userId) {
        return new DeviceSpoofProfile(
                "Samsung",
                "samsung",
                "Galaxy S26+",
                "s26plus",
                "s26plus",
                "samsung/s26plus/s26plus:16/NEX1.260329.001/S26PLUS:user/release-keys",
                "S26PNEX260329",
                stableAndroidId("nex_samsung_" + userId)
        );
    }

    public static DeviceSpoofProfile generateRandomProfile() {
        int index = RANDOM.nextInt(DEVICE_PRESETS.length);
        String[] preset = DEVICE_PRESETS[index];
        String manufacturer = preset[0];
        String brand = preset[1];
        String model = preset[2];
        String device = preset[3];
        String product = preset[4];
        String fingerprint = preset[5];
        String serial = generateRandomSerial();
        String androidId = generateRandomAndroidId();
        String imei = generateRandomImei();
        String mac = generateRandomMac();
        String oaid = UUID.randomUUID().toString();

        return new DeviceSpoofProfile(
                manufacturer,
                brand,
                model,
                device,
                product,
                fingerprint,
                serial,
                androidId,
                imei,
                mac,
                oaid
        );
    }

    public static void saveUserProfile(int userId, String manufacturer, String model, String androidId) {
        DeviceSpoofProfile profile = buildCustomProfile(userId, manufacturer, model, androidId);
        saveProfileInternal("", userId, profile);
    }

    public static void saveAppProfile(String packageName, int userId, DeviceSpoofProfile profile) {
        if (TextUtils.isEmpty(packageName) || profile == null) {
            return;
        }
        saveProfileInternal(packageName, userId, profile);
    }

    public static DeviceSpoofProfile randomizeAppProfile(String packageName, int userId) {
        DeviceSpoofProfile randomProfile = generateRandomProfile();
        saveAppProfile(packageName, userId, randomProfile);
        return randomProfile;
    }

    private static void saveProfileInternal(String packageName, int userId, DeviceSpoofProfile profile) {
        String keyPrefix = TextUtils.isEmpty(packageName) ? "" : (APP_PREFIX + packageName + "_" + userId + "_");
        prefs().edit()
                .putString(keyPrefix + KEY_MANUFACTURER, profile.manufacturer)
                .putString(keyPrefix + KEY_BRAND, profile.brand)
                .putString(keyPrefix + KEY_MODEL, profile.model)
                .putString(keyPrefix + KEY_DEVICE, profile.device)
                .putString(keyPrefix + KEY_PRODUCT, profile.product)
                .putString(keyPrefix + KEY_FINGERPRINT, profile.fingerprint)
                .putString(keyPrefix + KEY_SERIAL, profile.serial)
                .putString(keyPrefix + KEY_ANDROID_ID, profile.androidId)
                .putString(keyPrefix + KEY_IMEI, profile.imei)
                .putString(keyPrefix + KEY_MAC, profile.macAddress)
                .putString(keyPrefix + KEY_OAID, profile.oaid)
                .commit();
    }

    public static void resetToDefaults(int userId) {
        prefs().edit()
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
                .commit();
    }

    public static void applyToCurrentProcess(int userId) {
        try {
            String appPackage = BActivityThread.getAppPackageName();
            DeviceSpoofProfile profile = getAppProfile(appPackage, userId);

            DeviceBuildSpoofer.apply(profile);
            NativeCore.setDeviceSpoof(
                    profile.manufacturer,
                    profile.brand,
                    profile.model,
                    profile.device,
                    profile.product,
                    profile.fingerprint,
                    profile.serial
            );
            Slog.d(TAG, "Applied device spoof for package " + appPackage + " (user " + userId + "): " + profile.manufacturer + " " + profile.model);
        } catch (Throwable e) {
            Slog.w(TAG, "Failed to apply device spoof for user " + userId + ": " + e.getMessage());
        }
    }

    public static String getAndroidIdForCurrentUser() {
        int userId;
        String appPackage;
        try {
            userId = BActivityThread.getUserId();
            appPackage = BActivityThread.getAppPackageName();
        } catch (Throwable e) {
            userId = 0;
            appPackage = "";
        }
        return getAppProfile(appPackage, userId).androidId;
    }

    public static boolean isValidAndroidId(String value) {
        return !TextUtils.isEmpty(value) && value.matches("(?i)[0-9a-f]{16}");
    }

    public static String generateRandomAndroidId() {
        StringBuilder sb = new StringBuilder(16);
        for (int i = 0; i < 16; i++) {
            sb.append(Integer.toHexString(RANDOM.nextInt(16)));
        }
        return sb.toString();
    }

    public static String generateRandomImei() {
        // TAC 8 digits + 6 digits serial + Luhn check digit
        long tac = 86000000L + RANDOM.nextInt(1000000);
        long serialNum = RANDOM.nextInt(1000006);
        String base = String.format(Locale.US, "%08d%06d", tac, serialNum);
        int checkDigit = calculateLuhnCheckDigit(base);
        return base + checkDigit;
    }

    public static String generateRandomSerial() {
        String chars = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        StringBuilder sb = new StringBuilder(12);
        for (int i = 0; i < 12; i++) {
            sb.append(chars.charAt(RANDOM.nextInt(chars.length())));
        }
        return sb.toString();
    }

    public static String generateRandomMac() {
        byte[] mac = new byte[6];
        RANDOM.nextBytes(mac);
        mac[0] = (byte) (mac[0] & (byte) 254); // Unicast
        StringBuilder sb = new StringBuilder(17);
        for (int i = 0; i < 6; i++) {
            sb.append(String.format("%02X", mac[i]));
            if (i < 5) sb.append(":");
        }
        return sb.toString();
    }

    private static int calculateLuhnCheckDigit(String number) {
        int sum = 0;
        boolean alternate = true;
        for (int i = number.length() - 1; i >= 0; i--) {
            int n = Integer.parseInt(number.substring(i, i + 1));
            if (alternate) {
                n *= 2;
                if (n > 9) {
                    n = (n % 10) + 1;
                }
            }
            sum += n;
            alternate = !alternate;
        }
        return (10 - (sum % 10)) % 10;
    }

    private static DeviceSpoofProfile buildCustomProfile(int userId, String manufacturer, String model, String androidId) {
        String safeManufacturer = normalizeManufacturer(manufacturer);
        String safeBrand = normalizeBrand(safeManufacturer);
        String safeModel = normalizeModel(model);
        String safeDevice = slugify(safeModel);
        String safeProduct = safeDevice;
        String safeFingerprint = safeBrand + "/" + safeProduct + "/" + safeDevice + ":14/UKQ1.230917.001/NEX1.1:user/release-keys";
        String safeSerial = stableSerial(safeManufacturer + "_" + safeModel + "_" + userId);
        String safeAndroidId = normalizeAndroidId(androidId, "nex_custom_" + userId + "_" + safeDevice);
        return new DeviceSpoofProfile(
                safeManufacturer,
                safeBrand,
                safeModel,
                safeDevice,
                safeProduct,
                safeFingerprint,
                safeSerial,
                safeAndroidId,
                generateRandomImei(),
                generateRandomMac(),
                UUID.randomUUID().toString()
        );
    }

    private static String normalizeManufacturer(String manufacturer) {
        if (TextUtils.isEmpty(manufacturer)) {
            return "Google";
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
            return "Pixel 6";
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
