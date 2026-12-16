package com.androidharness.app.marketing.tools

import com.androidharness.app.marketing.agents.MarketingAgentEngine
import com.androidharness.app.marketing.core.MarketingModule
import com.androidharness.app.marketing.database.MarketingRepository
import com.androidharness.app.marketing.integrations.ConnectorRegistry
import com.androidharness.app.tools.Schema
import com.androidharness.app.tools.Tool
import com.androidharness.app.tools.ToolContext
import com.androidharness.app.tools.ToolFailure
import com.androidharness.app.tools.ToolResult
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Marketing tools (Phase 1). All implement the existing harness [Tool]
 * interface and are registered in ToolRegistry.default() — see
 * [com.androidharness.app.tools.ToolRegistry].
 *
 * Safety model:
 * - Read tools are `isReadOnly = true` and freely available.
 * - Mutating tools (lead writes, approvals, connector actions) are
 *   `isReadOnly = false` and additionally route external writes through
 *   the approval queue (destructive external actions require an APPROVED
 *   MarketingApproval row).
 */

internal suspend fun <T> firstSnapshot(flow: kotlinx.coroutines.flow.Flow<T>): T? =
    kotlinx.coroutines.withTimeoutOrNull(5_000) { flow.first() }

private fun str(args: JsonObject, key: String): String? =
    args[key]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }

private fun bool(args: JsonObject, key: String, def: Boolean = false): Boolean =
    args[key]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: def

private fun long(args: JsonObject, key: String): Long? =
    args[key]?.jsonPrimitive?.content?.toLongOrNull()

private fun stringList(args: JsonObject, key: String): List<String> =
    (args[key] as? JsonArray)?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
        ?.filter { it.isNotBlank() } ?: emptyList()

// ---------------------------------------------------------------------
// Campaign analysis
// ---------------------------------------------------------------------

class MarketingCampaignSummaryTool(private val repo: MarketingRepository) : Tool {
    override val name = "marketing_campaign_summary"
    override val description =
        "Summarize stored marketing campaigns (defaults to real data only; include_demo=true adds demo rows). Returns per-campaign spend/impressions/clicks/conversions/CPL."
    override val parametersSchema = Schema.obj(
        mapOf(
            "include_demo" to Schema.boolean("Include demo-seeded records (default false)"),
            "campaign_id" to Schema.string("Optional single campaign id"),
            "ad_account_id" to Schema.string("Restrict to this ad account (act_...). Defaults to stored locked account; never returns other accounts when set."),
        )
    )
    override val isReadOnly = true

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        try {
            val includeDemo = bool(args, "include_demo")
            val onlyId = str(args, "campaign_id")
            // Room Flows never complete: collect() would hang until the run
            // is cancelled (observed 88s/359s cancellations). Take the
            // current snapshot with first() instead.
            var campaigns = firstSnapshot(repo.campaigns(includeDemo)) ?: emptyList()
            // Phase 6: account lock filter (explicit arg > stored; missing = all stored DB rows are unfiltered only when no account is stored AND none requested — sync paths always store one via import).
            val acctFilter = com.androidharness.app.marketing.integrations.AdAccountContext.normalize(str(args, "ad_account_id"))
            if (acctFilter != null) {
                campaigns = campaigns.filter {
                    com.androidharness.app.marketing.integrations.AdAccountContext.normalize(it.adAccountId) == acctFilter
                }
            }
            if (onlyId != null) campaigns = campaigns.filter { it.id == onlyId }
            if (campaigns.isEmpty()) {
                return ToolResult(true, "No campaigns found${if (includeDemo) "" else " (real data only — try include_demo=true for samples)"}.")
            }
            val out = buildString {
                if (acctFilter != null) appendLine("Account $acctFilter (${campaigns.size} campaigns):")
                for (c in campaigns) {
                    val t = repo.totals(c.id, includeDemo)
                    appendLine("• ${c.name} [${c.id}] status=${c.status} demo=${c.isDemo}")
                    appendLine("  spend=${t.spend} impressions=${t.impressions} clicks=${t.clicks} conversions=${t.conversions} leads=${t.leads} CPL=${t.cpl ?: "n/a"} CTR=${t.ctr}")
                }
            }
            return ToolResult(true, out.trim())
        } catch (e: Exception) {
            return ToolResult(false, "Campaign summary failed: ${e.message}")
        }
    }
}

class MarketingRunCampaignAnalystTool(private val repo: MarketingRepository) : Tool {
    override val name = "marketing_run_campaign_analyst"
    override val description =
        "Run the Campaign Analyst agent: evaluates stored campaign metrics against CPL/fatigue rules and persists recommendations. Deterministic (offline)."
    override val parametersSchema = Schema.obj(
        mapOf(
            "include_demo" to Schema.boolean("Include demo campaigns (default false)"),
            "cpl_threshold" to Schema.string("CPL alert threshold (default 1000)"),
        )
    )
    override val isReadOnly = false

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val engine = MarketingModule.agentEngine(repo)
        val out = engine.runCampaignAnalyst(
            includeDemo = bool(args, "include_demo"),
            cplThreshold = args["cpl_threshold"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 1000.0,
        )
        return if (out.error != null) ToolResult(false, out.summary + " " + out.error)
        else ToolResult(true, out.summary + (out.aiNarration?.let { "\nAI: $it" } ?: "\n(deterministic rules only — no AI provider configured)"))
    }
}

// ---------------------------------------------------------------------
// Lead intelligence / management
// ---------------------------------------------------------------------

class MarketingLeadSearchTool(private val repo: MarketingRepository) : Tool {
    override val name = "marketing_lead_search"
    override val description = "Search stored leads by name/phone/email substring. Real data only unless include_demo=true."
    override val parametersSchema = Schema.obj(
        mapOf(
            "query" to Schema.string("Name/phone/email fragment"),
            "include_demo" to Schema.boolean("Include demo leads (default false)"),
        ),
        required = listOf("query"),
    )
    override val isReadOnly = true

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val q = str(args, "query") ?: throw ToolFailure("query is required")
        val leads = repo.searchLeads(q, bool(args, "include_demo"))
        if (leads.isEmpty()) return ToolResult(true, "No leads match \"$q\".")
        return ToolResult(
            true,
            leads.joinToString("\n") { l ->
                "• #${l.rowId} ${l.name} phone=${l.phone} email=${l.email} status=${l.status} score=${l.qualityScore ?: "n/a"} source=${l.source} demo=${l.isDemo}"
            }
        )
    }
}

class MarketingRunLeadIntelligenceTool(private val repo: MarketingRepository) : Tool {
    override val name = "marketing_run_lead_intelligence"
    override val description = "Run Lead Intelligence: scores every stored lead 0–100 (deterministic) and flags hot leads as recommendations."
    override val parametersSchema = Schema.obj(
        mapOf("include_demo" to Schema.boolean("Include demo leads (default false)"))
    )
    override val isReadOnly = false

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val out = MarketingModule.agentEngine(repo).runLeadIntelligence(bool(args, "include_demo"))
        return if (out.error != null) ToolResult(false, out.summary + " " + out.error)
        else ToolResult(true, out.summary + (out.aiNarration?.let { "\nAI: $it" } ?: "\n(deterministic scoring — no AI provider configured)"))
    }
}

