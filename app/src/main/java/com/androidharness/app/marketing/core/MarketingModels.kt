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
    val date: String,          // ISO yyyy-MM-dd
    val impressions: Long = 0,
    val clicks: Long = 0,
    val spend: Double = 0.0,   // account currency
    val conversions: Long = 0,
    val revenue: Double = 0.0,
) {
    /** Click-through rate as a fraction (0.0..1.0); 0 when no impressions. */
    val ctr: Double get() = if (impressions > 0) clicks.toDouble() / impressions else 0.0

    /** Cost per conversion; null when there are no conversions yet. */
    val costPerConversion: Double? get() = if (conversions > 0) spend / conversions else null

    /** Return on ad spend; null when spend is zero. */
    val roas: Double? get() = if (spend > 0) revenue / spend else null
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
