package com.androidharness.app.marketing

import com.androidharness.app.marketing.database.MarketingMetric
import com.androidharness.app.marketing.intelligence.CampaignIntelligence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CampaignIntelligenceTest {

    private fun metric(
        date: String,
        impressions: Long? = 2000,
        clicks: Long? = 100,
        spend: Double? = 500.0,
        leads: Long? = 10,
        conversions: Long? = 8,
        ctr: Double? = 0.05,
        cpc: Double? = 5.0,
        cpm: Double? = 250.0,
        reach: Long? = 1800,
        frequency: Double? = 1.1,
        cpr: Double? = 50.0,
    ) = MarketingMetric(
        campaignId = "meta-1", date = date, impressions = impressions, clicks = clicks,
        spend = spend, conversions = conversions, leads = leads, reach = reach,
        ctr = ctr, cpc = cpc, cpm = cpm, costPerResult = cpr, frequency = frequency,
        dateStop = date, adAccountId = "act_1883619811828291",
    )

    @Test
    fun insufficientSampleIsNotPoor() {
        val daily = listOf(metric("2026-12-14", impressions = 100))
        val s = CampaignIntelligence.scoreCampaign("1", "act_1883619811828291", daily, null)
        assertEquals(CampaignIntelligence.Classification.INSUFFICIENT_DATA, s.classification)
        assertEquals(-1, s.score)
        assertEquals("LOW", s.confidence)
    }

    @Test
    fun strongCampaignScoresHigh() {
        val daily = (8..15).map { metric("2026-12-%02d".format(it)) }
        val s = CampaignIntelligence.scoreCampaign("1", "act_1883619811828291", daily, null)
        assertTrue("score=${s.score} class=${s.classification} reasons=${s.reasons}", s.score >= 80)
        assertEquals(CampaignIntelligence.Classification.STRONG, s.classification)
    }

    @Test
    fun spendWithoutConversionsIsCritical() {
        val daily = (8..15).map {
            metric("2026-12-%02d".format(it), spend = 900.0, conversions = 0, leads = 0, cpr = null)
        }
        val s = CampaignIntelligence.scoreCampaign("1", "act_1883619811828291", daily, null)
        assertTrue(s.reasons.any { it.contains("without conversions") })
        assertTrue(s.classification == CampaignIntelligence.Classification.POOR ||
            s.classification == CampaignIntelligence.Classification.CRITICAL)
        val recs = CampaignIntelligence.recommendations(s)
        assertTrue(recs.any { it.action == "PAUSE_CAMPAIGN" })
        assertTrue(recs.any { it.action == "INVESTIGATE_TRACKING" })
        assertTrue(recs.all { it.accountId == "act_1883619811828291" && it.campaignId == "1" })
        assertTrue(recs.filter { it.approvalActionType.isNotEmpty() }
            .all { it.approvalPayloadJson.contains("act_1883619811828291") })
    }

    @Test
    fun missingMetricsStayNullNotZero() {
        val daily = listOf(
            metric("2026-12-14", ctr = null, cpc = null, cpm = null, reach = null, frequency = null, cpr = null)
        )
        val s = CampaignIntelligence.scoreCampaign("1", "act_1883619811828291", daily, null)
        assertNull(s.ctr)
        assertNull(s.frequency)
    }

    @Test
    fun fallingCtrDetected() {
        val daily = listOf(
            metric("2026-12-08", ctr = 0.05, cpc = 5.0, cpm = 250.0),
            metric("2026-12-09", ctr = 0.05, cpc = 5.0, cpm = 250.0),
            metric("2026-12-10", ctr = 0.05, cpc = 5.0, cpm = 250.0),
            metric("2026-12-11", ctr = 0.02, cpc = 6.5, cpm = 320.0),
            metric("2026-12-12", ctr = 0.018, cpc = 6.8, cpm = 340.0),
            metric("2026-12-13", ctr = 0.015, cpc = 7.0, cpm = 360.0),
        )
        val note = CampaignIntelligence.trendNote(daily, CampaignIntelligence.Thresholds())
        assertTrue(note, note.contains("CTR falling"))
    }

    @Test
    fun simulationIsEstimateWithAssumptions() {
        val daily = (8..15).map { metric("2026-12-%02d".format(it)) }
        val s = CampaignIntelligence.scoreCampaign("1", "act_1883619811828291", daily, null)
        val sim = CampaignIntelligence.simulateBudgetIncrease(s, 20.0)
        assertTrue(sim.simulated)
        assertEquals(20.0, sim.budgetChangePct, 0.001)
        assertTrue(sim.estimatedLeads > sim.currentLeads)
        assertTrue(sim.assumptions.isNotBlank())
        assertTrue(sim.uncertainty.contains("SIMULATION"))
    }
}
