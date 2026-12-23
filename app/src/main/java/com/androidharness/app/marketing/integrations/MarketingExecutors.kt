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
            // Phase 7 binding check: approval account must match fresh policy resolution.
            val bound = a.boundAccountId?.let { AdAccountContext.normalize(it) }
            val current = runCatching {
                AdAccountContext.resolve(null, registry.meta.storedAccountId(), registry.meta.storedUseDefault())
            }.getOrNull()
            if (bound != null && current != null && bound != current) {
                val msg = "Cross-account rejection: approval #${a.rowId} bound to $bound, current context $current. No write performed."
                repo.markApprovalExecuted(a.rowId, false, msg)
                out += ExecResult(a.rowId, false, msg)
                continue
            }
            if (bound == null) {
                // Legacy row (pre-binding): require payload ad_account_id to match current, else reject.
                val payloadAcct = runCatching {
                    execJson.parseToJsonElement(a.payloadJson).jsonObject["ad_account_id"]?.jsonPrimitive?.content
                }.getOrNull()?.let { AdAccountContext.normalize(it) }
                if (payloadAcct != null && current != null && payloadAcct != current) {
                    val msg = "Cross-account rejection (legacy payload): approval #${a.rowId} payload account $payloadAcct != current $current. No write performed."
                    repo.markApprovalExecuted(a.rowId, false, msg)
                    out += ExecResult(a.rowId, false, msg)
                    continue
                }
            }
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
            "CREATE_CAMPAIGN" -> {
                val name = payload?.get("name")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("CREATE_CAMPAIGN payload missing name")
                val objective = payload?.get("objective")?.jsonPrimitive?.content ?: "OUTCOME_LEADS"
                // All Meta creates go through approval first; connector creates PAUSED.
                val id = registry.meta.createCampaign(targetId, name, objective, paused = true)
                repo.markApprovalExecuted(approvalId, true, "Meta campaign created id=$id")
                "Created Meta campaign $id in account $targetId (approval #$approvalId executed, campaign left PAUSED pending review)"
            }
            "CREATE_ADSET" -> {
                val camp = payload?.get("campaign_id")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("CREATE_ADSET payload missing campaign_id")
                val name = payload?.get("name")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("CREATE_ADSET payload missing name")
                val budget = payload?.get("dailyBudgetMinor")?.jsonPrimitive?.content?.toLongOrNull() ?: 10000L
                val targeting = payload?.get("targetingJson")?.jsonPrimitive?.content ?: ""
                val id = registry.meta.createAdSet(targetId, camp, name, budget, paused = true, targetingJson = targeting)
                repo.markApprovalExecuted(approvalId, true, "Meta adset created id=$id")
                "Created Meta ad set $id in account $targetId (approval #$approvalId executed, left PAUSED)"
            }
            "CREATE_ADCREATIVE" -> {
                val name = payload?.get("name")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("CREATE_ADCREATIVE payload missing name")
                val link = payload?.get("link")?.jsonPrimitive?.content ?: "https://example.com"
                val message = payload?.get("message")?.jsonPrimitive?.content ?: ""
                val headline = payload?.get("headline")?.jsonPrimitive?.content ?: name
                val formId = payload?.get("leadGenFormId")?.jsonPrimitive?.content ?: ""
                val id = registry.meta.createAdCreative(targetId, name, link, message, headline, formId)
                repo.markApprovalExecuted(approvalId, true, "Meta ad creative created id=$id")
                "Created Meta ad creative $id in account $targetId (approval #$approvalId executed)"
            }
            "CREATE_AD" -> {
                val adset = payload?.get("adset_id")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("CREATE_AD payload missing adset_id")
                val creative = payload?.get("creative_id")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("CREATE_AD payload missing creative_id")
                val name = payload?.get("name")?.jsonPrimitive?.content ?: "Ad"
                val id = registry.meta.createAd(targetId, adset, name, creative, paused = true)
                repo.markApprovalExecuted(approvalId, true, "Meta ad created id=$id")
                "Created Meta ad $id in account $targetId (approval #$approvalId executed, left PAUSED)"
            }
            "DUPLICATE_CAMPAIGN" -> {
                val cid = payload?.get("campaign_id")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("DUPLICATE_CAMPAIGN payload missing campaign_id")
                val id = registry.meta.duplicateCampaignLocked(targetId, cid)
                repo.markApprovalExecuted(approvalId, true, "Meta campaign duplicated id=$id")
                "Duplicated Meta campaign $id from $cid in account $targetId (approval #$approvalId executed)"
            }
            else -> throw IllegalArgumentException("Unsupported approval actionType: $actionType")
        }
    }
}

