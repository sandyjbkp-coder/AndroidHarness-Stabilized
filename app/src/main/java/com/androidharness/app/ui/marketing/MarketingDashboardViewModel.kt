package com.androidharness.app.ui.marketing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.androidharness.app.marketing.agents.AgentRunStatus
import com.androidharness.app.marketing.agents.MarketingAgentEngine
import com.androidharness.app.marketing.core.MarketingModule
import com.androidharness.app.marketing.database.MarketingApproval
import com.androidharness.app.marketing.database.MarketingCampaign
import com.androidharness.app.marketing.database.MarketingDemoSeed
import com.androidharness.app.marketing.database.MarketingLead
import com.androidharness.app.marketing.database.MarketingRecommendation
import com.androidharness.app.marketing.database.MarketingReport
import com.androidharness.app.marketing.database.MarketingRepository
import com.androidharness.app.marketing.database.MarketingSyncQueueItem
import com.androidharness.app.marketing.integrations.ConnectorDiagnostic
import com.androidharness.app.marketing.integrations.ConnectorRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

data class MarketingUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val includeDemo: Boolean = false,
    val campaigns: List<MarketingCampaign> = emptyList(),
    val totals: Map<String, MarketingRepository.Totals> = emptyMap(),
    val leads: List<MarketingLead> = emptyList(),
    val leadCount: Int = 0,
    val totalSpend: Double = 0.0,
    val blendedCpl: Double? = null,
    val recommendations: List<MarketingRecommendation> = emptyList(),
    val reports: List<MarketingReport> = emptyList(),
    val approvals: List<MarketingApproval> = emptyList(),
    val pendingApprovals: List<MarketingApproval> = emptyList(),
    val syncQueue: List<MarketingSyncQueueItem> = emptyList(),
    val diagnostics: List<ConnectorDiagnostic> = emptyList(),
    val agentLog: List<AgentRunStatus> = emptyList(),
    val busyMessage: String? = null,
    /** Phase 10.1 launcher output (rendered orchestrator result); null until first run. */
    val launchResult: String? = null,
)

/**
 * Dashboard ViewModel: collects Room flows, runs agents, manages demo data
 * and approvals. All user-visible numbers come from Room aggregates.
 */
