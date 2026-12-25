package com.androidharness.app.marketing

import com.androidharness.app.marketing.agents.MarketingAgentEngine
import com.androidharness.app.marketing.ai.UnconfiguredMarketingModelRouter
import com.androidharness.app.marketing.database.AgentExecution
import com.androidharness.app.marketing.database.MarketingCampaign
import com.androidharness.app.marketing.database.MarketingMetric
import com.androidharness.app.marketing.database.MarketingRepository
import com.androidharness.app.marketing.integrations.ConnectorRegistry
import com.androidharness.app.marketing.integrations.ConnectorState
import com.androidharness.app.marketing.integrations.MetaAdsConnector
import com.androidharness.app.marketing.tools.marketingTools
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Phase 3 (Meta Ads Intelligence) verification.
 *
 * Exercises: Meta connector diagnosis, Meta OAuth URL building,
 * MetaSyncService sync (not-connected honesty), agent Meta campaign ops routing,
 * MarketingMetaOpsTool registration/schema, and agent execution history
 * persistence. All Meta API calls go through stubbed connector/fake DAO so
 * no real credentials or network are required.
 *
 * Note: KeyStoreManager cannot be constructed with null context in JVM unit
 * tests (no Android Context). Meta connector tests that require token storage
 * are therefore limited to diagnosis (read-only getters) and URL building
 * (pure string construction), both of which do not touch prefs edit paths.
 */
class MarketingPhase3Test {

    private fun seededRepo(): Pair<FakeMarketingDaoPhase3, MarketingRepository> {
        val dao = FakeMarketingDaoPhase3()
        val repo = MarketingRepository(dao)
        // Seed one Meta campaign with metrics so agent Meta queries have data.
        dao.campaigns += MarketingCampaign(
            id = "meta-123", adAccountId = "act_1", name = "Test Campaign",
            status = "ACTIVE", dailyBudget = 5000.0, externalId = "123",
            isDemo = false, source = "meta",
            createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(),
        )
        dao.metrics += MarketingMetric(
            campaignId = "meta-123", date = "2026-12-10", dateStop = "2026-12-10",
            impressions = 20000, clicks = 100, spend = 5000.0, conversions = 2,
            leads = 3, reach = 15000, ctr = 0.005, cpc = 50.0, cpm = 250.0,
            costPerResult = 2500.0, frequency = 1.33, adAccountId = "act_1",
        )
        return Pair(dao, repo)
    }

    @Test
    fun metaConnectorDiagnosisHonest() {
        // KeyStoreManager with null context — diagnose() only reads token/appId
        // getters which return null without touching prefs edit paths.
        val connector = MetaAdsConnector(com.androidharness.app.data.KeyStoreManager(android.content.ContextWrapper(null)))
        val diag = connector.diagnose()
        assertEquals(ConnectorState.NOT_CONNECTED, diag.state)
        assertTrue(diag.detail.contains("No Meta access token stored", ignoreCase = true))
    }

    @Test
    fun metaOAuthUrlBuildsWithoutCrash() {
        val connector = MetaAdsConnector(com.androidharness.app.data.KeyStoreManager(android.content.ContextWrapper(null)))
        val url = connector.metaOAuthUrl(
            redirectUri = "androidharness://meta/oauth",
            appId = "123456789",
            scopes = listOf("ads_read", "ads_management"),
        )
        assertNotNull(url)
        assertTrue(url.contains("facebook.com/v21.0/dialog/oauth"))
        assertTrue(url.contains("client_id=123456789"))
        assertTrue(url.contains("redirect_uri=androidharness://meta/oauth"))
    }

    @Test
    fun agentRoutesMetaCampaignOps() = runTest {
        val (_, repo) = seededRepo()
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        val result = engine.runAgent(
            MarketingAgentEngine.AgentWorkflowRequest("Create a Meta campaign for lead gen")
        )
        assertNull(result.error)
        assertEquals("SUCCESS", result.status)
        assertTrue(result.toolsExecutedJson.contains("marketing_meta_ops"))
    }

    @Test
    fun agentRoutesMetaAccountDiscovery() = runTest {
        val (_, repo) = seededRepo()
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        val result = engine.runAgent(
            MarketingAgentEngine.AgentWorkflowRequest("List my Meta ad accounts and pages")
        )
        assertNull(result.error)
        assertEquals("SUCCESS", result.status)
        assertTrue(result.toolsExecutedJson.contains("marketing_meta_ops"))
    }

