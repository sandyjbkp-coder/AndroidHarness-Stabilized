package com.androidharness.app.marketing.intelligence

import com.androidharness.app.marketing.core.CampaignInsight
import com.androidharness.app.marketing.database.MarketingCampaign
import com.androidharness.app.marketing.database.MarketingMetric
import com.androidharness.app.marketing.database.MarketingRecommendation
import com.androidharness.app.marketing.database.MarketingRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Phase 4 — Campaign Intelligence Engine.
 */
class CampaignIntelligenceEngine(private val repo: MarketingRepository) {

    private val SNAPSHOT_TIMEOUT_MS = 8_000L

    data class CampaignSnapshot(
        val campaign: MarketingCampaign,
        val health: CampaignIntelligence.HealthScore,
        val recommendations: List<CampaignIntelligence.Recommendation>,
        val anomalies: List<String>,
    )

    data class AccountIntelligence(
        val accountId: String,
        val campaigns: List<CampaignSnapshot>,
        val totalSpend: Double,
        val totalImpressions: Long,
        val totalClicks: Long,
        val totalConversions: Long,
        val totalLeads: Long,
        val blendedCpl: Double?,
        val underperforming: List<CampaignSnapshot>,
        val strong: List<CampaignSnapshot>,
        val generatedAt: Long = System.currentTimeMillis(),
    )

    suspend fun snapshotAll(includeDemo: Boolean = false): List<CampaignSnapshot> {
        val campaigns = withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) {
            repo.campaigns(includeDemo).first()
        } ?: emptyList()

        return campaigns.map { campaign ->
            val daily = withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) {
                repo.dailyMetrics(campaign.id, includeDemo)
            } ?: emptyList()
            val totals = withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) {
                repo.totals(campaign.id, includeDemo)
            } ?: MarketingRepository.Totals(0L, 0L, 0.0, 0L, 0.0, 0L)

            val insight = CampaignInsight(
                campaignId = campaign.id,
                adAccountId = campaign.adAccountId,
                date = campaign.createdAt.toString(),
                impressions = totals.impressions,
                clicks = totals.clicks,
                spend = totals.spend,
                conversions = totals.conversions,
                leads = totals.leads,
                revenue = totals.revenue,
                ctr = totals.ctr,
                costPerResult = totals.cpl,
                reach = totals.reach,
            )
            val thresholds = CampaignIntelligence.Thresholds()
            val health = CampaignIntelligence.scoreCampaign(
                campaignId = campaign.id,
                accountId = campaign.adAccountId,
                daily = daily,
                window = insight,
                thresholds = thresholds,
            )
            val recs = CampaignIntelligence.recommendations(health, thresholds)

            CampaignSnapshot(
                campaign = campaign,
                health = health,
                recommendations = recs,
                anomalies = detectAnomalies(campaign.id, daily),
            )
        }
    }

    suspend fun accountIntelligence(accountId: String? = null, includeDemo: Boolean = false): AccountIntelligence {
        val all = snapshotAll(includeDemo)
        val filtered = if (accountId != null) all.filter { it.campaign.adAccountId == accountId } else all
        val effectiveAccountId = accountId ?: filtered.firstOrNull()?.campaign?.adAccountId ?: ""
        val totalSpend = filtered.sumOf { it.health.spend ?: 0.0 }
        val totalImpressions = filtered.sumOf { it.health.impressions ?: 0L }
        val totalClicks = filtered.sumOf { it.health.clicks ?: 0L }
        val totalConversions = filtered.sumOf { it.health.conversions ?: 0L }
        val totalLeads = filtered.sumOf { it.health.leads ?: 0L }
        val blendedCpl = if (totalConversions > 0) totalSpend / totalConversions else null
        val underperforming = filtered.filter { it.health.classification in
            setOf(CampaignIntelligence.Classification.POOR, CampaignIntelligence.Classification.CRITICAL) }
        val strong = filtered.filter { it.health.classification in
            setOf(CampaignIntelligence.Classification.STRONG, CampaignIntelligence.Classification.HEALTHY) }

        return AccountIntelligence(
            accountId = effectiveAccountId,
            campaigns = filtered,
            totalSpend = totalSpend,
            totalImpressions = totalImpressions,
            totalClicks = totalClicks,
            totalConversions = totalConversions,
            totalLeads = totalLeads,
            blendedCpl = blendedCpl,
            underperforming = underperforming,
            strong = strong,
        )
    }

    suspend fun persistRecommendations(snapshots: List<CampaignSnapshot>): List<Long> {
        val ids = mutableListOf<Long>()
        for (s in snapshots) {
            for (r in s.recommendations) {
                val rec = MarketingRecommendation(
                    agent = "CAMPAIGN_INTELLIGENCE",
                    campaignId = s.campaign.id,
                    title = "${r.action} — ${s.campaign.name}",
                    body = r.proposedAction,
                    severity = r.riskLevel,
                    confidence = 0.75,
                    source = "campaign_intelligence",
                    isDemo = s.campaign.isDemo,
                    createdAt = System.currentTimeMillis(),
                )
                ids += repo.addRecommendation(rec)
            }
        }
        return ids
    }

    private fun detectAnomalies(campaignId: String, daily: List<MarketingMetric>): List<String> {
        val anomalies = mutableListOf<String>()
        val sorted = daily.sortedBy { it.date }
        if (sorted.size < 3) return anomalies

        val half = sorted.size / 2
        val first = sorted.take(half)
        val second = sorted.drop(half)

        val spendF = first.sumOf { it.spend ?: 0.0 }
        val spendL = second.sumOf { it.spend ?: 0.0 }
        if (spendF > 0 && spendL > spendF * 1.5) {
            anomalies += "SPEND_JUMP: spend rose 50%+ in second half ($spendF -> $spendL)"
        }

        val ctrF = first.mapNotNull { it.ctr }.averageOrNull()
        val ctrL = second.mapNotNull { it.ctr }.averageOrNull()
        if (ctrF != null && ctrL != null && ctrL < ctrF * 0.7) {
            anomalies += "CTR_DROP: CTR fell ${"%.1f".format((ctrF - ctrL) / ctrF * 100)}% ($ctrF -> $ctrL)"
        }

        val leadsF = first.sumOf { it.leads ?: 0L }
        val leadsL = second.sumOf { it.leads ?: 0L }
        if (leadsF > 0 && leadsL < leadsF * 0.7) {
            anomalies += "LEAD_DECLINE: lead volume declined ${"%.0f".format((leadsF - leadsL).toDouble() / leadsF * 100)}% ($leadsF -> $leadsL)"
        }

        return anomalies
    }
}

fun List<Double?>.averageOrNull(): Double? {
    val vals = this.filterNotNull()
    return if (vals.isEmpty()) null else vals.average()
}
