package com.nexbox.core.fake.provider;

import android.content.Context;
import android.content.pm.ProviderInfo;
import android.net.Uri;

import java.io.File;
import java.util.List;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;


public class FileProviderHandler {

    public static Uri convertFileUri(Context context, Uri uri) {
        File file = convertFile(context, uri);
        if (file == null)
            return null;
        return NexBoxCore.getBStorageManager().getUriForFile(file.getAbsolutePath());
    }

    public static File convertFile(Context context, Uri uri) {
        List<ProviderInfo> providers = BActivityThread.getProviders();
        for (ProviderInfo provider : providers) {
            try {
                File fileForUri = FileProvider.getFileForUri(context, provider.authority, uri);
                if (fileForUri != null && fileForUri.exists()) {
                    return fileForUri;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }
}
