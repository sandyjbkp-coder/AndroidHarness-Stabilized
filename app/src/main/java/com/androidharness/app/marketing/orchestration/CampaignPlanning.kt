package com.androidharness.app.marketing.orchestration

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Phase 10: pure planning layer (strategist + validator + builders).
 * No Android, no network, no Room — fully unit-testable. The orchestrator
 * executes these plans through the account-locked connector only after
 * validation passes. Nothing here fabricates metrics, claims, or success.
 */

enum class ExecutionMode { DRAFT, APPROVAL, AUTONOMOUS }

object CampaignPlanning {
    /** Production campaign from MVP brief: never a mutation target without explicit approval. */
    const val PROTECTED_CAMPAIGN_EXTERNAL_ID = "120250435137680752"

    val SUPPORTED_OBJECTIVES = setOf(
        "OUTCOME_AWARENESS", "OUTCOME_TRAFFIC", "OUTCOME_ENGAGEMENT", "OUTCOME_LEADS",
        "OUTCOME_APP_PROMOTION", "OUTCOME_SALES", "OUTCOME_OUTBOUND_MARKETING",
    )
    val CTA_TYPES = setOf("SIGN_UP", "LEARN_MORE", "APPLY_NOW", "GET_QUOTE", "CONTACT_US", "SUBSCRIBE")

    /** Hard safety ceiling for AUTONOMOUS daily budgets (minor units of account currency). */
    const val AUTONOMOUS_MAX_DAILY_BUDGET_MINOR: Long = 500_000L

    data class PlanRequest(
        val objectiveText: String,
        val campaignName: String,
        val dailyBudgetMinor: Long,
        val country: String = "IN",
        val ageMin: Int? = null,
        val ageMax: Int? = null,
        val gender: String = "",          // "" | FEMALE | MALE
        val customAudienceIds: List<String> = emptyList(),
        val lookalikeAudienceIds: List<String> = emptyList(),
        val durationDays: Int = 30,
        val primaryText: String = "",
        val headline: String = "",
        val description: String = "",
        val ctaType: String = "SIGN_UP",
        val linkUrl: String = "",
        val imageHash: String = "",
        val privacyPolicyUrl: String = "",
        /** Phase 10.2-C: WhatsApp Business number for the form thank-you CTA (user-confirmed; blank = omit fields). */
        val whatsappBusinessPhone: String = "",
        val whatsappCountryCode: String = "IN",
        val mode: ExecutionMode = ExecutionMode.APPROVAL,
        val publish: Boolean = false,     // true only honoured in AUTONOMOUS within caps
    )

    data class CampaignPlan(
        val request: PlanRequest,
        val objective: String,
        val destinationType: String,      // ON_AD (lead form) per live-verified account spec
        val optimizationGoal: String,
        val targetingJson: String,
        val targetingSummary: String,
        val assumptions: List<String>,
        val creativeVariants: List<CreativeVariant>,
        val formQuestions: List<FormQuestion>,
        val errors: List<String>,
    ) {
        val valid: Boolean get() = errors.isEmpty()
    }

    data class CreativeVariant(val name: String, val message: String, val headline: String, val ctaType: String)

    data class FormQuestion(val key: String, val label: String? = null, val type: String = "CUSTOM")

    /** Fabricated-claim guard: testimonials/discounts/accreditation claims are never generated. */
    private val FABRICATED_CLAIM_HINTS = listOf(
        "testimonial", "guaranteed", "100% placement", "ranked #1", "no.1", "accredited by",
        "% off", "discount", "limited period offer ends", "admissions guaranteed",
    )

    fun containsFabricatedClaim(text: String): Boolean {
        val t = text.lowercase()
        return FABRICATED_CLAIM_HINTS.any { it in t }
    }

    /** NL objective text → Graph OUTCOME_* objective. Unknown → OUTCOME_LEADS + assumption. */
    fun inferObjective(text: String): Pair<String, String?> {
        val t = text.lowercase()
        return when {
            "lead" in t || "inquiry" in t || "enquir" in t || "admission" in t ->
                "OUTCOME_LEADS" to null
            "sales" in t || "purchase" in t || "auction" in t && "app" !in t ->
                "OUTCOME_SALES" to null
            "app" in t && ("install" in t || "promotion" in t) -> "OUTCOME_APP_PROMOTION" to null
            "traffic" in t || "visit" in t || "click" in t -> "OUTCOME_TRAFFIC" to null
            "engage" in t || "message" in t || "whatsapp" in t -> "OUTCOME_ENGAGEMENT" to null
            "awareness" in t || "reach" in t || "brand" in t -> "OUTCOME_AWARENESS" to null
            else -> "OUTCOME_LEADS" to
                "Objective not recognisable from text; defaulted to OUTCOME_LEADS (verify before publish)."
        }
    }

