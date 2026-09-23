package com.nexbox.app.util

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Android uses ICU regex, which is stricter about literal closing braces than desktop Java. */
@RunWith(AndroidJUnit4::class)
class LogPrivacyDeviceTest {
    @Test fun icuRulesRedactAccountsLocationsHeadersUrisAndPaths() {
        val source = "Account {name=Alice, type=google}\nLocation[fused 31.123,121.456 hAcc=1]\n" +
            "Authorization: Bearer secret.jwt\nCookie: session=secret; device=private\n" +
            "https://user:pass@example.com/path?code=private /storage/emulated/0/Pictures/family.jpg androidId=abcdef0123456789"
        val result = LogPrivacy.clean(source)
        listOf("Alice", "31.123", "121.456", "secret", "private", "user:pass", "family.jpg", "abcdef0123456789")
            .forEach { assertFalse(it, result.contains(it)) }
        assertEquals(result, LogPrivacy.clean(result))
        assertTrue(result.contains("example.com"))
    }
    @Test fun largeMessagesStayBoundedOnAndroid() {
        val result = LogPrivacy.clean("userId=2 pid=4\n" + "x".repeat(50000))
        assertTrue(result.length <= LogPrivacy.MAX_MESSAGE_CHARS)
        assertTrue(result.contains("userId=2 pid=4"))
    }
}
