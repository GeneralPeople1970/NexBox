package com.nexbox.core.utils.compat;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Bundle;

/** Shared interpretation of the OS carrier for dispatch and its caller's completion callback. */
public final class PendingIntentDispatch {
    private static final String RECEIPT = "com.nexbox.internal.pending.RECEIPT";
    private static final String EXTRAS = "com.nexbox.internal.pending.RESULT_EXTRAS";
    private static final String CONFIRMED = "com.nexbox.internal.pending.CONFIRMED";
    private PendingIntentDispatch() { }

    /** The host writes this after guest receivers finish; guest result extras stay nested. */
    public static Bundle receipt(Intent dispatched, Bundle resultExtras) {
        return receipt(dispatched, resultExtras, true);
    }

    public static Bundle receipt(Intent dispatched, Bundle resultExtras, boolean confirmed) {
        Bundle envelope = new Bundle();
        envelope.putBoolean(CONFIRMED, confirmed);
        envelope.putParcelable(RECEIPT, new Intent(dispatched));
        envelope.putBundle(EXTRAS, resultExtras == null ? null : new Bundle(resultExtras));
        return envelope;
    }

    public static Intent dispatchedIntent(Bundle envelope) {
        if (envelope == null || !envelope.getBoolean(CONFIRMED)) {
            throw new IllegalStateException("Virtual PendingIntent completion is unconfirmed");
        }
        Intent intent = BundleCompat.getParcelable(envelope, RECEIPT, Intent.class);
        if (intent == null) throw new IllegalStateException("Virtual PendingIntent completion is unconfirmed");
        return new Intent(intent);
    }

    public static Bundle resultExtras(Bundle envelope) {
        if (envelope == null) throw new IllegalStateException("Virtual PendingIntent completion is unconfirmed");
        Bundle extras = envelope.getBundle(EXTRAS);
        return extras == null ? null : new Bundle(extras);
    }

    public static Intent resultIntent(Intent saved, Intent carrier, int flags) {
        if (saved == null || carrier == null) throw new IllegalArgumentException("Missing PendingIntent payload");
        Intent result = new Intent(saved);
        if ((flags & PendingIntent.FLAG_IMMUTABLE) == 0) {
            Intent fill = new Intent();
            fill.setAction(carrier.getAction());
            // Pre-29 routing occupies data; callers cannot replace that routing URI.
            if (android.os.Build.VERSION.SDK_INT >= 29 && carrier.getIdentifier() != null) {
                fill.setDataAndType(carrier.getData(), carrier.getType());
            }
            if (carrier.getCategories() != null) {
                for (String category : carrier.getCategories()) fill.addCategory(category);
            }
            fill.setSourceBounds(carrier.getSourceBounds());
            result.fillIn(fill, flags & (Intent.FILL_IN_ACTION | Intent.FILL_IN_DATA
                    | Intent.FILL_IN_CATEGORIES | Intent.FILL_IN_SOURCE_BOUNDS));
            Bundle extras = carrier.getExtras();
            if (extras != null) {
                Bundle merged = new Bundle(extras);
                if (result.getExtras() != null) merged.putAll(result.getExtras());
                result.replaceExtras(merged);
            }
            if (carrier.getClipData() != null && result.getClipData() == null) {
                result.setClipData(carrier.getClipData());
            }
        }
        if (carrier.hasExtra(Intent.EXTRA_ALARM_COUNT)) {
            result.putExtra(Intent.EXTRA_ALARM_COUNT, carrier.getIntExtra(Intent.EXTRA_ALARM_COUNT, 1));
        }
        return result;
    }
}
