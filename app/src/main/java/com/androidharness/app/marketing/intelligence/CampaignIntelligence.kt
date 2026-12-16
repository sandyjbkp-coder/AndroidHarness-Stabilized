package com.androidharness.app.marketing.intelligence

import com.androidharness.app.marketing.core.CampaignInsight
import com.androidharness.app.marketing.database.MarketingMetric
import kotlin.math.abs

/**
 * Phase 8.2–8.5: Campaign Intelligence Engine (pure logic over stored metrics).
 *
 * Honesty rules:
 * - Unavailable metrics stay null; scoring treats missing data as
 *   "insufficient evidence" (low confidence), never as zero performance.
 * - Small samples (few impressions / short daily history) cannot be
 *   classified poor/strong — classification is INSUFFICIENT_DATA.
 * - Simulations are estimates with stated assumptions, never guarantees.
 * - No production writes happen here; recommendations only *propose*
 *   approval-bound actions for the Phase 7 executor.
 */
object CampaignIntelligence {

    enum class Classification { STRONG, HEALTHY, WATCH, POOR, CRITICAL, INSUFFICIENT_DATA }

    data class HealthScore(
        val campaignId: String,
        val accountId: String,
        val score: Int,                 // 0..100, -1 = insufficient data
        val classification: Classification,
        val reasons: List<String>,
        val confidence: String,         // LOW | MEDIUM | HIGH
        val dataFreshnessDays: Int?,    // days from latest metric date to today-ish (window end)
        val spend: Double?,
        val impressions: Long?,
        val clicks: Long?,
        val ctr: Double?,
        val cpc: Double?,
        val cpm: Double?,
        val leads: Long?,
        val conversions: Long?,
        val cpl: Double?,
        val frequency: Double?,
        val dailyRows: Int,
        val trendNote: String,
    )

    data class Recommendation(
        val campaignId: String,
        val accountId: String,
        val action: String,             // PAUSE_CAMPAIGN | REDUCE_BUDGET | SCALE_BUDGET | REVIEW_CREATIVE | REVIEW_ADSET | INVESTIGATE_TRACKING | MONITOR
        val currentPerformance: String,
        val detectedIssue: String,
        val proposedAction: String,
        val expectedImpact: String,
        val riskLevel: String,          // LOW | MEDIUM | HIGH
        val confidence: String,
        val supportingEvidence: String,
        /** Approval payload actionType (SET_STATUS / SET_BUDGET) or "" for review-only. */
        val approvalActionType: String = "",
        val approvalPayloadJson: String = "",
    )

    data class SimulationResult(
        val campaignId: String,
        val accountId: String,
        val currentSpend: Double,
        val proposedSpend: Double,
        val budgetChangePct: Double,
        val estimatedLeads: Double,
        val currentLeads: Double,
        val estimatedCpl: Double?,
        val currentCpl: Double?,
        val expectedDifference: String,
        val assumptions: String,
        val uncertainty: String,
        val simulated: Boolean = true,
    )

    /** Configurable thresholds (defaults chosen for lead-gen accounts). */
    data class Thresholds(
        val poorCpl: Double = 1000.0,
        val strongCpl: Double = 60.0,
        val minImpressionsForJudgement: Long = 1000,
        val minDailyRowsForTrend: Int = 3,
        val highFrequency: Double = 3.0,
        val spendJumpPct: Double = 50.0,
    )

