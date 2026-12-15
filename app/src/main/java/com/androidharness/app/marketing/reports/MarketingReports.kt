package com.androidharness.app.marketing.reports

import com.androidharness.app.marketing.core.CampaignInsight
import com.androidharness.app.marketing.core.Lead

/**
 * Deterministic (non-AI) report aggregation - Phase 0 foundation.
 *
 * Pure functions over already-fetched data so reports remain testable and
 * available offline; the AI router (ai/) only narrates these numbers later.
 */
object MarketingReports {

    data class Summary(
        val totalSpend: Double,
        val totalImpressions: Long,
        val totalClicks: Long,
        val totalConversions: Long,
        val blendedCtr: Double,
        val blendedCpl: Double?,
        val leadCount: Int,
        val reachableLeadCount: Int,
    )

    fun summarize(insights: List<CampaignInsight>, leads: List<Lead> = emptyList()): Summary {
        val spend = insights.sumOf { it.spend ?: 0.0 }
        val impressions = insights.sumOf { it.impressions ?: 0 }
        val clicks = insights.sumOf { it.clicks ?: 0 }
        val conversions = insights.sumOf { it.conversions ?: 0 }
        return Summary(
            totalSpend = spend,
            totalImpressions = impressions,
            totalClicks = clicks,
            totalConversions = conversions,
            blendedCtr = if (impressions > 0) clicks.toDouble() / impressions else 0.0,
            blendedCpl = if (conversions > 0) spend / conversions else null,
            leadCount = leads.size,
            reachableLeadCount = leads.count { it.isReachable },
        )
    }

    fun topCampaignsBySpend(insights: List<CampaignInsight>, limit: Int = 5): List<CampaignInsight> =
        insights.sortedByDescending { it.spend ?: 0.0 }.take(limit)
}