    @Test
    fun metaSyncServiceNotConnectedHonest() = runTest {
        val dao = FakeMarketingDaoPhase3()
        val repo = MarketingRepository(dao)
        val svc = com.androidharness.app.marketing.integrations.MetaSyncService(
            repo, MetaAdsConnector(com.androidharness.app.data.KeyStoreManager(android.content.ContextWrapper(null)))
        )
        val report = svc.syncAll()
        assertEquals(0, report.campaigns)
        assertEquals(0, report.adSets)
        assertEquals(0, report.ads)
        assertEquals(0, report.insights)
        assertTrue(report.message.contains("not connected", ignoreCase = true))
    }

    @Test
    fun metaOpsToolRegistered() {
        val dao = FakeMarketingDaoPhase3()
        val repo = MarketingRepository(dao)
        val connectors = ConnectorRegistry.default(
            null, com.androidharness.app.data.KeyStoreManager(android.content.ContextWrapper(null)), repo
        )
        val tools = marketingTools(repo, connectors)
        val metaTool = tools.firstOrNull { it.name == "marketing_meta_ops" }
        assertNotNull(metaTool)
        assertFalse(metaTool!!.isReadOnly) // Meta ops include writes
    }

    @Test
    fun metaToolHasCampaignOps() {
        val dao = FakeMarketingDaoPhase3()
        val repo = MarketingRepository(dao)
        val connectors = ConnectorRegistry.default(
            null, com.androidharness.app.data.KeyStoreManager(android.content.ContextWrapper(null)), repo
        )
        val tools = marketingTools(repo, connectors)
        val metaTool = tools.firstOrNull { it.name == "marketing_meta_ops" }
        assertNotNull(metaTool)
        val schema = metaTool!!.parametersSchema.toString()
        assertTrue(schema.contains("create_campaign"))
        assertTrue(schema.contains("create_adset"))
        assertTrue(schema.contains("create_adcreative"))
        assertTrue(schema.contains("create_ad"))
        assertTrue(schema.contains("duplicate_campaign"))
        assertTrue(schema.contains("list_adsets"))
        assertTrue(schema.contains("list_ads"))
    }

    @Test
    fun agentPersistsMetaExecutionHistory() = runTest {
        val (dao, repo) = seededRepo()
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        val result = engine.runAgent(
            MarketingAgentEngine.AgentWorkflowRequest("Create a Meta campaign for lead gen")
        )
        val rowId = engine.persistExecution(result)
        assertTrue(rowId > 0)
        val persisted = dao.agentExecutions.firstOrNull { it.rowId == rowId }
        assertNotNull(persisted)
        assertEquals("Create a Meta campaign for lead gen", persisted?.requestText)
        assertTrue(persisted?.toolsExecutedJson?.contains("marketing_meta_ops") == true)
        assertEquals("SUCCESS", persisted?.status)
    }
}

/**
 * Fake in-memory DAO for Phase 3 tests.
 */
/**
 * Fake in-memory DAO for Phase 3 tests.
 *
 * Implements every member of [MarketingDao] with correct signatures.
 * Flow-returning methods are non-suspend (as defined by the interface);
 * single-row/list queries are suspend where the interface declares suspend.
 */
class FakeMarketingDaoPhase3 : com.androidharness.app.marketing.database.MarketingDao {
    val campaigns = mutableListOf<com.androidharness.app.marketing.database.MarketingCampaign>()
    val metrics = mutableListOf<com.androidharness.app.marketing.database.MarketingMetric>()
    val leads = mutableListOf<com.androidharness.app.marketing.database.MarketingLead>()
    val recs = mutableListOf<com.androidharness.app.marketing.database.MarketingRecommendation>()
    val reports = mutableListOf<com.androidharness.app.marketing.database.MarketingReport>()
    val approvals = mutableListOf<com.androidharness.app.marketing.database.MarketingApproval>()
    val agentExecutions = mutableListOf<AgentExecution>()
    private var nextId = 1L

    // ---- campaigns ----
    override fun campaignsFlow(includeDemo: Boolean) =
        kotlinx.coroutines.flow.flowOf(campaigns.filter { it.isDemo == includeDemo || includeDemo })
    override fun allCampaignsFlow() =
        kotlinx.coroutines.flow.flowOf(campaigns)
    override suspend fun campaign(id: String) = campaigns.firstOrNull { it.id == id }
    override suspend fun campaignByExternal(externalId: String) =
        campaigns.firstOrNull { it.externalId == externalId }
    override suspend fun upsertCampaign(c: com.androidharness.app.marketing.database.MarketingCampaign) {
        campaigns.removeAll { it.id == c.id }; campaigns += c
    }
    override suspend fun upsertCampaigns(c: List<com.androidharness.app.marketing.database.MarketingCampaign>) {
        c.forEach { upsertCampaign(it) }
    }
    override suspend fun deleteCampaign(id: String) { campaigns.removeAll { it.id == id } }
    override suspend fun setCampaignStatus(id: String, status: String, at: Long) {}
    override suspend fun realCampaignCount(): Int = campaigns.count { !it.isDemo }
    override suspend fun demoCampaignCount(): Int = campaigns.count { it.isDemo }