    fun scoreCampaign(
        campaignId: String,
        accountId: String,
        daily: List<MarketingMetric>,
        window: CampaignInsight?,
        thresholds: Thresholds = Thresholds(),
        todayEpochDay: Long? = null,
    ): HealthScore {
        val spend = window?.spend ?: daily.sumOfNullable { it.spend }
        val impressions = window?.impressions ?: daily.sumOfNullableLong { it.impressions }
        val clicks = window?.clicks ?: daily.sumOfNullableLong { it.clicks }
        val reach = window?.reach ?: daily.sumOfNullableLong { it.reach }
        val leads = window?.leads ?: daily.sumOfNullableLong { it.leads }
        val conversions = window?.conversions ?: daily.sumOfNullableLong { it.conversions }
        val ctr = window?.ctr ?: daily.mapNotNull { it.ctr }.takeIf { it.isNotEmpty() }?.average()
        val cpc = window?.cpc ?: derivedDiv(spend, clicks?.toDouble())
        val cpm = window?.cpm ?: derivedDiv(spend?.times(1000.0), impressions?.toDouble())
        val cpl = window?.costPerResult ?: derivedDiv(spend, (leads ?: conversions)?.toDouble())
        val frequency = window?.frequency ?: derivedFreq(reach, impressions)

        val reasons = mutableListOf<String>()
        val insuff = impressions == null || impressions < thresholds.minImpressionsForJudgement
        if (insuff) reasons += "insufficient sample (impressions=${impressions ?: "n/a"} < ${thresholds.minImpressionsForJudgement})"
        if (spend != null && spend > 0 && (conversions ?: 0L) == 0L && (leads ?: 0L) == 0L) {
            reasons += "spending without conversions/leads"
        }
        cpl?.let { if (it > thresholds.poorCpl) reasons += "CPL $it above poor threshold ${thresholds.poorCpl}" }
        if (ctr != null && ctr < 0.005 && (impressions ?: 0) >= thresholds.minImpressionsForJudgement) {
            reasons += "CTR ${"%.4f".format(ctr)} below 0.5%"
        }
        if (frequency != null && frequency > thresholds.highFrequency) {
            reasons += "frequency ${"%.2f".format(frequency)} > ${thresholds.highFrequency} (fatigue risk)"
        }

        val trend = trendNote(daily, thresholds)

        val noResults = (spend ?: 0.0) > 0 && (conversions ?: 0L) == 0L && (leads ?: 0L) == 0L
        val score: Int
        val classification: Classification
        when {
            insuff -> { score = -1; classification = Classification.INSUFFICIENT_DATA }
            noResults -> { score = 15; classification = Classification.CRITICAL }
            reasons.any { it.contains("above poor threshold") } && (cpl ?: 0.0) > thresholds.poorCpl * 2 ->
                { score = 20; classification = Classification.CRITICAL }
            else -> {
                var s = 70
                if (cpl != null && cpl <= thresholds.strongCpl) s += 20
                else if (cpl != null && cpl > thresholds.poorCpl) s -= 35
                else if (cpl != null && cpl > thresholds.poorCpl / 2) s -= 10
                if (ctr != null && ctr >= 0.01) s += 10 else if (ctr != null && ctr < 0.005) s -= 15
                if (spend != null && spend > 0 && (conversions ?: 0L) == 0L && (leads ?: 0L) == 0L) s -= 25
                if (frequency != null && frequency > thresholds.highFrequency) s -= 10
                if (cpc != null && impressions != null && impressions >= thresholds.minImpressionsForJudgement && trend.contains("CPC rising")) s -= 5
                score = s.coerceIn(0, 100)
                classification = when {
                    score >= 80 -> Classification.STRONG
                    score >= 60 -> Classification.HEALTHY
                    score >= 40 -> Classification.WATCH
                    score >= 25 -> Classification.POOR
                    else -> Classification.CRITICAL
                }
            }
        }
        if (classification == Classification.STRONG && reasons.isEmpty()) reasons += "efficient CPL + healthy CTR at sufficient sample"
        if (reasons.isEmpty()) reasons += "no threshold breaches at current sample"

        val confidence = when {
            insuff -> "LOW"
            daily.size >= 7 && impressions!! >= 10_000 -> "HIGH"
            daily.size >= 3 -> "MEDIUM"
            else -> "LOW"
        }
        val latestDate = daily.mapNotNull { parseDay(it.date) }.maxOrNull()
        val freshness = if (todayEpochDay != null && latestDate != null) (todayEpochDay - latestDate).toInt() else null

        return HealthScore(
            campaignId = campaignId, accountId = accountId,
            score = score, classification = classification,
            reasons = reasons, confidence = confidence,
            dataFreshnessDays = freshness,
            spend = spend, impressions = impressions, clicks = clicks,
            ctr = ctr, cpc = cpc, cpm = cpm, leads = leads,
            conversions = conversions, cpl = cpl, frequency = frequency,
            dailyRows = daily.size, trendNote = trend,
        )
    }

