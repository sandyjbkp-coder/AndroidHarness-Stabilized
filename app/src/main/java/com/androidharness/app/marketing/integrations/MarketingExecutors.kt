package com.androidharness.app.marketing.integrations

import com.androidharness.app.marketing.core.Lead
import com.androidharness.app.marketing.database.MarketingRepository
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Approval execution + Meta sync (capability unlock).
 *
 * Before this file, APPROVED approvals had no executor: budget writes threw
 * "disabled in Phase 1", and Meta read APIs (listAdAccounts/listCampaigns/
 * fetchInsights) had no caller that persisted results. This file wires both:
 *
 * - [MarketingApprovalExecutor] drains APPROVED rows: SET_BUDGET / SET_STATUS
 *   go to Meta (guarded, approval-checked inside the connector), PUSH_LEAD
 *   goes to the CRM. Failures are recorded FAILED with the reason — never
 *   silently dropped. PENDING rows are never executed.
 * - [MetaSyncService] pulls live ad accounts/campaigns/insights into Room
 *   (externalId = Meta id, isDemo=false) so agents/tools/dashboards operate
 *   on real data. Without a token it reports NOT_CONNECTED honestly.
 */

private val execJson = Json { ignoreUnknownKeys = true }

class MarketingApprovalExecutor(
    private val repo: MarketingRepository,
    private val registry: ConnectorRegistry,
) {
    data class ExecResult(val approvalId: Long, val ok: Boolean, val message: String)

    /** Execute all APPROVED rows. Returns one result per row attempted. */
    suspend fun executeApproved(): List<ExecResult> {
        val out = mutableListOf<ExecResult>()
        for (a in repo.approvedApprovals()) {
            val result = runCatching { executeOne(a.rowId, a.actionType, a.targetId, a.payloadJson) }
            out += result.fold(
                onSuccess = { ExecResult(a.rowId, true, it) },
                onFailure = { e ->
                    repo.markApprovalExecuted(a.rowId, false, e.message ?: e.javaClass.simpleName)
                    ExecResult(a.rowId, false, e.message ?: e.javaClass.simpleName)
                },
            )
        }
        return out
    }

    private suspend fun executeOne(approvalId: Long, actionType: String, targetId: String, payloadJson: String): String {
        val payload = runCatching { execJson.parseToJsonElement(payloadJson).jsonObject }.getOrNull()
        return when (actionType) {
            "SET_BUDGET" -> {
                val amount = payload?.get("dailyBudget")?.jsonPrimitive?.content?.toDoubleOrNull()
                    ?: throw IllegalArgumentException("SET_BUDGET payload missing dailyBudget")
                registry.meta.setCampaignBudgetGuarded(repo, approvalId, targetId, amount)
            }
            "SET_STATUS" -> {
                val paused = payload?.get("paused")?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: true
                registry.meta.setCampaignStatusGuarded(repo, approvalId, targetId, paused)
            }
            "PUSH_LEAD" -> {
                val lead = repo.lead(targetId.toLongOrNull() ?: -1)
                    ?: throw IllegalArgumentException("PUSH_LEAD target lead $targetId not found")
                val extId = registry.crm.createLead(
                    Lead(externalId = null, name = lead.name, phone = lead.phone, email = lead.email,
                        source = lead.source, status = lead.status, notes = lead.notes)
                )
                repo.markApprovalExecuted(approvalId, true, "CRM lead created externalId=$extId")
                "CRM lead pushed (externalId=$extId)"
            }
            else -> throw IllegalArgumentException("Unsupported approval actionType: $actionType")
        }
    }
}

class MetaSyncService(
    private val repo: MarketingRepository,
    private val meta: MetaAdsConnector,
) {
    data class SyncReport(val adAccounts: Int, val campaigns: Int, val insights: Int, val message: String)

    /** Pull ad accounts → campaigns → insights (last 30d) into Room. */
    suspend fun syncAll(): SyncReport {
        val diag = meta.diagnose()
        if (diag.state != ConnectorState.CONNECTED) {
            return SyncReport(0, 0, 0, "Meta not connected: ${diag.detail}")
        }
        val accounts = meta.listAdAccounts()
        var campaigns = 0
        var insights = 0
        val until = java.time.LocalDate.now().toString()
        val since = java.time.LocalDate.now().minusDays(30).toString()
        for (account in accounts) {
            for (cid in meta.listCampaigns(account)) {
                repo.upsertCampaignByExternal(
                    com.androidharness.app.marketing.database.MarketingCampaign(
                        id = "meta-$cid", name = cid, adAccountId = account,
                        externalId = cid, isDemo = false,
                        createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(),
                    )
                )
                campaigns++
            }
            val rows = meta.fetchInsights(account, since, until)
            for (ins in rows) {
                repo.upsertMetric(
                    com.androidharness.app.marketing.database.MarketingMetric(
                        campaignId = "meta-${ins.campaignId}", date = until,
                        impressions = ins.impressions, clicks = ins.clicks,
                        spend = ins.spend, conversions = ins.conversions, revenue = ins.revenue,
                    )
                )
                insights++
            }
        }
        return SyncReport(accounts.size, campaigns, insights,
            "Synced ${accounts.size} ad accounts, $campaigns campaigns, $insights insight rows (30d)")
    }
}
