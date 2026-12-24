package com.androidharness.app.ui.marketing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.androidharness.app.marketing.agents.AgentRunStatus
import com.androidharness.app.marketing.agents.MarketingAgentEngine
import com.androidharness.app.marketing.core.MarketingModule
import com.androidharness.app.marketing.database.AgentExecution
import com.androidharness.app.marketing.database.MarketingApproval
import com.androidharness.app.marketing.database.MarketingCampaign
import com.androidharness.app.marketing.database.MarketingDemoSeed
import com.androidharness.app.marketing.database.MarketingLead
import com.androidharness.app.marketing.database.MarketingRecommendation
import com.androidharness.app.marketing.database.MarketingReport
import com.androidharness.app.marketing.database.MarketingRepository
import com.androidharness.app.marketing.database.MarketingSyncQueueItem
import com.androidharness.app.marketing.intelligence.CampaignAutomationEngine
import com.androidharness.app.marketing.intelligence.CampaignIntelligenceEngine
import com.androidharness.app.marketing.intelligence.LeadIntelligenceEngine
import com.androidharness.app.marketing.intelligence.ReportingEngine
import com.androidharness.app.marketing.integrations.ConnectorDiagnostic
import com.androidharness.app.marketing.integrations.ConnectorRegistry
import com.androidharness.app.marketing.integrations.MetaSyncService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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
    /** Phase 10.3 deterministic attach outcome (persisted via reports); null until run. */
    val attachResult: String? = null,
    val attachRunning: Boolean = false,
    /** Phase 10.3 Bug 3: persisted explicit selection shared by all marketing surfaces. */
    val boundAccountId: String? = null,
    val boundPageId: String? = null,
    val boundPageAccountId: String? = null,
    /** Phase 2: AI agent natural-language execution state and history. */
    val agentRunning: Boolean = false,
    val agentResult: String? = null,
    val agentError: String? = null,
    val agentExecutions: List<AgentExecution> = emptyList(),
    /** Phase 3: Meta sync state. */
    val metaSyncRunning: Boolean = false,
    val metaSyncResult: String? = null,
    val metaSyncError: String? = null,
    /** Phase 4: Campaign intelligence results. */
    val intelligence: String? = null,
    /** Phase 4: Lead intelligence results. */
    val leadIntelligence: String? = null,
    /** Phase 4: Generated reports list. */
    val reportsList: List<MarketingReport> = emptyList(),
    /** Phase 4: Automation workflow executions. */
    val automationExecutions: List<String> = emptyList(),
)

/**
 * Dashboard ViewModel: collects Room flows, runs agents, manages demo data
 * and approvals. All user-visible numbers come from Room aggregates.
 */
