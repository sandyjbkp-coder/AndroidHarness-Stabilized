package com.androidharness.app.marketing.intelligence

import android.content.Context
import com.androidharness.app.marketing.database.MarketingCampaign
import com.androidharness.app.marketing.database.MarketingLead
import com.androidharness.app.marketing.database.MarketingMetric
import com.androidharness.app.marketing.database.MarketingRepository
import com.androidharness.app.workspace.WorkspaceFs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Phase 4 — Reporting Engine.
 */
class ReportingEngine(
    private val repo: MarketingRepository,
    private val workspace: WorkspaceFs,
    private val context: Context? = null,
) {
    private val SNAPSHOT_TIMEOUT_MS = 8_000L

    enum class ReportType { CAMPAIGN, LEAD, PERFORMANCE, SUMMARY }

    data class GeneratedReport(
        val reportId: String,
        val title: String,
        val type: ReportType,
        val markdown: String,
        val json: String,
        val workspacePath: String,
        val roomRowId: Long,
        val generatedAt: Long = System.currentTimeMillis(),
    )

    suspend fun campaignReport(campaignId: String): GeneratedReport {
        val campaign = withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) { repo.campaign(campaignId) }
            ?: throw IllegalArgumentException("Campaign not found: $campaignId")
        val metrics = withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) {
            repo.dailyMetrics(campaignId, includeDemo = false)
        } ?: emptyList()
        return buildReport(
            reportId = "rpt_cmp_$campaignId",
            title = "Campaign Report — ${campaign.name}",
            type = ReportType.CAMPAIGN,
            campaign = campaign,
            metrics = metrics,
        )
    }

    suspend fun leadReport(includeDemo: Boolean = false): GeneratedReport {
        val leads = withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) {
            repo.searchLeads("") ?: emptyList()
        } ?: emptyList()
        return buildReport(
            reportId = "rpt_leads_${System.currentTimeMillis()}",
            title = "Lead Report — ${if (includeDemo) "Demo + Real" else "Real Data Only"}",
            type = ReportType.LEAD,
            leads = leads,
        )
    }

    suspend fun performanceReport(includeDemo: Boolean = false): GeneratedReport {
        val campaigns = withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) {
            repo.campaigns(includeDemo).first() ?: emptyList()
        } ?: emptyList()
        val leads = withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) {
            repo.searchLeads("") ?: emptyList()
        } ?: emptyList()
        val allMetrics = campaigns.flatMap { c ->
            withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) { repo.dailyMetrics(c.id, includeDemo) } ?: emptyList()
        }
        return buildReport(
            reportId = "rpt_perf_${System.currentTimeMillis()}",
            title = "Performance Report — ${if (includeDemo) "Demo + Real" else "Real Data Only"}",
            type = ReportType.PERFORMANCE,
            campaigns = campaigns,
            leads = leads,
            metrics = allMetrics,
        )
    }

    suspend fun summaryReport(includeDemo: Boolean = false): GeneratedReport {
        val campaigns = withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) {
            repo.campaigns(includeDemo).first() ?: emptyList()
        } ?: emptyList()
        val leads = withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) {
            repo.searchLeads("") ?: emptyList()
        } ?: emptyList()
        return buildReport(
            reportId = "rpt_summary_${System.currentTimeMillis()}",
            title = "Marketing Executive Summary",
            type = ReportType.SUMMARY,
            campaigns = campaigns,
            leads = leads,
        )
    }

    private suspend fun buildReport(
        reportId: String,
        title: String,
        type: ReportType,
        campaign: MarketingCampaign? = null,
        campaigns: List<MarketingCampaign> = emptyList(),
        metrics: List<MarketingMetric> = emptyList(),
        leads: List<MarketingLead> = emptyList(),
    ): GeneratedReport {
        val allCampaigns = campaigns + (if (campaign != null) listOf(campaign) else emptyList())

        val json = buildJsonObject {
            put("reportId", reportId)
            put("title", title)
            put("type", type.name)
            put("generatedAt", System.currentTimeMillis())
            put("dataSource", "Room (real)")
            putJsonObject("summary") {
                put("campaignCount", allCampaigns.size)
                put("leadCount", leads.size)
                put("metricRows", metrics.size)
                put("totalSpend", metrics.sumOf { it.spend ?: 0.0 })
                put("totalConversions", metrics.sumOf { it.conversions ?: 0L })
                put("totalLeads", metrics.sumOf { it.leads ?: 0L })
            }
            if (campaign != null) {
                putJsonObject("campaign") {
                    put("id", campaign.id)
                    put("name", campaign.name)
                    put("status", campaign.status)
                    put("objective", campaign.objective)
                    put("dailyBudget", campaign.dailyBudget)
                    put("currency", campaign.currency)
                }
            }
            putJsonArray("campaigns") {
                allCampaigns.forEach { c ->
                    add(buildJsonObject {
                        put("id", c.id)
                        put("name", c.name)
                        put("status", c.status)
                        put("objective", c.objective)
                        put("dailyBudget", c.dailyBudget)
                        put("currency", c.currency)
                        put("isDemo", c.isDemo)
                    })
                }
            }
            putJsonArray("leads") {
                leads.forEach { l ->
                    add(buildJsonObject {
                        put("name", l.name)
                        put("phone", l.phone)
                        put("email", l.email)
                        put("source", l.source)
                        put("status", l.status)
                        put("campaignId", l.campaignId ?: "")
                        put("createdAt", l.createdAt)
                        put("isDemo", l.isDemo)
                    })
                }
            }
            putJsonArray("metrics") {
                metrics.take(200).forEach { m ->
                    add(buildJsonObject {
                        put("campaignId", m.campaignId)
                        put("date", m.date)
                        put("impressions", m.impressions)
                        put("clicks", m.clicks)
                        put("spend", m.spend)
                        put("conversions", m.conversions)
                        put("leads", m.leads)
                        put("isDemo", m.isDemo)
                    })
                }
            }
        }.toString()

        val md = buildMarkdown(
            title = title,
            type = type,
            campaign = campaign,
            campaigns = campaigns,
            metrics = metrics,
            leads = leads,
        )

        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(System.currentTimeMillis())
        val baseName = "report_${type.name.lowercase()}_$ts"
        val jsonPath = "marketing/reports/$baseName.json"
        val mdPath = "marketing/reports/$baseName.md"

        workspace.resolve(jsonPath).writeText(json)
        workspace.resolve(mdPath).writeText(md)

        val roomRowId = repo.addReport(
            kind = type.name.lowercase(),
            title = title,
            bodyMarkdown = md,
            includeDemo = false,
            isDemo = false,
        )

        return GeneratedReport(
            reportId = reportId,
            title = title,
            type = type,
            markdown = md,
            json = json,
            workspacePath = mdPath,
            roomRowId = roomRowId,
        )
    }

    private fun buildMarkdown(
        title: String,
        type: ReportType,
        campaign: MarketingCampaign?,
        campaigns: List<MarketingCampaign>,
        metrics: List<MarketingMetric>,
        leads: List<MarketingLead>,
    ): String = buildString {
        appendLine("# $title")
        appendLine()
        appendLine("Generated: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(System.currentTimeMillis())}")
        appendLine("Data source: AndroidHarness Room (real business data — no simulations)")
        appendLine()
        appendLine("## Summary")
        appendLine("- Campaigns: ${(campaigns + (if (campaign != null) listOf(campaign) else emptyList())).size}")
        appendLine("- Leads: ${leads.size}")
        appendLine("- Metric rows: ${metrics.size}")
        appendLine("- Total spend: ${metrics.sumOf { it.spend ?: 0.0 }}")
        appendLine("- Total conversions: ${metrics.sumOf { it.conversions ?: 0L }}")
        appendLine("- Total leads (from metrics): ${metrics.sumOf { it.leads ?: 0L }}")
        appendLine()

        if (campaign != null) {
            appendLine("## Campaign: ${campaign.name}")
            appendLine("- ID: ${campaign.id}")
            appendLine("- Status: ${campaign.status}")
            appendLine("- Objective: ${campaign.objective}")
            appendLine("- Daily budget: ${campaign.dailyBudget} ${campaign.currency}")
            appendLine()
        }

        if (campaigns.isNotEmpty()) {
            appendLine("## Campaigns")
            appendLine("| ID | Name | Status | Objective | Budget | Currency | Demo |")
            appendLine("|---|---|---|---|---|---|---|")
            campaigns.forEach { c ->
                appendLine("| ${c.id} | ${c.name} | ${c.status} | ${c.objective} | ${c.dailyBudget} | ${c.currency} | ${c.isDemo} |")
            }
            appendLine()
        }

        if (leads.isNotEmpty()) {
            appendLine("## Leads")
            appendLine("| Name | Phone | Email | Source | Status | Campaign | Demo |")
            appendLine("|---|---|---|---|---|---|---|")
            leads.forEach { l ->
                appendLine("| ${l.name} | ${l.phone} | ${l.email} | ${l.source} | ${l.status} | ${l.campaignId ?: "-"} | ${l.isDemo} |")
            }
            appendLine()
        }

        if (metrics.isNotEmpty()) {
            appendLine("## Recent Metrics")
            appendLine("| Campaign | Date | Impressions | Clicks | Spend | Conversions | Leads | Demo |")
            appendLine("|---|---|---|---|---|---|---|---|")
            metrics.take(50).forEach { m ->
                appendLine("| ${m.campaignId} | ${m.date} | ${m.impressions} | ${m.clicks} | ${m.spend} | ${m.conversions} | ${m.leads} | ${m.isDemo} |")
            }
        }
    }
}
