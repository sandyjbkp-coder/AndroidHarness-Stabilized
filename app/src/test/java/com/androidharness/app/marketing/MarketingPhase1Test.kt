package com.androidharness.app.marketing

import com.androidharness.app.marketing.agents.MarketingAgentEngine
import com.androidharness.app.marketing.ai.MarketingInsightsRules
import com.androidharness.app.marketing.ai.MarketingModelRouter
import com.androidharness.app.marketing.ai.UnconfiguredMarketingModelRouter
import com.androidharness.app.marketing.core.CampaignInsight
import com.androidharness.app.marketing.core.Lead
import com.androidharness.app.marketing.database.AgentExecution
import com.androidharness.app.marketing.database.FailurePattern
import com.androidharness.app.marketing.database.MarketingApproval
import com.androidharness.app.marketing.database.MarketingCampaign
import com.androidharness.app.marketing.database.MarketingDiagnosticsEntity
import com.androidharness.app.marketing.database.MarketingKbDoc
import com.androidharness.app.marketing.database.MarketingLead
import com.androidharness.app.marketing.database.MarketingMetric
import com.androidharness.app.marketing.database.MarketingRecommendation
import com.androidharness.app.marketing.database.MarketingReport
import com.androidharness.app.marketing.database.MarketingRepository
import com.androidharness.app.marketing.database.MarketingSyncQueueItem
import com.androidharness.app.marketing.database.ToolCallRecord
import com.androidharness.app.marketing.database.ToolExecutionStat
import com.androidharness.app.marketing.integrations.ConnectorNotConnectedException
import com.androidharness.app.marketing.integrations.ConnectorState
import com.androidharness.app.marketing.integrations.Colleges18CrmConnector
import com.androidharness.app.marketing.integrations.GoogleSheetsConnector
import com.androidharness.app.marketing.integrations.MarketingHttp
import com.androidharness.app.marketing.integrations.MetaAdsConnector
import com.androidharness.app.marketing.tools.marketingTools
import com.androidharness.app.tools.ToolRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Phase 1 verification: agents (deterministic), lead scoring, connector
 * honesty (NOT_CONNECTED without credentials), approval queue semantics,
 * tool registry shape. Room itself is exercised by MigrationTestHelper in
 * androidTest (device-only); here the DAO is faked in-memory.
 */

class FakeMarketingDao : com.androidharness.app.marketing.database.MarketingDao {
    val campaigns = mutableListOf<MarketingCampaign>()
    val metrics = mutableListOf<MarketingMetric>()
    val leads = mutableListOf<MarketingLead>()
    val recs = mutableListOf<MarketingRecommendation>()
    val reports = mutableListOf<MarketingReport>()
    val approvals = mutableListOf<MarketingApproval>()
    val sync = mutableListOf<MarketingSyncQueueItem>()
    val kb = mutableListOf<MarketingKbDoc>()
    val agentExecutions = mutableListOf<AgentExecution>()
    private var nextLeadId = 1L
    private var nextRecId = 1L
    private var nextReportId = 1L
    private var nextApprovalId = 1L
    private var nextSyncId = 1L
    private var nextKbId = 1L
    private var nextAgentExecId = 1L