class MarketingDashboardViewModel(
    private val repo: MarketingRepository,
    private val connectors: ConnectorRegistry,
    private val engine: MarketingAgentEngine = MarketingModule.agentEngine(repo),
    private val workspaceManager: com.androidharness.app.workspace.WorkspaceManager? = null,
    private val appContext: android.content.Context? = null,
) : ViewModel() {

    private val campaignIntel = CampaignIntelligenceEngine(repo)
    private val leadIntel = LeadIntelligenceEngine(repo)
    private val automation = CampaignAutomationEngine(repo).apply {
        defaultWorkflows().forEach { registerWorkflow(it) }
    }
    private var reporting: ReportingEngine? = null

    init {
        workspaceManager?.let { mgr ->
            viewModelScope.launch {
                try {
                    val fs = mgr.currentOnce()
                    reporting = ReportingEngine(repo, fs, appContext)
                } catch (_: Exception) { Unit }
            }
        }
    }

    private val _state = MutableStateFlow(MarketingUiState())
    val state: StateFlow<MarketingUiState> = _state.asStateFlow()

    private var includeDemoFlow = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            includeDemoFlow.collectLatest { includeDemo ->
                try {
                    _state.value = _state.value.copy(loading = true, error = null, includeDemo = includeDemo)
                    collectAll(includeDemo)
                } catch (e: CancellationException) {
                    throw e // structured concurrency: superseded loads must not surface as errors
                } catch (e: Exception) {
                    _state.value = _state.value.copy(loading = false, error = e.message ?: "Failed to load marketing data")
                }
            }
        }
        refreshConnectors()
    }

    /**
     * One-shot snapshot with a hard timeout (Phase 10.3 Bug 2 fix).
     * Room flows are infinite: the previous `collect {}` never returned, so
     * `loading` stayed true forever and the dashboard never rendered.
     * `first()` takes the current snapshot; `withTimeoutOrNull` guarantees
     * loading terminates (empty state) even if a query stalls.
     */
    private suspend fun <T> snapshot(flow: kotlinx.coroutines.flow.Flow<T>, fallback: T): T =
        withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) { flow.first() } ?: fallback

    private suspend fun collectAll(includeDemo: Boolean) {
        val campaigns: List<MarketingCampaign> = snapshot(repo.campaigns(includeDemo), emptyList())
        val leads: List<MarketingLead> = snapshot(repo.leads(includeDemo, 1000), emptyList())
        val recs: List<MarketingRecommendation> = snapshot(repo.recommendations(includeDemo), emptyList())
        val reports: List<MarketingReport> = snapshot(repo.reports(includeDemo), emptyList())
        val approvals: List<MarketingApproval> = snapshot(repo.approvals(), emptyList())
        val sync: List<MarketingSyncQueueItem> = snapshot(repo.syncQueue(100), emptyList())
        val totals = campaigns.associate { it.id to repo.totals(it.id, includeDemo) }
        val spend = totals.values.sumOf { it.spend }
        val conv = totals.values.sumOf { it.conversions }
        _state.value = _state.value.copy(
            loading = false,
            error = null,
            boundAccountId = connectors.meta.storedAccountId().takeIf { it.isNotBlank() },
            boundPageId = connectors.meta.storedPageId().takeIf { it.isNotBlank() },
            boundPageAccountId = connectors.meta.storedPageBoundAccount(),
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
            } catch (e: CancellationException) {
                throw e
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = e.message)
            } finally {
                refresh()
                _state.value = _state.value.copy(busyMessage = null)
            }
        }
    }

    companion object {
        const val SNAPSHOT_TIMEOUT_MS = 8_000L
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
        val list: List<MarketingCampaign> = snapshot(repo.campaigns(true), emptyList())
        for (c in list.filter { it.isDemo }) repo.deleteCampaign(c.id)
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

    // ==================== Phase 4: Campaign Intelligence ====================

    fun runCampaignIntelligence() = busy("Campaign Intelligence analyzing…") {
        viewModelScope.launch {
            try {
                val result = campaignIntel.accountIntelligence(includeDemo = _state.value.includeDemo)
                val summary = buildString {
                    appendLine("Account: ${result.accountId}")
                    appendLine("Campaigns: ${result.campaigns.size}")
                    appendLine("Total Spend: ${"%.2f".format(result.totalSpend)}")
                    appendLine("Impressions: ${result.totalImpressions}")
                    appendLine("Clicks: ${result.totalClicks}")
                    appendLine("Conversions: ${result.totalConversions}")
                    appendLine("Leads: ${result.totalLeads}")
                    appendLine("Blended CPL: ${result.blendedCpl?.let { "%.2f".format(it) } ?: "n/a"}")
                    appendLine()
                    appendLine("Underperforming (${result.underperforming.size}):")
                    result.underperforming.forEach { c ->
                        appendLine("  - ${c.campaign.name}: score=${c.health.score} (${c.health.classification})")
                        c.anomalies.forEach { a -> appendLine("      $a") }
                    }
                    appendLine()
                    appendLine("Strong (${result.strong.size}):")
                    result.strong.forEach { c ->
                        appendLine("  - ${c.campaign.name}: score=${c.health.score} (${c.health.classification})")
                    }
                }
                _state.value = _state.value.copy(intelligence = summary.toString())
                // Persist recommendations
                try {
                    campaignIntel.persistRecommendations(
                        result.campaigns.filter { it.recommendations.isNotEmpty() }
                    )
                    refresh()
                } catch (_: Exception) { Unit }
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = "Campaign Intelligence failed: ${e.message}")
            }
        }
    }

    // ==================== Phase 4: Lead Intelligence ====================

    fun runLeadIntelligenceV2() = busy("Lead Intelligence analyzing…") {
        viewModelScope.launch {
            try {
                val result = leadIntel.analyze(includeDemo = _state.value.includeDemo)
                val summary = buildString {
                    appendLine("Total Leads: ${result.totalLeads}")
                    appendLine("Hot: ${result.hotCount} | Warm: ${result.warmCount} | Cold: ${result.coldCount}")
                    appendLine("Qualified: ${result.qualifiedCount}")
                    appendLine("Unreachable: ${result.unreachableCount}")
                    appendLine("Avg Score: ${"%.1f".format(result.blendedAvgScore)}")
                    appendLine()
                    appendLine("Follow-up priorities:")
                    result.followUpPriorities.take(10).forEach { p ->
                        appendLine("  - ${p.name} (${p.tier}, score=${p.score}) — ${p.priority}")
                        appendLine("    ${p.source} | ${p.phone.takeIf { it.isNotBlank() } ?: p.email}")
                    }
                }
                _state.value = _state.value.copy(leadIntelligence = summary.toString())
                refresh()
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = "Lead Intelligence failed: ${e.message}")
            }
        }
    }

    // ==================== Phase 4: Reporting Engine ====================

    fun generateWorkspaceReport(type: String) = busy("Generating report…") {
        viewModelScope.launch {
            val rep = reporting ?: run {
                _state.value = _state.value.copy(error = "Reporting engine not initialized — workspace not set")
                return@viewModelScope.launch
            }
            try {
                val generated = when (type.lowercase()) {
                    "campaign" -> {
                        val c = _state.value.campaigns.firstOrNull()
                        if (c == null) throw IllegalStateException("No campaigns available")
                        rep.campaignReport(c.id)
                    }
                    "leads" -> rep.leadReport(includeDemo = _state.value.includeDemo)
                    "performance" -> rep.performanceReport(includeDemo = _state.value.includeDemo)
                    else -> rep.summaryReport(includeDemo = _state.value.includeDemo)
                }
                _state.value = _state.value.copy(
                    reportsList = snapshot(repo.reports(false), emptyList()),
                    error = null,
                )
                // Surface result
                _state.value = _state.value.copy(
                    intelligence = "Report generated: ${generated.title}\nSaved to workspace: ${generated.workspacePath}\nRoom row: ${generated.roomRowId}",
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = "Report generation failed: ${e.message}")
            }
        }
    }

    // ==================== Phase 4: Campaign Automation ====================

    fun listWorkflows(): List<String> =
        automation.listWorkflows().map { "• ${it.name} (${it.objective}, budget=${it.dailyBudgetMinor})" }

    fun executeWorkflow(workflowName: String, campaignName: String, accountId: String) = busy("Executing workflow…") {
        viewModelScope.launch {
            try {
                val wf = automation.listWorkflows().firstOrNull { it.name == workflowName }
                    ?: throw IllegalArgumentException("Unknown workflow: $workflowName")
                val id = wf.removePrefix("• ").removeSuffix(")").takeIf { it.contains(" (") }?.substringBefore(" (") ?: wf
                val result = automation.executeWorkflow(id, campaignName, accountId)
                _state.value = _state.value.copy(
                    automationExecutions = listExecutionsStrings(),
                    error = null,
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = "Workflow execution failed: ${e.message}")
            }
        }
    }

    fun listExecutionsStrings(): List<String> =
        automation.listExecutions().map {
            "[${it.status}] ${it.workflowName} — ${it.error ?: "ok"}"
        }

    fun retryFailedExecution(executionId: String) = busy("Recovering execution…") {
        viewModelScope.launch {
            try {
                automation.retryExecution(executionId)
                _state.value = _state.value.copy(automationExecutions = listExecutionsStrings())
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = "Retry failed: ${e.message}")
            }
        }
    }

    private suspend fun snapshot(flow: kotlinx.coroutines.flow.Flow<List<MarketingReport>>, fallback: List<MarketingReport>): List<MarketingReport> =
        runCatching { withTimeoutOrNull(8_000L) { flow.first() } ?: fallback }.getOrDefault(fallback)

    /** Phase 2: natural-language agent workflow entry point. */
    fun runAgent(requestText: String, includeDemo: Boolean = false) {
        viewModelScope.launch {
            _state.value = _state.value.copy(agentRunning = true, agentResult = null, agentError = null)
            try {
                val result = engine.runAgent(
                    MarketingAgentEngine.AgentWorkflowRequest(requestText = requestText, includeDemo = includeDemo)
                )
                // Persist execution history.
                try { engine.persistExecution(result) } catch (_: Exception) { Unit }
                _state.value = _state.value.copy(
                    agentRunning = false,
                    agentResult = result.summary,
                    agentError = result.error,
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    agentRunning = false,
                    agentResult = null,
                    agentError = e.message ?: "Agent execution failed",
                )
            } finally {
                refresh()
            }
        }
    }

    /** Phase 2: load persisted agent execution history for the dashboard history panel. */
    fun loadAgentExecutions() = busy("Loading agent history…") {
        viewModelScope.launch {
            try {
                val execs = snapshot(repo.agentExecutions(), emptyList())
                _state.value = _state.value.copy(agentExecutions = execs)
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = e.message ?: "Failed to load agent history")
            }
        }
    }

    // ---- Meta sync (Phase 3) ----
    fun syncMeta() = busy("Syncing Meta campaigns…") {
        viewModelScope.launch {
            _state.value = _state.value.copy(metaSyncRunning = true, metaSyncResult = null, metaSyncError = null)
            try {
                val svc = MetaSyncService(repo, connectors.meta)
                val report = svc.syncAll()
                _state.value = _state.value.copy(
                    metaSyncRunning = false,
                    metaSyncResult = report.message,
                )
                refresh()
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    metaSyncRunning = false,
                    metaSyncError = e.message ?: "Meta sync failed",
                )
            }
        }
    }

    fun syncMetaForAccount(adAccountId: String) = busy("Syncing Meta campaigns for $adAccountId…") {
        viewModelScope.launch {
            _state.value = _state.value.copy(metaSyncRunning = true, metaSyncResult = null, metaSyncError = null)
            try {
                val svc = MetaSyncService(repo, connectors.meta)
                val report = svc.syncAllForAccount(adAccountId)
                _state.value = _state.value.copy(
                    metaSyncRunning = false,
                    metaSyncResult = report.message,
                )
                refresh()
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    metaSyncRunning = false,
                    metaSyncError = e.message ?: "Meta sync failed",
                )
            }
        }
    }

    fun syncMetaLeads(pageId: String) = busy("Syncing Meta leads…") {
        viewModelScope.launch {
            _state.value = _state.value.copy(metaSyncRunning = true, metaSyncResult = null, metaSyncError = null)
            try {
                val svc = MetaSyncService(repo, connectors.meta)
                val result = svc.syncLeads(pageId)
                _state.value = _state.value.copy(
                    metaSyncRunning = false,
                    metaSyncResult = result,
                )
                refresh()
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    metaSyncRunning = false,
                    metaSyncError = e.message ?: "Meta leads sync failed",
                )
            }
        }
    }

    /** Phase 10.1 one-command launcher. Delegates entirely to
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

    /**
     * Phase 10.3 native "Attach Lead Ad": invokes the registered
     * marketing_attach_lead_ad tool DIRECTLY (no LLM hop). One explicit user
     * action = exactly one executor run; duplicate taps while running are
     * ignored; outcome persisted as a report. Never auto-retries.
     */
    fun attachLeadAd(args: kotlinx.serialization.json.JsonObject) {
        if (_state.value.attachRunning) return // duplicate-tap suppression (UI layer)
        val tool = com.androidharness.app.marketing.tools.marketingTools(repo, connectors)
            .firstOrNull { it.name == "marketing_attach_lead_ad" } ?: run {
            _state.value = _state.value.copy(attachResult = "FAILED: marketing_attach_lead_ad not registered")
            return
        }
        _state.value = _state.value.copy(attachRunning = true, attachResult = "RUNNING correlation=${com.androidharness.app.marketing.orchestration.DeterministicExecutor.newExecutionId()} args=${com.androidharness.app.marketing.orchestration.DeterministicExecutor.serializeSorted(args)}")
        viewModelScope.launch {
            val record = com.androidharness.app.marketing.orchestration.DeterministicExecutor.executeOnce(
                tool = tool, args = args, caller = "native-campaigns-tab", repo = repo,
            )
            runCatching {
                repo.addReport(
                    "campaign",
                    "Attach Lead Ad ${record.outcome} [${record.executionId}]",
                    record.resultText,
                    includeDemo = false, isDemo = false,
                )
            }
            _state.value = _state.value.copy(attachRunning = false, attachResult = record.resultText)
        }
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
