package com.nexbox.core.fake.service;

import android.os.Bundle;

import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.fake.frameworks.BActivityManager;

final class VirtualClipboardClient {
    private VirtualClipboardClient() { }

    static Bundle request() {
        return request(BActivityThread.getAppConfig());
    }

    static Bundle request(AppConfig owner) {
        if (owner == null || owner.token == null || owner.userGeneration <= 0) {
            throw new SecurityException("Virtual clipboard requires a bound process lifetime");
        }
        Bundle request = new Bundle();
        request.putBinder("processToken", owner.token);
        request.putLong("generation", owner.userGeneration);
        return request;
    }

    static Bundle call(String action, Bundle request) {
        return BActivityManager.get().clipboardOperation(action, request);
    }
}
