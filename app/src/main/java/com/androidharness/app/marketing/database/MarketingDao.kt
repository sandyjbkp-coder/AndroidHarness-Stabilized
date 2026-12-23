package com.androidharness.app.marketing.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface MarketingDao {

    // ---- campaigns ----
    @Query("SELECT * FROM marketing_campaigns WHERE isDemo = :includeDemo OR :includeDemo = 1 ORDER BY updatedAt DESC")
    fun campaignsFlow(includeDemo: Boolean): Flow<List<MarketingCampaign>>

    @Query("SELECT * FROM marketing_campaigns ORDER BY updatedAt DESC")
    fun allCampaignsFlow(): Flow<List<MarketingCampaign>>

    @Query("SELECT * FROM marketing_campaigns WHERE id = :id")
    suspend fun campaign(id: String): MarketingCampaign?

    @Query("SELECT * FROM marketing_campaigns WHERE externalId = :externalId LIMIT 1")
    suspend fun campaignByExternal(externalId: String): MarketingCampaign?

    @Upsert
    suspend fun upsertCampaign(c: MarketingCampaign)

    @Upsert
    suspend fun upsertCampaigns(c: List<MarketingCampaign>)

    @Query("DELETE FROM marketing_campaigns WHERE id = :id")
    suspend fun deleteCampaign(id: String)

    @Query("UPDATE marketing_campaigns SET status = :status, updatedAt = :at WHERE id = :id")
    suspend fun setCampaignStatus(id: String, status: String, at: Long)

    @Query("SELECT COUNT(*) FROM marketing_campaigns WHERE isDemo = 0")
    suspend fun realCampaignCount(): Int

    @Query("SELECT COUNT(*) FROM marketing_campaigns WHERE isDemo = 1")
    suspend fun demoCampaignCount(): Int

    // ---- metrics ----
    @Query("SELECT * FROM marketing_metrics WHERE campaignId = :campaignId ORDER BY date DESC LIMIT :limit")
    suspend fun metricsFor(campaignId: String, limit: Int = 90): List<MarketingMetric>

    @Query("SELECT * FROM marketing_metrics WHERE campaignId = :campaignId AND date >= :since ORDER BY date ASC")
    suspend fun metricsSince(campaignId: String, since: String): List<MarketingMetric>

    /** Rolling-window rows only (date != dateStop) — the ONLY source for window totals (Phase 9.1). */
    @Query("SELECT * FROM marketing_metrics WHERE campaignId = :campaignId AND date != dateStop")
    suspend fun windowMetricsFor(campaignId: String): List<MarketingMetric>

    /** Daily history rows only (date == dateStop) — trends/reports, never window totals. */
    @Query("SELECT * FROM marketing_metrics WHERE campaignId = :campaignId AND date = dateStop ORDER BY date ASC")
    suspend fun dailyMetricsFor(campaignId: String): List<MarketingMetric>

    @Query("""
        SELECT * FROM marketing_metrics
        WHERE isDemo = :includeDemo OR :includeDemo = 1
        ORDER BY date DESC LIMIT :limit
    """)
    fun recentMetricsFlow(includeDemo: Boolean, limit: Int = 200): Flow<List<MarketingMetric>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMetric(m: MarketingMetric)

    @Query("SELECT COUNT(*) FROM marketing_metrics WHERE adAccountId = :accountId")
    suspend fun metricsCountForAccount(accountId: String): Int

    @Query("SELECT COUNT(*) FROM marketing_metrics WHERE adAccountId = :accountId AND date = dateStop")
    suspend fun dailyMetricsCountForAccount(accountId: String): Int

    @Query("DELETE FROM marketing_metrics WHERE campaignId = :campaignId AND date = :date AND dateStop != :date")
    suspend fun deleteWindowMetric(campaignId: String, date: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMetrics(m: List<MarketingMetric>)

    @Query("DELETE FROM marketing_metrics WHERE campaignId = :campaignId AND date = :date")
    suspend fun deleteMetric(campaignId: String, date: String)

    // ---- leads ----
    @Query("SELECT * FROM marketing_leads WHERE isDemo = :includeDemo OR :includeDemo = 1 ORDER BY createdAt DESC LIMIT :limit")
    fun leadsFlow(includeDemo: Boolean, limit: Int = 500): Flow<List<MarketingLead>>

    @Query("SELECT * FROM marketing_leads WHERE rowId = :rowId")
    suspend fun lead(rowId: Long): MarketingLead?

    @Query("SELECT * FROM marketing_leads WHERE externalId = :externalId LIMIT 1")
    suspend fun leadByExternal(externalId: String): MarketingLead?

    @Query("UPDATE marketing_leads SET campaignId = :campaignId, notes = :notes WHERE externalId = :externalId")
    suspend fun setLeadAttribution(externalId: String, campaignId: String?, notes: String)

    @Query("SELECT * FROM marketing_leads WHERE campaignId = :campaignId ORDER BY createdAt DESC")
    suspend fun leadsForCampaign(campaignId: String): List<MarketingLead>

    @Query("""
        SELECT * FROM marketing_leads
        WHERE (name LIKE '%' || :q || '%' OR phone LIKE '%' || :q || '%' OR email LIKE '%' || :q || '%')
          AND (isDemo = :includeDemo OR :includeDemo = 1)
        ORDER BY createdAt DESC LIMIT :limit
    """)
    suspend fun searchLeads(q: String, includeDemo: Boolean, limit: Int = 100): List<MarketingLead>

    @Insert
    suspend fun insertLead(l: MarketingLead): Long

    @Update
    suspend fun updateLead(l: MarketingLead)

    @Query("UPDATE marketing_leads SET status = :status, updatedAt = :at WHERE rowId = :rowId")
    suspend fun setLeadStatus(rowId: Long, status: String, at: Long)

    @Query("UPDATE marketing_leads SET qualityScore = :score, updatedAt = :at WHERE rowId = :rowId")
    suspend fun setLeadQuality(rowId: Long, score: Int, at: Long)

    @Query("DELETE FROM marketing_leads WHERE rowId = :rowId")
    suspend fun deleteLead(rowId: Long)

    @Query("SELECT COUNT(*) FROM marketing_leads WHERE isDemo = 0")
    suspend fun realLeadCount(): Int

    // ---- recommendations ----
    @Query("SELECT * FROM marketing_recommendations WHERE isDemo = :includeDemo OR :includeDemo = 1 ORDER BY createdAt DESC LIMIT :limit")
    fun recommendationsFlow(includeDemo: Boolean, limit: Int = 100): Flow<List<MarketingRecommendation>>

    @Insert
    suspend fun insertRecommendation(r: MarketingRecommendation): Long

    @Query("DELETE FROM marketing_recommendations WHERE rowId = :rowId")
    suspend fun deleteRecommendation(rowId: Long)

    // ---- reports ----
    @Query("SELECT * FROM marketing_reports WHERE isDemo = :includeDemo OR :includeDemo = 1 ORDER BY createdAt DESC LIMIT :limit")
    fun reportsFlow(includeDemo: Boolean, limit: Int = 50): Flow<List<MarketingReport>>

    @Query("SELECT * FROM marketing_reports WHERE rowId = :rowId")
    suspend fun report(rowId: Long): MarketingReport?

    @Insert
    suspend fun insertReport(r: MarketingReport): Long

    @Query("DELETE FROM marketing_reports WHERE rowId = :rowId")
    suspend fun deleteReport(rowId: Long)

    // ---- approvals ----
    @Query("SELECT * FROM marketing_approvals ORDER BY createdAt DESC")
    fun approvalsFlow(): Flow<List<MarketingApproval>>

    @Query("SELECT * FROM marketing_approvals WHERE status = :status ORDER BY createdAt ASC")
    suspend fun approvalsByStatus(status: String): List<MarketingApproval>

    @Query("SELECT * FROM marketing_approvals WHERE rowId = :rowId")
    suspend fun approval(rowId: Long): MarketingApproval?

    @Insert
    suspend fun insertApproval(a: MarketingApproval): Long

    @Query("UPDATE marketing_approvals SET status = :status, decidedAt = :at WHERE rowId = :rowId")
    suspend fun decideApproval(rowId: Long, status: String, at: Long)

    @Query("UPDATE marketing_approvals SET status = :status, executedAt = :at, resultNote = :note WHERE rowId = :rowId")
    suspend fun markApprovalExecuted(rowId: Long, status: String, at: Long, note: String)

    // ---- sync queue ----
    @Query("SELECT * FROM marketing_sync_queue WHERE status = 'PENDING' ORDER BY createdAt ASC LIMIT :limit")
    suspend fun pendingSync(limit: Int = 50): List<MarketingSyncQueueItem>

    @Query("SELECT * FROM marketing_sync_queue ORDER BY createdAt DESC LIMIT :limit")
    fun syncQueueFlow(limit: Int = 100): Flow<List<MarketingSyncQueueItem>>

    @Insert
    suspend fun insertSync(item: MarketingSyncQueueItem): Long

    @Query("UPDATE marketing_sync_queue SET status = :status, attempts = attempts + 1, lastError = :error, updatedAt = :at WHERE rowId = :rowId")
    suspend fun markSync(rowId: Long, status: String, error: String, at: Long)

    // ---- knowledge base ----
    @Query("SELECT * FROM marketing_kb_docs ORDER BY createdAt DESC")
    fun kbFlow(): Flow<List<MarketingKbDoc>>

    @Insert
    suspend fun insertKbDoc(d: MarketingKbDoc): Long

    @Query("DELETE FROM marketing_kb_docs WHERE rowId = :rowId")
    suspend fun deleteKbDoc(rowId: Long)

    @Query("SELECT COUNT(*) FROM marketing_kb_docs")
    suspend fun kbCount(): Int

    @Query("SELECT * FROM marketing_kb_docs ORDER BY createdAt DESC")
    suspend fun allKbDocs(): List<MarketingKbDoc>

    // ---- tool call records ----
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertToolCallRecord(record: ToolCallRecord): Long

    @Query("SELECT * FROM tool_call_records WHERE rowId = :rowId")
    suspend fun getToolCallRecord(rowId: Long): ToolCallRecord?

    @Query("SELECT * FROM tool_call_records ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentToolCallRecords(limit: Int = 100): List<ToolCallRecord>

    // ---- diagnostics ----
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMarketingDiagnostics(d: MarketingDiagnosticsEntity): Long

    // ---- tool execution stats ----
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertToolExecutionStat(stat: ToolExecutionStat): Long

    @Query("SELECT * FROM tool_execution_stats WHERE toolName = :toolName AND date = :date")
    suspend fun getToolExecutionStat(toolName: String, date: String): ToolExecutionStat?

    @Query("SELECT * FROM tool_execution_stats WHERE toolName = :toolName ORDER BY date DESC LIMIT :limit")
    suspend fun getToolExecutionStats(toolName: String, limit: Int = 30): List<ToolExecutionStat>

    // ---- agent execution history (Phase 2) ----
    @Query("SELECT * FROM agent_executions ORDER BY startedAt DESC")
    fun getAgentExecutionsFlow(): Flow<List<AgentExecution>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAgentExecution(record: AgentExecution): Long

    @Query("SELECT * FROM agent_executions WHERE rowId = :rowId")
    suspend fun getAgentExecution(rowId: Long): AgentExecution?

    // ---- failure patterns ----
    @Query("SELECT COUNT(*) FROM failure_patterns WHERE toolName = :toolName AND resolved = 1")
    suspend fun countResolvedFailures(toolName: String): Int

    @Query("SELECT * FROM failure_patterns WHERE resolved = 0 AND toolName = :toolName ORDER BY lastSeen DESC")
    suspend fun getUnresolvedFailurePatterns(toolName: String): List<FailurePattern>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFailurePattern(pattern: FailurePattern): Long

    @Query("UPDATE failure_patterns SET count = :count, lastSeen = :lastSeen WHERE rowId = :rowId")
    suspend fun updateFailurePattern(rowId: Long, count: Int, lastSeen: Long): Int

    @Query("SELECT * FROM failure_patterns WHERE lastErrorCode = :errorCode AND toolName = :toolName ORDER BY lastSeen DESC LIMIT 1")
    suspend fun getFailurePatternByErrorCode(errorCode: String, toolName: String): FailurePattern?

    @Query("SELECT * FROM failure_patterns WHERE fingerprint = :fingerprint ORDER BY lastSeen DESC LIMIT 1")
    suspend fun getFailurePatternByFingerprint(fingerprint: String): FailurePattern?

    // ---- marketing agent runs ----
    @Insert
    suspend fun insertAgentRun(r: MarketingAgentRun): Long

    @Update
    suspend fun updateAgentRun(r: MarketingAgentRun)

    @Query("SELECT * FROM marketing_agent_runs ORDER BY startedAt DESC LIMIT :limit")
    fun agentRunsFlow(limit: Int = 50): Flow<List<MarketingAgentRun>>

    @Query("SELECT * FROM marketing_agent_runs WHERE runId = :runId")
    suspend fun agentRun(runId: Long): MarketingAgentRun?
}
