package com.androidharness.app.marketing.intelligence

import com.androidharness.app.marketing.core.Lead
import com.androidharness.app.marketing.database.MarketingCampaign
import com.androidharness.app.marketing.database.MarketingLead
import com.androidharness.app.marketing.database.MarketingRecommendation
import com.androidharness.app.marketing.database.MarketingRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Phase 4 — Lead Intelligence Engine.
 */
class LeadIntelligenceEngine(private val repo: MarketingRepository) {

    private val SNAPSHOT_TIMEOUT_MS = 8_000L

    enum class LeadTier { HOT, WARM, COLD, UNQUALIFIED }

    data class LeadScore(
        val rowId: Long,
        val campaignId: String?,
        val name: String,
        val source: String,
        val status: String,
        val score: Int,
        val tier: LeadTier,
        val reachable: Boolean,
        val reasons: List<String>,
        val priority: String,
    )

    data class SourcePattern(
        val source: String,
        val count: Int,
        val reachableCount: Int,
        val avgScore: Double,
        val topStatus: String,
    )

    data class CampaignLeadPattern(
        val campaignId: String,
        val campaignName: String,
        val count: Int,
        val avgScore: Double,
        val hotCount: Int,
        val coldCount: Int,
    )

    data class FollowUpPriority(
        val rowId: Long,
        val name: String,
        val phone: String,
        val email: String,
        val source: String,
        val campaignId: String?,
        val campaignName: String?,
        val score: Int,
        val tier: LeadTier,
        val priority: String,
    )

    data class LeadIntelligenceResult(
        val totalLeads: Int,
        val hotCount: Int,
        val warmCount: Int,
        val coldCount: Int,
        val qualifiedCount: Int,
        val unreachableCount: Int,
        val blendedAvgScore: Double,
        val sourcePatterns: List<SourcePattern>,
        val campaignPatterns: List<CampaignLeadPattern>,
        val followUpPriorities: List<FollowUpPriority>,
        val recommendations: List<MarketingRecommendation>,
        val generatedAt: Long = System.currentTimeMillis(),
    )

    suspend fun analyze(includeDemo: Boolean = false): LeadIntelligenceResult {
        val leads = withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) {
            repo.searchLeads("")
        } ?: emptyList()

        val campaigns = campaignsById(leads)
        val scored = leads.map { l -> scoreLead(l, campaigns[l.campaignId ?: ""]) }

        val tiers = scored.groupBy { it.tier }
        val hot = tiers[LeadTier.HOT]?.size ?: 0
        val warm = tiers[LeadTier.WARM]?.size ?: 0
        val cold = tiers[LeadTier.COLD]?.size ?: 0
        val qualified = scored.count { it.status == "qualified" || it.status == "enrolled" }
        val unreachable = scored.count { !it.reachable }
        val blendedAvgScore = if (scored.isNotEmpty()) scored.map { it.score }.average() else 0.0

        val sourcePatterns = scored.groupBy { it.source }.map { (source, items) ->
            SourcePattern(
                source = source,
                count = items.size,
                reachableCount = items.count { it.reachable },
                avgScore = items.map { it.score }.average(),
                topStatus = items.groupBy { it.status }.maxByOrNull { it.value.size }?.key ?: "",
            )
        }.sortedByDescending { it.count }

        val campaignPatterns = scored.groupBy { it.campaignId ?: "uncategorized" }.map { (cid, items) ->
            CampaignLeadPattern(
                campaignId = if (cid == "uncategorized") "" else cid,
                campaignName = "",
                count = items.size,
                avgScore = items.map { it.score }.average(),
                hotCount = items.count { it.tier == LeadTier.HOT },
                coldCount = items.count { it.tier == LeadTier.COLD },
            )
        }.sortedByDescending { it.count }

        val followUpPriorities = scored.sortedByDescending { it.score }.take(20).map { s ->
            FollowUpPriority(
                rowId = s.rowId,
                name = s.name,
                phone = phoneOf(leads.firstOrNull { it.rowId == s.rowId }),
                email = emailOf(leads.firstOrNull { it.rowId == s.rowId }),
                source = s.source,
                campaignId = s.campaignId,
                campaignName = "",
                score = s.score,
                tier = s.tier,
                priority = s.priority,
            )
        }