    override fun campaignsFlow(includeDemo: Boolean): Flow<List<MarketingCampaign>> =
        flowOf(campaigns.filter { includeDemo || !it.isDemo })
    override fun allCampaignsFlow() = flowOf(campaigns.toList())
    override suspend fun campaign(id: String) = campaigns.firstOrNull { it.id == id }
    override suspend fun campaignByExternal(externalId: String) = campaigns.firstOrNull { it.externalId == externalId }
    override suspend fun upsertCampaign(c: MarketingCampaign) {
        campaigns.removeAll { it.id == c.id }; campaigns += c
    }
    override suspend fun upsertCampaigns(c: List<MarketingCampaign>) { c.forEach { upsertCampaign(it) } }
    override suspend fun deleteCampaign(id: String) {
        campaigns.removeAll { it.id == id }; metrics.removeAll { it.campaignId == id }
    }
    override suspend fun setCampaignStatus(id: String, status: String, at: Long) {
        val i = campaigns.indexOfFirst { it.id == id }
        if (i >= 0) campaigns[i] = campaigns[i].copy(status = status, updatedAt = at)
    }
    override suspend fun realCampaignCount() = campaigns.count { !it.isDemo }
    override suspend fun demoCampaignCount() = campaigns.count { it.isDemo }
    override suspend fun metricsFor(campaignId: String, limit: Int) =
        metrics.filter { it.campaignId == campaignId }.sortedByDescending { it.date }.take(limit)
    override suspend fun metricsSince(campaignId: String, since: String) =
        metrics.filter { it.campaignId == campaignId && it.date >= since }.sortedBy { it.date }
    override suspend fun windowMetricsFor(campaignId: String) =
        metrics.filter { it.campaignId == campaignId && it.date != it.dateStop }
    override suspend fun dailyMetricsFor(campaignId: String) =
        metrics.filter { it.campaignId == campaignId && it.date == it.dateStop }.sortedBy { it.date }
    override fun recentMetricsFlow(includeDemo: Boolean, limit: Int) =
        flowOf(metrics.filter { includeDemo || !it.isDemo }.take(limit))
    override suspend fun upsertMetric(m: MarketingMetric) {
        metrics.removeAll { it.campaignId == m.campaignId && it.date == m.date && it.dateStop == m.dateStop }; metrics += m
    }
        override suspend fun metricsCountForAccount(accountId: String): Int = 0
    override suspend fun dailyMetricsCountForAccount(accountId: String): Int = 0
override suspend fun deleteWindowMetric(campaignId: String, date: String) {}
    override suspend fun upsertMetrics(m: List<MarketingMetric>) { m.forEach { upsertMetric(it) } }
    override suspend fun deleteMetric(campaignId: String, date: String) {
        metrics.removeAll { it.campaignId == campaignId && it.date == date && it.dateStop == date }
    }
    override fun leadsFlow(includeDemo: Boolean, limit: Int) =
        flowOf(leads.filter { includeDemo || !it.isDemo }.sortedByDescending { it.createdAt }.take(limit))
    override suspend fun lead(rowId: Long) = leads.firstOrNull { it.rowId == rowId }
    override suspend fun leadByExternal(externalId: String): MarketingLead? = null
    override suspend fun setLeadAttribution(externalId: String, campaignId: String?, notes: String) {}
    override suspend fun leadsForCampaign(campaignId: String) = leads.filter { it.campaignId == campaignId }
    override suspend fun searchLeads(q: String, includeDemo: Boolean, limit: Int) =
        leads.filter { (includeDemo || !it.isDemo) && (it.name.contains(q, true) || it.phone.contains(q) || it.email.contains(q, true)) }.take(limit)
    override suspend fun insertLead(l: MarketingLead): Long {
        val id = nextLeadId++
        leads += l.copy(rowId = id)
        return id
    }
    override suspend fun updateLead(l: MarketingLead) {
        val i = leads.indexOfFirst { it.rowId == l.rowId }; if (i >= 0) leads[i] = l
    }
    override suspend fun setLeadStatus(rowId: Long, status: String, at: Long) {
        val i = leads.indexOfFirst { it.rowId == rowId }
        if (i >= 0) leads[i] = leads[i].copy(status = status, updatedAt = at)
    }
    override suspend fun setLeadQuality(rowId: Long, score: Int, at: Long) {
        val i = leads.indexOfFirst { it.rowId == rowId }
        if (i >= 0) leads[i] = leads[i].copy(qualityScore = score, updatedAt = at)
    }
    override suspend fun deleteLead(rowId: Long) { leads.removeAll { it.rowId == rowId } }
    override suspend fun realLeadCount() = leads.count { !it.isDemo }
    override fun recommendationsFlow(includeDemo: Boolean, limit: Int) =
        flowOf(recs.filter { includeDemo || !it.isDemo }.take(limit))
    override suspend fun insertRecommendation(r: MarketingRecommendation): Long {
        val id = nextRecId++; recs += r.copy(rowId = id); return id
    }
    override suspend fun deleteRecommendation(rowId: Long) { recs.removeAll { it.rowId == rowId } }
    override fun reportsFlow(includeDemo: Boolean, limit: Int) =
        flowOf(reports.filter { includeDemo || !it.isDemo }.take(limit))
    override suspend fun report(rowId: Long) = reports.firstOrNull { it.rowId == rowId }
    override suspend fun insertReport(r: MarketingReport): Long {
        val id = nextReportId++; reports += r.copy(rowId = id); return id
    }
    override suspend fun deleteReport(rowId: Long) { reports.removeAll { it.rowId == rowId } }
    override fun approvalsFlow() = flowOf(approvals.toList())
    override suspend fun approvalsByStatus(status: String) = approvals.filter { it.status == status }
    override suspend fun approval(rowId: Long) = approvals.firstOrNull { it.rowId == rowId }
    override suspend fun insertApproval(a: MarketingApproval): Long {
        val id = nextApprovalId++; approvals += a.copy(rowId = id); return id
    }
    override suspend fun decideApproval(rowId: Long, status: String, at: Long) {
        val i = approvals.indexOfFirst { it.rowId == rowId }
        if (i >= 0) approvals[i] = approvals[i].copy(status = status, decidedAt = at)
    }
    override suspend fun markApprovalExecuted(rowId: Long, status: String, at: Long, note: String) {
        val i = approvals.indexOfFirst { it.rowId == rowId }
        if (i >= 0) approvals[i] = approvals[i].copy(status = status, executedAt = at, resultNote = note)
    }
    override suspend fun pendingSync(limit: Int) = sync.filter { it.status == "PENDING" }.take(limit)
    override fun syncQueueFlow(limit: Int) = flowOf(sync.take(limit))
    override suspend fun insertSync(item: MarketingSyncQueueItem): Long {
        val id = nextSyncId++; sync += item.copy(rowId = id); return id
    }
    override suspend fun markSync(rowId: Long, status: String, error: String, at: Long) {
        val i = sync.indexOfFirst { it.rowId == rowId }
        if (i >= 0) sync[i] = sync[i].copy(status = status, attempts = sync[i].attempts + 1, lastError = error, updatedAt = at)
    }
    override fun kbFlow() = flowOf(kb.toList())
    override suspend fun insertKbDoc(d: MarketingKbDoc): Long {
        val id = nextKbId++; kb += d.copy(rowId = id); return id
    }
    override suspend fun deleteKbDoc(rowId: Long) { kb.removeAll { it.rowId == rowId } }
    override suspend fun kbCount() = kb.size
    override suspend fun allKbDocs() = kb.toList()
    // Phase 10 additions (from remote main)
    override suspend fun insertToolCallRecord(record: ToolCallRecord): Long = 0L
    override suspend fun getRecentToolCallRecords(limit: Int) = emptyList<ToolCallRecord>()
    override suspend fun insertMarketingDiagnostics(d: MarketingDiagnosticsEntity): Long = 0L
    override suspend fun insertToolExecutionStat(stat: ToolExecutionStat): Long = 0L
    override suspend fun getToolExecutionStat(toolName: String, date: String): ToolExecutionStat? = null
    override suspend fun getToolExecutionStats(toolName: String, limit: Int) = emptyList<ToolExecutionStat>()
    override suspend fun countResolvedFailures(toolName: String): Int = 0
    override suspend fun getUnresolvedFailurePatterns(toolName: String): List<FailurePattern> = emptyList()
    override suspend fun insertFailurePattern(pattern: FailurePattern): Long = 0L
    override suspend fun updateFailurePattern(rowId: Long, count: Int, lastSeen: Long): Int = 0
    override suspend fun getFailurePatternByErrorCode(errorCode: String, toolName: String): FailurePattern? = null
    override suspend fun getFailurePatternByFingerprint(fingerprint: String): FailurePattern? = null
    // Phase 2 persistence (from this commit)
    override suspend fun insertAgentExecution(record: AgentExecution): Long {
        val id = nextAgentExecId++; agentExecutions += record.copy(rowId = id); return id
    }
    override suspend fun getAgentExecution(rowId: Long): AgentExecution? = agentExecutions.firstOrNull { it.rowId == rowId }
    override fun getAgentExecutionsFlow(): kotlinx.coroutines.flow.Flow<List<AgentExecution>> =
        kotlinx.coroutines.flow.flowOf(agentExecutions.toList())
}

    override suspend fun getToolCallRecord(rowId: Long): ToolCallRecord? = null
    override suspend fun insertAgentRun(r: com.androidharness.app.marketing.database.MarketingAgentRun): Long = 0L
    override suspend fun updateAgentRun(r: com.androidharness.app.marketing.database.MarketingAgentRun) {}
    override fun agentRunsFlow(limit: Int): kotlinx.coroutines.flow.Flow<List<com.androidharness.app.marketing.database.MarketingAgentRun>> =
        kotlinx.coroutines.flow.flowOf(emptyList())
    override suspend fun agentRun(runId: Long): com.androidharness.app.marketing.database.MarketingAgentRun? = null
}

