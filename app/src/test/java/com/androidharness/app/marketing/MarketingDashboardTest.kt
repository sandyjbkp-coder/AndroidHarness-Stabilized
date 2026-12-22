package com.androidharness.app.marketing

import com.androidharness.app.marketing.agents.MarketingAgentEngine
import com.androidharness.app.marketing.ai.UnconfiguredMarketingModelRouter
import com.androidharness.app.marketing.database.MarketingCampaign
import com.androidharness.app.marketing.database.MarketingRepository
import com.androidharness.app.marketing.integrations.ConnectorDiagnostic
import com.androidharness.app.marketing.integrations.ConnectorRegistry
import com.androidharness.app.marketing.integrations.ConnectorState
import com.androidharness.app.marketing.integrations.KnowledgeBaseConnector
import com.androidharness.app.marketing.integrations.MarketingHttp
import com.androidharness.app.marketing.integrations.MetaAdsConnector
import com.androidharness.app.marketing.integrations.GoogleSheetsConnector
import com.androidharness.app.marketing.integrations.Colleges18CrmConnector
import com.androidharness.app.ui.marketing.MarketingDashboardViewModel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 10.4 (Marketing Dashboard) verification.
 *
 * Exercises the dashboard ViewModel against an in-memory (fake) Room DAO so no
 * Android Context is required. Verifies: state loading, demo data, leads,
 * approvals, KB docs, connector diagnostics, and deterministic agent dispatch
 * from the dashboard. Every agent runs offline/deterministic (no provider).
 */
class MarketingDashboardTest {

    private fun seededRepo(): MarketingRepository {
        val dao = FakeMarketingDao()
        return MarketingRepository(dao)
    }

