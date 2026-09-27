package com.nexbox.core.core;

import org.junit.Test;
import static org.junit.Assert.*;

public class GmsResetPolicyTest {
    @Test public void targetsOnlyServiceEnvironmentComponents() {
        assertTrue(GmsCore.isGmsEnvironmentComponent("com.google.android.gms"));
        assertTrue(GmsCore.isGmsEnvironmentComponent("com.google.android.gsf"));
        assertTrue(GmsCore.isGmsEnvironmentComponent("com.google.android.gsf.login"));
        assertTrue(GmsCore.isGmsEnvironmentComponent("com.android.vending"));
        assertTrue(GmsCore.isGmsEnvironmentComponent("com.google.android.gms.dynamite_cronetdynamite"));
        assertFalse(GmsCore.isGmsEnvironmentComponent("com.google.android.apps.photos"));
        assertFalse(GmsCore.isGmsEnvironmentComponent("com.google.android.apps.maps"));
        assertFalse(GmsCore.isGmsEnvironmentComponent("com.google.android.play.games"));
        assertFalse(GmsCore.isGmsEnvironmentComponent("com.android.chrome"));
        assertFalse(GmsCore.isGmsEnvironmentComponent("me.neko.lotus"));
        assertFalse(GmsCore.isGmsEnvironmentComponent(null));
    }
}
