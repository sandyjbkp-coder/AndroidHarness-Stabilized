package com.androidharness.app.marketing.core

/**
 * Shared marketing domain models (Phase 0 foundation).
 *
 * These are deliberately provider-neutral value types. No network, Room or
 * Android-framework types leak in here so the rules engine and tests stay
 * pure JVM.
 */

/** A single ad-campaign performance snapshot (one day, one campaign). */
data class CampaignInsight(
    val campaignId: String,
    val adAccountId: String,
    val date: String,          // ISO yyyy-MM-dd (date_start of the window)
    val impressions: Long? = null,
    val clicks: Long? = null,
    val spend: Double? = null,   // account currency
    val conversions: Long? = null,
    val revenue: Double? = null,
    // Phase 2: nullable Meta fields (null = unavailable, never faked as 0)
    val reach: Long? = null,
    val ctr: Double? = null,
    val cpc: Double? = null,
    val cpm: Double? = null,
    val costPerResult: Double? = null,
    val leads: Long? = null,
    /** Phase 8.1: window stop date (daily rows: same day as date). */
    val dateStop: String? = null,
    val frequency: Double? = null,
) {
    /** Click-through rate as a fraction (0.0..1.0); 0 when no impressions. */
    val computedCtr: Double? get() = if ((impressions ?: 0) > 0) (clicks ?: 0).toDouble() / impressions!! else null

    /** Cost per conversion; null when there are no conversions yet. */
    val costPerConversion: Double? get() = costPerResult ?: if ((conversions ?: 0) > 0) (spend ?: 0.0) / conversions!! else null

    /** Return on ad spend; null when spend is zero. */
    val roas: Double? get() = if ((spend ?: 0.0) > 0) (revenue ?: 0.0) / spend!! else null
}

/** A lead as exchanged with Sheets / Colleges18 CRM. */
data class Lead(
    val externalId: String? = null,
    val name: String = "",
    val phone: String = "",
    val email: String = "",
    val source: String = "",        // e.g. "meta_ads", "sheets_import", "crm"
    val campaignId: String? = null,
    val status: String = "new",     // new | contacted | qualified | enrolled | lost
    val notes: String = "",
    val createdAtEpochMs: Long = 0L,
) {
    val isReachable: Boolean get() = phone.isNotBlank() || email.isNotBlank()
}

/** A row-oriented tabular payload for spreadsheet exchange. */
data class SheetTable(
    val spreadsheetId: String,
    val range: String,              // A1 notation, e.g. "Leads!A1:H"
    val headers: List<String> = emptyList(),
    val rows: List<List<String>> = emptyList(),
)