class MarketingPhase1Test {

    private fun seededRepo(): Pair<FakeMarketingDao, MarketingRepository> {
        val dao = FakeMarketingDao()
        val repo = MarketingRepository(dao)
        return dao to repo
    }

    private fun campaignWithAlert(dao: FakeMarketingDao) {
        dao.campaigns += MarketingCampaign(
            id = "cmp_test", adAccountId = "act_1", name = "Test Campaign",
            status = "ACTIVE", isDemo = false, createdAt = 1L, updatedAt = 1L,
        )
        dao.metrics += MarketingMetric(
            campaignId = "cmp_test", date = "2026-12-10",
            impressions = 20000, clicks = 100, spend = 5000.0, conversions = 2, leads = 3,
        )
    }

    @Test
    fun campaignAnalystPersistsDeterministicRecommendations() = runTest {
        val (dao, repo) = seededRepo()
        campaignWithAlert(dao)
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        val out = engine.runCampaignAnalyst(includeDemo = false)
        assertNull(out.error)
        assertNull(out.aiNarration) // no provider -> honest deterministic-only output
        assertTrue(out.recommendations.isNotEmpty())
        assertTrue(dao.recs.isNotEmpty())
        assertTrue(engine.runLog.last().ok)
    }

    @Test
    fun leadScoringIsDeterministicAndBounded() = runTest {
        val (_, repo) = seededRepo()
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        val hot = MarketingLead(
            name = "Hot Lead", phone = "9876543210", email = "hot@example.com",
            source = "meta_ads", status = "qualified", city = "Delhi",
            notes = "Detailed notes about scholarship and hostel fees asked on call today.",
            createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(),
        )
        val (score, reasons) = engine.scoreLead(hot)
        assertTrue("score=$score reasons=$reasons", score >= 70)
        val cold = MarketingLead(name = "", createdAt = 0L, updatedAt = 0L)
        assertEquals(0, engine.scoreLead(cold).first)
    }

