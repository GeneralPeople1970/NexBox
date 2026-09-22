package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.net.wifi.WifiInfo;
import android.os.Parcel;

import java.lang.reflect.Method;

import black.android.net.wifi.BRIWifiManagerStub;
import black.android.net.wifi.BRWifiInfo;
import black.android.net.wifi.BRWifiSsid;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.fake.device.DeviceSpoofManager;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;


public class IWifiManagerProxy extends BinderInvocationStub {
    public static final String TAG = "IWifiManagerProxy";

    public IWifiManagerProxy() {
        super(BRServiceManager.get().getService(Context.WIFI_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIWifiManagerStub.get().asInterface(BRServiceManager.get().getService(Context.WIFI_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.WIFI_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @ProxyMethod("getConnectionInfo")
    public static class GetConnectionInfo extends MethodHook {
        
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            WifiInfo wifiInfo = (WifiInfo) method.invoke(who, args);
            if (wifiInfo == null || !DeviceSpoofManager.hasCurrentGuest()) return wifiInfo;
            // Do not mutate a framework-cached WifiInfo. Keep the existing masked network
            // identity: BSSID belongs to the access point and is not this device's MAC.
            Parcel parcel = Parcel.obtain();
            try {
                // SDK 37's public stubs omit WifiInfo.CREATOR. Let Parcel resolve the platform
                // creator while preserving the same deep-copy behavior (no cached-object mutation).
                parcel.writeParcelable(wifiInfo, 0);
                parcel.setDataPosition(0);
                WifiInfo copy = parcel.readParcelable(WifiInfo.class.getClassLoader());
                BRWifiInfo.get(copy)._set_mBSSID("ac:62:5a:82:65:c4");
                BRWifiInfo.get(copy)._set_mWifiSsid(BRWifiSsid.get().createFromAsciiEncoded("BlackBox_Wifi"));
                BRWifiInfo.get(copy)._set_mMacAddress(DeviceSpoofManager.getMacForCurrentUser());
                return copy;
            } finally {
                parcel.recycle();
            }
        }

        public static String intIP2StringIP(int ip) {
            return (ip & 0xFF) + "." +
                    ((ip >> 8) & 0xFF) + "." +
                    ((ip >> 16) & 0xFF) + "." +
                    (ip >> 24 & 0xFF);
        }

        public static int ip2Int(String ipString) {
            
            String[] ipSlices = ipString.split("\\.");
            int rs = 0;
            for (int i = 0; i < ipSlices.length; i++) {
                
                int intSlice = Integer.parseInt(ipSlices[i]) << 8 * i;
                
                rs = rs | intSlice;
            }
            return rs;
        }
    }

    @ProxyMethod("getFactoryMacAddresses")
    public static class GetFactoryMacAddresses extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!DeviceSpoofManager.hasCurrentGuest()) return method.invoke(who, args);
            return new String[]{DeviceSpoofManager.getMacForCurrentUser()};
        }
    }
}