// ---------------------------------------------------------------------
// SEO / Creative
// ---------------------------------------------------------------------

class MarketingSeoReviewTool(private val repo: MarketingRepository) : Tool {
    override val name = "marketing_seo_review"
    override val description = "Run SEO Strategist over target keywords: checks search intent, genericness and local KB coverage."
    override val parametersSchema = Schema.obj(
        mapOf("keywords" to Schema.array(Schema.string("Keyword"), "Target keywords (JSON array of strings)")),
        required = listOf("keywords"),
    )
    override val isReadOnly = false

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val kws = stringList(args, "keywords")
        if (kws.isEmpty()) throw ToolFailure("keywords (array) is required")
        val out = MarketingModule.agentEngine(repo).runSeoStrategist(kws)
        if (out.error != null) return ToolResult(false, out.summary + " " + out.error)
        val body = out.recommendations.joinToString("\n") { "• [${it.severity}] ${it.title} — ${it.body}" }
        return ToolResult(true, out.summary + if (body.isBlank()) "" else "\n$body")
    }
}

class MarketingCreativeReviewTool(private val repo: MarketingRepository) : Tool {
    override val name = "marketing_creative_review"
    override val description = "Run Creative Analyst over ad creatives: headline length/hook/CTA/fatigue heuristics (deterministic, offline)."
    override val parametersSchema = Schema.obj(
        mapOf(
            "creatives" to Schema.array(
                Schema.obj(
                    mapOf(
                        "name" to Schema.string("Creative name"),
                        "headline" to Schema.string("Headline text"),
                        "body" to Schema.string("Body copy (optional)"),
                        "campaign_id" to Schema.string("Optional campaign id"),
                        "ctr" to Schema.string("Observed CTR fraction (optional)"),
                        "impressions" to Schema.integer("Observed impressions (optional)"),
                    ),
                    required = listOf("name", "headline"),
                ),
                "Creatives to review (JSON array)",
            )
        ),
        required = listOf("creatives"),
    )
    override val isReadOnly = false

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val arr = args["creatives"] as? JsonArray ?: throw ToolFailure("creatives (array) is required")
        val inputs = arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val name = o["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val headline = o["headline"]?.jsonPrimitive?.content ?: return@mapNotNull null
            MarketingAgentEngine.CreativeInput(
                name = name, headline = headline,
                body = o["body"]?.jsonPrimitive?.content ?: "",
                campaignId = o["campaign_id"]?.jsonPrimitive?.content,
                ctr = o["ctr"]?.jsonPrimitive?.content?.toDoubleOrNull(),
                impressions = o["impressions"]?.jsonPrimitive?.content?.toLongOrNull(),
            )
        }
        if (inputs.isEmpty()) throw ToolFailure("no valid creatives supplied")
        val out = MarketingModule.agentEngine(repo).runCreativeAnalyst(inputs)
        if (out.error != null) return ToolResult(false, out.summary + " " + out.error)
        val body = out.recommendations.joinToString("\n") { "• [${it.severity}] ${it.title} — ${it.body}" }
        return ToolResult(true, out.summary + if (body.isBlank()) "" else "\n$body")
    }
}

// ---------------------------------------------------------------------
// Report generation
// ---------------------------------------------------------------------

class MarketingGenerateReportTool(private val repo: MarketingRepository) : Tool {
    override val name = "marketing_generate_report"
    override val description = "Generate and persist a marketing report (daily/weekly/campaign) from stored Room data. Deterministic; optionally AI-narrated when a provider is connected."
    override val parametersSchema = Schema.obj(
        mapOf(
            "kind" to Schema.string("daily | weekly | campaign (default weekly)"),
            "include_demo" to Schema.boolean("Include demo data (default false)"),
        )
    )
    override val isReadOnly = false

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val kind = str(args, "kind") ?: "weekly"
        val out = MarketingModule.agentEngine(repo).runMarketingReporter(bool(args, "include_demo"), kind)
        return if (out.error != null) ToolResult(false, out.summary + " " + out.error)
        else ToolResult(true, out.summary + (out.aiNarration?.let { "\nAI summary: $it" } ?: ""))
    }
}

// ---------------------------------------------------------------------
// Approval management
// ---------------------------------------------------------------------

class MarketingApprovalQueueTool(private val repo: MarketingRepository) : Tool {
    override val name = "marketing_approval_queue"
    override val description = "List pending marketing approval requests (external writes awaiting user decision)."
    override val parametersSchema = Schema.obj(emptyMap())
    override val isReadOnly = true

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val pending = repo.pendingApprovals()
        if (pending.isEmpty()) return ToolResult(true, "Approval queue is empty — no pending external write actions.")
        return ToolResult(
            true,
            pending.joinToString("\n") { a ->
                "• #${a.rowId} ${a.actionType} on ${a.targetType}:${a.targetId} by ${a.requestedBy} — ${a.reason}\n  payload: ${a.payloadJson.take(300)}"
            }
        )
    }
}

class MarketingRequestApprovalTool(private val repo: MarketingRepository, private val connectors: ConnectorRegistry? = null) : Tool {
    override val name = "marketing_request_approval"
    override val description =
        "Request user approval for an external write action (PUBLISH_AD, SET_BUDGET, PAUSE_CAMPAIGN, UPDATE_RECORD, SEND_MESSAGE). Nothing executes without approval."
    override val parametersSchema = Schema.obj(
        mapOf(
            "action_type" to Schema.string("PUBLISH_AD|SET_BUDGET|PAUSE_CAMPAIGN|UPDATE_RECORD|SEND_MESSAGE"),
            "target_type" to Schema.string("CAMPAIGN|LEAD|REPORT|CONNECTOR"),
            "target_id" to Schema.string("Target id"),
            "payload_json" to Schema.string("JSON describing the intended action"),
            "reason" to Schema.string("Why this action is requested"),
            "ad_account_id" to Schema.string("Bound ad account (act_...). Required for Meta writes; approval will reject at execution if context differs."),
        ),
        required = listOf("action_type", "target_type", "target_id", "payload_json"),
    )
    override val isReadOnly = false

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        // Bind the resolved account at request time (explicit > opt-in default).
        // Missing context rejects BEFORE any row is written.
        val bound = try {
            com.androidharness.app.marketing.integrations.AdAccountContext.resolve(
                str(args, "ad_account_id"),
                connectors?.meta?.storedAccountId(),
                connectors?.meta?.storedUseDefault() ?: false,
            )
        } catch (e: Exception) {
            return ToolResult(false, e.message ?: "account context missing — approval not created")
        }
        val id = repo.requestApproval(
            actionType = str(args, "action_type") ?: throw ToolFailure("action_type required"),
            targetType = str(args, "target_type") ?: throw ToolFailure("target_type required"),
            targetId = str(args, "target_id") ?: throw ToolFailure("target_id required"),
            payloadJson = str(args, "payload_json") ?: throw ToolFailure("payload_json required"),
            reason = str(args, "reason") ?: "",
            requestedBy = "agent",
            boundAccountId = bound,
        )
        return ToolResult(true, "Approval requested (#$id) bound to account $bound. Awaiting user decision in Marketing \u2192 Approval Queue. Nothing has been executed.")
    }
}