class MetaSyncService(
    private val repo: MarketingRepository,
    private val meta: MetaAdsConnector,
) {
    data class SyncReport(val adAccounts: Int, val campaigns: Int, val adSets: Int, val ads: Int, val insights: Int, val message: String)

    enum class Preset(val days: Int) { LAST_7_DAYS(7), LAST_30_DAYS(30), LAST_90_DAYS(90) }

    /** Pull ad accounts -> campaigns -> campaign insights into Room. */
    suspend fun syncAll(preset: Preset = Preset.LAST_30_DAYS): SyncReport =
        syncAllForAccount(null, preset)

    /** Strict-account sync: only the locked account is synced (fail-closed). */
    suspend fun syncAllForAccount(explicitAccount: String?, preset: Preset = Preset.LAST_30_DAYS): SyncReport {
        val diag = meta.diagnose()
        if (diag.state != ConnectorState.CONNECTED) {
            return SyncReport(0, 0, 0, 0, 0, "Meta not connected: ${diag.detail}")
        }
        val locked = AdAccountContext.resolve(explicitAccount, meta.storedAccountId(), meta.storedUseDefault())
        val accounts = listOf(locked).also { AdAccountContext.requireOwned(locked, meta.listAdAccounts(), "sync") }
        var campaigns = 0
        var adSets = 0
        var ads = 0
        var insights = 0
        var skipped = 0
        val until = java.time.LocalDate.now().toString()
        val since = java.time.LocalDate.now().minusDays(preset.days.toLong()).toString()
        for (account in accounts) {
            // Per-account isolation: one account without permission (HTTP 403
            // #200 / #10) must never abort the whole sync. Each account's
            // campaigns+insights are attempted independently; failures are
            // counted as skipped and reported, not thrown.
            val accountCampaigns = runCatching { meta.listCampaigns(account) }
                .onFailure { android.util.Log.w("MetaSync", "campaigns skipped for $account: ${it.message}") }
                .getOrDefault(emptyList())
            if (accountCampaigns.isEmpty()) { skipped++; }
            for (cid in accountCampaigns) {
                repo.upsertCampaignByExternal(
                    com.androidharness.app.marketing.database.MarketingCampaign(
                        id = "meta-$cid", name = cid, adAccountId = account,
                        externalId = cid, isDemo = false, source = "meta",
                        createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(),
                    )
                )
                campaigns++

                // ---- Ad Sets under this campaign ----
                val accountAdSets = runCatching { meta.listAdSets(account) }
                    .onFailure { android.util.Log.w("MetaSync", "adsets skipped for $account: ${it.message}") }
                    .getOrDefault(emptyList())
                for (asId in accountAdSets) {
                    repo.upsertCampaignByExternal(
                        com.androidharness.app.marketing.database.MarketingCampaign(
                            id = "meta-adset-$asId", name = asId, adAccountId = account,
                            externalId = asId, isDemo = false, source = "meta",
                            createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(),
                        )
                    )
                    adSets++

                    // ---- Ads under this ad set ----
                    val accountAds = runCatching { meta.listAdsByAdSet(account, asId) }
                        .onFailure { android.util.Log.w("MetaSync", "ads skipped for adset $asId: ${it.message}") }
                        .getOrDefault(emptyList())
                    for (adRow in accountAds) {
                        val adId = adRow["id"] ?: continue
                        repo.upsertCampaignByExternal(
                            com.androidharness.app.marketing.database.MarketingCampaign(
                                id = "meta-ad-$adId", name = adRow["name"] ?: adId, adAccountId = account,
                                externalId = adId, isDemo = false, source = "meta",
                                createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(),
                            )
                        )
                        ads++
                    }
                }

                val rows = runCatching { meta.fetchInsights(account, since, until) }
                    .onFailure { android.util.Log.w("MetaSync", "insights skipped for $account: ${it.message}") }
                    .getOrDefault(emptyList())
                for (ins in rows) {
                    repo.upsertCampaignByExternal(
                        com.androidharness.app.marketing.database.MarketingCampaign(
                            id = "meta-${ins.campaignId}", name = ins.campaignId, adAccountId = account,
                            externalId = ins.campaignId, isDemo = false, source = "meta",
                            createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(),
                        )
                    )
                    repo.upsertMetric(
                        com.androidharness.app.marketing.database.MarketingMetric(
                            campaignId = "meta-${ins.campaignId}", date = ins.date,
                            impressions = ins.impressions, clicks = ins.clicks,
                            spend = ins.spend, conversions = ins.conversions, revenue = ins.revenue,
                            leads = ins.leads, reach = ins.reach, ctr = ins.ctr,
                            cpc = ins.cpc, cpm = ins.cpm, costPerResult = ins.costPerResult,
                            // Window rows: key by full window [since, until] so they
                            // can never REPLACE a same-day daily row (observed loss
                            // of all but the last daily row per campaign).
                            dateStop = ins.dateStop?.takeIf { it != ins.date } ?: until,
                            frequency = ins.frequency, adAccountId = account,
                        )
                    )
                    insights++
                }
            }
            // Phase 8.1: daily rows last (historical; distinct keys from window rows).
            // later window syncs because date keys differ per day).
            val dailyRows = runCatching { meta.fetchDailyInsights(account, since, until) }
                .onFailure { android.util.Log.w("MetaSync", "daily insights skipped for $account: ${it.message}") }
                .getOrDefault(emptyList())
            var dailyPersisted = 0
            for (ins in dailyRows) {
                runCatching {
                // NOTE: no campaign upsert here — @Upsert/@Insert REPLACE on the
                // parent row cascade-deletes existing metric children (FK
                // ON DELETE CASCADE), which wiped earlier daily rows in the
                // same sync. Campaigns are inserted once by listCampaigns above.
                repo.upsertMetric(
                    com.androidharness.app.marketing.database.MarketingMetric(
                        campaignId = "meta-${ins.campaignId}", date = ins.date,
                        impressions = ins.impressions, clicks = ins.clicks,
                        spend = ins.spend, conversions = ins.conversions, revenue = ins.revenue,
                        leads = ins.leads, reach = ins.reach, ctr = ins.ctr,
                        cpc = ins.cpc, cpm = ins.cpm, costPerResult = ins.costPerResult,
                        dateStop = ins.dateStop ?: ins.date, frequency = ins.frequency, adAccountId = account,
                    )
                )
                dailyPersisted++
                }.onFailure { android.util.Log.w("MetaSync", "daily persist failed ${ins.campaignId} ${ins.date}: ${it.message}") }
            }
            android.util.Log.i("MetaSync", "daily persisted=$dailyPersisted/${dailyRows.size} for $account")
            runCatching {
                val total = repo.metricsCountForAccount(account)
                val dailyN = repo.dailyMetricsCountForAccount(account)
                android.util.Log.i("MetaSync", "post-sync metrics total=$total daily=$dailyN for $account")
            }
            insights += dailyPersisted
        }
        return SyncReport(accounts.size, campaigns, adSets, ads, insights,
            "Synced account $locked (${accounts.size} ad accounts checked), $campaigns campaigns, $adSets ad sets, $ads ads, $insights insight rows (${preset.name.lowercase().replace('_',' ')})" +
                if (skipped > 0) "; $skipped account(s) skipped (no ads permission)" else "")
    }

    /** Pull Instant-Form leads from the connected Page into Room (deduped by externalId). */
    suspend fun syncLeads(pageId: String): String {
        val diag = meta.diagnose()
        if (diag.state != ConnectorState.CONNECTED) return "Meta not connected: ${diag.detail}"
        // Resolve Page: explicit arg wins, else stored Page id from import.
        val resolvedPage = pageId.ifBlank { meta.storedPageId() }
        if (resolvedPage.isBlank()) return "Lead sync failed: page_id required (Settings \u2192 Marketing import stores it)"
        val forms = meta.listLeadForms(resolvedPage)
        var added = 0
        var seen = 0
        var withAdId = 0
        var withAdsetId = 0
        var withCampaignId = 0
        var failedForms = 0
        var firstFieldError: String? = null
        for (formId in forms) {
            val leads = runCatching { meta.listFormLeads(formId) }
                .onFailure {
                    failedForms++
                    if (firstFieldError == null) firstFieldError = it.message
                    android.util.Log.w("MetaSync", "leads failed for form $formId: ${it.message}")
                }
                .getOrDefault(emptyList())
            for (lead in leads) {
                seen++
                // Phase 9.1 Fix 4 evidence: count VERIFIED payload ids only.
                if (!lead["__ad_id"].isNullOrBlank()) withAdId++
                if (!lead["__adset_id"].isNullOrBlank()) withAdsetId++
                if (!lead["__campaign_id"].isNullOrBlank()) withCampaignId++
                val extId = lead["__lead_id"].orEmpty()
                if (extId.isBlank()) continue
                val existing = repo.leadByExternal(extId)
                if (existing != null) {
                    // Backfill verified attribution once (idempotent): only fill blanks.
                    val camp = lead["__campaign_id"].orEmpty()
                    if (camp.isNotBlank() && existing.campaignId.isNullOrBlank()) {
                        val notes = "form=$formId created=${lead["__created_time"]} ad=${lead["__ad_id"].orEmpty()} adset=${lead["__adset_id"].orEmpty()} campaign=$camp"
                        repo.setLeadAttribution(extId, "meta-$camp", notes)
                    }
                    continue
                }
                val name = lead["full_name"] ?: lead["name"] ?: ""
                val email = lead["email_address"] ?: lead["email"] ?: ""
                val phone = lead["phone_number"] ?: lead["phone"] ?: ""
                repo.addLead(
                    name = name.ifBlank { email.substringBefore('@') },
                    phone = phone, email = email, source = "meta_ads",
                    // Phase 9.1 Fix 4: verified IDs from the lead payload (ad/adset/campaign)
                    // ride in notes suffix; campaignId column carries meta-<campaign_id>.
                    notes = "form=$formId created=${lead["__created_time"]} ad=${lead["__ad_id"].orEmpty()} adset=${lead["__adset_id"].orEmpty()} campaign=${lead["__campaign_id"].orEmpty()}",
                    campaignId = lead["__campaign_id"]?.takeIf { it.isNotBlank() }?.let { "meta-$it" },
                    externalId = extId,
                )
                added++
            }
        }
        val attribution = when {
            seen > 0 && withCampaignId == 0 && withAdId == 0 && withAdsetId == 0 ->
                "campaign_attribution=UNAVAILABLE (Graph returned no ad_id/adset_id/campaign_id for $seen leads; never inferred)"
            else -> "campaign_attribution: leads_with_campaign_id=$withCampaignId/$seen leads_with_ad_id=$withAdId/$seen leads_with_adset_id=$withAdsetId/$seen"
        }
        val failures = if (failedForms > 0) " failed_forms=$failedForms first_error=${firstFieldError?.take(180) ?: "n/a"}" else ""
        return "Lead forms=${forms.size} leads_seen=$seen new=$added (deduped by externalId); $attribution;$failures"
    }
}
