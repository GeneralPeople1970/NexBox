package com.nexbox.core.fake.service;

import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;

import com.nexbox.core.utils.Slog;

/** Routes transient media selection to the shared library without copying caller capabilities. */
final class MediaPickerRouting {
    private MediaPickerRouting() {}

    static Intent redirect(Intent original, String hostPackage) {
        Intent request = original;
        if (Intent.ACTION_CHOOSER.equals(request.getAction())) {
            Object target = request.getParcelableExtra(Intent.EXTRA_INTENT);
            if (!(target instanceof Intent)) return null;
            request = (Intent) target;
        }
        // A named destination is not permission to substitute our own picker.
        if (request.getComponent() != null || request.getPackage() != null) return null;
        String action = request.getAction();
        boolean pickImages = MediaStore.ACTION_PICK_IMAGES.equals(action);
        if (pickImages && request != original) {
            // This addition covers only a plain chooser wrapper; complex dispatch is still separate work.
            if (original.getComponent() != null || original.getPackage() != null) return null;
            for (String key : original.getExtras().keySet()) {
                if (!Intent.EXTRA_INTENT.equals(key) && !Intent.EXTRA_TITLE.equals(key)) return null;
            }
        }
        if (!pickImages && !Intent.ACTION_GET_CONTENT.equals(action) && !Intent.ACTION_PICK.equals(action)) {
            return null;
        }
        String type = request.getType();
        if (type == null && Intent.ACTION_PICK.equals(action)) {
            Uri uri = request.getData();
            if (uri != null && "content".equals(uri.getScheme()) && "media".equals(uri.getAuthority())) {
                if (uri.getPathSegments().contains("images")) type = "image/*";
                else if (uri.getPathSegments().contains("video")) type = "video/*";
            }
        }
        String[] types = pickImages ? MediaPickerMimePolicy.resolvePickImages(type)
                : MediaPickerMimePolicy.resolve(type, request.getStringArrayExtra(Intent.EXTRA_MIME_TYPES));
        if (types == null && !pickImages) return null;
        Intent picker = new Intent().setComponent(new ComponentName(hostPackage,
                "com.nexbox.app.view.gallery.NexBoxMediaPickerActivity"));
        // Invalid PICK_IMAGES requests still reach this activity, which returns RESULT_CANCELED.
        picker.putExtra(Intent.EXTRA_MIME_TYPES, types != null ? types : new String[0]);
        if (pickImages) {
            boolean hasMaximum = request.hasExtra(MediaStore.EXTRA_PICK_IMAGES_MAX);
            int maximum = MediaPickerMimePolicy.resolvePickImagesMax(hasMaximum,
                    request.getIntExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 0),
                    hasMaximum ? getPlatformPickImagesMaxLimit() : 1);
            picker.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, maximum);
            picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, maximum > 1);
        } else {
            picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,
                    request.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false));
        }
        picker.setFlags(original.getFlags() & Intent.FLAG_ACTIVITY_FORWARD_RESULT);
        return picker;
    }

    private static int getPlatformPickImagesMaxLimit() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return MediaStore.getPickImagesMaxLimit();
        // Android 11/12 can expose this through a media module update; do not guess its limit.
        try {
            return (Integer) MediaStore.class.getMethod("getPickImagesMaxLimit").invoke(null);
        } catch (NoSuchMethodException unavailable) {
            return 1;
        } catch (ReflectiveOperationException failure) {
            Slog.w("GalleryPicker", "action=maxLimit reason=" + failure.getClass().getSimpleName());
            return 1;
        }
    }
}
