package com.androidharness.app.marketing.database

/**
 * Planned Room schema for the marketing system (Phase 0: plan only).
 *
 * Phase 0 deliberately does NOT change the production Room schema
 * (Database.kt stays at version 14, migrations intact). When Phase 1 lands,
 * add these tables with MIGRATION_14_15 in Database.kt following the
 * existing migration pattern:
 *
 *  - sheet_sync_log      (append idempotency: spreadsheetId, range, rowHash, appendedAt)
 *  - crm_leads           (mirror: externalId PK, name, phone, email, status, updatedAt) + FTS
 *  - crm_sync_state      (key/value cursor + outbox flag)
 *  - ad_campaigns        (campaignId PK, adAccountId, name, status)
 *  - ad_insight_daily    (campaignId+date PK, impressions, clicks, spend, conversions)
 *  - kb_documents/kb_chunks (Phase 5, FTS4 like message_fts)
 *  - draft_reviews       (Phase 5 approval queue)
 */
object MarketingDatabasePlan {
    const val CURRENT_PRODUCTION_VERSION = 14
    const val FIRST_MARKETING_VERSION = 15
    val plannedTables = listOf(
        "sheet_sync_log",
        "crm_leads",
        "crm_sync_state",
        "ad_campaigns",
        "ad_insight_daily",
    )
}