    @Test
    fun seoReviewFlagsGenericKeywords() = runTest {
        val (_, repo) = seededRepo()
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        val out = engine.runSeoStrategist(listOf("btech", "best btech college india"))
        assertNull(out.error)
        assertTrue(out.recommendations.any { it.title.contains("Too-generic") })
        assertTrue(out.recommendations.any { it.title.contains("Weak search intent") })
    }

    @Test
    fun creativeReviewFlagsMissingCtaAndHook() = runTest {
        val (_, repo) = seededRepo()
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        val out = engine.runCreativeAnalyst(
            listOf(MarketingAgentEngine.CreativeInput(name = "Weak", headline = "Good education for students"))
        )
        assertNull(out.error)
        assertTrue(out.recommendations.isNotEmpty())
    }

    @Test
    fun reporterPersistsReportOffline() = runTest {
        val (dao, repo) = seededRepo()
        campaignWithAlert(dao)
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        val out = engine.runMarketingReporter(includeDemo = false, kind = "weekly")
        assertNull(out.error)
        assertEquals(1, dao.reports.size)
        assertTrue(dao.reports.first().bodyMarkdown.contains("Marketing weekly report"))
    }

    @Test
    fun approvalWorkflowRequiresDecisionBeforeExecutionFlag() = runTest {
        val (_, repo) = seededRepo()
        val id = repo.requestApproval("PAUSE_CAMPAIGN", "CAMPAIGN", "cmp_test", "{\"campaignId\":\"cmp_test\"}", "test")
        assertEquals(listOf(id), repo.pendingApprovals().map { it.rowId })
        repo.decideApproval(id, approve = true)
        val decided = repo.approval(id)!!
        assertEquals("APPROVED", decided.status)
        assertNull(decided.executedAt) // approval alone must NOT mark executed
    }