        val recs = mutableListOf<MarketingRecommendation>()
        for (p in followUpPriorities.take(10)) {
            recs += MarketingRecommendation(
                agent = "LEAD_INTELLIGENCE",
                campaignId = p.campaignId,
                title = "Follow up: ${p.name} (${p.tier})",
                body = "Lead ${p.name} scored ${p.score}/100 (${p.tier}). Source: ${p.source}.",
                severity = if (p.tier == LeadTier.HOT) "HIGH" else if (p.tier == LeadTier.WARM) "MEDIUM" else "LOW",
                confidence = 0.75,
                source = "lead_intelligence",
                isDemo = includeDemo,
                createdAt = System.currentTimeMillis(),
            )
        }

        for (r in recs) {
            repo.addRecommendation(r)
        }

        return LeadIntelligenceResult(
            totalLeads = leads.size,
            hotCount = hot,
            warmCount = warm,
            coldCount = cold,
            qualifiedCount = qualified,
            unreachableCount = unreachable,
            blendedAvgScore = blendedAvgScore,
            sourcePatterns = sourcePatterns,
            campaignPatterns = campaignPatterns,
            followUpPriorities = followUpPriorities,
            recommendations = recs,
        )
    }

    private fun scoreLead(l: MarketingLead, campaign: MarketingCampaign?): LeadScore {
        val reasons = mutableListOf<String>()
        var score = 0

        var reachableScore = 0
        if (l.phone.isNotBlank()) { reachableScore += 15; reasons += "has phone" }
        if (l.email.isNotBlank()) { reachableScore += 10; reasons += "has email" }
        score += reachableScore

        val statusScore = when (l.status.lowercase()) {
            "enrolled" -> 30
            "qualified" -> 25
            "contacted" -> 15
            "new" -> 5
            else -> 0
        }
        score += statusScore
        if (statusScore > 0) reasons += "status=${l.status} (+$statusScore)"

        val sourceScore = when (l.source.lowercase()) {
            "meta_ads" -> 20
            "sheets_import" -> 15
            "crm" -> 15
            "manual" -> 10
            "demo" -> 5
            else -> 0
        }
        score += sourceScore
        if (sourceScore > 0) reasons += "source=${l.source} (+$sourceScore)"

        val ageDays = (System.currentTimeMillis() - l.createdAt) / 86_400_000L
        val recencyScore = when {
            ageDays <= 1 -> 25
            ageDays <= 7 -> 15
            ageDays <= 30 -> 10
            else -> 0
        }
        score += recencyScore
        if (recencyScore > 0) reasons += "age=$ageDays days (+$recencyScore)"

        if (campaign != null) {
            score += 5
            if (campaign.status == "ACTIVE") score += 5
            reasons += "campaign active (+5)"
        }

        val total = score.coerceIn(0, 100)
        val tier = when {
            total >= 80 -> LeadTier.HOT
            total >= 60 -> LeadTier.WARM
            total >= 40 -> LeadTier.COLD
            else -> LeadTier.UNQUALIFIED
        }

        val priority = when {
            total >= 80 -> "IMMEDIATE"
            total >= 60 -> "HIGH"
            total >= 40 -> "MEDIUM"
            else -> "LOW"
        }

        return LeadScore(
            rowId = l.rowId ?: 0L,
            campaignId = l.campaignId,
            name = l.name,
            source = l.source,
            status = l.status,
            score = total,
            tier = tier,
            reachable = l.phone.isNotBlank() || l.email.isNotBlank(),
            reasons = reasons,
            priority = priority,
        )
    }

    private suspend fun campaignsById(leads: List<MarketingLead>): Map<String, MarketingCampaign> {
        val ids = leads.mapNotNull { it.campaignId }.distinct()
        return if (ids.isEmpty()) emptyMap() else {
            ids.mapNotNull { id -> runCatching { repo.campaign(id) }.getOrNull() }.associateBy { it.id }
        }
    }

    private fun phoneOf(l: MarketingLead?): String = l?.phone ?: ""
    private fun emailOf(l: MarketingLead?): String = l?.email ?: ""
}