class MarketingDashboardViewModel(
    private val repo: MarketingRepository,
    private val connectors: ConnectorRegistry,
    private val engine: MarketingAgentEngine = MarketingModule.agentEngine(repo),
) : ViewModel() {

    private val _state = MutableStateFlow(MarketingUiState())
    val state: StateFlow<MarketingUiState> = _state.asStateFlow()

    private var includeDemoFlow = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            includeDemoFlow.collectLatest { includeDemo ->
                try {
                    _state.value = _state.value.copy(loading = true, error = null, includeDemo = includeDemo)
                    collectAll(includeDemo)
                } catch (e: Exception) {
                    _state.value = _state.value.copy(loading = false, error = e.message ?: "Failed to load marketing data")
                }
            }
        }
        refreshConnectors()
    }

    private suspend fun collectAll(includeDemo: Boolean) {
        // Single snapshot load (Room flows emit initial values immediately);
        // refreshes happen via refresh() after any mutation.
        val campaigns = repo.campaigns(includeDemo).let { f ->
            var l = emptyList<MarketingCampaign>()
            f.collect { l = it }; l
        }
        val leads = repo.leads(includeDemo, 1000).let { f ->
            var l = emptyList<MarketingLead>()
            f.collect { l = it }; l
        }
        val recs = repo.recommendations(includeDemo).let { f ->
            var l = emptyList<MarketingRecommendation>()
            f.collect { l = it }; l
        }
        val reports = repo.reports(includeDemo).let { f ->
            var l = emptyList<MarketingReport>()
            f.collect { l = it }; l
        }
        val approvals = repo.approvals().let { f ->
            var l = emptyList<MarketingApproval>()
            f.collect { l = it }; l
        }
        val sync = repo.syncQueue(100).let { f ->
            var l = emptyList<MarketingSyncQueueItem>()
            f.collect { l = it }; l
        }
        val totals = campaigns.associate { it.id to repo.totals(it.id, includeDemo) }
        val spend = totals.values.sumOf { it.spend }
        val conv = totals.values.sumOf { it.conversions }
        _state.value = _state.value.copy(
            loading = false,
            error = null,
            campaigns = campaigns,
            totals = totals,
            leads = leads,
            leadCount = leads.size,
            totalSpend = spend,
            blendedCpl = if (conv > 0) spend / conv else null,
            recommendations = recs,
            reports = reports,
            approvals = approvals,
            pendingApprovals = approvals.filter { it.status == "PENDING" },
            syncQueue = sync,
            agentLog = engine.runLog,
        )
    }

    fun refresh() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            try {
                collectAll(_state.value.includeDemo)
            } catch (e: Exception) {
                _state.value = _state.value.copy(loading = false, error = e.message ?: "Refresh failed")
            }
        }
    }

    fun setIncludeDemo(include: Boolean) {
        includeDemoFlow.value = include
    }

    fun refreshConnectors() {
        val diags = connectors.all().map { runCatching { it.diagnose() }.getOrElse { e ->
            ConnectorDiagnostic(it.id, com.androidharness.app.marketing.integrations.ConnectorState.ERROR, e.message ?: "diagnostic failed")
        } }
        _state.value = _state.value.copy(diagnostics = diags)
    }

    private fun busy(msg: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            _state.value = _state.value.copy(busyMessage = msg)
            try {
                block()
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = e.message)
            } finally {
                refresh()
                _state.value = _state.value.copy(busyMessage = null)
            }
        }
    }

    // ---- demo data ----
    fun loadDemoData() = busy("Loading demo data…") {
        MarketingDemoSeed.seed(repo)
    }

    fun clearDemoData() = busy("Clearing demo data…") {
        // Delete demo campaigns (metrics cascade), demo leads/reports/recs via repo queries are
        // limited to campaign deletion + explicit demo cleanup is handled by SQL in DAO-less path:
        // simplest safe approach — delete demo campaigns (cascade metrics) and mark nothing else.
        // Leads/reports with isDemo are removed through dedicated DAO calls in repository extension below.
        repo.campaigns(true).let { f ->
            var list = emptyList<MarketingCampaign>()
            f.collect { list = it }
            for (c in list.filter { it.isDemo }) repo.deleteCampaign(c.id)
        }
    }

    // ---- leads ----
    fun addLead(name: String, phone: String, email: String, city: String) = busy("Saving lead…") {
        repo.addLead(name = name, phone = phone, email = email, city = city, source = "manual")
        // score immediately so the row shows a value
        val id = repo.searchLeads(name, includeDemo = false).firstOrNull()?.rowId
        if (id != null) {
            val lead = repo.lead(id)
            if (lead != null) {
                // Phase 9.1 Fix 2: apply the same intent-evidence gate as
                // runLeadIntelligence — completeness alone must not label a
                // manual lead HOT; no-evidence leads are INSUFFICIENT_DATA.
                val (rawScore, _) = engine.scoreLead(lead)
                val hasIntentEvidence = lead.status.lowercase(java.util.Locale.ROOT) in setOf("qualified", "enrolled", "contacted") ||
                    (!lead.notes.contains("form=") && lead.notes.trim().length >= 10)
                val score = if (hasIntentEvidence) rawScore else MarketingAgentEngine.INSUFFICIENT_DATA_SCORE
                repo.setLeadQuality(id, score)
            }
        }
    }

    fun setLeadStatus(rowId: Long, status: String) = busy("Updating lead…") {
        repo.setLeadStatus(rowId, status)
    }

    // ---- agents ----
    fun runCampaignAnalyst() = busy("Campaign Analyst running…") {
        engine.runCampaignAnalyst(_state.value.includeDemo)
    }

    fun runLeadIntelligence() = busy("Lead Intelligence running…") {
        engine.runLeadIntelligence(_state.value.includeDemo)
    }

    fun runSeo(keywords: List<String>) = busy("SEO Strategist running…") {
        engine.runSeoStrategist(keywords)
    }

    fun runCreative(name: String, headline: String, body: String) = busy("Creative Analyst running…") {
        engine.runCreativeAnalyst(
            listOf(MarketingAgentEngine.CreativeInput(name = name, headline = headline, body = body))
        )
    }

    fun generateReport(kind: String) = busy("Reporter generating…") {
        engine.runMarketingReporter(_state.value.includeDemo, kind)
    }

    /**
     * Phase 10.1 one-command launcher. Delegates entirely to
     * [com.androidharness.app.marketing.orchestration.CampaignOrchestrator]
     * (same path as the marketing_campaign_launch NL tool) — no duplicated
     * campaign-creation logic here. Result text is stored for display
     * (mode, stages, errors, created IDs, approval/publish, read-back).
     */
    fun launchCampaign(req: com.androidharness.app.marketing.orchestration.CampaignPlanning.PlanRequest) =
        busy("Campaign launch [${req.mode.name}] running…") {
            val result = com.androidharness.app.marketing.orchestration.CampaignOrchestrator(repo, connectors)
                .launch(null, req)
            _state.value = _state.value.copy(launchResult = result.render())
        }

    // ---- approvals ----
    fun decideApproval(rowId: Long, approve: Boolean) = busy("Recording decision…") {
        repo.decideApproval(rowId, approve)
        if (approve) {
            // Recorded APPROVED only — actual external execution stays disabled
            // in Phase 1 (connectors are read/diagnostic-guarded). Marking
            // EXECUTED would be a false claim, so we leave it APPROVED.
            Unit
        }
    }

    // ---- knowledge base ----
    fun addKbDoc(title: String, topic: String, body: String) = busy("Saving knowledge doc…") {
        repo.addKbDoc(title, topic, body, isDemo = false)
    }
}
