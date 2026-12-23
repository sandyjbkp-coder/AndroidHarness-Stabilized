package com.androidharness.app.marketing.database

import kotlinx.coroutines.flow.Flow
import java.util.UUID

/**
 * Repository layer over [MarketingDao]. All demo/real separation happens
 * here: callers pass `includeDemo` explicitly; real-data queries default to
 * excluding demo rows so sample data can never pollute business numbers.
 */
class MarketingRepository(private val dao: MarketingDao) {

    // ---- campaigns ----
    fun campaigns(includeDemo: Boolean = false): Flow<List<MarketingCampaign>> =
        dao.campaignsFlow(includeDemo)

    suspend fun campaign(id: String): MarketingCampaign? = dao.campaign(id)
    suspend fun upsertCampaign(c: MarketingCampaign) = dao.upsertCampaign(c)
    suspend fun upsertCampaigns(c: List<MarketingCampaign>) = dao.upsertCampaigns(c)
    suspend fun deleteCampaign(id: String) = dao.deleteCampaign(id)
    suspend fun setCampaignStatus(id: String, status: String) =
        dao.setCampaignStatus(id, status, System.currentTimeMillis())

    suspend fun newCampaign(
        name: String,
        objective: String = "",
        dailyBudget: Double = 0.0,
        currency: String = "INR",
        source: String = "local",
        isDemo: Boolean = false,
        adAccountId: String = "",
    ): MarketingCampaign {
        val now = System.currentTimeMillis()
        val c = MarketingCampaign(
            id = "cmp_" + UUID.randomUUID().toString().take(12),
            adAccountId = adAccountId,
            name = name,
            objective = objective,
            dailyBudget = dailyBudget,
            currency = currency,
            source = source,
            isDemo = isDemo,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsertCampaign(c)
        return c
    }

    // ---- metrics ----
    fun recentMetrics(includeDemo: Boolean = false, limit: Int = 200): Flow<List<MarketingMetric>> =
        dao.recentMetricsFlow(includeDemo, limit)

    suspend fun metricsFor(campaignId: String, limit: Int = 90): List<MarketingMetric> =
        dao.metricsFor(campaignId, limit)

    suspend fun upsertMetric(m: MarketingMetric) = dao.upsertMetric(m)
    suspend fun deleteWindowMetric(campaignId: String, date: String) = dao.deleteWindowMetric(campaignId, date)
    suspend fun metricsCountForAccount(accountId: String): Int = dao.metricsCountForAccount(accountId)
    suspend fun dailyMetricsCountForAccount(accountId: String): Int = dao.dailyMetricsCountForAccount(accountId)
    suspend fun upsertMetrics(m: List<MarketingMetric>) = dao.upsertMetrics(m)

    /** Rolling-window rows only (date != dateStop) — source for window totals. */
    suspend fun windowMetrics(campaignId: String, includeDemo: Boolean = false): List<MarketingMetric> =
        dao.windowMetricsFor(campaignId)
            .filter { includeDemo || !it.isDemo }

    /** Daily rows only (date == dateStop), oldest first — for trend charts. */
    suspend fun dailyMetrics(campaignId: String, includeDemo: Boolean = false): List<MarketingMetric> =
        dao.dailyMetricsFor(campaignId)
            .filter { includeDemo || !it.isDemo }
            .sortedBy { it.date }

    suspend fun totals(campaignId: String, includeDemo: Boolean): Totals {
        // Phase 9.1 Fix 1: window-level totals use rolling-window rows ONLY
        // (date != dateStop), queried directly — never a capped mixed list,
        // so daily history (date == dateStop) can never be summed in and
        // window rows (oldest dates) can never be pushed out by LIMIT.
        // Fallback only when NO window row exists: the latest daily rows
        // sharing the max dateStop (a single day's aggregate), never history.
        val windowRows = dao.windowMetricsFor(campaignId)
        val rows = if (windowRows.isNotEmpty()) {
            if (includeDemo) windowRows else windowRows.filter { !it.isDemo }
        } else {
            val daily = dao.dailyMetricsFor(campaignId)
            val latestStop = daily.maxOfOrNull { it.dateStop }
            val latest = if (latestStop == null) emptyList() else daily.filter { it.dateStop == latestStop }
            if (includeDemo) latest else latest.filter { !it.isDemo }
        }
        return Totals(
            impressions = rows.sumOf { it.impressions ?: 0 },
            clicks = rows.sumOf { it.clicks ?: 0 },
            spend = rows.sumOf { it.spend ?: 0.0 },
            conversions = rows.sumOf { it.conversions ?: 0 },
            revenue = rows.sumOf { it.revenue ?: 0.0 },
            leads = rows.sumOf { it.leads ?: 0 },
            reach = rows.mapNotNull { it.reach }.takeIf { it.isNotEmpty() }?.sum(),
            hasData = rows.isNotEmpty(),
        )
    }

    data class Totals(
        val impressions: Long, val clicks: Long, val spend: Double,
        val conversions: Long, val revenue: Double, val leads: Long,
        /** Null = Meta did not report reach for any row (never faked as 0). */
        val reach: Long? = null,
        /** False when no metric rows exist at all (empty state, not zeros). */
        val hasData: Boolean = true,
    ) {
        val ctr: Double get() = if (impressions > 0) clicks.toDouble() / impressions else 0.0
        val cpl: Double? get() = if (conversions > 0) spend / conversions else null
        val cplead: Double? get() = if (leads > 0) spend / leads else null
    }

    // ---- leads ----
    fun leads(includeDemo: Boolean = false, limit: Int = 500): Flow<List<MarketingLead>> =
        dao.leadsFlow(includeDemo, limit)

    suspend fun lead(rowId: Long): MarketingLead? = dao.lead(rowId)
    suspend fun leadByExternal(externalId: String): MarketingLead? = dao.leadByExternal(externalId)
    suspend fun setLeadAttribution(externalId: String, campaignId: String?, notes: String) = dao.setLeadAttribution(externalId, campaignId, notes)
    suspend fun leadsForCampaign(campaignId: String): List<MarketingLead> = dao.leadsForCampaign(campaignId)
    suspend fun searchLeads(q: String, includeDemo: Boolean = false): List<MarketingLead> =
        dao.searchLeads(q.trim(), includeDemo)

    suspend fun addLead(
        name: String, phone: String = "", email: String = "",
        source: String = "manual", campaignId: String? = null,
        city: String = "", notes: String = "", isDemo: Boolean = false,
        externalId: String? = null, status: String = "new",
    ): Long {
        val now = System.currentTimeMillis()
        return dao.insertLead(
            MarketingLead(
                externalId = externalId, campaignId = campaignId,
                name = name.trim(), phone = phone.trim(), email = email.trim(),
                source = source, status = status, city = city.trim(),
                notes = notes.trim(), isDemo = isDemo,
                createdAt = now, updatedAt = now,
            )
        )
    }

    suspend fun setLeadStatus(rowId: Long, status: String) =
        dao.setLeadStatus(rowId, status, System.currentTimeMillis())

    suspend fun setLeadQuality(rowId: Long, score: Int) =
        dao.setLeadQuality(rowId, score.coerceIn(0, 100), System.currentTimeMillis())

    suspend fun deleteLead(rowId: Long) = dao.deleteLead(rowId)

    // ---- recommendations / reports ----
    fun recommendations(includeDemo: Boolean = false): Flow<List<MarketingRecommendation>> =
        dao.recommendationsFlow(includeDemo)

    suspend fun addRecommendation(r: MarketingRecommendation): Long = dao.insertRecommendation(r)

    fun reports(includeDemo: Boolean = false): Flow<List<MarketingReport>> = dao.reportsFlow(includeDemo)
    suspend fun report(rowId: Long): MarketingReport? = dao.report(rowId)

    suspend fun addReport(kind: String, title: String, body: String, includeDemo: Boolean = false, isDemo: Boolean = false): Long =
        dao.insertReport(
            MarketingReport(
                kind = kind, title = title, bodyMarkdown = body,
                includeDemo = includeDemo, createdAt = System.currentTimeMillis(), isDemo = isDemo,
            )
        )

    suspend fun deleteReport(rowId: Long) = dao.deleteReport(rowId)

    // ---- approvals ----
    fun approvals(): Flow<List<MarketingApproval>> = dao.approvalsFlow()
    suspend fun pendingApprovals(): List<MarketingApproval> = dao.approvalsByStatus("PENDING")
    suspend fun approvedApprovals(): List<MarketingApproval> = dao.approvalsByStatus("APPROVED")
    suspend fun campaignByExternal(externalId: String): MarketingCampaign? = dao.campaignByExternal(externalId)
    suspend fun upsertCampaignByExternal(c: MarketingCampaign) = dao.upsertCampaign(c)
    suspend fun approval(rowId: Long): MarketingApproval? = dao.approval(rowId)

    suspend fun requestApproval(
        actionType: String, targetType: String, targetId: String,
        payloadJson: String, reason: String = "", requestedBy: String = "agent",
        boundAccountId: String? = null,
    ): Long = dao.insertApproval(
        MarketingApproval(
            actionType = actionType, targetType = targetType, targetId = targetId,
            payloadJson = payloadJson, reason = reason, requestedBy = requestedBy,
            boundAccountId = boundAccountId?.let {
                com.androidharness.app.marketing.integrations.AdAccountContext.normalize(it)
            },
            createdAt = System.currentTimeMillis(),
        )
    )

    suspend fun decideApproval(rowId: Long, approve: Boolean) =
        dao.decideApproval(rowId, if (approve) "APPROVED" else "REJECTED", System.currentTimeMillis())

    suspend fun markApprovalExecuted(rowId: Long, success: Boolean, note: String) =
        dao.markApprovalExecuted(
            rowId, if (success) "EXECUTED" else "FAILED",
            System.currentTimeMillis(), note,
        )

    // ---- sync queue (offline-first outbox) ----
    fun syncQueue(limit: Int = 100): Flow<List<MarketingSyncQueueItem>> = dao.syncQueueFlow(limit)

    suspend fun enqueueSync(
        connector: String, entityType: String, entityId: String,
        operation: String, payloadJson: String,
    ): Long {
        val now = System.currentTimeMillis()
        return dao.insertSync(
            MarketingSyncQueueItem(
                connector = connector, entityType = entityType, entityId = entityId,
                operation = operation, payloadJson = payloadJson, createdAt = now, updatedAt = now,
            )
        )
    }

    suspend fun pendingSync(limit: Int = 50): List<MarketingSyncQueueItem> = dao.pendingSync(limit)

    suspend fun markSync(rowId: Long, status: String, error: String = "") =
        dao.markSync(rowId, status, error, System.currentTimeMillis())

    // ---- knowledge base ----
    fun kbDocs(): Flow<List<MarketingKbDoc>> = dao.kbFlow()

    suspend fun addKbDoc(title: String, topic: String, body: String, isDemo: Boolean = false): Long =
        dao.insertKbDoc(
            MarketingKbDoc(
                title = title, topic = topic, body = body, isDemo = isDemo,
                createdAt = System.currentTimeMillis(),
            )
        )

    suspend fun deleteKbDoc(rowId: Long) = dao.deleteKbDoc(rowId)
    suspend fun kbCount(): Int = dao.kbCount()

    /**
     * Keyword-scored KB search (offline, deterministic). Tokens are matched
     * case-insensitively; title hits weigh 3x, topic 2x, body 1x.
     */
    suspend fun searchKb(query: String, limit: Int = 10): List<MarketingKbDoc> {
        val tokens = query.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 2 }
        if (tokens.isEmpty()) return emptyList()
        val all = dao.allKbDocs()
        return all.map { doc ->
            val score = tokens.sumOf { t ->
                var s = 0
                if (doc.title.lowercase().contains(t)) s += 3
                if (doc.topic.lowercase().contains(t)) s += 2
                if (doc.body.lowercase().contains(t)) s += 1
                s
            }
            doc to score
        }.filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    suspend fun recordMarketingDiagnostics(d: MarketingDiagnosticsEntity): Long =
        dao.insertMarketingDiagnostics(d)

    suspend fun insertFailurePattern(pattern: FailurePattern): Long =
        dao.insertFailurePattern(pattern)

    suspend fun updateFailurePattern(rowId: Long, count: Int, lastSeen: Long): Int =
        dao.updateFailurePattern(rowId, count, lastSeen)

    suspend fun getFailurePatternByErrorCode(errorCode: String, toolName: String): FailurePattern? =
        dao.getFailurePatternByErrorCode(errorCode, toolName)

    suspend fun getFailurePatternByFingerprint(fingerprint: String): FailurePattern? =
        dao.getFailurePatternByFingerprint(fingerprint)

    suspend fun insertToolCallRecord(record: ToolCallRecord): Long = dao.insertToolCallRecord(record)
    suspend fun insertToolExecutionStat(stat: ToolExecutionStat): Long = dao.insertToolExecutionStat(stat)

    // ---- agent runs (Phase 10.2) ----
    suspend fun startAgentRun(query: String, selectedAgent: String): Long =
        dao.insertAgentRun(MarketingAgentRun(userQuery = query, selectedAgent = selectedAgent))

    suspend fun completeAgentRun(
        runId: Long,
        status: String,
        toolCallsJson: String,
        finalResponse: String,
        recommendationsJson: String,
        errorDetails: String? = null,
    ) {
        val existing = dao.agentRun(runId) ?: return
        dao.updateAgentRun(
            existing.copy(
                status = status,
                completedAt = System.currentTimeMillis(),
                toolCallsJson = toolCallsJson,
                finalResponse = finalResponse,
                recommendationsJson = recommendationsJson,
                errorDetails = errorDetails,
            )
        )
    }

    fun agentRuns(limit: Int = 50): Flow<List<MarketingAgentRun>> = dao.agentRunsFlow(limit)

    // ---- agent execution history (Phase 2) ----
    fun agentExecutions(): Flow<List<AgentExecution>> =
        dao.getAgentExecutionsFlow()

    suspend fun insertAgentExecution(record: AgentExecution): Long = dao.insertAgentExecution(record)
    suspend fun getAgentExecution(rowId: Long): AgentExecution? = dao.getAgentExecution(rowId)
}