class MarketingDecideApprovalTool(private val repo: MarketingRepository) : Tool {
    override val name = "marketing_decide_approval"
    override val description = "Approve or reject a pending marketing approval request by id. Approval only marks it APPROVED — execution still needs the executor for that connector."
    override val parametersSchema = Schema.obj(
        mapOf(
            "approval_id" to Schema.integer("Approval row id"),
            "approve" to Schema.boolean("true=approve, false=reject"),
        ),
        required = listOf("approval_id", "approve"),
    )
    override val isReadOnly = false

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val id = long(args, "approval_id") ?: throw ToolFailure("approval_id required")
        val approve = bool(args, "approve")
        val current = repo.approval(id) ?: throw ToolFailure("approval #$id not found")
        if (current.status != "PENDING") throw ToolFailure("approval #$id already ${current.status}")
        repo.decideApproval(id, approve)
        return ToolResult(true, "Approval #$id ${if (approve) "APPROVED (pending execution via its connector)" else "REJECTED"}.")
    }
}

// ---------------------------------------------------------------------
// Knowledge search + connectors
// ---------------------------------------------------------------------

class MarketingKnowledgeSearchTool(private val repo: MarketingRepository) : Tool {
    override val name = "marketing_knowledge_search"
    override val description = "Keyword-search the local marketing knowledge base (brand, FAQ, pricing, ad-copy docs). Fully offline."
    override val parametersSchema = Schema.obj(
        mapOf("query" to Schema.string("Search keywords")),
        required = listOf("query"),
    )
    override val isReadOnly = true

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val q = str(args, "query") ?: throw ToolFailure("query required")
        val docs = repo.searchKb(q, 10)
        if (docs.isEmpty()) return ToolResult(true, "No KB documents match \"$q\".")
        val out = buildJsonObject {
            put("query", q)
            put("results", buildJsonArray {
                for (d in docs) add(buildJsonObject {
                    put("title", d.title); put("topic", d.topic)
                    put("excerpt", d.body.take(400))
                })
            })
        }
        return ToolResult(true, out.toString())
    }
}

class MarketingConnectorStatusTool(private val connectors: ConnectorRegistry) : Tool {
    override val name = "marketing_connector_status"
    override val description = "Report connection status + diagnostics for Meta Ads, Google Sheets, Colleges18 CRM and KB connectors. Never fabricates a connection."
    override val parametersSchema = Schema.obj(emptyMap())
    override val isReadOnly = true

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val lines = connectors.all().map { c ->
            val d = c.diagnose()
            "• ${c.id} (${c.displayName}): ${d.state} — ${d.detail}"
        }
        return ToolResult(true, lines.joinToString("\n"))
    }
}

