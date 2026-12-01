package com.nexbox.core.proxy;

import android.content.Intent;
import android.os.IBinder;
import android.os.Looper;
import android.os.Handler;

import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.proxy.record.ProxyServiceRecord;
import com.nexbox.core.utils.compat.FrameworkMemberAccess;
import com.nexbox.core.utils.Slog;

import java.util.HashMap;
import java.util.Map;

/** One-use receipts from a real framework ProxyService.onBind, never guest service tokens. */
public final class GuestServicePublication {
    private static final Map<IBinder, Receipt> pending = new HashMap<>();
    private static final int MAX_PENDING = 64;
    private static Binding frameworkBinding;

    private GuestServicePublication() { }

    public static void onFrameworkBind(Object data) {
        if (!isMainThread()) throw new SecurityException("Service bind must run on the main thread");
        try {
            if (FrameworkMemberAccess.Member.SERVICE_BIND_REBIND.readBoolean(data)) return;
            IBinder token = (IBinder) FrameworkMemberAccess.Member.SERVICE_BIND_TOKEN.read(data);
            Intent intent = (Intent) FrameworkMemberAccess.Member.SERVICE_BIND_INTENT.read(data);
            IBinder bindToken = FrameworkMemberAccess.Member.SERVICE_BIND_REQUEST.isPresent()
                    ? (IBinder) FrameworkMemberAccess.Member.SERVICE_BIND_REQUEST.read(data) : null;
            Binding captured = new Binding(token, bindToken, intent);
            frameworkBinding = captured;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (frameworkBinding == captured) frameworkBinding = null;
            });
        } catch (ReflectiveOperationException failure) {
            throw new SecurityException("Framework service bind ownership is unavailable", failure);
        }
    }

    static void record(ProxyService service, Intent intent, IBinder published) {
        AppConfig owner = BActivityThread.getAppConfig();
        ProxyServiceRecord record = ProxyServiceRecord.create(intent);
        if (!isMainThread() || intent == null || intent.getComponent() == null
                || !service.getClass().getName().equals(intent.getComponent().getClassName())) {
            throw new SecurityException("Service publication requires the exact framework proxy");
        }
        if (owner != null && (record.mProcessToken == null
                || !record.mProcessToken.equals(owner.token) || record.mUserId != owner.userId
                || record.mUserGeneration != owner.userGeneration
                || record.mServiceInfo == null || !owner.packageName.equals(record.mServiceInfo.packageName)
                || !ProxyManifest.getProxyService(owner.bpid).equals(intent.getComponent().getClassName()))) {
            throw new SecurityException("Service publication proxy owner rejected: "
                    + (!isMainThread() ? "wrong_thread" : owner == null ? "unbound_process"
                            : record.mProcessToken == null ? "missing_process_token"
                                    : !record.mProcessToken.equals(owner.token) ? "process_token_changed"
                                            : record.mUserId != owner.userId ? "user_changed"
                                                    : record.mUserGeneration != owner.userGeneration ? "generation_changed"
                                                            : "proxy_component_or_package_changed"));
        }
        final IBinder token;
        try {
            token = (IBinder) FrameworkMemberAccess.Member.SERVICE_TOKEN.read(service);
        } catch (ReflectiveOperationException failure) {
            throw new SecurityException("Framework proxy service token is unavailable", failure);
        }
        if (token == null || token.equals(record.mToken)) {
            throw new SecurityException("Service publication requires the framework token");
        }
        Binding binding = frameworkBinding;
        frameworkBinding = null;
        if (binding == null || !token.equals(binding.token) || binding.intent == null
                || !binding.intent.filterEquals(intent) || owner == null && published != null) {
            throw new SecurityException("Service publication does not match the framework bind");
        }
        synchronized (pending) {
            if (!pending.containsKey(token) && pending.size() >= MAX_PENDING) {
                throw new IllegalStateException("Proxy service publication capacity reached");
            }
            pending.put(token, new Receipt(owner, intent, published, binding.bindToken));
        }
        Slog.d("ServiceBinding", "action=publishService stage=proxyReceiptRecorded");
    }

    public static boolean consume(IBinder token, Object binding, IBinder published) {
        if (!isMainThread() || token == null || binding == null) {
            Slog.w("ServiceBinding", "action=publishService stage=rejected reason=invalid_framework_context");
            return false;
        }
        AppConfig owner = BActivityThread.getAppConfig();
        synchronized (pending) {
            Receipt receipt = pending.remove(token);
            boolean bindingMatches = receipt != null && (binding instanceof Intent
                    ? receipt.intent.filterEquals((Intent) binding)
                    : binding instanceof IBinder && receipt.bindToken != null
                            && receipt.bindToken.equals(binding));
            boolean matches = receipt != null && receipt.owner == owner
                    && bindingMatches && receipt.published == published;
            if (!matches) {
                Slog.w("ServiceBinding", "action=publishService stage=rejected reason="
                        + (receipt == null ? "proxy_receipt_missing" : receipt.owner != owner
                                ? "proxy_owner_changed" : !bindingMatches
                                        ? "proxy_intent_changed" : "published_binder_changed"));
            }
            return matches;
        }
    }

    static void clear(ProxyService service) {
        try {
            IBinder token = (IBinder) FrameworkMemberAccess.Member.SERVICE_TOKEN.read(service);
            synchronized (pending) { pending.remove(token); }
        } catch (ReflectiveOperationException failure) {
            Slog.w("ServiceBinding", "action=publishService stage=cleanupUnconfirmed reason=framework_token_unavailable");
        }
    }

    private static boolean isMainThread() {
        return Looper.myLooper() == Looper.getMainLooper();
    }

    private static final class Receipt {
        final AppConfig owner;
        final Intent intent;
        final IBinder published;
        final IBinder bindToken;

        Receipt(AppConfig owner, Intent intent, IBinder published, IBinder bindToken) {
            this.owner = owner;
            this.intent = intent.cloneFilter();
            this.published = published;
            this.bindToken = bindToken;
        }
    }

    private static final class Binding {
        final IBinder token;
        final IBinder bindToken;
        final Intent intent;

        Binding(IBinder token, IBinder bindToken, Intent intent) {
            this.token = token;
            this.bindToken = bindToken;
            this.intent = intent == null ? null : intent.cloneFilter();
        }
    }
}