    @Test
    fun demoDataIsIsolatedFromRealQueries() = runTest {
        val (dao, repo) = seededRepo()
        campaignWithAlert(dao)
        dao.campaigns += MarketingCampaign(
            id = "demo1", name = "[DEMO] sample", isDemo = true, createdAt = 1L, updatedAt = 1L,
        )
        val real = repo.campaigns(includeDemo = false).let { f -> var l = emptyList<MarketingCampaign>(); f.collect { l = it }; l }
        assertEquals(1, real.size)
        assertTrue(real.none { it.isDemo })
    }

    @org.junit.Ignore("Needs Android Context (Robolectric/instrumented) — JVM stub android.jar throws Stub!")
    @Test
    fun connectorsReportNotConnectedWithoutCredentials() {
        val (_, repo) = seededRepo()
        val reg = connectorRegistryForTest(repo)
        assertNotNull(reg.byId("meta"))
        assertNotNull(reg.byId("sheets"))
        assertNotNull(reg.byId("crm"))
        assertNotNull(reg.byId("kb"))
    }

    @org.junit.Ignore("Needs Android Context (Robolectric/instrumented) — JVM stub android.jar throws Stub!")
    @Test
    fun toolsRegistryContainsMarketingTools() {
        val (_, repo) = seededRepo()
        // ConnectorRegistry needs Android Context on JVM — use the no-arg http
        // constructor path via a null-context-safe builder is unavailable, so
        // assert the tool list factory shape directly.
        val names = marketingTools(repo, connectorRegistryForTest(repo)).map { it.name }
        val expected = listOf(
            "marketing_campaign_summary",
            "marketing_run_campaign_analyst",
            "marketing_lead_search",
            "marketing_run_lead_intelligence",
            "marketing_seo_review",
            "marketing_creative_review",
            "marketing_generate_report",
            "marketing_approval_queue",
            "marketing_request_approval",
            "marketing_decide_approval",
            "marketing_knowledge_search",
            "marketing_connector_status",
        )
        assertEquals(expected.toSet(), names.toSet())
        assertTrue(names.all { it.startsWith("marketing_") })
        // Registry construction with the tools list (no Android needed here).
        val registry = ToolRegistry(marketingTools(repo, connectorRegistryForTest(repo)))
        assertNotNull(registry.get("marketing_campaign_summary"))
        assertNotNull(registry.get("marketing_connector_status"))
    }

    private fun connectorRegistryForTest(repo: MarketingRepository): com.androidharness.app.marketing.integrations.ConnectorRegistry {
        // JVM test: KeyStoreManager requires Android Context. Build connectors
        // with a KeyStoreManager backed by a null context is not possible, so
        // tests construct them lazily through reflection-free manual wiring:
        // ConnectorRegistry.default needs Context — instead create connectors
        // with a stub KeyStoreManager subclass that overrides token getters.
        val stubKeys = object : com.androidharness.app.data.KeyStoreManager(android.content.ContextWrapper(null)) {
            override fun openPrefs(context: android.content.Context): android.content.SharedPreferences =
                object : android.content.SharedPreferences {
                    override fun getAll(): MutableMap<String, *> = mutableMapOf<String, Any>()
                    override fun getString(key: String?, defValue: String?): String? = defValue
                    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
                    override fun getInt(key: String?, defValue: Int) = defValue
                    override fun getLong(key: String?, defValue: Long) = defValue
                    override fun getFloat(key: String?, defValue: Float) = defValue
                    override fun getBoolean(key: String?, defValue: Boolean) = defValue
                    override fun contains(key: String?) = false
                    override fun edit(): android.content.SharedPreferences.Editor = object : android.content.SharedPreferences.Editor {
                        override fun putString(key: String?, value: String?) = this
                        override fun putStringSet(key: String?, values: MutableSet<String>?) = this
                        override fun putInt(key: String?, value: Int) = this
                        override fun putLong(key: String?, value: Long) = this
                        override fun putFloat(key: String?, value: Float) = this
                        override fun putBoolean(key: String?, value: Boolean) = this
                        override fun remove(key: String?) = this
                        override fun clear() = this
                        override fun commit() = true
                        override fun apply() {}
                    }
                    override fun registerOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
                    override fun unregisterOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
                }
        }
        val http = MarketingHttp()
        return com.androidharness.app.marketing.integrations.ConnectorRegistry(
            meta = MetaAdsConnector(stubKeys, http),
            sheets = GoogleSheetsConnector(stubKeys, http),
            crm = Colleges18CrmConnector(stubKeys, http),
            kb = com.androidharness.app.marketing.integrations.KnowledgeBaseConnector(repo),
        )
    }

