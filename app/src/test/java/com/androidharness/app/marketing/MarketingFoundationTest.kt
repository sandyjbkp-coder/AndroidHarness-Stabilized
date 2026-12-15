package com.androidharness.app.marketing

import com.androidharness.app.marketing.ai.MarketingInsightsRules
import com.androidharness.app.marketing.ai.MarketingModelNotConfiguredException
import com.androidharness.app.marketing.ai.MarketingModelRouter
import com.androidharness.app.marketing.ai.MarketingRoutingRules
import com.androidharness.app.marketing.ai.UnconfiguredMarketingModelRouter
import com.androidharness.app.marketing.core.CampaignInsight
import com.androidharness.app.marketing.core.Lead
import com.androidharness.app.marketing.reports.MarketingReports
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketingFoundationTest {

    private val sample = CampaignInsight(
        campaignId = "c1", adAccountId = "act_1", date = "2026-12-01",
        impressions = 10_000, clicks = 120, spend = 5_000.0, conversions = 4, revenue = 9_000.0,
    )

    @Test
    fun insightDerivedMetrics() {
        assertEquals(0.012, sample.computedCtr!!, 1e-9)
        assertEquals(1250.0, sample.costPerConversion!!, 1e-9)
        assertEquals(1.8, sample.roas!!, 1e-9)
        val empty = CampaignInsight(campaignId = "c2", adAccountId = "a", date = "2026-12-01")
        assertNull(empty.computedCtr)
        assertNull(empty.costPerConversion)
        assertNull(empty.roas)
    }

    @Test
    fun routingRulesPrivacyFirst() {
        val pii = MarketingRoutingRules.RoutingContext(
            capability = MarketingModelRouter.Capability.MARKETING_ANALYSIS,
            containsPersonalData = true,
        )
        assertEquals(MarketingRoutingRules.ProviderTier.LOCAL, MarketingRoutingRules.tierFor(pii))
        assertTrue(MarketingRoutingRules.preferLocal(pii))

        val piiAllowed = pii.copy(allowCloudWithPii = true)
        assertEquals(MarketingRoutingRules.ProviderTier.CLOUD, MarketingRoutingRules.tierFor(piiAllowed))

        val tool = MarketingRoutingRules.RoutingContext(
            capability = MarketingModelRouter.Capability.TOOL_CALLING,
        )
        assertEquals(MarketingRoutingRules.ProviderTier.NONE, MarketingRoutingRules.tierFor(tool))
    }

    @Test
    fun insightAlertsFire() {
        val alerts = MarketingInsightsRules.evaluate(sample, cplThreshold = 1000.0)
        assertTrue(alerts.any { it is MarketingInsightsRules.Alert.HighCpl })

        val wasteful = sample.copy(conversions = 0, clicks = 50)
        assertTrue(
            MarketingInsightsRules.evaluate(wasteful).any {
                it is MarketingInsightsRules.Alert.ZeroConversionsWithSpend
            }
        )
    }

    @Test
    fun reportSummaryAggregates() {
        val leads = listOf(
            Lead(name = "A", phone = "999", source = "meta_ads"),
            Lead(name = "B", source = "sheets_import"),
        )
        val s = MarketingReports.summarize(listOf(sample), leads)
        assertEquals(5000.0, s.totalSpend, 1e-9)
        assertEquals(1250.0, s.blendedCpl!!, 1e-9)
        assertEquals(2, s.leadCount)
        assertEquals(1, s.reachableLeadCount)
    }

    @Test
    fun unconfiguredRouterFailsLoudlyAndAuditsToolCalls() = runTest {
        val router = UnconfiguredMarketingModelRouter()
        var textThrew = false
        try {
            router.generateText(MarketingModelRouter.TextRequest(prompt = "hi"))
        } catch (e: MarketingModelNotConfiguredException) {
            textThrew = true
        }
        assertTrue(textThrew)

        var toolThrew = false
        try {
            router.executeToolCall(
                MarketingModelRouter.ToolCallRequest(toolName = "sheets_append_rows", argumentsJson = "{}")
            )
        } catch (e: MarketingModelNotConfiguredException) {
            toolThrew = true
        }
        assertTrue(toolThrew)
        assertEquals(1, router.attemptedToolCalls.size)
        assertEquals("sheets_append_rows", router.attemptedToolCalls.single().toolName)
    }
}
