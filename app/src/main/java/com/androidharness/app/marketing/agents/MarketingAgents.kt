package com.androidharness.app.marketing.agents

/**
 * Marketing agent role definitions (Phase 0: declarations only).
 *
 * Agents execute through the existing harness agent loop + ToolRegistry;
 * these types only name the roles and their guardrails so Phase 1+ tools
 * can be scoped per agent. No agent runs in Phase 0.
 */
enum class MarketingAgentRole(val purpose: String, val mayMutateSpend: Boolean = false) {
    CAMPAIGN_ANALYST("Read-only campaign performance analysis and CPL alerts"),
    LEAD_OPERATOR("Lead triage, Sheets append and CRM sync"),
    COPYWRITER("Ad-copy and follow-up drafts (human approval required before publish)"),
    REPORT_WRITER("Weekly/daily marketing digests"),
    DATA_STEWARD("Schema validation and dedupe across Sheets and CRM"),
}

object MarketingAgentGuardrails {
    /** Mutating spend actions always require the CapabilityDialog approval. */
    fun requiresApproval(role: MarketingAgentRole): Boolean =
        role.mayMutateSpend || role == MarketingAgentRole.COPYWRITER
}