    @org.junit.Ignore("Needs Android Context (Robolectric/instrumented) — JVM stub android.jar throws Stub!")
    @Test
    fun connectorsDiagnoseNotConnectedWithEmptyCredentials() {
        val (_, repo) = seededRepo()
        val reg = connectorRegistryForTest(repo)
        for (c in reg.all()) {
            val d = c.diagnose()
            if (c.id == "kb") {
                assertEquals(ConnectorState.LOCAL_ONLY, d.state)
            } else {
                assertEquals("${c.id} must be NOT_CONNECTED, was ${d.state}", ConnectorState.NOT_CONNECTED, d.state)
            }
        }
    }

    @org.junit.Ignore("Needs Android Context (Robolectric/instrumented) — JVM stub android.jar throws Stub!")
    @Test
    fun metaServiceThrowsNotConnectedWithoutToken() = runTest {
        val (_, repo) = seededRepo()
        val reg = connectorRegistryForTest(repo)
        try {
            reg.meta.listAdAccounts()
            fail("expected ConnectorNotConnectedException")
        } catch (e: ConnectorNotConnectedException) {
            assertTrue(e.message!!.contains("not connected", ignoreCase = true))
        }
    }

    @Test
    fun insightsRulesStillFireOnSampleData() {
        val alerts = MarketingInsightsRules.evaluate(
            CampaignInsight(
                campaignId = "c1", adAccountId = "a1", date = "2026-12-10",
                impressions = 20000, clicks = 100, spend = 5000.0, conversions = 2,
            ),
            cplThreshold = 1000.0,
        )
        assertTrue(alerts.isNotEmpty())
    }

    @Test
    fun kbSearchIsKeywordScored() = runTest {
        val (dao, repo) = seededRepo()
        dao.kb += MarketingKbDoc(title = "Scholarship FAQ", topic = "faq", body = "Scholarship tests run monthly with up to 50 percent waiver.", createdAt = 1L)
        dao.kb += MarketingKbDoc(title = "Hostel", topic = "campus", body = "Hostel fees vary by city.", createdAt = 2L)
        val hits = repo.searchKb("scholarship waiver", 10)
        assertEquals(1, hits.size)
        assertEquals("Scholarship FAQ", hits.first().title)
    }
}

/**
 * Phase 2 verification: Marketing Agent natural-language workflow.
 * Uses UnconfiguredMarketingModelRouter (no provider) so tool calls resolve
 * through the router's structured-error path, exercising request -> tool
 * resolution -> execution -> result -> persistence end-to-end without AI.
 */
class MarketingPhase2Test {

    private fun seededRepo(): Pair<FakeMarketingDao, MarketingRepository> {
        val dao = FakeMarketingDao()
        val repo = MarketingRepository(dao)
        // Seed one campaign with metrics so campaign/lead tools have data.
        dao.campaigns += MarketingCampaign(
            id = "cmp_test", adAccountId = "act_1", name = "Test Campaign",
            status = "ACTIVE", dailyBudget = 5000.0, isDemo = false,
            createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(),
        )
        dao.metrics += MarketingMetric(
            campaignId = "cmp_test", date = "2026-12-10", dateStop = "2026-12-10",
            impressions = 20000, clicks = 100, spend = 5000.0, conversions = 2,
            leads = 3, isDemo = false,
        )
        dao.leads += MarketingLead(
            rowId = 1, name = "Hot Lead", phone = "9876543210", email = "hot@example.com",
            source = "meta_ads", status = "qualified", city = "Delhi",
            notes = "Asked about scholarship and hostel fees on call today.",
            campaignId = "cmp_test", isDemo = false,
            createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(),
        )
        return dao to repo
    }

