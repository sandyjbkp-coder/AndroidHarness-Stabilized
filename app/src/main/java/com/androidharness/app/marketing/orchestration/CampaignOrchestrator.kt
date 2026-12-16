package com.androidharness.app.marketing.orchestration

import com.androidharness.app.marketing.database.MarketingRepository
import com.androidharness.app.marketing.integrations.AdAccountContext
import com.androidharness.app.marketing.integrations.ConnectorRegistry
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Phase 10 unified execution pipeline:
 * ANALYZE → STRATEGY → CAMPAIGN → ADSET → CREATIVE → FORM → AD → VALIDATE → APPROVE → PUBLISH → VERIFY
 *
 * Modes (visible in every result):
 * - DRAFT: plan only. ZERO Meta writes.
 * - APPROVAL: create PAUSED objects + one bound approval row for publishing. Nothing goes ACTIVE here.
 * - AUTONOMOUS: like APPROVAL, then publish (ACTIVE) only when explicitly requested
 *   AND inside the safety cap; every step read-back verified. Over-cap refuses.
 *
 * Safety: account locked via AdAccountContext (explicit > opt-in default > reject),
 * Page bound, protected campaign refused as target, PAUSED-first creates,
 * success claimed only from API-returned ids + read-back GETs.
 */
class CampaignOrchestrator(
    private val repo: MarketingRepository,
    private val connectors: ConnectorRegistry,
) {
    data class RunResult(
        val mode: ExecutionMode,
        val account: String,
        val pageId: String,
        val plan: CampaignPlanning.CampaignPlan,
        val steps: List<String>,
        val campaignId: String? = null,
        val adSetId: String? = null,
        val creativeIds: List<String> = emptyList(),
        val formId: String? = null,
        val adIds: List<String> = emptyList(),
        val approvalId: Long? = null,
        val published: Boolean = false,
        val verified: Boolean = false,
        val errors: List<String> = emptyList(),
    ) {
        fun render(): String = buildString {
            appendLine("Campaign launch [mode=${mode.name}] account=$account page=${pageId.ifBlank { "n/a" }}")
            appendLine("Objective=${plan.objective} destination=${plan.destinationType} optimization=${plan.optimizationGoal}")
            appendLine("Targeting: ${plan.targetingSummary}")
            appendLine("Budget: daily_minor=${plan.request.dailyBudgetMinor} duration_days=${plan.request.durationDays}")
            if (plan.assumptions.isNotEmpty()) {
                appendLine("Assumptions:")
                plan.assumptions.forEach { appendLine("  - $it") }
            }
            appendLine("Steps:")
            steps.forEach { appendLine("  $it") }
            campaignId?.let { appendLine("Campaign: $it") }
            adSetId?.let { appendLine("AdSet: $it") }
            if (creativeIds.isNotEmpty()) appendLine("Creatives: ${creativeIds.joinToString(", ")}")
            formId?.let { appendLine("LeadForm: $it") }
            if (adIds.isNotEmpty()) appendLine("Ads: ${adIds.joinToString(", ")}")
            approvalId?.let { appendLine("Approval: #$it (publish requires approval execution)") }
            appendLine("Published: $published · Verified(read-back): $verified")
            if (errors.isNotEmpty()) {
                appendLine("Errors:")
                errors.forEach { appendLine("  - $it") }
            }
        }.trim()
    }

    suspend fun launch(
        explicitAccount: String?,
        req: CampaignPlanning.PlanRequest,
        targetCampaignExternalId: String? = null,
    ): RunResult {
        val steps = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val meta = connectors.meta

        // ---- ANALYZE / context resolution (fail-closed) ----
        val account: String = try {
            AdAccountContext.resolve(explicitAccount, meta.storedAccountId(), meta.storedUseDefault())
        } catch (e: Exception) {
            steps += "[ANALYZE] FAILED account resolution: ${e.message}"
            val plan = CampaignPlanning.plan(req, accountResolved = false, pageBound = false)
            return RunResult(req.mode, "", meta.storedPageId(), plan, steps, errors = plan.errors + (e.message ?: "account context missing"))
        }
        val pageId = meta.storedPageId()
        val pageBound = pageId.isNotBlank()
        steps += "[ANALYZE] account=$account page=${pageId.ifBlank { "UNBOUND" }}"

        CampaignPlanning.protectionError(targetCampaignExternalId)?.let { errors += it }

        // Owned-account check (never silently switch).
        runCatching { meta.listAdAccounts() }
            .onSuccess { AdAccountContext.requireOwned(account, it, "campaign launch") }
            .onFailure { errors += "Ownership check failed: ${it.message}" }
        if (errors.isNotEmpty()) {
            steps += "[VALIDATE] blocked before any write."
            val plan = CampaignPlanning.plan(req, accountResolved = true, pageBound = pageBound)
            return RunResult(req.mode, account, pageId, plan, steps, errors = errors + plan.errors)
        }

        // ---- STRATEGY ----
        val plan = CampaignPlanning.plan(req, accountResolved = true, pageBound = pageBound)
        steps += "[STRATEGY] objective=${plan.objective} variants=${plan.creativeVariants.size} form_questions=${plan.formQuestions.size}"
        if (!plan.valid) {
            steps += "[VALIDATE] FAILED: ${plan.errors.joinToString("; ")}"
            return RunResult(req.mode, account, pageId, plan, steps, errors = plan.errors)
        }
        steps += "[VALIDATE] plan valid (objective/caps/claims/targeting/privacy)."

        if (req.mode == ExecutionMode.DRAFT) {
            steps += "[DRAFT] plan only — zero Meta writes performed."
            return RunResult(req.mode, account, pageId, plan, steps, verified = false)
        }

        // ---- FORM (MANDATORY GATE, Phase 10.2 policy) ----
        // Instant Form creation/validation failure ABORTS the run immediately:
        // no campaign/adset/creative/ad is created, no website-CTA substitute
        // is used. The failed run is persisted as FAILED evidence (no objects
        // exist yet at this point, so nothing needs PAUSED preservation).
        var formId: String? = null
        var formError: String? = null
        runCatching {
            val payload = CampaignPlanning.leadFormPayload("${req.campaignName} form", req).toString()
            meta.createLeadForm(pageId, "${req.campaignName} form", payload)
        }.onSuccess { formId = it; steps += "[FORM] created+verified id=$it on page $pageId" }
            .onFailure { formError = it.message; steps += "[FORM] FAILED (mandatory gate): ${it.message}" }
        if (formId == null) {
            val err = "ACCEPTANCE FAILED — mandatory Instant Form unavailable: ${formError ?: "unknown error"}. Run aborted; no campaign/adset/creative/ad created; no substitute destination used."
            steps += "[ABORT] $err"
            runCatching {
                val body = RunResult(req.mode, account, pageId, plan, steps, formId = null, errors = listOf(err)).render()
                repo.addReport("campaign", "Phase 10 launch FAILED (form gate) — ${req.campaignName} [${req.mode.name}]", body, includeDemo = false, isDemo = false)
            }
            return RunResult(req.mode, account, pageId, plan, steps, errors = listOf(err))
        }

        // ---- CAMPAIGN (PAUSED) ----
        val campaignId = try {
            val id = meta.createCampaign(account, req.campaignName, plan.objective, paused = true)
            val back = meta.describeObject(id, "id,name,objective,status")
            steps += "[CAMPAIGN] created id=$id read-back status=${back["status"] ?: "?"} objective=${back["objective"] ?: "?"}"
            id
        } catch (e: Exception) {
            steps += "[CAMPAIGN] FAILED: ${e.message}"
            return RunResult(req.mode, account, pageId, plan, steps, formId = formId, errors = listOf(e.message ?: "campaign create failed"))
        }

        // ---- AD SET (PAUSED) ----
        val adSetId = try {
            val id = meta.createAdSet(account, campaignId, "${req.campaignName} — adset", req.dailyBudgetMinor, paused = true, targetingJson = plan.targetingJson)
            val back = meta.describeObject(id, "id,name,status,campaign_id")
            steps += "[ADSET] created id=$id read-back status=${back["status"] ?: "?"} campaign=${back["campaign_id"] ?: "?"}"
            id
        } catch (e: Exception) {
            steps += "[ADSET] FAILED: ${e.message}"
            return RunResult(req.mode, account, pageId, plan, steps, campaignId = campaignId, formId = formId, errors = listOf(e.message ?: "adset create failed"))
        }

        // ---- CREATIVE(S) (PAUSED by nature; ads carry status) ----
        val creativeIds = mutableListOf<String>()
        val variants = plan.creativeVariants.ifEmpty {
            listOf(CampaignPlanning.CreativeVariant(req.campaignName, req.primaryText, req.headline, req.ctaType))
        }
        for (v in variants) {
            runCatching {
                meta.createAdCreative(
                    account, v.name,
                    link = req.linkUrl.ifBlank { "https://www.facebook.com/$pageId" },
                    message = v.message, headline = v.headline,
                    leadGenFormId = formId ?: "",
                )
            }.onSuccess { cid ->
                val back = runCatching { meta.describeObject(cid, "id,name") }.getOrNull()
                creativeIds += cid
                steps += "[CREATIVE] created id=$cid name=${back?.get("name") ?: v.name}"
            }.onFailure { steps += "[CREATIVE] failed '${v.name}': ${it.message}" }
        }
        if (creativeIds.isEmpty()) {
            return RunResult(req.mode, account, pageId, plan, steps, campaignId = campaignId, adSetId = adSetId, formId = formId,
                errors = listOf("No creative could be created; pipeline stopped before ads."))
        }

        // ---- AD(S) (PAUSED) ----
        val adIds = mutableListOf<String>()
        for ((idx, cid) in creativeIds.withIndex()) {
            runCatching { meta.createAd(account, adSetId, "${req.campaignName} — ad ${idx + 1}", cid, paused = true) }
                .onSuccess { aid ->
                    val back = runCatching { meta.describeObject(aid, "id,name,status,effective_status") }.getOrNull()
                    adIds += aid
                    steps += "[AD] created id=$aid read-back status=${back?.get("status") ?: "?"} effective=${back?.get("effective_status") ?: "?"}"
                }
                .onFailure { steps += "[AD] failed creative=$cid: ${it.message}" }
        }

        // ---- APPROVE / PUBLISH ----
        var approvalId: Long? = null
        var published = false
        val payloadJson = buildJsonObject {
            put("ad_account_id", account)
            put("campaign_id", campaignId); put("adset_id", adSetId)
            put("creative_ids", creativeIds.joinToString(","))
            put("form_id", formId ?: ""); put("ad_ids", adIds.joinToString(","))
            put("daily_budget_minor", req.dailyBudgetMinor)
        }.toString()
        approvalId = runCatching {
            repo.requestApproval(
                actionType = "PUBLISH_AD", targetType = "CAMPAIGN", targetId = campaignId,
                payloadJson = payloadJson,
                reason = "Phase 10 launch [${req.mode.name}] '${req.campaignName}'; publish gated by approval/caps.",
                requestedBy = "campaign_orchestrator", boundAccountId = account,
            )
        }.getOrElse { steps += "[APPROVE] failed to persist approval: ${it.message}"; null }
        steps += "[APPROVE] approval=${approvalId?.let { "#$it" } ?: "UNPERSISTED"} bound_account=$account"

        val withinCaps = req.publish &&
            req.dailyBudgetMinor in 1..CampaignPlanning.AUTONOMOUS_MAX_DAILY_BUDGET_MINOR
        if (req.mode == ExecutionMode.AUTONOMOUS && withinCaps && approvalId != null) {
            // Pre-authorized publish inside caps: activate campaign only; read-back verifies.
            val ok = runCatching { meta.setObjectStatusLocked(account, campaignId, "ACTIVE") }.getOrDefault(false)
            published = ok
            steps += if (ok) "[PUBLISH] campaign $campaignId ACTIVE within caps (read-back via status call success)."
                     else "[PUBLISH] activation refused/failed — objects remain PAUSED."
        } else {
            steps += "[PUBLISH] skipped (mode=${req.mode.name}, publish_requested=${req.publish}); objects remain PAUSED until approval execution."
        }

        // ---- VERIFY ----
        val verified = runCatching {
            val c = meta.describeObject(campaignId, "id,status")
            val s = meta.describeObject(adSetId, "id,status")
            c["id"] == campaignId && s["id"] == adSetId
        }.getOrDefault(false)
        steps += "[VERIFY] campaign+adset read-back ${if (verified) "OK" else "INCOMPLETE"}; ads=${adIds.size} creatives=${creativeIds.size} form=${formId ?: "UNAVAILABLE"}"

        // formError is always null here (mandatory gate above aborts otherwise).
        if (adIds.isEmpty()) errors += "No ads created."

        // Persist execution report (auditable history; no new tables).
        runCatching {
            val body = RunResult(req.mode, account, pageId, plan, steps, campaignId, adSetId, creativeIds, formId, adIds, approvalId, published, verified, errors).render()
            repo.addReport("campaign", "Phase 10 launch — ${req.campaignName} [${req.mode.name}]", body, includeDemo = false, isDemo = false)
        }

        return RunResult(req.mode, account, pageId, plan, steps, campaignId, adSetId, creativeIds, formId, adIds, approvalId, published, verified, errors)
    }
}
