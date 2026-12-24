package com.androidharness.app.ui.marketing

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.AssignmentTurnedIn
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.IntegrationInstructions
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
    import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.put
import com.androidharness.app.marketing.database.MarketingApproval
import com.androidharness.app.marketing.database.MarketingCampaign
import com.androidharness.app.marketing.database.MarketingDemoSeed
import com.androidharness.app.marketing.database.MarketingLead
import com.androidharness.app.marketing.database.MarketingMetric
import com.androidharness.app.marketing.database.MarketingRecommendation
import com.androidharness.app.marketing.database.MarketingReport
import com.androidharness.app.marketing.integrations.ConnectorState
import kotlinx.coroutines.launch

/**
 * Marketing Intelligence dashboard (Phase 1).
 *
 * Sections: Overview · Campaigns · Leads · SEO · Creative · Reports ·
 * Agents · Approvals · Integrations · Settings.
 *
 * Data honesty rules enforced in UI:
 * - Everything renders from Room (no hardcoded performance numbers).
 * - Demo data lives behind an explicit toggle and is labelled DEMO everywhere.
 * - Connectors show NOT CONNECTED until credentials really exist.
 * - External writes exist only as approval requests (queue + decide).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarketingDashboardScreen(
    viewModel: MarketingDashboardViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val scope = rememberCoroutineScope()
    var selectedTab by remember { mutableStateOf(0) }

    val tabs = listOf(
        "Overview" to Icons.Outlined.Dashboard,
        "Campaigns" to Icons.Outlined.Campaign,
        "Leads" to Icons.Outlined.Group,
        "SEO" to Icons.Outlined.Search,
        "Creative" to Icons.Outlined.Brush,
        "Reports" to Icons.Outlined.Description,
        "Agents" to Icons.Outlined.SmartToy,
        "Approvals" to Icons.Outlined.AssignmentTurnedIn,
        "Integrations" to Icons.Outlined.IntegrationInstructions,
        "Settings" to Icons.Outlined.Settings,
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Marketing Intelligence", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (state.includeDemo) "Including DEMO sample data" else "Real business data only",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        // Phase 10.3 Bug 3: same persisted selection everywhere.
                        Text(
                            "Account: ${state.boundAccountId ?: "none selected"} · Page: ${state.boundPageId ?: "none selected"}" +
                                (state.boundPageId?.let { pid ->
                                    val stale = state.boundPageAccountId != null && state.boundAccountId != null &&
                                        com.androidharness.app.marketing.integrations.AdAccountContext.normalize(state.boundPageAccountId) !=
                                        com.androidharness.app.marketing.integrations.AdAccountContext.normalize(state.boundAccountId)
                                    if (stale) " (STALE binding — re-select Page in Settings)" else ""
                                } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.boundPageId == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = selectedTab) {
                tabs.forEachIndexed { i, (label, icon) ->
                    Tab(
                        selected = selectedTab == i,
                        onClick = { selectedTab = i },
                        icon = { Icon(icon, contentDescription = label) },
                        text = { Text(label, maxLines = 1) },
                    )
                }
            }

            when {
                state.loading -> CenteredMessage("Loading marketing data…", loading = true)
                state.error != null -> ErrorCard(state.error!!) { viewModel.refresh() }
                else -> {
                    when (selectedTab) {
                        0 -> OverviewTab(state) { selectedTab = it }
                        1 -> CampaignsTab(state, viewModel)
                        2 -> LeadsTab(state, viewModel)
                        3 -> SeoTab(state, viewModel)
                        4 -> CreativeTab(state, viewModel)
                        5 -> ReportsTab(state, viewModel)
                        6 -> AgentsTab(state, viewModel)
                        7 -> ApprovalsTab(state, viewModel)
                        8 -> IntegrationsTab(state, viewModel)
                        9 -> SettingsTab(state, viewModel)
                    }
                }
            }
        }
    }
}

@Composable
private fun CenteredMessage(text: String, loading: Boolean = false) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (loading) {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ErrorCard(message: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.BugReport, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Something went wrong", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(8.dp))
                Text(message, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onRetry) { Text("Retry") }
            }
        }
    }
}

@Composable
private fun EmptyState(title: String, body: String, action: (@Composable () -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (action != null) {
            Spacer(Modifier.height(16.dp))
            action()
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

private fun fmt(n: Double): String = "%.2f".format(n)

// ---------------------------------------------------------------------
// Tabs
// ---------------------------------------------------------------------

@Composable
private fun OverviewTab(state: MarketingUiState, goToTab: (Int) -> Unit) {
    LazyColumn(Modifier.fillMaxSize().padding(12.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                KpiCard("Spend", state.totalSpend.let { if (it == 0.0) "—" else fmt(it) }, Modifier.weight(1f))
                KpiCard("Leads", state.leadCount.toString(), Modifier.weight(1f))
                KpiCard("CPL", state.blendedCpl?.let { fmt(it) } ?: "—", Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                KpiCard("Campaigns", state.campaigns.size.toString(), Modifier.weight(1f))
                KpiCard("Pending approvals", state.pendingApprovals.size.toString(), Modifier.weight(1f))
                KpiCard("Recommendations", state.recommendations.size.toString(), Modifier.weight(1f))
            }
        }
        item {
            Spacer(Modifier.height(12.dp))
            if (state.campaigns.isEmpty() && state.leadCount == 0) {
                EmptyState(
                    title = "No marketing data yet",
                    body = "Connect Meta Ads / Sheets / CRM, or load explicit DEMO samples to explore the dashboard offline.",
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { goToTab(9) }) { Text("Open settings") }
                        OutlinedButton(onClick = { goToTab(8) }) { Text("Integrations") }
                    }
                }
            } else {
                SectionCard("Quick actions") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        Button(onClick = { goToTab(6) }) { Text("Run agents") }
                        OutlinedButton(onClick = { goToTab(5) }) { Text("Generate report") }
                        OutlinedButton(onClick = { goToTab(7) }) { Text("Approval queue") }
                    }
                }
                if (state.recommendations.isNotEmpty()) {
                    SectionCard("Latest recommendations") {
                        state.recommendations.take(5).forEach { r ->
                            RecommendationRow(r)
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KpiCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun CampaignsTab(state: MarketingUiState, vm: MarketingDashboardViewModel) {
    var objective by remember { mutableStateOf("") }
    var campaignName by remember { mutableStateOf("") }
    var budgetMinor by remember { mutableStateOf("50000") }
    var mode by remember { mutableStateOf(com.androidharness.app.marketing.orchestration.ExecutionMode.APPROVAL) }
    var primaryText by remember { mutableStateOf("") }
    var headline by remember { mutableStateOf("") }
    var privacyUrl by remember { mutableStateOf("") }
    // Phase 10.3 deterministic attach (existing approval-approved objects).
    var attachAdsetId by remember { mutableStateOf("120251772505110629") }
    var attachCampaignId by remember { mutableStateOf("120251772504730629") }
    var attachFormId by remember { mutableStateOf("1647038573834691") }
    var attachMessage by remember { mutableStateOf("Interested in learning more? Fill this short form and our admissions team will get back to you.") }
    var attachHeadline by remember { mutableStateOf("Get in touch") }
    LazyColumn(Modifier.fillMaxSize().padding(12.dp)) {
        item {
            SectionCard("Attach Lead Ad — deterministic (no LLM)") {
                Text(
                    "Invokes marketing_attach_lead_ad directly with the exact arguments below. One tap = one run; duplicate taps ignored; never auto-retries. Creates at most one PAUSED ad on the existing ad set. Does not execute approval #19.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.OutlinedTextField(value = attachAdsetId, onValueChange = { attachAdsetId = it }, label = { Text("Ad set ID") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Spacer(Modifier.height(6.dp))
                androidx.compose.material3.OutlinedTextField(value = attachCampaignId, onValueChange = { attachCampaignId = it }, label = { Text("Campaign ID") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Spacer(Modifier.height(6.dp))
                androidx.compose.material3.OutlinedTextField(value = attachFormId, onValueChange = { attachFormId = it }, label = { Text("Instant Form ID") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Spacer(Modifier.height(6.dp))
                androidx.compose.material3.OutlinedTextField(value = attachMessage, onValueChange = { attachMessage = it }, label = { Text("Primary text") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                androidx.compose.material3.OutlinedTextField(value = attachHeadline, onValueChange = { attachHeadline = it }, label = { Text("Headline") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Spacer(Modifier.height(8.dp))
                val previewArgs = kotlinx.serialization.json.buildJsonObject {
                    put("ad_account_id", state.boundAccountId ?: "")
                    put("adset_id", attachAdsetId.trim())
                    put("campaign_id", attachCampaignId.trim())
                    put("lead_form_id", attachFormId.trim())
                    put("creative_name", "AH corrected lead creative")
                    put("message", attachMessage.trim())
                    put("headline", attachHeadline.trim())
                }
                Text(
                    "Argument preview (exact, sorted): " + com.androidharness.app.marketing.orchestration.DeterministicExecutor.serializeSorted(previewArgs),
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { vm.attachLeadAd(previewArgs) },
                    enabled = !state.attachRunning && state.busyMessage == null,
                ) { Text(if (state.attachRunning) "Attaching…" else "Attach Lead Ad") }
                state.attachResult?.let { result ->
                    Spacer(Modifier.height(8.dp))
                    Text(result, style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        item {
            SectionCard("Launch campaign — one command") {
                Text(
                    "Builds campaign → ad set → creatives → lead form → ads via the orchestrator, then validates and (per mode) requests/publishes. DRAFT writes nothing. Objects start PAUSED; publish needs approval (or AUTONOMOUS within caps).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = objective, onValueChange = { objective = it },
                    label = { Text("Objective (e.g. 30-day MBA admissions lead generation)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = campaignName, onValueChange = { campaignName = it },
                    label = { Text("Campaign name") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = budgetMinor, onValueChange = { budgetMinor = it },
                    label = { Text("Daily budget (minor units, e.g. 50000 = 500.00)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = primaryText, onValueChange = { primaryText = it },
                    label = { Text("Primary text (verified facts only)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = headline, onValueChange = { headline = it },
                    label = { Text("Headline") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = privacyUrl, onValueChange = { privacyUrl = it },
                    label = { Text("Privacy policy URL (https://…)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text("Execution mode: ${mode.name}", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    com.androidharness.app.marketing.orchestration.ExecutionMode.entries.forEach { m ->
                        OutlinedButton(onClick = { mode = m }, enabled = mode != m) { Text(m.name) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        vm.launchCampaign(
                            com.androidharness.app.marketing.orchestration.CampaignPlanning.PlanRequest(
                                objectiveText = objective,
                                campaignName = campaignName,
                                dailyBudgetMinor = budgetMinor.toLongOrNull() ?: 0L,
                                primaryText = primaryText,
                                headline = headline,
                                privacyPolicyUrl = privacyUrl,
                                mode = mode,
                                publish = mode == com.androidharness.app.marketing.orchestration.ExecutionMode.AUTONOMOUS,
                            )
                        )
                    },
                    enabled = state.busyMessage == null,
                ) { Text("Run launch [${mode.name}]") }
                state.busyMessage?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                state.launchResult?.let { result ->
                    Spacer(Modifier.height(8.dp))
                    Text(result, style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (state.campaigns.isEmpty()) {
            item {
                EmptyState("No campaigns yet", "Synced campaigns will appear below. Demo samples live under Settings → Load demo data.")
            }
        }
        items(state.campaigns, key = { it.id }) { c ->
            val t = state.totals[c.id]
            SectionCard("${c.name}${if (c.isDemo) "  · DEMO" else ""}") {
                Text("Status: ${c.status} · Objective: ${c.objective} · Budget/day: ${fmt(c.dailyBudget)} ${c.currency}", style = MaterialTheme.typography.bodySmall)
                if (t != null) {
                    Text(
                        "Spend ${fmt(t.spend)} · Impr ${t.impressions} · Clicks ${t.clicks} · Conv ${t.conversions} · Leads ${t.leads} · CPL ${t.cpl?.let { fmt(it) } ?: "n/a"} · CTR ${"%.2f".format(t.ctr * 100)}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text("Source: ${c.source}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // ---- Meta sync panel (Phase 3) ----
        item {
            Spacer(Modifier.height(16.dp))
            Text("Meta Ads Sync", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            SectionCard("Meta Account & Sync") {
                Column {
                    val metaConn = state.diagnostics.firstOrNull { it.connectorId == "meta" }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Meta: ", style = MaterialTheme.typography.bodySmall)
                        Text(
                            if (metaConn?.state == ConnectorState.CONNECTED) "CONNECTED" else "NOT CONNECTED",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (metaConn?.state == ConnectorState.CONNECTED)
                                MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(metaConn?.detail ?: "no credentials", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { vm.syncMeta() },
                            enabled = !state.metaSyncRunning,
                        ) { Text(if (state.metaSyncRunning) "Syncing…" else "Sync Meta") }
                        state.metaSyncResult?.let { result ->
                            Spacer(Modifier.height(8.dp))
                            Text("Result: $result", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                        }
                        state.metaSyncError?.let { err ->
                            Spacer(Modifier.height(8.dp))
                            Text("Error: $err", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LeadsTab(state: MarketingUiState, vm: MarketingDashboardViewModel) {
    var showAdd by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().padding(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Leads (${state.leads.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Button(onClick = { showAdd = true }) { Text("Add lead") }
            }
            Spacer(Modifier.height(8.dp))
            if (state.leads.isEmpty()) {
                EmptyState("No leads yet", "Leads captured from Meta Ads, Sheets, CRM or added manually will appear here.")
            }
        }
        items(state.leads, key = { it.rowId }) { lead ->
            LeadRow(lead, onStatus = { vm.setLeadStatus(lead.rowId, it) })
        }
    }
    if (showAdd) {
        AddLeadDialog(onDismiss = { showAdd = false }, onSave = { name, phone, email, city ->
            vm.addLead(name, phone, email, city)
            showAdd = false
        })
    }
}

@Composable
private fun LeadRow(lead: MarketingLead, onStatus: (String) -> Unit) {
    SectionCard("${lead.name.ifBlank { "(unnamed)" }}${if (lead.isDemo) "  · DEMO" else ""}") {
        Text("Phone: ${lead.phone.ifBlank { "—" }} · Email: ${lead.email.ifBlank { "—" }}", style = MaterialTheme.typography.bodySmall)
        Text("Status: ${lead.status} · Source: ${lead.source} · Score: ${lead.qualityScore ?: "—"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (lead.city.isNotBlank()) Text("City: ${lead.city}", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            listOf("new", "contacted", "qualified", "enrolled", "lost").forEach { s ->
                OutlinedButton(onClick = { onStatus(s) }, enabled = lead.status != s) { Text(s) }
            }
        }
    }
}

@Composable
private fun SeoTab(state: MarketingUiState, vm: MarketingDashboardViewModel) {
    var keywords by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize().padding(12.dp)) {
        item {
            SectionCard("SEO keyword review") {
                Text("Enter comma-separated target keywords. The SEO Strategist checks intent, genericness and local KB coverage — fully offline, deterministically.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = keywords, onValueChange = { keywords = it },
                    label = { Text("Keywords (best btech college, mba fees…)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = { vm.runSeo(keywords.split(",").map { it.trim() }.filter { it.isNotEmpty() }) }) { Text("Run SEO review") }
                state.busyMessage?.let { Spacer(Modifier.height(8.dp)); Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
        val seoRecs = state.recommendations.filter { it.agent == "SEO_STRATEGIST" }
        if (seoRecs.isEmpty()) {
            item { EmptyState("No SEO reviews yet", "Run a keyword review above; recommendations will be stored here.") }
        } else {
            items(seoRecs, key = { it.rowId }) { RecommendationRow(it) }
        }
    }
}

@Composable
private fun CreativeTab(state: MarketingUiState, vm: MarketingDashboardViewModel) {
    var name by remember { mutableStateOf("") }
    var headline by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize().padding(12.dp)) {
        item {
            SectionCard("Review a creative") {
                androidx.compose.material3.OutlinedTextField(name, { name = it }, label = { Text("Creative name") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.OutlinedTextField(headline, { headline = it }, label = { Text("Headline") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.OutlinedTextField(body, { body = it }, label = { Text("Body copy (optional)") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    vm.runCreative(name.ifBlank { "Untitled creative" }, headline, body)
                }, enabled = headline.isNotBlank()) { Text("Analyze creative") }
                state.busyMessage?.let { Spacer(Modifier.height(8.dp)); Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
        val recs = state.recommendations.filter { it.agent == "CREATIVE_ANALYST" }
        if (recs.isEmpty()) {
            item { EmptyState("No creative reviews yet", "Analyze a headline above. Heuristics: length, hook, CTA, fatigue signals.") }
        } else {
            items(recs, key = { it.rowId }) { RecommendationRow(it) }
        }
    }
}

@Composable
private fun ReportsTab(state: MarketingUiState, vm: MarketingDashboardViewModel) {
    LazyColumn(Modifier.fillMaxSize().padding(12.dp)) {
        item {
            SectionCard("Generate report") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.generateReport("weekly") }) { Text("Weekly") }
                    OutlinedButton(onClick = { vm.generateReport("daily") }) { Text("Daily") }
                    OutlinedButton(onClick = { vm.generateWorkspaceReport("performance") }) { Text("Performance") }
                    OutlinedButton(onClick = { vm.generateWorkspaceReport("leads") }) { Text("Leads") }
                }
                state.busyMessage?.let { Spacer(Modifier.height(8.dp)); Text(it, style = MaterialTheme.typography.bodySmall) }
                state.intelligence?.let {
                    Spacer(Modifier.height(8.dp))
                    Text("Intelligence: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                state.leadIntelligence?.let {
                    Spacer(Modifier.height(8.dp))
                    Text("Leads: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (state.reportsList.isNotEmpty()) {
            item { SectionCard("Saved Reports") {
                items(state.reportsList, key = { it.rowId }) { r ->
                    ReportRow(r)
                }
            }}
        } else if (state.reports.isEmpty()) {
            item { EmptyState("No reports yet", "Generated markdown reports are stored locally and listed here.") }
        } else {
            items(state.reports, key = { it.rowId }) { r ->
                ReportRow(r)
            }
        }
    }
}

@Composable
private fun ReportRow(r: MarketingReport) {
    var expanded by remember(r.rowId) { mutableStateOf(false) }
    SectionCard("${r.title}${if (r.isDemo) "  · DEMO" else ""}") {
        Text("Kind: ${r.kind}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Hide" else "View report") }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            Text(r.bodyMarkdown, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AgentsTab(state: MarketingUiState, vm: MarketingDashboardViewModel) {
    val agents = listOf(
        Triple("Campaign Analyst", "CPL/fatigue alerts from stored metrics", { vm.runCampaignAnalyst() }),
        Triple("SEO Strategist", "Keyword intent + KB coverage (see SEO tab)", { vm.runSeo(listOf("best btech college india", "mba fees")) }),
        Triple("Creative Analyst", "Headline/CTA heuristics (see Creative tab)", { vm.runCreative("Sample", "Admissions open 2027 — apply now for scholarship test?", "") }),
        Triple("Lead Intelligence", "Scores every lead 0–100, flags hot leads", { vm.runLeadIntelligence() }),
        Triple("Campaign Intelligence", "Trend/anomaly analysis + recommendations", { vm.runCampaignIntelligence() }),
        Triple("Lead Intelligence V2", "Source/campaign patterns + follow-up priorities", { vm.runLeadIntelligenceV2() }),
        Triple("Marketing Reporter", "Persists a weekly markdown report", { vm.generateReport("weekly") }),
        Triple("Workspace Report", "JSON+Markdown report saved to workspace", { vm.generateWorkspaceReport("performance") }),
    )

    var agentPrompt by remember { mutableStateOf("") }

    LazyColumn(Modifier.fillMaxSize().padding(12.dp)) {
        // ---- AI Agent natural-language interface ----
        item {
            SectionCard("AI Agent — Natural Language") {
                Column {
                    Text(
                        "Ask in plain language (campaign performance, lead intelligence, CPL analysis, campaign comparison, budget utilization, report generation).",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = agentPrompt,
                        onValueChange = { agentPrompt = it },
                        label = { Text("Ask the marketing agent…") },
                        singleLine = false,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (agentPrompt.isNotBlank()) {
                                    val p = agentPrompt
                                    agentPrompt = ""
                                    vm.runAgent(p, state.includeDemo)
                                }
                            },
                            enabled = state.agentRunning.not() && agentPrompt.isNotBlank(),
                        ) { Text("Run Agent") }
                        Button(
                            onClick = { vm.loadAgentExecutions() },
                            enabled = state.agentRunning.not(),
                        ) { Text("Load History") }
                        if (state.agentRunning) {
                            CircularProgressIndicator(Modifier.size(20.dp))
                        }
                    }
                    if (state.agentRunning) {
                        Text("Executing agent workflow…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    state.agentError?.let { err ->
                        Spacer(Modifier.height(8.dp))
                        Text("Error: $err", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    state.agentResult?.let { result ->
                        Spacer(Modifier.height(8.dp))
                        Text("Result: $result", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    }
                }  // close Column
            }  // close SectionCard
        }  // close item

        item {
            Spacer(Modifier.height(12.dp))
        }

        item {
            Text(
                "All agents run deterministic rules offline. AI narration activates automatically when a model provider is connected in Settings → Providers.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
        }
        items(agents) { (name, desc, action) ->
            SectionCard(name) {
                Text(desc, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                Button(onClick = action) { Text("Run") }
            }
        }
        val recs = state.recommendations.filter { it.source == "rules" }
        if (recs.isNotEmpty()) {
            item { Spacer(Modifier.height(12.dp)); Text("All stored recommendations", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold) }
            items(recs, key = { it.rowId }) { RecommendationRow(it) }
        }
        if (state.agentLog.isNotEmpty()) {
            item { Spacer(Modifier.height(12.dp)); Text("Execution log", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold) }
            items(state.agentLog) { s ->
                Text("• ${s.agent}: ${s.message} (${if (s.ok) "ok" else "failed"})", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // ---- Persisted agent execution history ----
        if (state.agentExecutions.isNotEmpty()) {
            item { Spacer(Modifier.height(16.dp)); Text("Previous Agent Reports / History", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold) }
            items(state.agentExecutions, key = { it.rowId.toString() }) { ex ->
                SectionCard("Agent Run #${ex.rowId}") {
                    Column {
                        Text("Request: ${ex.requestText}", style = MaterialTheme.typography.bodySmall)
                        Text("Agent: ${ex.agent} · Status: ${ex.status} · Recommendations: ${ex.recommendationCount}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Started: ${ex.startedAt}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        ex.toolsExecutedJson?.let { tools ->
                            Text("Tools: $tools", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        ex.error?.let { err ->
                            Text("Error: $err", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        Text("Result: ${ex.resultSummary}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun ApprovalsTab(state: MarketingUiState, vm: MarketingDashboardViewModel) {
    LazyColumn(Modifier.fillMaxSize().padding(12.dp)) {
        item {
            Text(
                "Every external write (publish ad, change budget, pause campaign, update live record, send message) needs an approved row here first. Nothing executes from a pending request.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
        }
        if (state.pendingApprovals.isEmpty() && state.approvals.isEmpty()) {
            item { EmptyState("Queue is empty", "Agents create approval requests before any external action. You will approve or reject them here.") }
        } else {
            if (state.pendingApprovals.isNotEmpty()) {
                item { Text("Pending (${state.pendingApprovals.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold) }
                items(state.pendingApprovals, key = { "p${it.rowId}" }) { a ->
                    ApprovalRow(a, onDecide = { approve -> vm.decideApproval(a.rowId, approve) })
                }
            }
            val decided = state.approvals.filter { it.status != "PENDING" }
            if (decided.isNotEmpty()) {
                item { Spacer(Modifier.height(8.dp)); Text("Decided", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold) }
                items(decided, key = { "d${it.rowId}" }) { a -> ApprovalRow(a, onDecide = null) }
            }
        }
    }
}

@Composable
private fun ApprovalRow(a: MarketingApproval, onDecide: ((Boolean) -> Unit)?) {
    SectionCard("#${a.rowId} ${a.actionType} → ${a.targetType}:${a.targetId}") {
        Text("Status: ${a.status} · Requested by: ${a.requestedBy}", style = MaterialTheme.typography.bodySmall)
        if (a.reason.isNotBlank()) Text(a.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(a.payloadJson.take(400), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (onDecide != null) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onDecide(true) }) { Text("Approve") }
                OutlinedButton(onClick = { onDecide(false) }) { Text("Reject") }
            }
        }
    }
}

@Composable
private fun IntegrationsTab(state: MarketingUiState, vm: MarketingDashboardViewModel) {
    LazyColumn(Modifier.fillMaxSize().padding(12.dp)) {
        item {
            Text(
                "Credentials are stored only in the app's encrypted Keystore. A connector shows CONNECTED only when real credentials exist — nothing here is faked.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
        }
        items(state.diagnostics, key = { it.connectorId }) { d ->
            val (label, color) = when (d.state) {
                ConnectorState.CONNECTED -> "CONNECTED" to MaterialTheme.colorScheme.primary
                ConnectorState.LOCAL_ONLY -> "LOCAL" to MaterialTheme.colorScheme.secondary
                ConnectorState.ERROR -> "ERROR" to MaterialTheme.colorScheme.error
                ConnectorState.NOT_CONNECTED -> "NOT CONNECTED" to MaterialTheme.colorScheme.onSurfaceVariant
            }
            SectionCard("${d.connectorId.uppercase()} — $label") {
                Text(d.detail, style = MaterialTheme.typography.bodySmall, color = color)
            }
        }
        item {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { vm.refreshConnectors() }) { Text("Re-check diagnostics") }
            Spacer(Modifier.height(12.dp))
            Text("Sync queue (offline outbox)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
        if (state.syncQueue.isEmpty()) {
            item { EmptyState("No queued syncs", "Lead/CRM/Sheets writes queue here when a connector is unavailable, and flush on reconnect.") }
        } else {
            items(state.syncQueue, key = { it.rowId }) { s ->
                SectionCard("${s.connector} · ${s.entityType}:${s.entityId} (${s.operation})") {
                    Text("Status: ${s.status} · Attempts: ${s.attempts}${if (s.lastError.isNotBlank()) " · Last error: ${s.lastError}" else ""}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(state: MarketingUiState, vm: MarketingDashboardViewModel) {
    LazyColumn(Modifier.fillMaxSize().padding(12.dp)) {
        item {
            SectionCard("Demo data") {
                Text(
                    "Loads clearly-labelled sample campaigns/leads/KB docs (isDemo=true). They never mix into real-data totals unless you toggle \"Include demo\" below.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.loadDemoData() }) { Text("Load demo data") }
                    OutlinedButton(onClick = { vm.clearDemoData() }) { Text("Clear demo data") }
                }
                state.busyMessage?.let { Spacer(Modifier.height(8.dp)); Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            SectionCard("Data scope") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Include demo in totals", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.weight(1f))
                    androidx.compose.material3.Switch(
                        checked = state.includeDemo,
                        onCheckedChange = { vm.setIncludeDemo(it) },
                    )
                }
                Text("Off (default): dashboards/agents/reports use real business data only.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SectionCard("Knowledge base") {
                KbEditor(vm)
            }
            SectionCard("About this module") {
                Text(
                    "Marketing Intelligence runs fully offline on Room data. Agents are deterministic until you connect an AI provider (Settings → Providers). External writes always pass through the Approval Queue.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun KbEditor(vm: MarketingDashboardViewModel) {
    var title by remember { mutableStateOf("") }
    var topic by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    Column {
        androidx.compose.material3.OutlinedTextField(title, { title = it }, label = { Text("Title") }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        androidx.compose.material3.OutlinedTextField(topic, { topic = it }, label = { Text("Topic (brand/faq/pricing…)") }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        androidx.compose.material3.OutlinedTextField(body, { body = it }, label = { Text("Body") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                vm.addKbDoc(title, topic, body)
                title = ""; topic = ""; body = ""
            },
            enabled = title.isNotBlank() && body.isNotBlank(),
        ) { Text("Add knowledge doc") }
    }
}

@Composable
private fun RecommendationRow(r: MarketingRecommendation) {
    SectionCard("[${r.severity}] ${r.title}${if (r.isDemo) " · DEMO" else ""}") {
        Text(r.body, style = MaterialTheme.typography.bodySmall)
        Text("${r.agent} · ${r.source} · confidence ${"%.1f".format(r.confidence)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AddLeadDialog(
    onDismiss: () -> Unit,
    onSave: (name: String, phone: String, email: String, city: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var city by remember { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add lead") },
        text = {
            Column {
                androidx.compose.material3.OutlinedTextField(name, { name = it }, label = { Text("Name *") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.OutlinedTextField(phone, { phone = it }, label = { Text("Phone") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.OutlinedTextField(email, { email = it }, label = { Text("Email") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.OutlinedTextField(city, { city = it }, label = { Text("City") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(onClick = { onSave(name, phone, email, city) }, enabled = name.isNotBlank()) { Text("Save") }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