    @Test
    fun agentRoutesCampaignPerformanceRequest() = runTest {
        val (_, repo) = seededRepo()
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        val result = engine.runAgent(
            MarketingAgentEngine.AgentWorkflowRequest("Show me campaign performance for last month")
        )
        assertNull(result.error)
        assertEquals("SUCCESS", result.status)
        assertTrue(result.summary.isNotEmpty())
        assertTrue(result.toolsExecutedJson.contains("marketing_campaign_summary"))
    }

    @Test
    fun agentRoutesLeadIntelligenceRequest() = runTest {
        val (_, repo) = seededRepo()
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        val result = engine.runAgent(
            MarketingAgentEngine.AgentWorkflowRequest("Which leads are hot and ready to call?")
        )
        assertNull(result.error)
        assertEquals("SUCCESS", result.status)
        assertTrue(result.toolsExecutedJson.contains("marketing_run_lead_intelligence"))
    }

    @Test
    fun agentRoutesCplAnalysisRequest() = runTest {
        val (_, repo) = seededRepo()
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        val result = engine.runAgent(
            MarketingAgentEngine.AgentWorkflowRequest("Analyze CPL across campaigns")
        )
        assertNull(result.error)
        assertEquals("SUCCESS", result.status)
        assertTrue(result.toolsExecutedJson.contains("marketing_run_campaign_analyst"))
    }

    @Test
    fun agentRoutesCampaignComparisonRequest() = runTest {
        val (_, repo) = seededRepo()
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        val result = engine.runAgent(
            MarketingAgentEngine.AgentWorkflowRequest("Compare campaign A vs campaign B performance")
        )
        assertNull(result.error)
        assertEquals("SUCCESS", result.status)
    }

    @Test
    fun agentRoutesBudgetUtilizationRequest() = runTest {
        val (_, repo) = seededRepo()
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        val result = engine.runAgent(
            MarketingAgentEngine.AgentWorkflowRequest("What is my budget utilization this week?")
        )
        assertNull(result.error)
        assertEquals("SUCCESS", result.status)
    }

    @Test
    fun agentRoutesReportGenerationRequest() = runTest {
        val (_, repo) = seededRepo()
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        val result = engine.runAgent(
            MarketingAgentEngine.AgentWorkflowRequest("Generate a weekly marketing report")
        )
        assertNull(result.error)
        assertEquals("SUCCESS", result.status)
        assertTrue(result.toolsExecutedJson.contains("marketing_generate_report"))
    }

    @Test
    fun agentPersistsExecutionHistory() = runTest {
        val (dao, repo) = seededRepo()
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        val result = engine.runAgent(
            MarketingAgentEngine.AgentWorkflowRequest("Show campaign performance")
        )
        val rowId = engine.persistExecution(result)
        assertTrue(rowId > 0)
        val persisted = dao.agentExecutions.firstOrNull { it.rowId == rowId }
        assertNotNull(persisted)
        assertEquals("Show campaign performance", persisted?.requestText)
        assertEquals("MARKETING_AGENT", persisted?.agent)
        assertEquals("SUCCESS", persisted?.status)
        assertTrue(persisted?.toolsExecutedJson?.contains("marketing_campaign_summary") == true)
        assertTrue(persisted?.resultSummary?.isNotEmpty() == true)
    }

    @Test
    fun agentLoadsHistoryFromRepository() = runTest {
        val (dao, repo) = seededRepo()
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        engine.runAgent(MarketingAgentEngine.AgentWorkflowRequest("Campaign performance"))
        engine.runAgent(MarketingAgentEngine.AgentWorkflowRequest("Lead intelligence"))
        val history = repo.agentExecutions().let { f ->
            var list = emptyList<AgentExecution>(); f.collect { list = it }; list
        }
        assertEquals(2, history.size)
    }
}