    fun buildTargeting(req: PlanRequest): Pair<String, String> {
        val geo = buildJsonObject { put("countries", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(req.country.uppercase())) }) }
        val targeting = buildJsonObject {
            put("geo_locations", geo)
            req.ageMin?.let { put("age_min", it) }
            req.ageMax?.let { put("age_max", it) }
            if (req.gender.isNotBlank()) put("genders", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(if (req.gender.equals("FEMALE", true)) 1 else 2)) })
            if (req.customAudienceIds.isNotEmpty()) put("custom_audiences", buildJsonArray {
                req.customAudienceIds.forEach { id -> add(buildJsonObject { put("id", id) }) }
            })
            if (req.lookalikeAudienceIds.isNotEmpty()) put("lookalike_audiences", buildJsonArray {
                req.lookalikeAudienceIds.forEach { id -> add(buildJsonObject { put("id", id) }) }
            })
            // fb-only placements, matching the live-verified duplicate flow.
            put("publisher_platforms", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("facebook")) })
            put("facebook_positions", buildJsonArray {
                listOf("feed", "facebook_reels", "profile_feed").forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
            })
        }
        val summary = buildString {
            append("geo=${req.country.uppercase()}")
            req.ageMin?.let { append(" age>=$it") }
            req.ageMax?.let { append(" age<=$it") }
            if (req.gender.isNotBlank()) append(" gender=${req.gender.uppercase()}")
            if (req.customAudienceIds.isNotEmpty()) append(" custom_audiences=${req.customAudienceIds.size}")
            if (req.lookalikeAudienceIds.isNotEmpty()) append(" lookalikes=${req.lookalikeAudienceIds.size}")
            append(" placements=facebook_feed/reels/profile")
        }
        return targeting.toString() to summary
    }

    /** Deterministic text variants from the brief only — no invented claims/credentials. */
    fun creativeVariants(req: PlanRequest): List<CreativeVariant> {
        val base = req.primaryText.trim()
        val head = req.headline.trim().ifBlank { req.campaignName }
        val variants = mutableListOf<CreativeVariant>()
        if (base.isNotBlank()) variants += CreativeVariant("${req.campaignName} — A", base, head, req.ctaType)
        if (base.isNotBlank()) {
            val altHead = when (req.ctaType) {
                "APPLY_NOW" -> "Apply now — ${req.campaignName}"
                "LEARN_MORE" -> "Learn more — ${req.campaignName}"
                "GET_QUOTE" -> "Get a quote — ${req.campaignName}"
                else -> "Sign up — ${req.campaignName}"
            }
            variants += CreativeVariant("${req.campaignName} — B", base, altHead, req.ctaType)
        }
        if (req.description.isNotBlank() && variants.isNotEmpty()) {
            variants += CreativeVariant("${req.campaignName} — C", "${variants[0].message}\n${req.description.trim()}", head, req.ctaType)
        }
        return variants
    }

    fun defaultFormQuestions(): List<FormQuestion> = listOf(
        // Phase 10.2 live evidence (code 100/subcode 1892068): CUSTOM questions
        // REQUIRE an explicit label or Meta rejects the form ("Label missing
        // for custom questions"). Labels approved by user for acceptance run.
        FormQuestion("FULL_NAME", label = "Full name", type = "CUSTOM"),
        FormQuestion("EMAIL", label = "Email", type = "CUSTOM"),
        FormQuestion("PHONE_NUMBER", label = "Phone number", type = "CUSTOM"),
    )

    /** Pure validation: itemized errors, never throws. */
    fun validate(req: PlanRequest, accountResolved: Boolean, pageBound: Boolean): List<String> {
        val errors = mutableListOf<String>()
        if (!accountResolved) errors += "No locked ad account resolved (explicit > opt-in saved default required; never auto-select)."
        if (!pageBound) errors += "No Facebook Page bound (required for lead ads)."
        if (req.campaignName.isBlank()) errors += "campaign_name required."
        if (req.dailyBudgetMinor <= 0L) errors += "daily_budget_minor must be > 0."
        if (req.dailyBudgetMinor > AUTONOMOUS_MAX_DAILY_BUDGET_MINOR && req.mode == ExecutionMode.AUTONOMOUS) {
            errors += "AUTONOMOUS refused: daily budget ${req.dailyBudgetMinor} exceeds safety cap $AUTONOMOUS_MAX_DAILY_BUDGET_MINOR minor units."
        }
        if (req.country.length != 2) errors += "country must be a 2-letter code."
        val (objective, _) = inferObjective(req.objectiveText.ifBlank { req.campaignName })
        if (objective !in SUPPORTED_OBJECTIVES) errors += "Unsupported objective: $objective."
        if (req.ctaType.uppercase() !in CTA_TYPES) errors += "Unsupported CTA type: ${req.ctaType}."
        if (req.durationDays !in 1..365) errors += "duration_days must be within 1..365."
        if (listOf(req.primaryText, req.headline, req.description).any { containsFabricatedClaim(it) }) {
            errors += "Creative copy contains prohibited fabricated claims (testimonials/guarantees/discounts/accreditation). Reword from verified facts only."
        }
        val hasCreativeText = req.primaryText.isNotBlank() || req.headline.isNotBlank()
        if (!hasCreativeText && req.imageHash.isBlank() && req.linkUrl.isBlank()) {
            errors += "Creative requires primary text/headline, an uploaded image hash, or a link URL."
        }
        if (req.privacyPolicyUrl.isNotBlank() && !req.privacyPolicyUrl.startsWith("https://")) {
            errors += "privacy_policy_url must be an https URL."
        }
        if (req.mode != ExecutionMode.DRAFT && req.privacyPolicyUrl.isBlank()) {
            errors += "privacy_policy_url required to create the Instant Form (APPROVAL/AUTONOMOUS modes)."
        }
        return errors
    }

    fun protectionError(targetCampaignExternalId: String?): String? =
        if (targetCampaignExternalId == PROTECTED_CAMPAIGN_EXTERNAL_ID)
            "Refused: campaign $PROTECTED_CAMPAIGN_EXTERNAL_ID is protected and must remain untouched without explicit authorization."
        else null

    fun plan(req: PlanRequest, accountResolved: Boolean, pageBound: Boolean): CampaignPlan {
        val (objective, objectiveAssumption) = inferObjective(req.objectiveText.ifBlank { req.campaignName })
        val (targetingJson, targetingSummary) = buildTargeting(req)
        val assumptions = mutableListOf<String>().apply {
            objectiveAssumption?.let { add(it) }
            add("destination_type=ON_AD + optimization_goal=LEAD_GENERATION (live-verified spec for lead campaigns on this account family).")
            add("Placements restricted to Facebook feed/reels/profile (fb-only normalization, live-verified).")
            if (req.primaryText.isBlank() && req.headline.isBlank()) add("No creative copy supplied; variants will be minimal (image/link only) — add verified copy before publish.")
            if (req.mode == ExecutionMode.AUTONOMOUS) add("AUTONOMOUS publish honoured only within caps: daily_budget <= $AUTONOMOUS_MAX_DAILY_BUDGET_MINOR minor units.")
        }
        return CampaignPlan(
            request = req,
            objective = objective,
            destinationType = "ON_AD",
            optimizationGoal = if (objective == "OUTCOME_LEADS") "LEAD_GENERATION" else "OFFSITE_CONVERSIONS",
            targetingJson = targetingJson,
            targetingSummary = targetingSummary,
            assumptions = assumptions,
            creativeVariants = creativeVariants(req),
            formQuestions = defaultFormQuestions(),
            errors = validate(req, accountResolved, pageBound),
        )
    }

    /** Lead-form create payload (Page token applied by connector). */
    fun leadFormPayload(formName: String, req: PlanRequest): JsonObject = buildJsonObject {
        put("name", formName)
        put("locale", "en_US")
        put("questions", buildJsonArray {
            defaultFormQuestions().forEach { q ->
                add(buildJsonObject {
                    put("key", q.key); put("type", q.type)
                    q.label?.let { put("label", it) }
                })
            }
        })
        put("privacy_policy", buildJsonObject {
            put("url", req.privacyPolicyUrl)
            put("link_text", "Privacy Policy")
        })
        // Phase 10.2 (Option A/C): WhatsApp completion CTA.
        // Live evidence: omitting phone fields -> HTTP 400 (form gate abort).
        // Approved correction (Option C-i, user-confirmed number): include
        // business_phone_number + country_code. Known risk (community
        // evidence): button may render tel: instead of WhatsApp deep-link —
        // never silently substituted; result is read back and reported.
        put("thank_you_page", buildJsonObject {
            put("title", "Thank you"); put("body", "Thanks — we will be in touch.")
            put("button_text", "Chat on WhatsApp"); put("button_type", "WHATSAPP")
            if (req.whatsappBusinessPhone.isNotBlank()) {
                put("business_phone_number", req.whatsappBusinessPhone.trim())
                put("country_code", req.whatsappCountryCode.uppercase())
            }
        })
    }
}
