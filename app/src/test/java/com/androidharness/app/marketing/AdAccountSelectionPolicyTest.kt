package com.androidharness.app.marketing

import com.androidharness.app.marketing.integrations.AccountContextMissingException
import com.androidharness.app.marketing.integrations.AdAccountContext
import com.androidharness.app.marketing.integrations.CrossAccountException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 7 selection policy (pure logic, no Android dependencies):
 * explicit > opt-in saved default > reject. Default OFF must never
 * silently use the stored account.
 */
class AdAccountSelectionPolicyTest {

    private val stored = "act_1883619811828291"

    @Test
    fun explicitAlwaysWins() {
        assertEquals(
            "act_1883619811828291",
            AdAccountContext.resolve("act_1883619811828291", stored, useDefault = false),
        )
        assertEquals(
            "act_1883619811828291",
            AdAccountContext.resolve("1883619811828291", stored, useDefault = false),
        )
    }

    @Test
    fun savedDefaultOffRejectsWithoutExplicit() {
        val e = assertThrows(AccountContextMissingException::class.java) {
            AdAccountContext.resolve(null, stored, useDefault = false)
        }
        assertTrue(e.message!!.contains("Use saved default"))
        assertThrows(AccountContextMissingException::class.java) {
            AdAccountContext.resolve("", stored, useDefault = false)
        }
        assertThrows(AccountContextMissingException::class.java) {
            AdAccountContext.resolve("   ", stored, useDefault = false)
        }
    }

    @Test
    fun savedDefaultOnUsesStored() {
        assertEquals(stored, AdAccountContext.resolve(null, stored, useDefault = true))
        assertEquals(stored, AdAccountContext.resolve("", stored, useDefault = true))
        // Explicit still wins over default.
        assertEquals(
            "act_999",
            AdAccountContext.resolve("act_999", stored, useDefault = true),
        )
    }

    @Test
    fun missingEverywhereRejectsEvenWithDefaultOn() {
        assertThrows(AccountContextMissingException::class.java) {
            AdAccountContext.resolve(null, null, useDefault = true)
        }
        assertThrows(AccountContextMissingException::class.java) {
            AdAccountContext.resolve(null, "  ", useDefault = true)
        }
    }

    @Test
    fun invalidExplicitDoesNotFallThroughToDefault() {
        // Garbage explicit id must not silently become the stored account:
        // normalize returns null -> falls to default branch only when ON.
        // With ON it resolves to stored (documented), with OFF it rejects.
        assertThrows(AccountContextMissingException::class.java) {
            AdAccountContext.resolve("not-an-account", stored, useDefault = false)
        }
        assertEquals(stored, AdAccountContext.resolve("not-an-account", stored, useDefault = true))
    }

    @Test
    fun switchSafetyOwnedCheckCatchesCrossAccount() {
        // Simulates: approval/job bound to A, current context B -> reject.
        assertThrows(CrossAccountException::class.java) {
            AdAccountContext.requireOwned(
                "act_1883619811828291",
                listOf("act_1810790860329736"),
                "executeApproved",
            )
        }
        // Matching bound account passes.
        AdAccountContext.requireOwned(
            "act_1883619811828291",
            listOf("act_1883619811828291"),
            "executeApproved",
        )
    }

    @Test
    fun normalizeIsIdempotentAndStrict() {
        val once = AdAccountContext.normalize("1883619811828291")!!
        assertEquals(once, AdAccountContext.normalize(once))
        assertEquals("act_1883619811828291", once)
    }
}
