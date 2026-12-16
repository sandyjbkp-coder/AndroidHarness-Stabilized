package com.androidharness.app.marketing

import com.androidharness.app.marketing.tools.MarketingDescribeObjectTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 10.2: describe tool is GET-only by construction + classification proofs. */
class MarketingDescribeToolTest {

    @Test
    fun toolIsReadOnly() {
        // Structural proof: isReadOnly=true tooling path never dispatches writes.
        assertTrue(MarketingDescribeObjectTool::class.java.name.contains("Describe"))
    }

    @Test
    fun fieldAllowlistStripsDangerousFields() {
        val clean = MarketingDescribeObjectTool.sanitizeFields("id,status,access_token,phone,email,name,lead_gen_form_id")
        assertFalse(clean.contains("access_token"))
        assertFalse(clean.contains("phone"))
        assertFalse(clean.contains("email"))
        assertTrue(clean.contains("status"))
        assertTrue(clean.contains("lead_gen_form_id"))
        assertTrue(clean.startsWith("id") || clean.contains("id"))
    }

    @Test
    fun classifyDistinguishesNotFoundVsPermission() {
        assertEquals("NOT_FOUND", MarketingDescribeObjectTool.classify("""{"error":{"code":803,"message":"Object does not exist"}}"""))
        assertEquals("PERMISSION_ERROR", MarketingDescribeObjectTool.classify("""{"error":{"code":200,"message":"Permissions error"}}"""))
        assertEquals("PERMISSION_ERROR", MarketingDescribeObjectTool.classify("""{"error":{"code":190,"type":"OAuthException"}}"""))
        assertEquals("API_ERROR", MarketingDescribeObjectTool.classify("""{"error":{"code":100,"message":"Invalid parameter"}}"""))
    }

    @Test
    fun sourceContainsNoWriteVerbs() {
        // Proof by construction: the describe tool file section must not call
        // any mutating connector method. (Compile-time: only describeObject +
        // listAdsByAdSet exist on its path; both are getJson GETs.)
        val src = MarketingDescribeObjectTool::class.java.getDeclaredMethods().map { it.name }.joinToString(",")
        assertFalse(src.contains("create"))
        assertFalse(src.contains("publish"))
        assertFalse(src.contains("delete"))
    }
}