    fun recommendations(score: HealthScore, thresholds: Thresholds = Thresholds()): List<Recommendation> {
        if (score.classification == Classification.INSUFFICIENT_DATA) return emptyList()
        val perf = "spend=${score.spend} impr=${score.impressions} clicks=${score.clicks} " +
            "CTR=${score.ctr} CPC=${score.cpc} CPM=${score.cpm} leads=${score.leads} conv=${score.conversions} CPL=${score.cpl} freq=${score.frequency}"
        val out = mutableListOf<Recommendation>()
        fun rec(action: String, issue: String, proposed: String, impact: String, risk: String, approvalType: String = "", payload: String = "") {
            out += Recommendation(
                campaignId = score.campaignId, accountId = score.accountId,
                action = action, currentPerformance = perf, detectedIssue = issue,
                proposedAction = proposed, expectedImpact = impact, riskLevel = risk,
                confidence = score.confidence, supportingEvidence = score.reasons.joinToString("; ") +
                    " | trend: ${score.trendNote} | dailyRows=${score.dailyRows}",
                approvalActionType = approvalType, approvalPayloadJson = payload,
            )
        }
        when (score.classification) {
            Classification.CRITICAL, Classification.POOR -> {
                if ((score.spend ?: 0.0) > 0 && (score.conversions ?: 0L) == 0L && (score.leads ?: 0L) == 0L) {
                    rec("INVESTIGATE_TRACKING", "spending without conversions/leads",
                        "Verify pixel/CAPI events and landing-page funnel before spending more",
                        "Avoids wasted spend; no direct revenue estimate", "LOW")
                }
                rec("PAUSE_CAMPAIGN", "health ${score.score} (${score.classification})",
                    "Pause campaign pending creative/audience review",
                    "Stops spend bleed; frees budget for winners", "MEDIUM",
                    approvalType = "SET_STATUS",
                    payload = "{\"paused\":true,\"ad_account_id\":\"${score.accountId}\"}")
                rec("REVIEW_CREATIVE", "weak efficiency (${score.reasons.joinToString()})",
                    "Refresh creative concepts and headline; A/B test against control", "CTR/CPL improvement possible", "LOW")
            }
            Classification.WATCH -> {
                rec("REDUCE_BUDGET", "borderline efficiency (health ${score.score})",
                    "Reduce daily budget by ~20% until CPL recovers",
                    "Lower spend at similar CPL; estimate only", "LOW",
                    approvalType = "SET_BUDGET", payload = "{\"dailyBudget\":0.0,\"ad_account_id\":\"${score.accountId}\"}")
            }
            Classification.STRONG, Classification.HEALTHY -> {
                if ((score.cpl ?: Double.MAX_VALUE) <= thresholds.strongCpl) {
                    rec("SCALE_BUDGET", "consistent efficient results (health ${score.score})",
                        "Scale budget gradually (+20%) while monitoring CPL daily",
                        "More leads at similar CPL if saturation allows (estimate, not guaranteed)", "MEDIUM",
                        approvalType = "SET_BUDGET", payload = "{\"dailyBudget\":0.0,\"ad_account_id\":\"${score.accountId}\"}")
                }
            }
            else -> Unit
        }
        if ((score.frequency ?: 0.0) > thresholds.highFrequency) {
            rec("REVIEW_CREATIVE", "frequency ${score.frequency} suggests fatigue",
                "Rotate creative / broaden audience to reset frequency", "CTR recovery possible", "LOW")
        }
        if (score.trendNote.contains("CTR falling") || score.trendNote.contains("leads falling")) {
            rec("MONITOR", "negative trend: ${score.trendNote}", "Monitor next 3 days; prepare creative refresh if trend persists", "Early warning", "LOW")
        }
        return out
    }

