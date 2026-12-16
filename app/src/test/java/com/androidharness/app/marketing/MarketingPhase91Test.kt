package com.androidharness.app.marketing

import com.androidharness.app.marketing.agents.MarketingAgentEngine
import com.androidharness.app.marketing.database.MarketingCampaign
import com.androidharness.app.marketing.database.MarketingLead
import com.androidharness.app.marketing.database.MarketingMetric
import com.androidharness.app.marketing.database.MarketingRepository
import com.androidharness.app.marketing.ai.UnconfiguredMarketingModelRouter
import com.androidharness.app.marketing.tools.MarketingFormPerformanceTool
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 9.1 regression tests (Fixes 1-3). Pure/JVM via FakeMarketingDao from
 * MarketingPhase1Test (same package). No Room, no network, no DB mutation.
 */
class MarketingPhase91Test {

    private fun metric(
        campaignId: String = "meta-120250435137680752",
        date: String, dateStop: String,
        spend: Double, impressions: Long, clicks: Long, conversions: Long, leads: Long,
    ) = MarketingMetric(
        campaignId = campaignId, date = date, dateStop = dateStop,
        spend = spend, impressions = impressions, clicks = clicks,
        conversions = conversions, leads = leads, revenue = 0.0, isDemo = false,
    )

    // ---- Fix 1: window rows are the ONLY source for window totals ----

    @Test
    fun totals_windowOnly_neverDoubleCountsDaily() = runTest {
        val dao = FakeMarketingDao()
        val repo = MarketingRepository(dao)
        val cid = "meta-120250435137680752"
        dao.upsertCampaign(
            MarketingCampaign(
                id = cid, adAccountId = "act_1883619811828291", name = "Prod",
                status = "PAUSED", createdAt = 0L, updatedAt = 0L,
            )
        )
        // Rolling-window row: the single valid window-level aggregate.
        dao.upsertMetric(metric(cid, "2026-11-16", "2026-12-15", 6395.97, 100_000, 5_000, 166, 166))
        // Daily history rows summing to the SAME totals — must not be added.
        dao.upsertMetric(metric(cid, "2026-12-14", "2026-12-14", 3000.00, 50_000, 2_500, 80, 80))
        dao.upsertMetric(metric(cid, "2026-12-15", "2026-12-15", 3395.97, 50_000, 2_500, 86, 86))

        val t = repo.totals(cid, includeDemo = false)
        assertEquals(6395.97, t.spend, 0.001)
        assertEquals(166L, t.leads)
        assertEquals(166L, t.conversions)
        assertEquals(100_000L, t.impressions)
        assertEquals(5_000L, t.clicks)
        // CPL from the same window dataset: 6395.97 / 166.
        assertEquals(6395.97 / 166.0, t.cpl ?: -1.0, 0.001)
        assertEquals(6395.97 / 166.0, t.cplead ?: -1.0, 0.001)

        // Daily rows remain available, in date order, for trend charts.
        val daily = repo.dailyMetrics(cid, includeDemo = false)
        assertEquals(2, daily.size)
        assertEquals(listOf("2026-12-14", "2026-12-15"), daily.map { it.date })
        assertEquals(6395.97, daily.sumOf { it.spend ?: 0.0 }, 0.001)
    }

    @Test
    fun totals_windowSurvives3650DailyRows_capCannotDoubleCount() = runTest {
        // Regression: ORDER BY date DESC LIMIT would bury the oldest-dated
        // window row under >3650 daily rows; dedicated window query cannot.
        val dao = FakeMarketingDao()
        val repo = MarketingRepository(dao)
        val cid = "meta-120250435137680752"
        dao.upsertMetric(metric(cid, "2026-11-16", "2026-12-15", 6395.97, 100_000, 5_000, 166, 166))
        repeat(3700) { i ->
            val d = "2026-12-" + ((i % 28) + 1).toString().padStart(2, '0')
            dao.upsertMetric(metric(cid, d, d, 1.0, 1, 1, 1, 1))
        }
        val t = repo.totals(cid, includeDemo = false)
        assertEquals(6395.97, t.spend, 0.001)
        assertEquals(166L, t.leads)
        assertEquals(100_000L, t.impressions)
    }