    // ---- metrics ----
    override suspend fun metricsFor(campaignId: String, limit: Int) =
        metrics.filter { it.campaignId == campaignId }.take(limit)
    override suspend fun metricsSince(campaignId: String, since: String) =
        metrics.filter { it.campaignId == campaignId && it.date >= since }
    override suspend fun windowMetricsFor(campaignId: String) =
        metrics.filter { it.campaignId == campaignId && it.date != it.dateStop }
    override suspend fun dailyMetricsFor(campaignId: String) =
        metrics.filter { it.campaignId == campaignId && it.date == it.dateStop }
    override fun recentMetricsFlow(includeDemo: Boolean, limit: Int) =
        kotlinx.coroutines.flow.flowOf(metrics.filter { it.campaignId.isNotEmpty() }.take(limit))
    override suspend fun upsertMetric(m: com.androidharness.app.marketing.database.MarketingMetric) { metrics += m }
    override suspend fun metricsCountForAccount(accountId: String) = metrics.count { it.adAccountId == accountId }
    override suspend fun dailyMetricsCountForAccount(accountId: String) =
        metrics.count { it.adAccountId == accountId && it.date == it.dateStop }
    override suspend fun deleteWindowMetric(campaignId: String, date: String) {
        metrics.removeAll { it.campaignId == campaignId && it.date == date && it.dateStop != date }
    }
    override suspend fun upsertMetrics(m: List<com.androidharness.app.marketing.database.MarketingMetric>) {
        m.forEach { upsertMetric(it) }
    }
    override suspend fun deleteMetric(campaignId: String, date: String) {
        metrics.removeAll { it.campaignId == campaignId && it.date == date }
    }

    // ---- leads ----
    override fun leadsFlow(includeDemo: Boolean, limit: Int) =
        kotlinx.coroutines.flow.flowOf(leads.filter { it.isDemo == includeDemo || includeDemo }.take(limit))
    override suspend fun lead(rowId: Long) = leads.firstOrNull { it.rowId == rowId }
    override suspend fun leadByExternal(externalId: String) = leads.firstOrNull { it.externalId == externalId }
    override suspend fun setLeadAttribution(externalId: String, campaignId: String?, notes: String) {}
    override suspend fun leadsForCampaign(campaignId: String) = leads.filter { it.campaignId == campaignId }
    override suspend fun searchLeads(q: String, includeDemo: Boolean, limit: Int) =
        leads.filter { (it.campaignId ?: "").isNotEmpty() }.take(limit)
    override suspend fun insertLead(l: com.androidharness.app.marketing.database.MarketingLead): Long {
        val id = nextId++; leads += l.copy(rowId = id); return id
    }
    override suspend fun updateLead(l: com.androidharness.app.marketing.database.MarketingLead) {}
    override suspend fun setLeadStatus(rowId: Long, status: String, at: Long) {}
    override suspend fun setLeadQuality(rowId: Long, score: Int, at: Long) {}
    override suspend fun deleteLead(rowId: Long) { leads.removeAll { it.rowId == rowId } }
    override suspend fun realLeadCount(): Int = leads.count { !it.isDemo }

    // ---- recommendations ----
    override fun recommendationsFlow(includeDemo: Boolean, limit: Int) =
        kotlinx.coroutines.flow.flowOf(recs.filter { it.isDemo == includeDemo || includeDemo }.take(limit))
    override suspend fun insertRecommendation(r: com.androidharness.app.marketing.database.MarketingRecommendation): Long {
        val id = nextId++; recs += r.copy(rowId = id); return id
    }
    override suspend fun deleteRecommendation(rowId: Long) { recs.removeAll { it.rowId == rowId } }

    // ---- reports ----
    override fun reportsFlow(includeDemo: Boolean, limit: Int) =
        kotlinx.coroutines.flow.flowOf(reports.filter { it.isDemo == includeDemo || includeDemo }.take(limit))
    override suspend fun report(rowId: Long) = reports.firstOrNull { it.rowId == rowId }
    override suspend fun insertReport(r: com.androidharness.app.marketing.database.MarketingReport): Long {
        val id = nextId++; reports += r.copy(rowId = id); return id
    }
    override suspend fun deleteReport(rowId: Long) { reports.removeAll { it.rowId == rowId } }

