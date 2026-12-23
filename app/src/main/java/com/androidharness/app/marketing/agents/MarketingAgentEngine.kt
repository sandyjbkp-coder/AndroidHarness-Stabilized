package com.androidharness.app.marketing.agents

import com.androidharness.app.marketing.ai.MarketingInsightsRules
import com.androidharness.app.marketing.ai.MarketingModelRouter
import com.androidharness.app.marketing.ai.MarketingRoutingRules
import com.androidharness.app.marketing.core.CampaignInsight
import com.androidharness.app.marketing.database.MarketingCampaign
import com.androidharness.app.marketing.database.MarketingLead
import com.androidharness.app.marketing.database.MarketingMetric
import com.androidharness.app.marketing.database.MarketingRecommendation
import com.androidharness.app.marketing.database.MarketingRepository
import com.androidharness.app.marketing.reports.MarketingReports
import kotlinx.coroutines.flow.first
import java.text.Normalizer
import java.util.Locale

/**
 * The five marketing agents (Phase 1).
 *
 * Contract for every agent:
 * - structured input -> structured [AgentOutput] (recommendations persisted,
 *   metrics computed, status logged in [runLog]),
 * - deterministic rules-first analysis (works fully offline),
 * - ModelRouter consulted ONLY for optional narration: when no provider is
 *   configured (`supports() == false` / throws), the deterministic result
 *   stands and `aiNarration == null`. AI inference is never simulated.
 */

data class AgentRunStatus(
    val agent: String,
    val ok: Boolean,
    val message: String,
    val recommendationsCreated: Int = 0,
    val atEpochMs: Long = System.currentTimeMillis(),
)

data class AgentOutput(
    val agent: String,
    val summary: String,
    val recommendations: List<MarketingRecommendation> = emptyList(),
    val aiNarration: String? = null,
    val aiAttempted: Boolean = false,
    val error: String? = null,
)