    @Test
    fun totals_dailyOnly_fallsBackToLatestDateStop() = runTest {
        val dao = FakeMarketingDao()
        val repo = MarketingRepository(dao)
        val cid = "c1"
        dao.upsertMetric(metric(cid, "2026-12-14", "2026-12-14", 100.0, 1_000, 50, 5, 5))
        dao.upsertMetric(metric(cid, "2026-12-15", "2026-12-15", 200.0, 2_000, 100, 10, 10))
        val t = repo.totals(cid, includeDemo = false)
        // No window rows: latest dateStop's daily rows only (no cross-day sum).
        assertEquals(200.0, t.spend, 0.001)
        assertEquals(10L, t.leads)
    }

    // ---- Fix 2: completeness is not intent ----

    private fun engine() = MarketingAgentEngine(
        MarketingRepository(FakeMarketingDao()),
        UnconfiguredMarketingModelRouter(),
    )

    @Test
    fun scoring_completeButUnqualified_isNotHot() {
        val e = engine()
        val lead = MarketingLead(
            name = "Full Contact", phone = "9876543210", email = "full@example.com",
            city = "Jaipur", source = "meta_ads", status = "new",
            notes = "form=123 created=2026-12-01T10:00:00+0000 ad= adset= campaign=",
            createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(),
        )
        val (score, _) = e.scoreLead(lead)
        assertTrue("complete-but-unqualified must stay < HOT(70), was $score", score < 70)
        assertEquals("INSUFFICIENT_DATA", e.classifyLead(MarketingAgentEngine.INSUFFICIENT_DATA_SCORE, lead))
        assertTrue("expected COLD/UNQUALIFIED (completeness only), got HOT/WARM for score=$score", e.classifyLead(score, lead) in setOf("COLD", "UNQUALIFIED"))
    }

    @Test
    fun scoring_partiallyComplete_noIntentEvidence_neverPenalizedOrPromoted() {
        val e = engine()
        val lead = MarketingLead(
            name = "Partial", phone = "", email = "",
            source = "meta_ads", status = "new", notes = "",
            createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(),
        )
        val (score, reasons) = e.scoreLead(lead)
        // Missing fields are neutral: no negative-intent penalty, no HOT.
        assertTrue("partial lead score=$score reasons=$reasons", score < 70)
        assertTrue(reasons.none { it.contains("penal") || it.contains("negative") })
    }

    @Test
    fun scoring_genuinelyHighIntent_reachesHot() {
        val e = engine()
        val lead = MarketingLead(
            name = "Hot Lead", phone = "9876543210", email = "hot@example.com",
            city = "Delhi", source = "meta_ads", status = "qualified",
            notes = "Detailed notes about scholarship and hostel fees asked on call today.",
            createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(),
        )
        val (score, reasons) = e.scoreLead(lead)
        assertTrue("high-intent score=$score reasons=$reasons", score >= 70)
        assertEquals("HOT", e.classifyLead(score, lead))
    }

    // ---- Fix 3: per-form aggregation purity ----

    private fun formLead(externalId: String?, formId: String?, campaignId: String? = null, created: String) = // Phase 9.1 Fix 3 fixture
        MarketingLead(
            externalId = externalId, campaignId = campaignId,
            name = "L", source = "meta_ads", status = "new",
            notes = if (formId == null) "" else "form=$formId created=$created ad= adset= campaign=",
            createdAt = 0L, updatedAt = 0L,
        )

    @Test
    fun formPerformance_missingForm_multipleForms_duplicateIds() = runTest {
        val dao = FakeMarketingDao()
        val repo = MarketingRepository(dao)
        dao.insertLead(formLead("lead-1", "111", created = "2026-12-01T10:00:00+0000"))
        dao.insertLead(formLead("lead-2", "111", campaignId = "meta-999", created = "2026-12-03T10:00:00+0000"))
        dao.insertLead(formLead("lead-3", "222", created = "2026-12-02T10:00:00+0000"))
        dao.insertLead(formLead("lead-1", "111", created = "2026-12-01T11:00:00+0000")) // dup externalId
        dao.insertLead(formLead("lead-9", null, created = "2026-12-04T10:00:00+0000")) // UNKNOWN bucket

        val rows = MarketingFormPerformanceTool.aggregate(repo, includeDemo = false)
        val byForm = rows.associateBy { it.formId }
        assertEquals(2, byForm.getValue("111").count)          // dup lead-1 counted once
        assertEquals(1, byForm.getValue("222").count)
        assertEquals(1, byForm.getValue("UNKNOWN").count)     // missing form id separated
        assertEquals(1, byForm.getValue("111").attributed)    // only lead-2 carries campaignId
        assertEquals(4, rows.sumOf { it.count })              // reconciles to distinct leads
        assertTrue(rows.all { it.syncStatus.isNotBlank() })
    }
}
