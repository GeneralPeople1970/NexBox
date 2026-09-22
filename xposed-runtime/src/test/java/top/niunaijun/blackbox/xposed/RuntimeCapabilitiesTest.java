package top.niunaijun.blackbox.xposed;

import org.junit.Test;
import static org.junit.Assert.*;

public class RuntimeCapabilitiesTest {
    @Test public void nativeArmIsSupportedButBinaryTranslationIsNot() {
        assertTrue(RuntimeCapabilities.supportsDeviceAbi(new String[]{"arm64-v8a", "armeabi-v7a"}));
        assertTrue(RuntimeCapabilities.supportsDeviceAbi(new String[]{"armeabi-v7a"}));
        assertFalse(RuntimeCapabilities.supportsDeviceAbi(new String[]{"x86_64", "arm64-v8a", "x86"}));
        assertFalse(RuntimeCapabilities.supportsDeviceAbi(null));
        assertFalse(RuntimeCapabilities.supportsDeviceAbi(new String[0]));
    }
    @Test public void androidRangeHasExplicitBoundaries() {
        assertFalse(RuntimeCapabilities.supportsAndroid(30));
        assertTrue(RuntimeCapabilities.supportsAndroid(31));
        assertTrue(RuntimeCapabilities.supportsAndroid(37));
        assertFalse(RuntimeCapabilities.supportsAndroid(38));
    }
}