    fun simulateBudgetIncrease(score: HealthScore, pctChange: Double): SimulationResult {
        require(pctChange != 0.0) { "pctChange must be non-zero" }
        val spend = score.spend ?: 0.0
        val proposed = spend * (1.0 + pctChange / 100.0)
        val cpl = score.cpl
        val curLeads = (score.leads ?: score.conversions ?: 0).toDouble()
        val estLeads = if (cpl != null && cpl > 0) proposed / cpl else curLeads * (proposed / spend.coerceAtLeast(0.01))
        val estCpl = if (estLeads > 0) proposed / estLeads else null
        return SimulationResult(
            campaignId = score.campaignId, accountId = score.accountId,
            currentSpend = spend, proposedSpend = proposed, budgetChangePct = pctChange,
            estimatedLeads = estLeads, currentLeads = curLeads,
            estimatedCpl = estCpl, currentCpl = cpl,
            expectedDifference = "spend ${spend} -> ${"%.2f".format(proposed)}, estimated leads ${curLeads} -> ${"%.1f".format(estLeads)} (estimate only; saturation/fatigue may worsen CPL)",
            assumptions = "Linear scaling at current CPL; daily history of ${score.dailyRows} rows; frequency effects ignored beyond current level.",
            uncertainty = "HIGH beyond ±25% changes and when dailyRows < 7 (confidence ${score.confidence}). " +
                "This is a SIMULATION, not a Meta guarantee — actual results vary with auction, audience saturation and creative fatigue.",
        )
    }

    fun trendNote(daily: List<MarketingMetric>, thresholds: Thresholds): String {
        val sorted = daily.sortedBy { it.date }
        if (sorted.size < thresholds.minDailyRowsForTrend) return "insufficient daily history (${sorted.size} rows)"
        val half = sorted.size / 2
        val first = sorted.take(half).lastOrNull() ?: return "insufficient"
        val last = sorted.last()
        val notes = mutableListOf<String>()
        val ctrF = first.ctr ?: derivedCtr(first.clicks, first.impressions)
        val ctrL = last.ctr ?: derivedCtr(last.clicks, last.impressions)
        if (ctrF != null && ctrL != null && ctrL < ctrF * 0.8) notes += "CTR falling (${"%.4f".format(ctrF)} -> ${"%.4f".format(ctrL)})"
        val cpcF = first.cpc; val cpcL = last.cpc
        if (cpcF != null && cpcL != null && cpcF > 0 && cpcL > cpcF * 1.2) notes += "CPC rising (${"%.2f".format(cpcF)} -> ${"%.2f".format(cpcL)})"
        val cpmF = first.cpm; val cpmL = last.cpm
        if (cpmF != null && cpmL != null && cpmF > 0 && cpmL > cpmF * 1.2) notes += "CPM rising (${"%.2f".format(cpmF)} -> ${"%.2f".format(cpmL)})"
        val leadsF = sorted.take(half).sumOf { it.leads ?: 0 }
        val leadsL = sorted.drop(half).sumOf { it.leads ?: 0 }
        if (leadsF > 0 && leadsL < leadsF * 0.7) notes += "lead volume declining (first half $leadsF -> second half $leadsL)"
        val spendF = sorted.take(half).sumOf { it.spend ?: 0.0 }
        val spendL = sorted.drop(half).sumOf { it.spend ?: 0.0 }
        if (spendF > 0 && abs(spendL - spendF) / spendF * 100 > thresholds.spendJumpPct && spendL > spendF) {
            notes += "spend jump second half (${"%.0f".format(spendF)} -> ${"%.0f".format(spendL)})"
        }
        return if (notes.isEmpty()) "stable" else notes.joinToString("; ")
    }

    private fun parseDay(iso: String): Long? = runCatching {
        java.time.LocalDate.parse(iso.take(10)).toEpochDay()
    }.getOrNull()

    private fun derivedCtr(clicks: Long?, impressions: Long?): Double? =
        if ((impressions ?: 0) > 0) (clicks ?: 0).toDouble() / impressions!! else null

    private fun derivedDiv(a: Double?, b: Double?): Double? =
        if (a != null && b != null && b > 0) a / b else null

    private fun derivedFreq(reach: Long?, impressions: Long?): Double? =
        if ((reach ?: 0) > 0) (impressions ?: 0).toDouble() / reach!! else null

    private fun List<MarketingMetric>.sumOfNullable(sel: (MarketingMetric) -> Double?): Double? =
        takeIf { isNotEmpty() }?.let { rows -> if (rows.any { sel(it) != null }) rows.sumOf { sel(it) ?: 0.0 } else null }

    private fun List<MarketingMetric>.sumOfNullableLong(sel: (MarketingMetric) -> Long?): Long? =
        takeIf { isNotEmpty() }?.let { rows -> if (rows.any { sel(it) != null }) rows.sumOf { sel(it) ?: 0L } else null }
}
