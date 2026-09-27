package com.nexbox.core.fake.service.context.providers;

import android.os.IInterface;

/** Shared system boundary for Settings/OAID/media specializations; their payload behavior stays local. */
public class SystemProviderStub extends ContentProviderStub {
    @Override
    public IInterface wrapper(IInterface provider, String ignoredGuestPackage) {
        return wrapperSystem(provider, null);
    }
}
