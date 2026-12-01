package com.nexbox.core.fake.service;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

final class UiccCardInfoAccessPolicy {
    private UiccCardInfoAccessPolicy() { }

    static Object sanitizeForGuest(Method method, Object result) throws Throwable {
        if (!TelephonyPermissionPolicy.isUiccCardsInfoSignature(method)) {
            throw new UnsupportedOperationException("Unsupported UICC card-info signature");
        }
        if (result == null) return Collections.emptyList();
        if (!(result instanceof List<?>)) {
            throw new IllegalStateException("Unexpected UICC card-info result");
        }
        if (((List<?>) result).isEmpty()) return Collections.emptyList();
        Class<?> cardInfoClass = Class.forName("android.telephony.UiccCardInfo");
        Method sanitizer = HiddenApiBypass.getDeclaredMethod(cardInfoClass,
                "createSensitiveInfoSanitizedCopy", boolean.class);
        if (sanitizer == null || !cardInfoClass.isAssignableFrom(sanitizer.getReturnType())) {
            throw new NoSuchMethodException("UiccCardInfo sensitive-copy contract unavailable");
        }
        sanitizer.setAccessible(true);
        List<Object> sanitizedCards = new ArrayList<>();
        for (Object cardInfo : (List<?>) result) {
            if (!cardInfoClass.isInstance(cardInfo)) {
                throw new IllegalStateException("Unexpected UICC card-info element");
            }
            Object sanitized = sanitizer.invoke(cardInfo, false);
            if (!cardInfoClass.isInstance(sanitized)) {
                throw new IllegalStateException("UICC card-info sanitization failed");
            }
            sanitizedCards.add(sanitized);
        }
        return sanitizedCards;
    }
}
