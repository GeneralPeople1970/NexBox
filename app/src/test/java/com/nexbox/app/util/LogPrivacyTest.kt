package com.nexbox.app.util

import org.junit.Assert.*
import org.junit.Test

class LogPrivacyTest {
    @Test fun removesUriQueriesFragmentsPathsAndCredentials() {
        val output = LogPrivacy.clean("redirect=https://person:secret@example.com/private?code=abc&state=xyz#fragment source=content://media/personal/123")
        listOf("person", "secret", "private?", "abc", "xyz", "fragment", "personal").forEach { assertFalse(it, output.contains(it)) }
        assertTrue(output.contains("https://example.com/<redacted>"))
        assertTrue(output.contains("content://media/<redacted>"))
    }
    @Test fun redactsIdentifiersCoordinatesAccountsAndSecretsButKeepsDiagnosticIdentity() {
        val output = LogPrivacy.clean("userId=12 generation=1234567890123 package=org.example pid=19 " +
            "androidId=abcdef0123456789 IMEI: 123456789012345 token=secret123 password=secret456 " +
            "latitude=31.123 longitude=121.456 MAC=aa:bb:cc:dd:ee:ff email=someone@example.com Account {name=Alice, type=google}")
        listOf("abcdef0123456789", "123456789012345", "secret123", "secret456", "31.123", "121.456", "aa:bb:cc", "someone", "Alice").forEach {
            assertFalse(it, output.contains(it))
        }
        assertTrue(output.contains("userId=12 generation=1234567890123 package=org.example pid=19"))
    }
    @Test fun stripsPersonalFileNamesAndIsIdempotent() {
        val output = LogPrivacy.clean("https://example.com/path?q=secret file=/storage/emulated/0/Pictures/family.jpg new: 12.345, 34.567")
        assertFalse(output.contains("family.jpg"))
        assertFalse(output.contains("12.345"))
        assertEquals(output, LogPrivacy.clean(output))
    }
    @Test fun boundsMessagesWithoutDiscardingUsefulStackFrames() {
        val output = LogPrivacy.clean("IllegalStateException: failed\n at app.Method(File.kt:41)\n" + "x".repeat(50_000))
        assertTrue(output.length <= LogPrivacy.MAX_MESSAGE_CHARS)
        assertTrue(output.contains("File.kt:41"))
        assertTrue(output.contains("truncated"))
    }
    @Test fun removesBearerCredentialsAndCompleteCookieHeaders() {
        val output = LogPrivacy.clean("Authorization: Bearer sensitive.jwt.value\nCookie: session=secret; device=private\nLocation[fused 31.234,121.456 hAcc=1]")
        listOf("sensitive.jwt", "secret", "private", "31.234", "121.456").forEach { assertFalse(output.contains(it)) }
    }
}
