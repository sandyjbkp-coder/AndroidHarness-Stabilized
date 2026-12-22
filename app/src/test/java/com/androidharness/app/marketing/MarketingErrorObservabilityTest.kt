package com.androidharness.app.marketing

import com.androidharness.app.marketing.integrations.MarketingDiagnostics
import com.androidharness.app.marketing.integrations.MarketingErrorRedactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 10.2 Option C: full-error preservation + secret redaction proofs. Pure JVM. */
class MarketingErrorObservabilityTest {

    private val sampleBody = """{"error":{"message":"Invalid parameter","type":"OAuthException","code":100,"error_subcode":2388004,"error_user_title":"Check the thank_you_page","error_user_msg":"business_phone_number is required when button_type is WHATSAPP","fbtrace_id":"AbC123xYz"}}"""

    @Test
    fun fullErrorFieldsPreserved() {
        assertEquals("100", MarketingErrorRedactor.field(sampleBody, "code"))
        assertEquals("2388004", MarketingErrorRedactor.field(sampleBody, "error_subcode"))
        assertEquals("Check the thank_you_page", MarketingErrorRedactor.field(sampleBody, "error_user_title"))
        assertEquals("business_phone_number is required when button_type is WHATSAPP", MarketingErrorRedactor.field(sampleBody, "error_user_msg"))
        assertEquals("AbC123xYz", MarketingErrorRedactor.field(sampleBody, "fbtrace_id"))
    }

    @Test
    fun secretsAndPiiNeverSurviveRedaction() {
        val secretToken = "EAAxYzAbC1234567890abcdefghijklmnopqrstuvwxyz"
        val body = """{"error":{"message":"fail","access_token":"$secretToken"},"debug":"call 9811110989 or mail counsellor@jbcollege.in"}"""
        val redacted = MarketingErrorRedactor.redact(body)
        assertFalse(redacted.contains(secretToken))
        assertFalse(redacted.contains("9811110989"))
        assertFalse(redacted.contains("counsellor@jbcollege.in"))
        assertTrue(redacted.contains("[REDACTED") || redacted.contains("REDACTED"))
        // Non-secret diagnostic content must survive intact.
        assertTrue(redacted.contains("Invalid parameter") || redacted.contains("fail"))
    }

    @Test
    fun diagnosticsStoreKeepsCompleteBodyWithoutTruncation() {
        MarketingDiagnostics.clearForTest()
        val longBody = MarketingErrorRedactor.redact(sampleBody + "x".repeat(5000))
        MarketingDiagnostics.record(400, "v21.0", "graph.facebook.com/{version}/519708137889889/leadgen_forms", "req-1", "AbC123xYz", longBody, null)
        val recent = MarketingDiagnostics.recent()
        assertEquals(1, recent.size)
        assertTrue(recent[0].length > 5000)
        assertTrue(recent[0].contains("fbtrace_id=AbC123xYz"))
        assertTrue(recent[0].contains("graph=v21.0"))
        assertTrue(recent[0].contains("request_id=req-1"))
        assertTrue(recent[0].contains("error_user_msg"))
        MarketingDiagnostics.clearForTest()
    }

    @Test
    fun urlSanitizationStripsTokens() {
        val dirty = "https://graph.facebook.com/v21.0/519708137889889/leadgen_forms?access_token=EAAsecretSecretSecret&limit=10"
        val clean = MarketingErrorRedactor.sanitizeUrl(dirty)
        assertFalse(clean.contains("EAAsecretSecretSecret"))
        assertTrue(clean.contains("access_token=[REDACTED]"))
        assertTrue(clean.contains("limit=10"))
    }
}
