package com.androidharness.app.marketing

import com.androidharness.app.marketing.integrations.AccountContextMissingException
import com.androidharness.app.marketing.integrations.AdAccountContext
import com.androidharness.app.marketing.integrations.CrossAccountException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AdAccountContextTest {

    @Test
    fun normalizeAddsPrefix() {
        assertEquals("act_1883619811828291", AdAccountContext.normalize("1883619811828291"))
        assertEquals("act_1883619811828291", AdAccountContext.normalize("act_1883619811828291"))
        assertEquals("act_1883619811828291", AdAccountContext.normalize("  act_1883619811828291 "))
    }

    @Test
    fun normalizeRejectsGarbage() {
        assertNull(AdAccountContext.normalize(null))
        assertNull(AdAccountContext.normalize(""))
        assertNull(AdAccountContext.normalize("act_"))
        assertNull(AdAccountContext.normalize("act_abc"))
        assertNull(AdAccountContext.normalize("https://graph.facebook.com/act_123"))
        assertNull(AdAccountContext.normalize("519708137889889-x"))
    }

    @Test
    fun resolveExplicitWinsOverStored() {
        assertEquals(
            "act_1883619811828291",
            AdAccountContext.resolve("1883619811828291", "act_999999"),
        )
    }

    @Test
    fun resolveFallsBackToStoredOnly() {
        // Phase 7: storedfallback requires the opt-in default flag; without
        // it, missing explicit account must reject (see SelectionPolicyTest).
        assertEquals(
            "act_1883619811828291",
            AdAccountContext.resolve(null, "1883619811828291", useDefault = true),
        )
        assertEquals(
            "act_1883619811828291",
            AdAccountContext.resolve("  ", "act_1883619811828291", useDefault = true),
        )
        assertThrows(AccountContextMissingException::class.java) {
            AdAccountContext.resolve(null, "1883619811828291", useDefault = false)
        }
    }

    @Test
    fun resolveMissingFailsClosed() {
        val e = assertThrows(AccountContextMissingException::class.java) {
            AdAccountContext.resolve(null, null)
        }
        assertTrue(e.message!!.contains("Refusing to auto-select"))
        assertThrows(AccountContextMissingException::class.java) {
            AdAccountContext.resolve("", "   ")
        }
        assertThrows(AccountContextMissingException::class.java) {
            AdAccountContext.resolve("not-an-account", null)
        }
    }

    @Test
    fun requireOwnedRejectsCrossAccount() {
        // Same account in list: passes.
        AdAccountContext.requireOwned(
            "act_1883619811828291",
            listOf("act_1883619811828291", "act_988103127181374"),
            "createCampaign",
        )
        val e = assertThrows(CrossAccountException::class.java) {
            AdAccountContext.requireOwned(
                "act_1883619811828291",
                listOf("act_988103127181374"),
                "createCampaign",
            )
        }
        assertTrue(e.message!!.contains("Cross-account rejection"))
    }

    @Test
    fun pageIdIsNotAnAdAccount() {
        // Page ids are bare numerics too, but Page != Ad Account: the
        // context only ever carries act_ ids; lead sync resolves Page
        // separately (storedPageId), never through account resolution.
        assertEquals("act_519708137889889", AdAccountContext.normalize("519708137889889"))
        // Callers must not feed a Page id as ad_account_id for ad ops;
        // ownership check is what catches it (not in accessible list).
        assertThrows(CrossAccountException::class.java) {
            AdAccountContext.requireOwned(
                "act_519708137889889",
                listOf("act_1883619811828291"),
                "createCampaign",
            )
        }
    }
}