    // ---- approvals ----
    override fun approvalsFlow() = kotlinx.coroutines.flow.flowOf(approvals)
    override suspend fun approvalsByStatus(status: String) = approvals.filter { it.status == status }
    override suspend fun approval(rowId: Long) = approvals.firstOrNull { it.rowId == rowId }
    override suspend fun insertApproval(a: com.androidharness.app.marketing.database.MarketingApproval): Long {
        val id = nextId++; approvals += a.copy(rowId = id); return id
    }
    override suspend fun decideApproval(rowId: Long, status: String, at: Long) {}
    override suspend fun markApprovalExecuted(rowId: Long, status: String, at: Long, note: String) {}

    // ---- sync queue ----
    override suspend fun pendingSync(limit: Int) = emptyList<com.androidharness.app.marketing.database.MarketingSyncQueueItem>()
    override fun syncQueueFlow(limit: Int) = kotlinx.coroutines.flow.flowOf(emptyList<com.androidharness.app.marketing.database.MarketingSyncQueueItem>())
    override suspend fun insertSync(item: com.androidharness.app.marketing.database.MarketingSyncQueueItem): Long = 0L
    override suspend fun markSync(rowId: Long, status: String, error: String, at: Long) {}

    // ---- knowledge base ----
    override fun kbFlow() = kotlinx.coroutines.flow.flowOf(emptyList<com.androidharness.app.marketing.database.MarketingKbDoc>())
    override suspend fun insertKbDoc(d: com.androidharness.app.marketing.database.MarketingKbDoc): Long = 0L
    override suspend fun deleteKbDoc(rowId: Long) {}
    override suspend fun kbCount(): Int = 0
    override suspend fun allKbDocs() = emptyList<com.androidharness.app.marketing.database.MarketingKbDoc>()

    // ---- tool call records ----
    override suspend fun insertToolCallRecord(record: com.androidharness.app.marketing.database.ToolCallRecord): Long = 0L
    override suspend fun getToolCallRecord(rowId: Long): com.androidharness.app.marketing.database.ToolCallRecord? = null
    override suspend fun getRecentToolCallRecords(limit: Int): List<com.androidharness.app.marketing.database.ToolCallRecord> =
        emptyList()

    // ---- diagnostics ----
    override suspend fun insertMarketingDiagnostics(d: com.androidharness.app.marketing.database.MarketingDiagnosticsEntity): Long = 0L

    // ---- tool execution stats ----
    override suspend fun insertToolExecutionStat(stat: com.androidharness.app.marketing.database.ToolExecutionStat): Long = 0L
    override suspend fun getToolExecutionStat(toolName: String, date: String): com.androidharness.app.marketing.database.ToolExecutionStat? = null
    override suspend fun getToolExecutionStats(toolName: String, limit: Int): List<com.androidharness.app.marketing.database.ToolExecutionStat> =
        emptyList()

    // ---- agent execution history ----
    override fun getAgentExecutionsFlow() = kotlinx.coroutines.flow.flowOf(agentExecutions.toList())
    override suspend fun insertAgentExecution(record: AgentExecution): Long {
        val id = nextId++; agentExecutions += record.copy(rowId = id); return id
    }
    override suspend fun getAgentExecution(rowId: Long) = agentExecutions.firstOrNull { it.rowId == rowId }

    // ---- failure patterns ----
    override suspend fun countResolvedFailures(toolName: String): Int = 0
    override suspend fun getUnresolvedFailurePatterns(toolName: String): List<com.androidharness.app.marketing.database.FailurePattern> = emptyList()
    override suspend fun insertFailurePattern(pattern: com.androidharness.app.marketing.database.FailurePattern): Long = 0L
    override suspend fun updateFailurePattern(rowId: Long, count: Int, lastSeen: Long): Int = 0
    override suspend fun getFailurePatternByErrorCode(errorCode: String, toolName: String): com.androidharness.app.marketing.database.FailurePattern? = null
    override suspend fun getFailurePatternByFingerprint(fingerprint: String): com.androidharness.app.marketing.database.FailurePattern? = null

    // ---- marketing agent runs ----
    override suspend fun insertAgentRun(r: com.androidharness.app.marketing.database.MarketingAgentRun): Long = 0L
    override suspend fun updateAgentRun(r: com.androidharness.app.marketing.database.MarketingAgentRun) {}
    override fun agentRunsFlow(limit: Int): kotlinx.coroutines.flow.Flow<List<com.androidharness.app.marketing.database.MarketingAgentRun>> =
        kotlinx.coroutines.flow.flowOf(emptyList())
    override suspend fun agentRun(runId: Long): com.androidharness.app.marketing.database.MarketingAgentRun? = null
}