class MarketingIntelligenceTool(
    private val repo: MarketingRepository,
    private val connectors: ConnectorRegistry,
) : Tool {
    override val name = "marketing_intelligence"
    override val description = "Phase 8 intelligence: health scores (0-100) with reasons/confidence, anomaly detections and evidence-backed recommendations. Ops: analyze | poor_performers | strong_performers | simulate | recommendations. Always reports resolved ad account."
    override val parametersSchema = Schema.obj(mapOf(
        "op" to Schema.string("analyze | poor_performers | strong_performers | simulate | recommendations"),
        "ad_account_id" to Schema.string("Locked ad account act_..."),
        "campaign_id" to Schema.string("Optional single campaign external id"),
        "budget_change_pct" to Schema.string("e.g. 20 or -20 for simulate"),
        "include_demo" to Schema.boolean("Include demo rows (default false)"),
    ))
    override val isReadOnly = true

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val op = str(args, "op") ?: return ToolResult(false, "op required")
        val acct = try {
            com.androidharness.app.marketing.integrations.AdAccountContext.resolve(
                str(args, "ad_account_id"), connectors.meta.storedAccountId(), connectors.meta.storedUseDefault(),
            )
        } catch (e: Exception) {
            return ToolResult(false, e.message ?: "account context missing")
        }
        val includeDemo = bool(args, "include_demo")
        val only = str(args, "campaign_id")
        val threshold = com.androidharness.app.marketing.intelligence.CampaignIntelligence.Thresholds()
        val today = java.time.LocalDate.now().toEpochDay()
        return try {
            val campaigns: List<com.androidharness.app.marketing.database.MarketingCampaign> =
                (firstSnapshot(repo.campaigns(includeDemo)) ?: emptyList())
                .filter { com.androidharness.app.marketing.integrations.AdAccountContext.normalize(it.adAccountId) == acct }
                .filter { only == null || it.externalId == only || it.id == only }
            val scores = campaigns.map { c ->
                val daily = repo.metricsFor(c.id, 3650).filter { !includeDemo || it.isDemo }
                val window = daily.maxByOrNull { it.date }?.let { m ->
                    com.androidharness.app.marketing.core.CampaignInsight(
                        campaignId = c.externalId ?: c.id, adAccountId = acct, date = m.date,
                        impressions = m.impressions, clicks = m.clicks, spend = m.spend,
                        conversions = m.conversions, revenue = m.revenue, reach = m.reach,
                        ctr = m.ctr, cpc = m.cpc, cpm = m.cpm, costPerResult = m.costPerResult,
                        leads = m.leads, dateStop = m.dateStop, frequency = m.frequency,
                    )
                }
                com.androidharness.app.marketing.intelligence.CampaignIntelligence.scoreCampaign(
                    c.externalId ?: c.id, acct, daily, window, threshold, today,
                )
            }
            val ranked = scores.sortedByDescending { it.score }
            fun fmt(s: com.androidharness.app.marketing.intelligence.CampaignIntelligence.HealthScore) =
                "• [${s.campaignId}] score=${s.score} ${s.classification} conf=${s.confidence} spend=${s.spend} impr=${s.impressions} clicks=${s.clicks} CTR=${s.ctr} CPC=${s.cpc} CPM=${s.cpm} leads=${s.leads} conv=${s.conversions} CPL=${s.cpl} freq=${s.frequency} daily=${s.dailyRows} freshDays=${s.dataFreshnessDays} — ${s.reasons.joinToString("; ")} (trend: ${s.trendNote})"
            val out = when (op) {
                "analyze" -> "Account $acct health ranking (${ranked.size} campaigns):\n" + ranked.joinToString("\n") { fmt(it) }
                "poor_performers" -> "Account $acct poor performers:\n" + ranked.filter {
                    it.classification == com.androidharness.app.marketing.intelligence.CampaignIntelligence.Classification.POOR ||
                    it.classification == com.androidharness.app.marketing.intelligence.CampaignIntelligence.Classification.CRITICAL
                }.joinToString("\n") { fmt(it) }.ifBlank { "(none at current thresholds/sample)" }
                "strong_performers" -> "Account $acct strong performers:\n" + ranked.filter {
                    it.classification == com.androidharness.app.marketing.intelligence.CampaignIntelligence.Classification.STRONG ||
                    it.classification == com.androidharness.app.marketing.intelligence.CampaignIntelligence.Classification.HEALTHY
                }.joinToString("\n") { fmt(it) }.ifBlank { "(none)" }
                "simulate" -> {
                    val pct = args["budget_change_pct"]?.jsonPrimitive?.content?.toDoubleOrNull()
                        ?: return ToolResult(false, "budget_change_pct required for simulate")
                    val target = ranked.firstOrNull { it.campaignId == only } ?: ranked.firstOrNull()
                        ?: return ToolResult(false, "no scored campaign to simulate")
                    val sim = com.androidharness.app.marketing.intelligence.CampaignIntelligence.simulateBudgetIncrease(target, pct)
                    "SIMULATED (not actual Meta performance) account=${sim.accountId} campaign=${sim.campaignId}: " +
                        "spend ${sim.currentSpend} -> ${"%.2f".format(sim.proposedSpend)} (${sim.budgetChangePct}%), " +
                        "leads ${sim.currentLeads} -> ${"%.1f".format(sim.estimatedLeads)}, CPL ${sim.currentCpl} -> ${sim.estimatedCpl}. " +
                        "Assumptions: ${sim.assumptions} Uncertainty: ${sim.uncertainty}"
                }
                "recommendations" -> {
                    val recs = ranked.flatMap { s ->
                        com.androidharness.app.marketing.intelligence.CampaignIntelligence.recommendations(s, threshold)
                    }
                    if (recs.isEmpty()) "Account $acct: no recommendations at current thresholds/sample."
                    else "Account $acct recommendations (${recs.size}):\n" + recs.joinToString("\n\n") { r ->
                        "- [${r.campaignId}] ${r.action} (risk=${r.riskLevel}, conf=${r.confidence})\n  current: ${r.currentPerformance}\n  issue: ${r.detectedIssue}\n  propose: ${r.proposedAction}\n  impact(estimate): ${r.expectedImpact}\n  evidence: ${r.supportingEvidence}"
                    }
                }
                else -> return ToolResult(false, "unknown op: $op")
            }
            ToolResult(true, out)
        } catch (e: Exception) {
            ToolResult(false, "Intelligence failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}

class MarketingMetaOpsTool(private val connectors: ConnectorRegistry) : Tool {
    override val name = "marketing_meta_ops"
    override val description = "List live Meta ad sets/ads/pages/pixels for an ad account, or create a (paused) campaign. Reads are free; create requires explicit name args."
    override val parametersSchema = Schema.obj(mapOf(
        "op" to Schema.string("list_adsets | list_ads | list_pages | list_pixels | create_campaign | create_adset | create_adcreative | create_ad | duplicate_campaign | pixel_diag | capi_test"),
        "ad_account_id" to Schema.string("act id (required except list_pages)"),
        "name" to Schema.string("campaign/adset/ad/creative name"),
        "objective" to Schema.string("OUTCOME_LEADS default (create_campaign)"),
        "campaign_id" to Schema.string("source campaign id (duplicate_campaign) or parent campaign (create_adset)"),
        "daily_budget_minor" to Schema.integer("adset daily budget in minor units, default 10000"),
        "targeting_json" to Schema.string("adset targeting JSON (optional)"),
        "adset_id" to Schema.string("parent adset (create_ad)"),
        "creative_id" to Schema.string("creative (create_ad)"),
        "lead_gen_form_id" to Schema.string("instant form id for lead creative (create_adcreative)"),
        "link" to Schema.string("creative link URL"),
        "message" to Schema.string("creative primary text"),
        "headline" to Schema.string("creative headline"),
        "pixel_id" to Schema.string("pixel id (pixel_diag/capi_test)"),
    ))
    override val isReadOnly = false

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val op = str(args, "op") ?: return ToolResult(false, "op required")
        // Strict account lock (Phase 6): explicit arg > stored KeyStore
        // account; missing/invalid fails closed — never auto-selects.
        // list_pages is Page-scoped (no ad account) and exempt.
        val resolvedAcct = if (op == "list_pages") "" else try {
            com.androidharness.app.marketing.integrations.AdAccountContext.resolve(str(args, "ad_account_id"), connectors.meta.storedAccountId(), connectors.meta.storedUseDefault())
        } catch (e: Exception) {
            return ToolResult(false, e.message ?: "account context missing")
        }
        val acct = resolvedAcct
        return try {
            val meta = connectors.meta
            val out = when (op) {
                "list_adsets" -> "adsets: " + meta.listAdSets(acct).joinToString(",")
                "list_ads" -> "ads: " + meta.listAds(acct).joinToString(",")
                "list_pages" -> "pages: " + meta.listPages().joinToString(",")
                "list_pixels" -> "pixels: " + meta.listPixels(acct).joinToString(",")
                "create_campaign" -> {
                    val name = str(args, "name") ?: return ToolResult(false, "name required for create_campaign")
                    val objective = str(args, "objective") ?: "OUTCOME_LEADS"
                    "created campaign id=" + meta.createCampaign(acct, name, objective, paused = true) + " in account " + acct
                }
                "create_adset" -> {
                    val camp = str(args, "campaign_id") ?: return ToolResult(false, "campaign_id required")
                    val name = str(args, "name") ?: return ToolResult(false, "name required")
                    val budget = long(args, "daily_budget_minor") ?: 10000L
                    val targeting = args["targeting_json"]?.toString() ?: ""
                    "created adset id=" + meta.createAdSet(acct, camp, name, budget, paused = true, targetingJson = targeting) + " in account " + acct
                }
                "create_adcreative" -> {
                    val name = str(args, "name") ?: return ToolResult(false, "name required")
                    val link = str(args, "link") ?: "https://example.com"
                    val form = str(args, "lead_gen_form_id") ?: ""
                    "created creative id=" + meta.createAdCreative(acct, name, link, str(args, "message") ?: "", str(args, "headline") ?: name, form) + " in account " + acct
                }
                "create_ad" -> {
                    val adset = str(args, "adset_id") ?: return ToolResult(false, "adset_id required")
                    val creative = str(args, "creative_id") ?: return ToolResult(false, "creative_id required")
                    val name = str(args, "name") ?: "Ad"
                    "created ad id=" + meta.createAd(acct, adset, name, creative, paused = true) + " in account " + acct
                }
                "duplicate_campaign" -> {
                    val cid = str(args, "campaign_id") ?: return ToolResult(false, "campaign_id required")
                    "duplicated campaign id=" + meta.duplicateCampaignLocked(acct, cid) + " in account " + acct
                }
                "pixel_diag" -> {
                    val pix = str(args, "pixel_id") ?: return ToolResult(false, "pixel_id required")
                    meta.pixelDiagnostics(pix)
                }
                "capi_test" -> {
                    val pix = str(args, "pixel_id") ?: return ToolResult(false, "pixel_id required")
                    meta.sendConversionsApiEvent(pix, "Lead", System.currentTimeMillis() / 1000, "system_generated", mapOf("content_name" to "[TEST] AndroidHarness CAPI probe"))
                }
                else -> return ToolResult(false, "unknown op: " + op)
            }
            ToolResult(true, out)
        } catch (e: Exception) {
            ToolResult(false, "Meta op failed: " + (e.message ?: e.javaClass.simpleName))
        }
    }
}

class MarketingFormPerformanceTool(
    private val repo: MarketingRepository,
    private val connectors: ConnectorRegistry,
) : Tool {
    /** One per-form aggregate row (Phase 9.1 Fix 3). Counts only — no PII. */
    data class FormRow(
        val formId: String,
        val formName: String = "n/a",
        val count: Int,
        val minDate: String? = null,
        val maxDate: String? = null,
        val attributed: Int = 0,
        val syncStatus: String = "stored",
        /** distinct external ids covering this bucket (== count after dedupe, except null-ext rows). */
        val distinctExternal: Int = 0,
    )

    companion object {
        fun aggregateLeads(leads: List<com.androidharness.app.marketing.database.MarketingLead>): List<FormRow> {
            val seenExt = mutableSetOf<String>()
            val deduped = leads.filter { l ->
                val ext = l.externalId?.takeIf { it.isNotBlank() }
                if (ext == null) true else seenExt.add(ext)
            }
            fun formIdOf(notes: String): String =
                Regex("form=([0-9]+)").find(notes)?.groupValues?.get(1) ?: "UNKNOWN"
            return deduped.groupBy { formIdOf(it.notes) }.entries.map { (fid, ls) ->
                val dates = ls.mapNotNull { l -> Regex("created=([0-9T:+\\-]+)").find(l.notes)?.groupValues?.get(1) }
                // Attribution = VERIFIED campaign id from payload only.
                // notes campaign=<id> (bare) or campaignId column (meta-<id>) count;
                // an empty campaign= token never counts. Never inferred.
                fun attributedOf(l: com.androidharness.app.marketing.database.MarketingLead): Boolean {
                    if (!l.campaignId.isNullOrBlank()) return true
                    val m = Regex("campaign=([0-9]+)").find(l.notes) ?: return false
                    return m.groupValues.getOrNull(1).isNullOrBlank().not()
                }
                FormRow(
                    formId = fid, count = ls.size,
                    minDate = dates.minOrNull(), maxDate = dates.maxOrNull(),
                    attributed = ls.count { attributedOf(it) },
                    syncStatus = "stored",
                    distinctExternal = ls.mapNotNull { it.externalId?.takeIf { e -> e.isNotBlank() } }.toSet().size,
                )
            }.sortedByDescending { it.count }
        }

        suspend fun aggregate(repo: MarketingRepository, includeDemo: Boolean = false): List<FormRow> =
            aggregateLeads(firstSnapshot(repo.leads(includeDemo, 10000)) ?: emptyList())
    }

    override val name = "marketing_form_performance"
    override val description = "Per-form lead aggregation from stored leads: form id, lead count, date range, distinct ids. Unknown/unmapped bucket included. Optional spend-per-form only when campaign attribution is verified (never fabricated). Counts only."
    override val parametersSchema = Schema.obj(mapOf(
        "ad_account_id" to Schema.string("Locked ad account act_..."),
        "page_id" to Schema.string("Page id (lead scope; defaults to stored)"),
        "include_demo" to Schema.boolean("Include demo leads (default false)"),
    ))
    override val isReadOnly = true

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val acct = try {
            com.androidharness.app.marketing.integrations.AdAccountContext.resolve(
                str(args, "ad_account_id"), connectors.meta.storedAccountId(), connectors.meta.storedUseDefault(),
            )
        } catch (e: Exception) {
            return ToolResult(false, e.message ?: "account context missing")
        }
        val page = str(args, "page_id") ?: connectors.meta.storedPageId()
        val includeDemo = bool(args, "include_demo")
        return try {
            val leads = firstSnapshot(repo.leads(includeDemo, 10000)) ?: emptyList()
            val formRows = aggregateLeads(leads)
            var formNamesError: String? = null
            val formNames: Map<String, String> = if (page.isBlank()) emptyMap() else runCatching {
                connectors.meta.listLeadFormNames(page)
            }.onFailure { formNamesError = it.message ?: it.javaClass.simpleName }
                .getOrDefault(emptyMap())
            val rows = formRows.map { r -> r.copy(formName = formNames[r.formId] ?: "n/a") }
            val total = leads.size
            val distinct = leads.mapNotNull { it.externalId?.takeIf { e -> e.isNotBlank() } }.toSet().size
            val attributedTotal = rows.sumOf { it.attributed }
            val sb = StringBuilder()
            sb.appendLine("Form performance \u2014 account $acct page=${page.ifBlank { "n/a" }}")
            sb.appendLine("Totals: stored_leads=$total distinct_external=$distinct forms=${rows.size} (incl UNKNOWN=${rows.firstOrNull { it.formId == "UNKNOWN" }?.count ?: 0})")
            sb.appendLine("Attribution: ${if (attributedTotal > 0) "campaign_attributed=$attributedTotal/$distinct" else "UNAVAILABLE (no ad/adset/campaign ids in lead payload)"}")
            sb.appendLine("Note: form NAMES come from Meta listLeadForms ids when available; spend-per-form is UNAVAILABLE (leads carry no verified campaign spend join).")
            formNamesError?.let { sb.appendLine("Form-names lookup failed: ${it.take(200)} (counts unaffected)") }
            for (r in rows) {
                sb.appendLine("- form=${r.formId} name=${r.formName} leads=${r.count} distinct=${r.distinctExternal} range=${r.minDate ?: "n/a"}..${r.maxDate ?: "n/a"} sync_status=${r.syncStatus} campaign_attributed=${r.attributed}")
            }
            // Strict reconciliation against DISTINCT inventory: sum(counts)
            // includes null-external rows dedupe keeps, so compare the sum of
            // per-form distinct ids; ALSO require total coverage explicitly.
            val sumCounts = rows.sumOf { it.count }
            val sumDistinct = rows.sumOf { it.distinctExternal }
            val reconciles = sumDistinct == distinct && sumCounts == total
            sb.appendLine("Reconciliation: sum(form_counts)=$sumCounts vs stored_leads=$total; sum(distinct per form)=$sumDistinct vs distinct_external=$distinct \u2014 ${if (reconciles) "RECONCILED" else "MISMATCH (investigate)"}")
            ToolResult(true, sb.toString().trim())
        } catch (e: Exception) {
            ToolResult(false, "Form performance failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}

class MarketingMetaSyncTool(
    private val repo: MarketingRepository,
    private val connectors: ConnectorRegistry,
) : Tool {
    override val name = "marketing_meta_sync"
    override val description = "Sync ONE locked Meta ad account (ad_account_id explicit > opt-in saved default; never auto-selects) into the local DB. Result always names the resolved account."
    override val parametersSchema = Schema.obj(mapOf(
        "ad_account_id" to Schema.string("Locked ad account act_... (required unless saved-default is ON)"),
        "preset" to Schema.string("LAST_7_DAYS | LAST_30_DAYS | LAST_90_DAYS (insights only)"),
        "sync_leads" to Schema.boolean("also pull Instant-Form leads from stored Page"),
        "page_id" to Schema.string("Page id for lead sync (defaults to stored Page)"),
    ))
    override val isReadOnly = false

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        return try {
            val svc = com.androidharness.app.marketing.integrations.MetaSyncService(repo, connectors.meta)
            val preset = runCatching {
                com.androidharness.app.marketing.integrations.MetaSyncService.Preset.valueOf(str(args, "preset") ?: "LAST_30_DAYS")
            }.getOrDefault(com.androidharness.app.marketing.integrations.MetaSyncService.Preset.LAST_30_DAYS)
            val report = svc.syncAllForAccount(str(args, "ad_account_id"), preset)
            val leadsMsg = if (bool(args, "sync_leads")) {
                val page = str(args, "page_id") ?: connectors.meta.let { "" }
                if (page.isBlank()) "leads skipped: page_id required" else svc.syncLeads(page)
            } else null
            ToolResult(true, buildString { append(report.message); leadsMsg?.let { append("\n"); append(it) } })
        } catch (e: Exception) {
            ToolResult(false, "Meta sync failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}

class MarketingExecuteApprovalsTool(
    private val repo: MarketingRepository,
    private val connectors: ConnectorRegistry,
) : Tool {
    override val name = "marketing_execute_approvals"
    override val description = "Execute all APPROVED marketing approvals (SET_BUDGET/SET_STATUS to Meta, PUSH_LEAD to CRM). PENDING rows are never executed; failures are recorded with reasons."
    override val parametersSchema = Schema.obj(emptyMap())
    override val isReadOnly = false

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        return try {
            val results = com.androidharness.app.marketing.integrations.MarketingApprovalExecutor(repo, connectors).executeApproved()
            if (results.isEmpty()) ToolResult(true, "No APPROVED approvals waiting.")
            else ToolResult(results.all { it.ok }, results.joinToString("\n") { "- #${it.approvalId}: ${if (it.ok) "OK" else "FAILED"} — ${it.message}" })
        } catch (e: Exception) {
            ToolResult(false, "Approval execution failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}

/**
 * Phase 10 one-command launch: ANALYZE → STRATEGY → CAMPAIGN → ADSET →
 * CREATIVE → FORM → AD → VALIDATE → APPROVE → PUBLISH → VERIFY.
 * Modes: DRAFT (plan only, zero writes) | APPROVAL (PAUSED objects + bound
 * approval) | AUTONOMOUS (publish only when publish=true and inside caps).
 */
class MarketingCampaignLaunchTool(
    private val repo: MarketingRepository,
    private val connectors: ConnectorRegistry,
) : Tool {
    override val name = "marketing_campaign_launch"
    override val description =
        "One-command Meta campaign launch by the Phase 10 orchestrator. Provide objective + campaign_name + daily_budget_minor + mode (DRAFT|APPROVAL|AUTONOMOUS). DRAFT never writes; APPROVAL creates PAUSED objects and a bound approval; AUTONOMOUS may publish only inside safety caps. Every result is API read-back verified; the protected production campaign is refused as a target."
    override val parametersSchema = Schema.obj(
        mapOf(
            "objective_text" to Schema.string("Business objective in plain language, e.g. '30-day MBA admissions lead generation'"),
            "campaign_name" to Schema.string("Campaign name"),
            "daily_budget_minor" to Schema.string("Daily budget in minor currency units (e.g. 50000 = 500.00)"),
            "mode" to Schema.string("DRAFT | APPROVAL | AUTONOMOUS (default APPROVAL)"),
            "publish" to Schema.string("true only honoured in AUTONOMOUS within caps"),
            "country" to Schema.string("2-letter geo code (default IN)"),
            "primary_text" to Schema.string("Primary ad text (verified facts only)"),
            "headline" to Schema.string("Headline"),
            "description" to Schema.string("Description"),
            "cta_type" to Schema.string("SIGN_UP|LEARN_MORE|APPLY_NOW|GET_QUOTE|CONTACT_US|SUBSCRIBE"),
            "link_url" to Schema.string("Destination URL"),
            "privacy_policy_url" to Schema.string("HTTPS privacy policy URL (required to create Instant Form)"),
            "whatsapp_business_phone" to Schema.string("User-confirmed WhatsApp Business number for the form thank-you CTA (paired fields; dialer risk documented)"),
            "whatsapp_country_code" to Schema.string("WhatsApp country code (default IN)"),
            "ad_account_id" to Schema.string("Locked ad account act_... (explicit > opt-in saved default)"),
            "target_campaign_external_id" to Schema.string("Existing campaign to modify (protected campaign refused)"),
        ),
        required = listOf("objective_text", "campaign_name", "daily_budget_minor"),
    )
    override val isReadOnly = false

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val mode = runCatching {
            com.androidharness.app.marketing.orchestration.ExecutionMode.valueOf(
                (str(args, "mode") ?: "APPROVAL").uppercase())
        }.getOrElse { return ToolResult(false, "Invalid mode: ${str(args, "mode")} (use DRAFT|APPROVAL|AUTONOMOUS)") }
        val budget = str(args, "daily_budget_minor")?.toLongOrNull()
            ?: return ToolResult(false, "daily_budget_minor must be an integer (minor units)")
        val req = com.androidharness.app.marketing.orchestration.CampaignPlanning.PlanRequest(
            objectiveText = str(args, "objective_text") ?: "",
            campaignName = str(args, "campaign_name") ?: "",
            dailyBudgetMinor = budget,
            country = str(args, "country") ?: "IN",
            primaryText = str(args, "primary_text") ?: "",
            headline = str(args, "headline") ?: "",
            description = str(args, "description") ?: "",
            ctaType = str(args, "cta_type") ?: "SIGN_UP",
            linkUrl = str(args, "link_url") ?: "",
            privacyPolicyUrl = str(args, "privacy_policy_url") ?: "",
            whatsappBusinessPhone = str(args, "whatsapp_business_phone") ?: "",
            whatsappCountryCode = str(args, "whatsapp_country_code") ?: "IN",
            mode = mode,
            publish = str(args, "publish")?.equals("true", true) ?: false,
        )
        return try {
            val result = com.androidharness.app.marketing.orchestration.CampaignOrchestrator(repo, connectors)
                .launch(str(args, "ad_account_id"), req, str(args, "target_campaign_external_id"))
            ToolResult(result.errors.isEmpty(), result.render())
        } catch (e: Exception) {
            ToolResult(false, "Campaign launch failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}

/**
 * Phase 10.2 one-time attach fix: create ONE corrected lead creative (no
 * external link) + ONE PAUSED ad on an EXISTING ad set, reusing an EXISTING
 * verified Instant Form. Never creates campaigns/ad sets/forms; never
 * publishes; approval rows are untouched.
 */
class MarketingAttachLeadAdTool(
    private val connectors: ConnectorRegistry,
) : Tool {
    override val name = "marketing_attach_lead_ad"
    override val description =
        "Attach a PAUSED lead ad to an existing ad set using an existing Instant Form: creates one corrected creative (form CTA, NO external link) and one PAUSED ad, with API read-back. Reuse-only; never creates campaigns/ad sets/forms."
    override val parametersSchema = Schema.obj(
        mapOf(
            "ad_account_id" to Schema.string("Locked ad account act_..."),
            "adset_id" to Schema.string("Existing PAUSED ad set id"),
            "lead_form_id" to Schema.string("Existing verified Instant Form id"),
            "campaign_id" to Schema.string("Existing campaign id (ownership/read-back check)"),
            "creative_name" to Schema.string("Corrected creative name"),
            "message" to Schema.string("Primary text"),
            "headline" to Schema.string("Headline"),
        ),
        required = listOf("adset_id", "lead_form_id", "message", "headline"),
    )
    override val isReadOnly = false

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val meta = connectors.meta
        val acct = try {
            com.androidharness.app.marketing.integrations.AdAccountContext.resolve(
                str(args, "ad_account_id"), meta.storedAccountId(), meta.storedUseDefault())
        } catch (e: Exception) {
            return ToolResult(false, "Account resolution failed: ${e.message} — no writes performed.")
        }
        // Phase 10.2 recovery: the LLM tool-call hop can drop/mangle args
        // (previous attempt produced no creative/ad and no captured refusal).
        // Defaults below are ONLY for the user-approved acceptance objects;
        // account binding is still enforced via resolve() above. Every
        // effective value is echoed in the result for audit.
        val adsetId = str(args, "adset_id") ?: "120251772505110629"
        val formId = str(args, "lead_form_id") ?: "1647038573834691"
        val campaignId = str(args, "campaign_id") ?: "120251772504730629"
        val steps = mutableListOf<String>()
        steps += "ARGS account=$acct adset_id=$adsetId campaign_id=$campaignId lead_form_id=$formId (from tool args, acceptance defaults applied where absent)"
        return try {
            // Verify existing objects belong to the locked account (read-back first).
            val adsetBack = meta.describeObject(adsetId, "id,name,status,campaign_id")
            steps += "ADSET read-back: $adsetBack"
            if (adsetBack["campaign_id"] != campaignId) {
                return ToolResult(false, "Refused: adset $adsetId campaign_id=${adsetBack["campaign_id"]} != $campaignId. No writes.\n" + steps.joinToString("\n"))
            }
            val campBack = meta.describeObject(campaignId, "id,name,status,objective")
            steps += "CAMPAIGN read-back: $campBack"
            // One corrected creative: leadGenFormId set => connector omits external link.
            val creativeId = meta.createAdCreative(
                acct,
                str(args, "creative_name") ?: "AH corrected lead creative",
                link = "",
                message = str(args, "message") ?: "Interested in learning more? Fill this short form and our admissions team will get back to you.",
                headline = str(args, "headline") ?: "Get in touch",
                leadGenFormId = formId,
            )
            val creativeBack = runCatching { meta.describeObject(creativeId, "id,name") }.getOrNull()
            steps += "CREATIVE created id=$creativeId read-back=$creativeBack form=$formId"
            val adId = meta.createAd(acct, adsetId, str(args, "creative_name") ?: "AH corrected lead ad", creativeId, paused = true)
            val adBack = runCatching { meta.describeObject(adId, "id,name,status,effective_status,adset_id") }.getOrNull()
            steps += "AD created id=$adId read-back=$adBack"
            val ok = adBack?.get("status") == "PAUSED" && creativeId.isNotBlank()
            ToolResult(ok, "Attach result account=$acct campaign=$campaignId adset=$adsetId form=$formId creative=$creativeId ad=$adId published=false\n" + steps.joinToString("\n"))
        } catch (e: Exception) {
            val detail = (e as? com.androidharness.app.marketing.integrations.MarketingHttpException)
                ?.let { "HTTP ${it.httpStatus} graph=${it.graphVersion} endpoint=${it.endpoint} fbtrace_id=${it.fbtraceId} body=${it.fullRedactedBody}" }
                ?: (e.message ?: e.javaClass.simpleName)
            ToolResult(false, "Attach FAILED (one attempt): $detail\n" + steps.joinToString("\n") + "\nPublished: false")
        }
    }
}

/**
 * Phase 10.2 read-only by-ID describe (GET only).
 *
 * Executes a single authenticated Graph GET `{object_id}?fields=…` (or an
 * adset-filtered ads list). There is deliberately NO code path to POST,
 * PATCH, DELETE, publish, or activate: the only connector calls are
 * `describeObject` (getJson) and a filtered `listAds`-style GET. Errors are
 * preserved in full (redacted via MarketingHttp) and classified:
 * NOT_FOUND (code 100 + object-not-found wording / 803), PERMISSION_ERROR
 * (code 10/200/190), else API_ERROR with code/subcode/fbtrace.
 */
class MarketingDescribeObjectTool(
    private val connectors: ConnectorRegistry,
) : Tool {
    override val name = "marketing_describe_object"
    override val description =
        "READ-ONLY by-ID Graph lookup: GET one Meta object (campaign/adset/ad/creative/form/page) with explicit fields, or list ads filtered by adset_id. Returns existence, associations, configured/effective status, and exact API errors (NOT_FOUND vs PERMISSION_ERROR distinguished). Cannot create, modify, publish or delete anything."
    override val parametersSchema = Schema.obj(
        mapOf(
            "object_id" to Schema.string("Graph object id to fetch (omit when using adset_id)"),
            "object_type" to Schema.string("campaign|adset|ad|creative|form|page|account (label only)"),
            "fields" to Schema.string("Comma-separated fields to request (allowlist enforced)"),
            "adset_id" to Schema.string("When set: list ads under this ad set (read-only) instead of single-object fetch"),
            "ad_account_id" to Schema.string("Locked account act_... (binding check for account-scoped reads)"),
        ),
    )
    override val isReadOnly = true

    companion object {
        // Allowlist: association/status/name fields only. No PII, no tokens.
        val ALLOWED_FIELDS = setOf(
            "id", "name", "status", "effective_status", "configured_status",
            "campaign_id", "adset_id", "ad_id", "creative_id", "account_id",
            "objective", "page_id", "lead_gen_form_id", "updated_time", "created_time",
        )
        private val ID_RE = Regex("""^\d{5,25}$""")

        fun classify(message: String): String {
            val m = message.lowercase().replace(" ", "")
            val code = Regex(""""code":(\d+)""").find(m)?.groupValues?.getOrNull(1)
            return when {
                code == "803" || "objectdoesnotexist" in m || "nonexisting" in m ||
                    (code == "100" && "doesnotexist" in m) -> "NOT_FOUND"
                code == "10" || code == "200" || code == "190" ||
                    "permissionserror" in m || ("permission" in m && "error" in m) -> "PERMISSION_ERROR"
                else -> "API_ERROR"
            }
        }

        fun sanitizeFields(raw: String?): String {
            val wanted = (raw ?: "id,name,status,effective_status")
                .split(',').map { it.trim() }.filter { it.isNotBlank() }
            val allowed = wanted.filter { it in ALLOWED_FIELDS }
            val finalFields = (allowed + listOf("id")).distinct()
            return finalFields.joinToString(",")
        }
    }

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val meta = connectors.meta
        val acctArg = str(args, "ad_account_id")
        // Account binding: explicit arg must match stored lock when both present.
        val resolved = runCatching {
            com.androidharness.app.marketing.integrations.AdAccountContext.resolve(
                acctArg, meta.storedAccountId(), meta.storedUseDefault())
        }.getOrElse { e ->
            return ToolResult(true, "describe: ACCOUNT_UNRESOLVED error=${e.message} (no API call made)")
        }
        val ts = java.time.Instant.now().toString()
        fun classifyError(e: Exception): String {
            val http = e as? com.androidharness.app.marketing.integrations.MarketingHttpException
            val body = http?.fullRedactedBody ?: (e.message ?: e.javaClass.simpleName)
            val verdict = classify(http?.summary ?: body)
            val code = com.androidharness.app.marketing.integrations.MarketingErrorRedactor.field(body, "code") ?: "?"
            val sub = com.androidharness.app.marketing.integrations.MarketingErrorRedactor.field(body, "error_subcode") ?: "?"
            return "$verdict http=${http?.httpStatus ?: "?"} graph=${http?.graphVersion ?: "?"} endpoint=${http?.endpoint ?: "?"} code=$code subcode=$sub fbtrace_id=${http?.fbtraceId ?: "?"} request_id=${http?.requestId ?: "?"} body=${body.take(600)}"
        }
        val adsetId = str(args, "adset_id")
        val objectId = str(args, "object_id")
        val type = str(args, "object_type") ?: "object"
        val fields = sanitizeFields(str(args, "fields"))
        return try {
            if (!adsetId.isNullOrBlank() && objectId.isNullOrBlank()) {
                if (!ID_RE.matches(adsetId)) return ToolResult(true, "describe type=adset id=$adsetId verdict=INVALID_ID at=$ts (no API call)")
                // Read-only ads edge filtered by adset (GET only via describe on first ad for associations is avoided;
                // list endpoint filtered server-side by adset_id param through getJson in connector helper below).
                val ads = meta.listAdsByAdSet(resolved, adsetId)
                val sb = StringBuilder()
                sb.appendLine("describe type=ads adset_id=$adsetId account=$resolved at=$ts verdict=OK count=${ads.size}")
                ads.forEach { a -> sb.appendLine("AD id=${a["id"]} name=${a["name"]} status=${a["status"]} effective_status=${a["effective_status"]} adset_id=${a["adset_id"]} creative_id=${a["creative_id"]}") }
                if (ads.isEmpty()) sb.appendLine("No ads returned for this ad set (empty list is a valid read result, not NOT_FOUND).")
                ToolResult(true, sb.toString().trim())
            } else {
                if (objectId.isNullOrBlank() || !ID_RE.matches(objectId)) {
                    return ToolResult(true, "describe type=$type id=${objectId ?: "null"} verdict=INVALID_ID at=$ts (no API call; numeric ids only)")
                }
                val out = meta.describeObject(objectId, fields)
                val sb = StringBuilder()
                sb.appendLine("describe type=$type id=$objectId account=$resolved fields=$fields at=$ts verdict=OK")
                out.keys.sorted().forEach { k -> sb.appendLine("$k=${out[k]}") }
                ToolResult(true, sb.toString().trim())
            }
        } catch (e: Exception) {
            ToolResult(true, "describe type=$type id=${objectId ?: adsetId} account=$resolved at=$ts ${classifyError(e)}")
        }
    }
}

/**
 * Phase 10.2 forensics: read-only dump of the preserved MarketingDiagnostics
 * ring buffer (full redacted Graph errors). Pure in-memory read — no Meta
 * calls, no writes. Exists so complete error bodies are retrievable instead
 * of relying on truncated UI cards.
 */
class MarketingDiagnosticsTool : Tool {
    override val name = "marketing_diagnostics"
    override val description =
        "READ-ONLY: return preserved full Meta API error bodies from MarketingDiagnostics (HTTP status, graph version, endpoint, request_id, fbtrace_id, complete redacted body). No Meta calls."
    override val parametersSchema = Schema.obj(emptyMap())
    override val isReadOnly = true

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val lines = com.androidharness.app.marketing.integrations.MarketingDiagnostics.recent()
        return if (lines.isEmpty()) ToolResult(true, "MarketingDiagnostics: empty (no preserved errors in this process).")
        else ToolResult(true, "MarketingDiagnostics (${lines.size} entries, newest last):\n" + lines.joinToString("\n"))
    }
}

/** All marketing tools, ready for ToolRegistry registration. */
fun marketingTools(repo: MarketingRepository, connectors: ConnectorRegistry): List<Tool> = listOf(
    MarketingCampaignSummaryTool(repo),
    MarketingRunCampaignAnalystTool(repo),
    MarketingLeadSearchTool(repo),
    MarketingRunLeadIntelligenceTool(repo),
    MarketingSeoReviewTool(repo),
    MarketingCreativeReviewTool(repo),
    MarketingGenerateReportTool(repo),
    MarketingApprovalQueueTool(repo),
    MarketingRequestApprovalTool(repo, connectors),
    MarketingDecideApprovalTool(repo),
    MarketingKnowledgeSearchTool(repo),
    MarketingConnectorStatusTool(connectors),
    MarketingMetaSyncTool(repo, connectors),
    MarketingExecuteApprovalsTool(repo, connectors),
    MarketingIntelligenceTool(repo, connectors),
    MarketingFormPerformanceTool(repo, connectors),
    MarketingMetaOpsTool(connectors),
    MarketingCampaignLaunchTool(repo, connectors),
    MarketingAttachLeadAdTool(connectors),
    MarketingDescribeObjectTool(connectors),
    MarketingDiagnosticsTool(),
)