class MarketingAgentEngine(
    private val repo: MarketingRepository,
    private val router: MarketingModelRouter,
) {
    private val _runLog = mutableListOf<AgentRunStatus>()
    val runLog: List<AgentRunStatus> get() = _runLog.toList()

    private fun log(agent: String, ok: Boolean, msg: String, created: Int = 0) {
        _runLog.add(AgentRunStatus(agent, ok, msg, created))
        while (_runLog.size > 200) _runLog.removeAt(0)
    }

    /** Optional AI narration — returns null whenever unconfigured/unavailable. */
    private suspend fun narrate(
        capability: MarketingModelRouter.Capability,
        prompt: String,
    ): Pair<String?, Boolean> {
        if (!router.supports(capability)) return null to false
        val tier = MarketingRoutingRules.tierFor(
            MarketingRoutingRules.RoutingContext(capability = capability)
        )
        if (tier == MarketingRoutingRules.ProviderTier.NONE) return null to true
        return try {
            router.generateText(MarketingModelRouter.TextRequest(prompt = prompt)).text to true
        } catch (e: Exception) {
            null to true // provider not actually available — deterministic output still valid
        }
    }

    private fun toInsight(m: MarketingMetric, c: MarketingCampaign): CampaignInsight =
        CampaignInsight(
            campaignId = c.id, adAccountId = c.adAccountId, date = m.date,
            impressions = m.impressions, clicks = m.clicks, spend = m.spend,
            conversions = m.conversions, revenue = m.revenue,
        )

    private suspend fun persist(recs: List<MarketingRecommendation>): Int {
        var n = 0
        for (r in recs) {
            repo.addRecommendation(r)
            n++
        }
        return n
    }

    // ------------------------------------------------------------------
    // 1. Campaign Analyst
    // ------------------------------------------------------------------
    suspend fun runCampaignAnalyst(includeDemo: Boolean = false, cplThreshold: Double = 1000.0): AgentOutput {
        val agent = "CAMPAIGN_ANALYST"
        return try {
            val campaigns = repo.campaigns(includeDemo).first()
            val recs = mutableListOf<MarketingRecommendation>()
            val now = System.currentTimeMillis()
            for (c in campaigns) {
                val metrics = repo.metricsFor(c.id, 365)
                if (metrics.isEmpty()) continue
                val insight = toInsight(metrics.maxByOrNull { it.date }!!, c)
                for (alert in MarketingInsightsRules.evaluate(insight, cplThreshold)) {
                    val (title, body, sev) = when (alert) {
                        is MarketingInsightsRules.Alert.HighCpl -> Triple(
                            "High cost per lead at ${alert.insight.campaignId}",
                            "CPL ${insight.costPerConversion} exceeds threshold ${alert.threshold} (spend ${insight.spend}, conversions ${insight.conversions}). Review targeting/creative or pause.",
                            "ACTION",
                        )
                        is MarketingInsightsRules.Alert.ZeroConversionsWithSpend ->
                            Triple(
                                "Spend without conversions",
                                "Campaign spent ${insight.spend} with ${insight.clicks} clicks and 0 conversions. Landing page / offer mismatch suspected.",
                                "WARN",
                            )
                        is MarketingInsightsRules.Alert.CreativeFatigueSuspected ->
                            Triple(
                                "Possible creative fatigue",
                                "CTR ${((insight.computedCtr ?: 0.0) * 100).format2()}% over ${insight.impressions} impressions is below 0.5%. Refresh creative.",
                                "WARN",
                            )
                    }
                    recs += MarketingRecommendation(
                        agent = agent, campaignId = c.id, title = title, body = body,
                        severity = sev, confidence = 1.0, source = "rules",
                        isDemo = c.isDemo, createdAt = now,
                    )
                }
            }
            val created = persist(recs)
            val (narration, attempted) = narrate(
                MarketingModelRouter.Capability.MARKETING_ANALYSIS,
                "Summarize ${recs.size} campaign alerts concisely."
            )
            val msg = "Analyzed ${campaigns.size} campaigns; $created recommendations."
            log(agent, true, msg, created)
            AgentOutput(agent, msg, recs, narration, attempted)
        } catch (e: Exception) {
            log(agent, false, "Failed: ${e.message}")
            AgentOutput(agent, "Campaign analysis failed.", error = e.message)
        }
    }

    // ------------------------------------------------------------------
    // 2. SEO Strategist
    // ------------------------------------------------------------------
    suspend fun runSeoStrategist(keywords: List<String>): AgentOutput {
        val agent = "SEO_STRATEGIST"
        return try {
            val recs = mutableListOf<MarketingRecommendation>()
            val now = System.currentTimeMillis()
            val kb = repo.searchKb(keywords.joinToString(" "), 20)
            val intentWords = setOf("best", "top", "how", "guide", "compare", "vs", "course", "college", "admission")
            for (kw in keywords.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotBlank() }) {
                val words = kw.split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }
                val hasIntent = words.any { it in intentWords }
                if (!hasIntent) {
                    recs += MarketingRecommendation(
                        agent = agent, title = "Weak search intent: \"$kw\"",
                        body = "Keyword lacks intent modifiers (best/top/how/guide/compare...). Add intent terms or reframe as long-tail question content.",
                        severity = "WARN", confidence = 1.0, source = "rules", createdAt = now,
                    )
                }
                if (words.size < 2) {
                    recs += MarketingRecommendation(
                        agent = agent, title = "Too-generic keyword: \"$kw\"",
                        body = "Single-word keywords are high-competition. Expand to long-tail (e.g. \"$kw course fees india\").",
                        severity = "INFO", confidence = 1.0, source = "rules", createdAt = now,
                    )
                }
            }
            if (kb.isEmpty() && keywords.isNotEmpty()) {
                recs += MarketingRecommendation(
                    agent = agent, title = "No KB coverage for target keywords",
                    body = "Local knowledge base has no docs matching these keywords. Add brand/FAQ content before targeting them.",
                    severity = "WARN", confidence = 1.0, source = "rules", createdAt = now,
                )
            }
            val created = persist(recs)
            val (narration, attempted) = narrate(
                MarketingModelRouter.Capability.TEXT_GENERATION,
                "Outline an SEO content plan for keywords: ${keywords.joinToString(", ")}"
            )
            val msg = "SEO review of ${keywords.size} keywords; $created recommendations."
            log(agent, true, msg, created)
            AgentOutput(agent, msg, recs, narration, attempted)
        } catch (e: Exception) {
            log(agent, false, "Failed: ${e.message}")
            AgentOutput(agent, "SEO analysis failed.", error = e.message)
        }
    }

    // ------------------------------------------------------------------
    // 3. Creative Analyst
    // ------------------------------------------------------------------
    suspend fun runCreativeAnalyst(creatives: List<CreativeInput>): AgentOutput {
        val agent = "CREATIVE_ANALYST"
        return try {
            val recs = mutableListOf<MarketingRecommendation>()
            val now = System.currentTimeMillis()
            val stopWords = setOf(
                "the", "a", "an", "and", "or", "to", "of", "in", "for", "is", "are",
                "with", "your", "you", "our", "this", "that", "now", "get", "best",
            )
            for (cr in creatives) {
                val words = cr.headline.lowercase(Locale.ROOT)
                    .split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }
                val uniqueRatio = if (words.isEmpty()) 0.0 else words.toSet().size.toDouble() / words.size
                val hasNumber = words.any { it.any(Char::isDigit) }
                val hasQuestion = cr.headline.contains("?")
                val hasCta = listOf("apply", "enroll", "download", "book", "visit", "click", "register", "admissions open")
                    .any { cr.headline.lowercase(Locale.ROOT).contains(it) || cr.body.lowercase(Locale.ROOT).contains(it) }
                val issues = mutableListOf<String>()
                if (words.size < 4) issues += "Headline too short (<4 words) — add a concrete benefit."
                if (uniqueRatio < 0.6 && words.size >= 5) issues += "Headline repeats words — tighten copy."
                if (!hasCta) issues += "No clear CTA (apply/enroll/book/download...) in headline or body."
                if (!hasQuestion && !hasNumber) issues += "No hook: add a question or a specific number (seats, fees, scholarship %)."
                if (cr.ctr != null && cr.impressions != null && cr.impressions > 5000 && cr.ctr < 0.005) {
                    issues += "CTR ${(cr.ctr * 100).format2()}% at ${cr.impressions} impressions — fatigue suspected, rotate creative."
                }
                for (issue in issues) {
                    recs += MarketingRecommendation(
                        agent = agent, campaignId = cr.campaignId,
                        title = "Creative \"${cr.name}\": ${issue.substringBefore(" —").take(60)}",
                        body = issue, severity = if (issue.startsWith("CTR")) "WARN" else "INFO",
                        confidence = 1.0, source = "rules", createdAt = now,
                    )
                }
                // stop-word density is a weak signal; only log extreme cases
                val stopRatio = if (words.isEmpty()) 0.0 else words.count { it in stopWords }.toDouble() / words.size
                if (stopRatio > 0.6 && words.size >= 6) {
                    recs += MarketingRecommendation(
                        agent = agent, campaignId = cr.campaignId,
                        title = "Creative \"${cr.name}\": filler-heavy headline",
                        body = "Over ${(stopRatio * 100).format2()}% stop-words. Rewrite with benefit-led nouns/verbs.",
                        severity = "INFO", confidence = 1.0, source = "rules", createdAt = now,
                    )
                }
            }
            val created = persist(recs)
            val (narration, attempted) = narrate(
                MarketingModelRouter.Capability.TEXT_GENERATION,
                "Suggest 3 improved headlines for: ${creatives.joinToString("; ") { it.headline }}"
            )
            val msg = "Reviewed ${creatives.size} creatives; $created recommendations."
            log(agent, true, msg, created)
            AgentOutput(agent, msg, recs, narration, attempted)
        } catch (e: Exception) {
            log(agent, false, "Failed: ${e.message}")
            AgentOutput(agent, "Creative analysis failed.", error = e.message)
        }
    }

    data class CreativeInput(
        val name: String,
        val headline: String,
        val body: String = "",
        val campaignId: String? = null,
        val ctr: Double? = null,
        val impressions: Long? = null,
    )

    // ------------------------------------------------------------------
    // 4. Lead Intelligence
    // ------------------------------------------------------------------
    suspend fun runLeadIntelligence(includeDemo: Boolean = false): AgentOutput {
        val agent = "LEAD_INTELLIGENCE"
        return try {
            val leads = repo.leads(includeDemo, 1000).first()
            val now = System.currentTimeMillis()
            var scored = 0
            var hot = 0
            var warm = 0
            var insufficient = 0
            for (lead in leads) {
                val (rawScore, reasons) = scoreLead(lead)
                // Phase 9.1: leads with NO intent evidence (status=new, no
                // intent notes) are INSUFFICIENT_DATA even if contactable —
                // completeness alone must never label a lead HOT.
                val hasIntentEvidence = lead.status.lowercase(Locale.ROOT) in setOf("qualified", "enrolled", "contacted") ||
                    (!lead.notes.contains("form=") && lead.notes.trim().length >= 10)
                val score = if (hasIntentEvidence) rawScore else INSUFFICIENT_DATA_SCORE
                repo.setLeadQuality(lead.rowId, score)
                scored++
                when (classifyLead(score, lead)) {
                    "HOT" -> {
                        hot++
                        repo.addRecommendation(
                            MarketingRecommendation(
                                agent = agent, campaignId = lead.campaignId,
                                title = "Hot lead: ${lead.name.ifBlank { "unnamed" }}",
                                body = reasons.joinToString("; ") + " (score $score/100). Prioritise callback today.",
                                severity = "ACTION", confidence = 0.9, source = "rules",
                                isDemo = lead.isDemo, createdAt = now,
                            )
                        )
                    }
                    "WARM" -> warm++
                    "INSUFFICIENT_DATA" -> insufficient++
                }
            }
            val (narration, attempted) = narrate(
                MarketingModelRouter.Capability.MARKETING_ANALYSIS,
                "Summarize lead follow-up priorities for $scored leads ($hot hot, $warm warm, $insufficient insufficient-data)."
            )
            val msg = "Scored $scored leads; $hot hot (>=70), $warm warm (40-69), $insufficient insufficient-data (no intent evidence)."
            log(agent, true, msg, hot)
            AgentOutput(agent, msg, emptyList(), narration, attempted)
        } catch (e: Exception) {
            log(agent, false, "Failed: ${e.message}")
            AgentOutput(agent, "Lead intelligence failed.", error = e.message)
        }
    }

    /** Deterministic lead score 0..100. Pure function — unit-tested. */
    /**
     * Phase 9.1 Fix 2: recalibrated lead scoring.
     *
     * Completeness (name/phone/email present) is CONTACTABILITY, not intent:
     * it contributes at most 20 points so a complete-but-unqualified lead
     * cannot reach HOT (>=70) on completeness alone. Qualification signals
     * (explicit status qualified/enrolled/contacted, detailed notes) carry
     * the intent weight. Missing fields are neutral (never negative intent);
     * only malformed values (bad email shape, too-short phone) subtract.
     *
     * Returns score in 0..100 plus reasons. Callers must treat
     * [INSUFFICIENT_DATA_SCORE] as "not classifiable" rather than cold.
     */
    fun scoreLead(lead: MarketingLead): Pair<Int, List<String>> {
        var completeness = 0
        val reasons = mutableListOf<String>()
        if (lead.phone.isNotBlank()) { completeness += 10; reasons += "phone present (+10 contactability)" }
        if (lead.email.isNotBlank()) { completeness += 6; reasons += "email present (+6 contactability)" }
        if (lead.name.isNotBlank()) { completeness += 4; reasons += "name present (+4 contactability)" }
        if (lead.city.isNotBlank()) { completeness += 5; reasons += "city known (+5)" }
        if (completeness > 20) completeness = 20

        var intent = 0
        when (lead.status.lowercase(Locale.ROOT)) {
            "qualified" -> { intent += 40; reasons += "status=qualified (+40 intent)" }
            "enrolled" -> { intent += 40; reasons += "status=enrolled (+40 intent)" }
            "contacted" -> { intent += 20; reasons += "status=contacted (+20 intent)" }
            "lost" -> intent -= 30
            "new" -> reasons += "status=new (no intent evidence yet)"
            else -> reasons += "status=${lead.status} (no intent evidence)"
        }
        val notesLen = lead.notes.trim().length
        // Notes are sync metadata ("form=... created=..."), not lead intent text.
        val hasIntentText = !lead.notes.contains("form=") && notesLen >= 40
        if (hasIntentText) { intent += 15; reasons += "detailed notes (+15 intent)" }
        else if (!lead.notes.contains("form=") && notesLen >= 10) { intent += 5; reasons += "some notes (+5)" }

        var score = completeness + intent
        // Phase 9.1 Fix 2 hardening: source/freshness are NOT intent evidence.
        // A fresh complete meta_ads lead with long sync-metadata notes must
        // stay below HOT; only status/notes intent (above) can reach HOT.
        if (lead.email.isNotBlank() && !(lead.email.contains("@") && !lead.email.contains(" "))) {
            score -= 10; reasons += "email looks invalid (-10)"
        }
        val phoneDigits = lead.phone.filter { it.isDigit() }
        if (lead.phone.isNotBlank() && phoneDigits.length < 7) { score -= 10; reasons += "phone looks short (-10)" }
        // (removed: paid-source +5 and freshness +5 — neither is intent evidence)
        return score.coerceIn(0, 100) to reasons
    }

    /** -1 sentinel: not enough evidence to classify (see classifyLead). */
    fun classifyLead(score: Int, lead: MarketingLead): String = when {
        score < 0 -> "INSUFFICIENT_DATA"
        score >= 70 -> "HOT"
        score >= 40 -> "WARM"
        score >= 20 -> "COLD"
        else -> "UNQUALIFIED"
    }


    // ------------------------------------------------------------------
    // 5. Marketing Reporter
    // ------------------------------------------------------------------
    suspend fun runMarketingReporter(includeDemo: Boolean = false, kind: String = "weekly"): AgentOutput {
        val agent = "MARKETING_REPORTER"
        return try {
            val campaigns = repo.campaigns(includeDemo).first()
            val leads = repo.leads(includeDemo, 5000).first()
            val insights = mutableListOf<CampaignInsight>()
            for (c in campaigns) {
                // Phase 9.1 Fix 1: reporter totals use the same window-only
                // semantics as totals() — dedicated window query, never a
                // capped mixed list. Daily rows stay available for trends.
                val windowRows = repo.windowMetrics(c.id, includeDemo)
                val rows = if (windowRows.isNotEmpty()) windowRows else {
                    val daily = repo.dailyMetrics(c.id, includeDemo)
                    val latestStop = daily.maxOfOrNull { it.dateStop }
                    if (latestStop == null) emptyList() else daily.filter { it.dateStop == latestStop }
                }
                for (m in rows) insights += toInsight(m, c)
            }
            val summary = MarketingReports.summarize(
                insights,
                leads.map {
                    com.androidharness.app.marketing.core.Lead(
                        externalId = it.externalId, name = it.name, phone = it.phone,
                        email = it.email, source = it.source, campaignId = it.campaignId,
                        status = it.status, notes = it.notes, createdAtEpochMs = it.createdAt,
                    )
                },
            )
            val top = MarketingReports.topCampaignsBySpend(insights, 5)
            val title = "Marketing ${kind} report — ${java.time.LocalDate.now()}"
            val body = buildString {
                appendLine("# $title")
                appendLine()
                appendLine("- Scope: ${if (includeDemo) "including demo data" else "real data only"}")
                appendLine("- Campaigns: ${campaigns.size} · Leads: ${summary.leadCount} (${summary.reachableLeadCount} reachable)")
                appendLine("- Spend: ${summary.totalSpend.format2()} · Impressions: ${summary.totalImpressions} · Clicks: ${summary.totalClicks}")
                appendLine("- Conversions: ${summary.totalConversions} · Blended CTR: ${((summary.blendedCtr ?: 0.0) * 100).format2()}% · Blended CPL: ${summary.blendedCpl?.format2() ?: "n/a"}")
                appendLine()
                appendLine("## Top campaigns by spend")
                if (top.isEmpty()) appendLine("- (no data)")
                for (t in top) appendLine("- ${t.campaignId}: spend ${(t.spend ?: 0.0).format2()}, conv ${t.conversions}, CPL ${t.costPerConversion?.format2() ?: "n/a"}")
            }
            val reportId = repo.addReport(kind, title, body, includeDemo = includeDemo, isDemo = false)
            val (narration, attempted) = narrate(
                MarketingModelRouter.Capability.REPORT_WRITING,
                "Write an executive summary for this report:\n$body"
            )
            val msg = "Report #$reportId generated (${kind})."
            log(agent, true, msg, 0)
            AgentOutput(agent, msg, emptyList(), narration, attempted)
        } catch (e: Exception) {
            log(agent, false, "Failed: ${e.message}")
            AgentOutput(agent, "Report generation failed.", error = e.message)
        }
    }

    /**
     * Natural-language dispatch (Phase 2). Intent is matched by keywords;
     * falls back to a general report when unknown.
     */
    suspend fun runNaturalLanguage(question: String): AgentOutput {
        val q = question.lowercase()
        return when {
            q.contains("lead") -> runLeadIntelligence(includeDemo = false)
            q.contains("seo") || q.contains("keyword") -> runSeoStrategist(keywords = emptyList())
            q.contains("creative") || q.contains("copy") || q.contains("ad") -> runCreativeAnalyst(creatives = emptyList())
            q.contains("report") || q.contains("summary") || q.contains("overview") -> runMarketingReporter(includeDemo = false)
            else -> runCampaignAnalyst(includeDemo = false)
        }
    }

    private fun Double.format2(): String = String.format(Locale.US, "%.2f", this)

    companion object { const val INSUFFICIENT_DATA_SCORE = -1
        /** ASCII-fold + lowercase for keyword matching (SEO/KB helpers). */
        fun normalize(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFD)
                .replace(Regex("\\p{Mn}+"), "")
                .lowercase(Locale.ROOT)
    }
}
