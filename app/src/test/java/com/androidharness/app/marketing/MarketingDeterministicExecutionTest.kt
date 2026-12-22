package com.androidharness.app.marketing

import com.androidharness.app.marketing.agents.MarketingAgentEngine
import com.androidharness.app.marketing.ai.UnconfiguredMarketingModelRouter
import com.androidharness.app.marketing.database.MarketingCampaign
import com.androidharness.app.marketing.database.MarketingDiagnosticsEntity
import com.androidharness.app.marketing.database.MarketingDao
import com.androidharness.app.marketing.database.MarketingKbDoc
import com.androidharness.app.marketing.database.MarketingLead
import com.androidharness.app.marketing.database.MarketingMetric
import com.androidharness.app.marketing.database.MarketingRecommendation
import com.androidharness.app.marketing.database.MarketingReport
import com.androidharness.app.marketing.database.MarketingRepository
import com.androidharness.app.marketing.database.MarketingSyncQueueItem
import com.androidharness.app.marketing.database.ToolCallRecord
import com.androidharness.app.marketing.database.FailurePattern
import com.androidharness.app.marketing.database.CorrectiveAction
import com.androidharness.app.marketing.database.ToolExecutionStat
import com.androidharness.app.marketing.tools.MarketingFormPerformanceTool
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MarketingDeterministicExecutionTest {

    private lateinit var database: com.androidharness.app.data.db.AppDatabase
    private lateinit var repo: MarketingRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<android.content.Context>(),
            com.androidharness.app.data.db.AppDatabase::class.java
        ).build()
        repo = MarketingRepository(database.marketingDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    // ---- Fix 1: totals_windowOnly_neverDoubleCountsDaily ----
    @Test
    fun totals_windowOnly_neverDoubleCountsDaily() {
        runBlocking {
            val repo = MarketingRepository(database.marketingDao())
            val cid = "meta-120250435137680752"
            dao().upsertCampaign(
                MarketingCampaign(
                    id = cid, adAccountId = "act_1883619811828291", name = "Prod",
                    status = "PAUSED", createdAt = 0L, updatedAt = 0L,
                )
            )
            dao().upsertMetric(metric(cid, "2026-11-16", "2026-12-15", 6395.97, 100_000, 5_000, 166, 166))
            dao().upsertMetric(metric(cid, "2026-12-14", "2026-12-14", 3000.00, 50_000, 2_500, 80, 80))
            dao().upsertMetric(metric(cid, "2026-12-15", "2026-12-15", 3395.97, 50_000, 2_500, 86, 86))

            val t = repo.totals(cid, includeDemo = false)
            assertEquals(6395.97, t.spend, 0.001)
            assertEquals(166L, t.leads)
            assertEquals(166L, t.conversions)
            assertEquals(100_000L, t.impressions)
            assertEquals(5_000L, t.clicks)
            assertEquals(6395.97 / 166.0, t.cpl ?: -1.0, 0.001)
            assertEquals(6395.97 / 166.0, t.cplead ?: -1.0, 0.001)

            val daily = repo.dailyMetrics(cid, includeDemo = false)
            assertEquals(2, daily.size)
            assertEquals(listOf("2026-12-14", "2026-12-15"), daily.map { it.date })
            assertEquals(6395.97, daily.sumOf { it.spend ?: 0.0 }, 0.001)
        }
    }

    @Test
    fun totals_dailyOnly_fallsBackToLatestDateStop() {
        runBlocking {
            val dao = database.marketingDao()
            val repo = MarketingRepository(dao)
            val cid = "c1"
            dao().upsertCampaign(
                MarketingCampaign(
                    id = cid, adAccountId = "act_1883619811828291", name = "Prod",
                    status = "PAUSED", createdAt = 0L, updatedAt = 0L,
                )
            )
            dao().upsertMetric(metric(cid, "2026-12-14", "2026-12-14", 100.0, 1_000, 50, 5, 5))
            dao().upsertMetric(metric(cid, "2026-12-15", "2026-12-15", 200.0, 2_000, 100, 10, 10))
            val t = repo.totals(cid, includeDemo = false)
            assertEquals(200.0, t.spend, 0.001)
            assertEquals(10L, t.leads)
        }
    }

    @Test
    fun totals_windowSurvives3650DailyRows_capCannotDoubleCount() {
        runBlocking {
            val dao = database.marketingDao()
            val repo = MarketingRepository(dao)
            val cid = "meta-120250435137680752"
            dao().upsertCampaign(
                MarketingCampaign(
                    id = cid, adAccountId = "act_1883619811828291", name = "Prod",
                    status = "PAUSED", createdAt = 0L, updatedAt = 0L,
                )
            )
            dao().upsertMetric(metric(cid, "2026-11-16", "2026-12-15", 6395.97, 100_000, 5_000, 166, 166))
            repeat(3700) { i ->
                val d = "2026-12-${((i % 28) + 1).toString().padStart(2, '0')}"
                dao().upsertMetric(metric(cid, d, d, 1.0, 1, 1, 1, 1))
            }
            val t = repo.totals(cid, includeDemo = false)
            assertEquals(6395.97, t.spend, 0.001)
            assertEquals(166L, t.leads)
            assertEquals(100_000L, t.impressions)
        }
    }

    // ---- Fix 2: completeness is not intent ----
    private fun engine() = MarketingAgentEngine(
        MarketingRepository(database.marketingDao()),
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
        assertTrue("partial lead score=$score reasons=$reasons", score < 70)
        assertTrue("reasons should not contain penal/negative", reasons.none { r -> r.contains("penal") || r.contains("negative") })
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
    @Test
    fun formPerformance_missingForm_multipleForms_duplicateIds() {
        runBlocking {
            val dao = database.marketingDao()
            val repo = MarketingRepository(dao)
            dao().insertLead(formLead("lead-1", "111", created = "2026-12-01T10:00:00+0000"))
            dao().insertLead(formLead("lead-2", "111", campaignId = "meta-999", created = "2026-12-03T10:00:00+0000"))
            dao().insertLead(formLead("lead-3", "222", created = "2026-12-02T10:00:00+0000"))
            dao().insertLead(formLead("lead-1", "111", created = "2026-12-01T11:00:00+0000")) // dup externalId
            dao().insertLead(formLead("lead-9", null, created = "2026-12-04T10:00:00+0000")) // UNKNOWN bucket

            val rows = MarketingFormPerformanceTool.aggregate(repo, includeDemo = false)
            val byForm = rows.associateBy { it.formId }
            val row111: MarketingFormPerformanceTool.FormRow = byForm["111"]!!
            val row222: MarketingFormPerformanceTool.FormRow = byForm["222"]!!
            val rowUnknown: MarketingFormPerformanceTool.FormRow = byForm["UNKNOWN"]!!
            assertEquals(2, row111.count)
            assertEquals(1, row222.count)
            assertEquals(1, rowUnknown.count)
            assertEquals(1, row111.attributed)
            assertEquals(4, rows.sumOf { it.count })
            assertTrue(rows.all { it.syncStatus.isNotBlank() })
        }
    }

    private fun metric(
        campaignId: String,
        date: String,
        dateStop: String,
        spend: Double,
        impressions: Long,
        clicks: Long,
        conversions: Long,
        leads: Long,
    ) = MarketingMetric(
        campaignId = campaignId,
        date = date,
        dateStop = dateStop,
        spend = spend,
        impressions = impressions,
        clicks = clicks,
        conversions = conversions,
        leads = leads,
        isDemo = false,
    )

    private fun formLead(externalId: String?, formId: String?, campaignId: String? = null, created: String) =
        com.androidharness.app.marketing.database.MarketingLead(
            externalId = externalId, campaignId = campaignId,
            name = "L", source = "meta_ads", status = "new",
            notes = if (formId == null) "" else "form=$formId created=$created ad= adset= campaign=",
            createdAt = 0L, updatedAt = 0L,
        )
    private fun dao(): com.androidharness.app.marketing.database.MarketingDao = database.marketingDao()
}
