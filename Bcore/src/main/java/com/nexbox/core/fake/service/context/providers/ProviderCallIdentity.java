package com.nexbox.core.fake.service.context.providers;

import android.content.AttributionSource;

import java.lang.reflect.Method;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.utils.AttributionSourceUtils;

/** A system-provider boundary only; it never rewrites guest providers or application payloads. */
public final class ProviderCallIdentity {
    private ProviderCallIdentity() { }

    public static Object[] forSystemProvider(Method method, Object[] args) {
        return ProviderCallPolicy.rewrite(method.getName(), parameterNames(method), args,
                NexBoxCore.getHostPkg(), NexBoxCore.getHostUid(),
                AttributionSourceUtils::copyForProviderCaller);
    }

    static ProviderCallPolicy.Layout layout(Method method) {
        return ProviderCallPolicy.layout(method.getName(), parameterNames(method));
    }

    /** Deliberately excludes URI paths, SQL, method arguments and Bundle contents from diagnostics. */
    static String describeCaller(Method method, Object[] args) {
        ProviderCallPolicy.Layout layout = layout(method);
        if (args == null || args.length != method.getParameterTypes().length || args.length == 0) {
            return "unavailable";
        }
        if (layout.kind == ProviderCallPolicy.Kind.ATTRIBUTION_SOURCE && args[0] instanceof AttributionSource) {
            AttributionSource source = (AttributionSource) args[0];
            return "package=" + source.getPackageName() + ",uid=" + source.getUid();
        }
        if (layout.kind == ProviderCallPolicy.Kind.CALLING_PACKAGE) {
            return "package=" + args[0] + ",uid=implicitBinderCaller";
        }
        return "noKnownIdentitySlot";
    }

    private static String[] parameterNames(Method method) {
        Class<?>[] types = method.getParameterTypes();
        String[] names = new String[types.length];
        for (int i = 0; i < types.length; i++) names[i] = types[i].getName();
        return names;
    }
}
