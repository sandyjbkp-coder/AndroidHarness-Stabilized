package com.androidharness.app.marketing.integrations

import com.androidharness.app.marketing.core.CampaignInsight
import com.androidharness.app.marketing.core.Lead
import com.androidharness.app.marketing.core.SheetTable

/**
 * Integration service contracts for the marketing system.
 *
 * Phase 0 defines the seams only. Implementations arrive in their phases:
 * Google Sheets -> Phase 1, Colleges18 CRM -> Phase 2, Meta Ads -> Phase 3.
 * All implementations must talk HTTP via the shared OkHttp stack and store
 * credentials via MarketingSecretStore/KeyStoreManager.
 */
interface SheetsService {
    suspend fun readRange(spreadsheetId: String, range: String): SheetTable
    suspend fun appendRows(spreadsheetId: String, range: String, rows: List<List<String>>): Int
    suspend fun updateRange(spreadsheetId: String, range: String, rows: List<List<String>>)
}

interface CrmService {
    suspend fun listLeads(limit: Int = 100): List<Lead>
    suspend fun createLead(lead: Lead): String
    suspend fun updateLead(lead: Lead)
    suspend fun searchLeads(query: String): List<Lead>
}

/** Phase 10.3: an accessible Facebook Page (display only — never carries tokens). */
data class AccessiblePage(val id: String, val name: String)

interface MetaAdsService {
    suspend fun listAdAccounts(): List<String>
    suspend fun listCampaigns(adAccountId: String): List<String>
    suspend fun fetchInsights(adAccountId: String, since: String, until: String): List<CampaignInsight>
    suspend fun listAdSets(adAccountId: String): List<String>
    suspend fun listAds(adAccountId: String): List<String>
    /** Phase 10.2 read-only: ads under one ad set (GET only, typed rows). */
    suspend fun listAdsByAdSet(adAccountId: String, adsetId: String): List<Map<String, String>>
    suspend fun listPages(): List<String>
    /** Phase 10.3: typed accessible Pages (id+name only; tokens never leave the connector). */
    suspend fun listAccessiblePages(): List<AccessiblePage>
    suspend fun listPixels(adAccountId: String): List<String>
    suspend fun createCampaign(
        adAccountId: String, name: String, objective: String = "OUTCOME_LEADS", paused: Boolean = true,
        campaignDailyBudgetMinor: Long? = null, specialAdCategories: List<String> = emptyList(),
    ): String
    /** Phase 10 read-back: typed object summary via API (never fabricated). */
    suspend fun describeObject(objectId: String, fields: String): Map<String, String>
    /** Phase 10: create an Instant Lead Form on a Page (Page token). Returns form id. */
    suspend fun createLeadForm(pageId: String, formName: String, payloadJson: String): String
    /** Phase 10: upload an ad image by URL; returns image hash for creatives. */
    suspend fun uploadAdImage(adAccountId: String, imageUrl: String): String
    /** Instant Forms on the connected Page (needs Page token, not user token). */
    suspend fun listLeadForms(pageId: String): List<String>
    /** Leads of one form. Returns raw field_data maps (name/email/phone...). */
    suspend fun listFormLeads(formId: String, limit: Int = 25): List<Map<String, String>>
    /** Pixel diagnostics (name + last_fired_time). */
    suspend fun pixelDiagnostics(pixelId: String): String
    suspend fun accountDetail(adAccountId: String): String
    suspend fun createAdSet(
        adAccountId: String, campaignId: String, name: String,
        dailyBudgetMinor: Long, paused: Boolean = true, targetingJson: String = "",
    ): String
    suspend fun createAd(adAccountId: String, adSetId: String, name: String, adCreativeId: String, paused: Boolean = true): String
    suspend fun createAdCreative(
        adAccountId: String, name: String, link: String, message: String, headline: String, leadGenFormId: String = "",
    ): String
    suspend fun setObjectStatus(objectId: String, status: String): Boolean
    suspend fun duplicateCampaign(campaignId: String): String
    /** Send one Conversions API event (needs CAPI token; server-side only). */
    suspend fun sendConversionsApiEvent(
        pixelId: String, eventName: String, eventTimeEpochSec: Long,
        actionSource: String = "system_generated", customData: Map<String, Any?> = emptyMap(),
    ): String
}