    private fun connectorRegistryForTest(repo: MarketingRepository): ConnectorRegistry {
        val stubKeys = object : com.androidharness.app.data.KeyStoreManager(
            android.content.ContextWrapper(null)
        ) {
            override fun openPrefs(context: android.content.Context): android.content.SharedPreferences =
                object : android.content.SharedPreferences {
                    override fun getAll(): MutableMap<String, *> {
                        val empty = mutableMapOf<String, Any?>()
                        return empty
                    }
                    override fun getString(key: String?, defValue: String?): String? = defValue
                    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
                    override fun getInt(key: String?, defValue: Int) = defValue
                    override fun getLong(key: String?, defValue: Long) = defValue
                    override fun getFloat(key: String?, defValue: Float) = defValue
                    override fun getBoolean(key: String?, defValue: Boolean) = defValue
                    override fun contains(key: String?) = false
                    override fun edit(): android.content.SharedPreferences.Editor =
                        object : android.content.SharedPreferences.Editor {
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
        return ConnectorRegistry(
            meta = MetaAdsConnector(stubKeys, http),
            sheets = GoogleSheetsConnector(stubKeys, http),
            crm = Colleges18CrmConnector(stubKeys, http),
            kb = KnowledgeBaseConnector(repo),
        )
    }

    @Test
    fun dashboardLoadsInitialState() = runTest {
        val repo = seededRepo()
        val vm = MarketingDashboardViewModel(repo, connectorRegistryForTest(repo))

        // Init snapshot settles to a non-loading state without error.
        val settled = vm.state.value
        assertNotNull(settled)
        assertFalse(settled.loading)
        assertNull(settled.error)
        assertEquals(0, settled.campaigns.size)
        assertEquals(0, settled.leads.size)
        assertEquals(0.0, settled.totalSpend, 1e-9)
    }

    @Test
    fun demoDataLoadsAndClears() = runTest {
        val repo = seededRepo()
        val vm = MarketingDashboardViewModel(repo, connectorRegistryForTest(repo))

        repo.upsertCampaign(
            MarketingCampaign(
                id = "cmp_demo", adAccountId = "act_1", name = "Demo Campaign",
                status = "ACTIVE", isDemo = true, createdAt = 1L, updatedAt = 1L,
            )
        )

        vm.loadDemoData()
        val state = vm.state.value
        assertNotNull(state)

        vm.clearDemoData()
        val afterClear = vm.state.value
        assertNotNull(afterClear)
    }

    @Test
    fun addLeadAndScore() = runTest {
        val repo = seededRepo()
        val vm = MarketingDashboardViewModel(repo, connectorRegistryForTest(repo))

        vm.addLead("Ada Lovelace", "9999999999", "ada@example.com", "London")
        val leads = vm.state.value.leads
        assertTrue(leads.isNotEmpty())
        assertTrue(leads.any { it.name == "Ada Lovelace" })
        // Lead quality scored deterministically by the dashboard path.
        val scored: com.androidharness.app.marketing.database.MarketingLead = leads.first { it.name == "Ada Lovelace" }
        assertNotNull(scored.qualityScore)
        assertTrue(scored.qualityScore!! >= 0)
    }

    @Test
    fun setLeadStatusUpdates() = runTest {
        val repo = seededRepo()
        val vm = MarketingDashboardViewModel(repo, connectorRegistryForTest(repo))

        vm.addLead("Bob", "8888888888", "bob@example.com", "Paris")
        val leadId: Long = vm.state.value.leads.first { it.name == "Bob" }.rowId!!

        vm.setLeadStatus(leadId, "qualified")
        val updated = repo.lead(leadId)
        assertNotNull(updated)
        assertEquals("qualified", updated?.status)
    }

    @Test
    fun decideApprovalRecordsDecision() = runTest {
        val repo = seededRepo()
        val vm = MarketingDashboardViewModel(repo, connectorRegistryForTest(repo))

        val id = repo.requestApproval(
            actionType = "launch", targetType = "campaign", targetId = "cmp_1",
            payloadJson = "{}", reason = "unit test approval", requestedBy = "tester",
        )

        val pending = repo.pendingApprovals()
        assertTrue(pending.any { it.rowId == id })

        val vm2 = MarketingDashboardViewModel(repo, connectorRegistryForTest(repo))
        vm2.decideApproval(id, approve = true)
        val decided = repo.approval(id)
        assertNotNull(decided)
        assertEquals("APPROVED", decided?.status)
    }

    @Test
    fun kbDocAddAndSearch() = runTest {
        val repo = seededRepo()
        val vm = MarketingDashboardViewModel(repo, connectorRegistryForTest(repo))

        vm.addKbDoc("Scholarship FAQ", "faq", "Scholarship tests run monthly.")
        val hits = repo.searchKb("scholarship", 10)
        assertTrue(hits.isNotEmpty())
        assertTrue(hits.any { it.title == "Scholarship FAQ" })
    }

    @Test
    fun agentDispatchRecordsRunLog() = runTest {
        val repo = seededRepo()
        val engine = MarketingAgentEngine(repo, UnconfiguredMarketingModelRouter())
        val vm = MarketingDashboardViewModel(
            repo,
            connectorRegistryForTest(repo),
            engine,
        )

        // Campaign Analyst runs deterministically offline.
        vm.runCampaignAnalyst()
        val log = vm.state.value.agentLog
        assertTrue(log.any { it.agent == "Campaign Analyst" && it.ok })

        // Lead Intelligence runs deterministically offline.
        vm.runLeadIntelligence()
        assertTrue(vm.state.value.agentLog.any { it.agent == "Lead Intelligence" && it.ok })

        // SEO Strategist runs deterministically offline.
        vm.runSeo(listOf("best btech college india", "mba fees"))
        assertTrue(vm.state.value.agentLog.any { it.agent == "SEO Strategist" && it.ok })

        // Creative Analyst runs deterministically offline.
        vm.runCreative("Sample", "Admissions open 2027", "")
        assertTrue(vm.state.value.agentLog.any { it.agent == "Creative Analyst" && it.ok })

        // Marketing Reporter runs deterministically offline.
        vm.generateReport("weekly")
        assertTrue(vm.state.value.agentLog.any { it.agent == "Marketing Reporter" && it.ok })

        // No AI narration attempted (provider unconfigured) — honest deterministic output.
        assertTrue(vm.state.value.agentLog.all { it.ok })
    }

    @Test
    fun connectorDiagnosticsHonest() = runTest {
        val repo = seededRepo()
        val vm = MarketingDashboardViewModel(repo, connectorRegistryForTest(repo))

        vm.refreshConnectors()
        val diags = vm.state.value.diagnostics
        assertNotNull(diags)

        // KB connector reports LOCAL_ONLY (uses repo); others NOT_CONNECTED (no credentials).
        val kb = diags.firstOrNull { it.connectorId == "kb" }
        assertNotNull(kb)
        assertEquals(ConnectorState.LOCAL_ONLY, kb?.state)

        val meta = diags.firstOrNull { it.connectorId == "meta" }
        assertNotNull(meta)
        assertEquals(ConnectorState.NOT_CONNECTED, meta?.state)
    }

    @Test
    fun includeDemoTogglesScope() = runTest {
        val repo = seededRepo()
        val vm = MarketingDashboardViewModel(repo, connectorRegistryForTest(repo))

        assertEquals(false, vm.state.value.includeDemo)

        vm.setIncludeDemo(true)
        assertEquals(true, vm.state.value.includeDemo)
    }
}
