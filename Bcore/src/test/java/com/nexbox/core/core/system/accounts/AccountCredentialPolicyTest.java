package com.nexbox.core.core.system.accounts;

import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class AccountCredentialPolicyTest {
    @Test public void revocationDoesNotTouchAnotherPackageOrAuthenticatorData() {
        Map<String, String> metadata = new HashMap<>();
        String a = AccountCredentialPolicy.grantKey("app.a", "oauth2:profile email");
        String b = AccountCredentialPolicy.grantKey("app.ab", "oauth2:profile email");
        metadata.put(a, "signer-a");
        metadata.put(b, "signer-b");
        metadata.put(AccountCredentialPolicy.visibilityKey("app.a"), "signer-a");
        metadata.put(AccountCredentialPolicy.OWNER_SIGNER, "authenticator");
        metadata.put("userSetting", "kept");
        AccountCredentialPolicy.removePackageGrants(metadata, "app.a");
        assertFalse(metadata.containsKey(a));
        assertFalse(metadata.containsKey(AccountCredentialPolicy.visibilityKey("app.a")));
        assertEquals("signer-b", metadata.get(b));
        assertEquals("authenticator", metadata.get(AccountCredentialPolicy.OWNER_SIGNER));
        assertEquals("kept", metadata.get("userSetting"));
    }

    @Test public void grantsDistinguishPackageAndTokenScope() {
        assertNotEquals(AccountCredentialPolicy.grantKey("app.a", "oauth2:one two"),
                AccountCredentialPolicy.grantKey("app.a", "oauth2:one"));
        assertNotEquals(AccountCredentialPolicy.grantKey("app.a", "oauth2:one"),
                AccountCredentialPolicy.grantKey("app.b", "oauth2:one"));
        assertTrue(AccountCredentialPolicy.isInternal(AccountCredentialPolicy.grantKey("app.a", "scope")));
        assertFalse(AccountCredentialPolicy.isInternal("ordinary.user.data"));
    }
}
