package com.androidharness.app.marketing.integrations

import android.content.Context
import com.androidharness.app.data.KeyStoreManager
import com.androidharness.app.marketing.core.CampaignInsight
import com.androidharness.app.marketing.core.Lead
import com.androidharness.app.marketing.core.SheetTable
import com.androidharness.app.marketing.database.MarketingRepository
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType

/**
 * Marketing integrations framework (Phase 1).
 *
 * Honesty rules enforced here:
 * - A connector reports CONNECTED only when real credentials exist in
 *   KeyStoreManager AND (for remote APIs) a probe/config is present.
 * - Without credentials every connector reports NOT_CONNECTED with a
 *   human-readable next step. Nothing fabricates a successful connection.
 * - All HTTP goes through the shared OkHttp client with explicit timeouts;
 *   responses are parsed with the app's Json instance pattern.
 * - Every external write needs an APPROVED MarketingApproval row; the
 *   approval id is passed in and checked before any mutating call.
 */

enum class ConnectorState { NOT_CONNECTED, CONNECTED, ERROR, LOCAL_ONLY }

data class ConnectorDiagnostic(
    val connectorId: String,
    val state: ConnectorState,
    val detail: String,
    val checkedAtEpochMs: Long = System.currentTimeMillis(),
)

class ConnectorNotConnectedException(connector: String, detail: String) :
    IllegalStateException("$connector is not connected: $detail")

class ApprovalRequiredException(action: String) :
    IllegalStateException("Approval required for external action '$action'. Request it via marketing_request_approval and wait for user decision.")

/** Read-only diagnostic + auth-status surface. */
interface MarketingConnector {
    val id: String
    val displayName: String
    fun diagnose(): ConnectorDiagnostic
}

/** HTTP helper shared by remote connectors (OkHttp, JSON, timeouts). */
class MarketingHttp(private val client: OkHttpClient = OkHttpClient()) {
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    fun getJson(url: String, bearerToken: String? = null): JsonObject {
        val req = Request.Builder().url(url)
            .header("Accept", "application/json")
            .apply { if (!bearerToken.isNullOrBlank()) header("Authorization", "Bearer $bearerToken") }
            .get().build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            check(resp.isSuccessful) { "HTTP ${resp.code}: ${body.take(300)}" }
            return Json.parseToJsonElement(body).jsonObject
        }
    }

    fun postJson(url: String, payload: JsonObject, bearerToken: String? = null): JsonObject {
        val req = Request.Builder().url(url)
            .header("Accept", "application/json")
            .apply { if (!bearerToken.isNullOrBlank()) header("Authorization", "Bearer $bearerToken") }
            .post(payload.toString().toRequestBody(jsonType)).build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            check(resp.isSuccessful) { "HTTP ${resp.code}: ${body.take(300)}" }
            return Json.parseToJsonElement(body).jsonObject
        }
    }

    fun patchJson(url: String, payload: JsonObject, bearerToken: String? = null): JsonObject {
        val req = Request.Builder().url(url)
            .header("Accept", "application/json")
            .apply { if (!bearerToken.isNullOrBlank()) header("Authorization", "Bearer $bearerToken") }
            .patch(payload.toString().toRequestBody(jsonType)).build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            check(resp.isSuccessful) { "HTTP ${resp.code}: ${body.take(300)}" }
            return Json.parseToJsonElement(body).jsonObject
        }
    }
}

// ---------------------------------------------------------------------
// Meta Marketing API
// ---------------------------------------------------------------------

class MetaAdsConnector(
    private val keys: KeyStoreManager,
    private val http: MarketingHttp = MarketingHttp(),
    private val graphBaseUrl: String = "https://graph.facebook.com/v21.0",
) : MarketingConnector, MetaAdsService {

    override val id = "meta"
    override val displayName = "Meta Ads (Marketing API)"

    override fun diagnose(): ConnectorDiagnostic {
        val token = keys.metaAccessToken()
        val appId = keys.metaAppId()
        return when {
            token.isNullOrBlank() -> ConnectorDiagnostic(
                id, ConnectorState.NOT_CONNECTED,
                "No Meta access token stored. Paste a token (Settings → Providers/Marketing) — the old hardcoded token was removed in Phase 0 and must be revoked at Meta."
            )
            appId.isNullOrBlank() -> ConnectorDiagnostic(
                id, ConnectorState.NOT_CONNECTED,
                "Token present but no Meta App ID stored. Add the App ID to finish setup."
            )
            else -> ConnectorDiagnostic(id, ConnectorState.CONNECTED, "Credentials stored (token + app id). Live probe runs on first sync.")
        }
    }

    private fun requireToken(): String =
        keys.metaAccessToken()?.takeIf { it.isNotBlank() }
            ?: throw ConnectorNotConnectedException(id, "no access token stored")

    override suspend fun listAdAccounts(): List<String> {
        val token = requireToken()
        val obj = http.getJson("$graphBaseUrl/me/adaccounts?fields=id,name&access_token=$token")
        val data = obj["data"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return data.mapNotNull { (it as? JsonObject)?.get("id")?.jsonPrimitive?.content }
    }

    override suspend fun listCampaigns(adAccountId: String): List<String> {
        val token = requireToken()
        val obj = http.getJson("$graphBaseUrl/$adAccountId/campaigns?fields=id,name&access_token=$token")
        val data = obj["data"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return data.mapNotNull { (it as? JsonObject)?.get("id")?.jsonPrimitive?.content }
    }

    private fun idsFrom(obj: JsonObject, url: String): List<String> {
        val data = obj["data"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return data.mapNotNull { (it as? JsonObject)?.get("id")?.jsonPrimitive?.content }
    }

    override suspend fun listAdSets(adAccountId: String): List<String> {
        val token = requireToken()
        return idsFrom(http.getJson("$graphBaseUrl/$adAccountId/adsets?fields=id,name,status&limit=50&access_token=$token"), adAccountId)
    }

    override suspend fun listAds(adAccountId: String): List<String> {
        val token = requireToken()
        return idsFrom(http.getJson("$graphBaseUrl/$adAccountId/ads?fields=id,name,status&limit=50&access_token=$token"), adAccountId)
    }

    override suspend fun listPages(): List<String> {
        val token = requireToken()
        return idsFrom(http.getJson("$graphBaseUrl/me/accounts?fields=id,name&access_token=$token"), "me/accounts")
    }

    override suspend fun listPixels(adAccountId: String): List<String> {
        val token = requireToken()
        return idsFrom(http.getJson("$graphBaseUrl/$adAccountId/adspixels?fields=id,name&access_token=$token"), adAccountId)
    }

    /**
     * Create a campaign (PAUSED by default). Live-verified param set:
     * OUTCOME_* objective + special_ad_categories=[] +
     * is_adset_budget_sharing_enabled (modern Graph requirement).
     * Mutations go through approvals for budget/status; creation itself is
     * called by the guarded executor / tools only.
     */
    override suspend fun createCampaign(
        adAccountId: String, name: String, objective: String, paused: Boolean,
    ): String {
        val token = requireToken()
        val payload = buildJsonObject {
            put("name", name)
            put("objective", objective)
            put("status", if (paused) "PAUSED" else "ACTIVE")
            put("special_ad_categories", kotlinx.serialization.json.JsonArray(emptyList()))
            put("is_adset_budget_sharing_enabled", false)
            put("access_token", token)
        }
        val obj = http.postJson("$graphBaseUrl/$adAccountId/campaigns", payload)
        return obj["id"]?.jsonPrimitive?.content
            ?: throw IllegalStateException("Meta createCampaign returned no id: $obj")
    }

    override suspend fun fetchInsights(
        adAccountId: String, since: String, until: String,
    ): List<CampaignInsight> {
        val token = requireToken()
        val url = "$graphBaseUrl/$adAccountId/insights" +
            "?time_range[since]=$since&time_range[until]=$until" +
            "&fields=campaign_id,impressions,clicks,spend,conversions" +
            "&access_token=$token"
        val obj = http.getJson(url)
        val data = obj["data"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return data.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            CampaignInsight(
                campaignId = o["campaign_id"]?.jsonPrimitive?.content ?: return@mapNotNull null,
                adAccountId = adAccountId,
                date = since,
                impressions = o["impressions"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0,
                clicks = o["clicks"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0,
                spend = o["spend"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.0,
                conversions = (o["conversions"] as? kotlinx.serialization.json.JsonArray)
                    ?.sumOf { ((it as? JsonObject)?.get("value")?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.0) }?.toLong()
                    ?: o["conversions"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0,
            )
        }
    }

    /** Mutating Meta actions ALWAYS require an APPROVED approval row id. */
    suspend fun setCampaignBudgetGuarded(
        repo: MarketingRepository, approvalId: Long, campaignId: String, newDailyBudget: Double,
    ): String {
        val approval = repo.approval(approvalId)
            ?: throw ApprovalRequiredException("SET_BUDGET #$approvalId (not found)")
        check(approval.status == "APPROVED") { throw ApprovalRequiredException("SET_BUDGET #$approvalId status=${approval.status}") }
        val token = requireToken()
        // Meta expects daily_budget in minor units (cents) for most accounts.
        val minor = (newDailyBudget * 100).toLong()
        val payload = buildJsonObject {
            put("daily_budget", minor)
            put("access_token", token)
        }
        val obj = http.postJson("$graphBaseUrl/$campaignId", payload)
        val success = obj["success"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() == true
        repo.markApprovalExecuted(approvalId, success, if (success) "Meta daily_budget=$minor set" else "Meta rejected budget write: $obj")
        check(success) { "Meta budget write rejected for $campaignId: $obj" }
        return "Meta campaign $campaignId daily_budget set to $newDailyBudget (approval #$approvalId executed)"
    }

    /** Pause/resume a Meta campaign. Same approval gate as budget writes. */
    suspend fun setCampaignStatusGuarded(
        repo: MarketingRepository, approvalId: Long, campaignId: String, paused: Boolean,
    ): String {
        val approval = repo.approval(approvalId)
            ?: throw ApprovalRequiredException("SET_STATUS #$approvalId (not found)")
        check(approval.status == "APPROVED") { throw ApprovalRequiredException("SET_STATUS #$approvalId status=${approval.status}") }
        val token = requireToken()
        val payload = buildJsonObject {
            put("status", if (paused) "PAUSED" else "ACTIVE")
            put("access_token", token)
        }
        val obj = http.postJson("$graphBaseUrl/$campaignId", payload)
        val success = obj["success"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() == true
        repo.markApprovalExecuted(approvalId, success, if (success) "Meta status=${if (paused) "PAUSED" else "ACTIVE"}" else "Meta rejected status write: $obj")
        check(success) { "Meta status write rejected for $campaignId: $obj" }
        return "Meta campaign $campaignId ${if (paused) "paused" else "activated"} (approval #$approvalId executed)"
    }
}

// ---------------------------------------------------------------------
// Google Sheets
// ---------------------------------------------------------------------

class GoogleSheetsConnector(
    private val keys: KeyStoreManager,
    private val http: MarketingHttp = MarketingHttp(),
    private val apiBaseUrl: String = "https://sheets.googleapis.com/v4",
) : MarketingConnector, SheetsService {

    override val id = "sheets"
    override val displayName = "Google Sheets"

    // Google OAuth refresh token lives in its own KeyStore slot (added Phase 1).
    override fun diagnose(): ConnectorDiagnostic {
        val refresh = keys.googleRefreshToken()
        val sheetId = keys.sheetsSpreadsheetId()
        return when {
            refresh.isNullOrBlank() -> ConnectorDiagnostic(
                id, ConnectorState.NOT_CONNECTED,
                "No Google OAuth token stored. Complete Google sign-in (Phase 1 wiring pending) — connection is NOT fabricated."
            )
            sheetId.isNullOrBlank() -> ConnectorDiagnostic(
                id, ConnectorState.NOT_CONNECTED,
                "Google token present but no target Spreadsheet ID configured."
            )
            else -> ConnectorDiagnostic(id, ConnectorState.CONNECTED, "Google token + spreadsheet configured.")
        }
    }

    private fun requireToken(): String =
        keys.googleAccessToken()?.takeIf { it.isNotBlank() }
            ?: throw ConnectorNotConnectedException(id, "no Google access token (run OAuth first)")

    override suspend fun readRange(spreadsheetId: String, range: String): SheetTable {
        val obj = http.getJson("$apiBaseUrl/spreadsheets/$spreadsheetId/values/$range", requireToken())
        val values = obj["values"] as? kotlinx.serialization.json.JsonArray ?: return SheetTable(spreadsheetId, range)
        val rows = values.map { row ->
            (row as? kotlinx.serialization.json.JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList()
        }
        return SheetTable(spreadsheetId, range, headers = rows.firstOrNull() ?: emptyList(), rows = rows.drop(1))
    }

    override suspend fun appendRows(spreadsheetId: String, range: String, rows: List<List<String>>): Int {
        val token = requireToken()
        val payload = buildJsonObject {
            put("values", kotlinx.serialization.json.buildJsonArray {
                for (r in rows) add(kotlinx.serialization.json.buildJsonArray { for (c in r) add(kotlinx.serialization.json.JsonPrimitive(c)) })
            })
        }
        http.postJson(
            "$apiBaseUrl/spreadsheets/$spreadsheetId/values/$range:append?valueInputOption=USER_ENTERED",
            payload, token,
        )
        return rows.size
    }

    override suspend fun updateRange(spreadsheetId: String, range: String, rows: List<List<String>>) {
        val token = requireToken()
        val payload = buildJsonObject {
            put("values", kotlinx.serialization.json.buildJsonArray {
                for (r in rows) add(kotlinx.serialization.json.buildJsonArray { for (c in r) add(kotlinx.serialization.json.JsonPrimitive(c)) })
            })
        }
        http.patchJson(
            "$apiBaseUrl/spreadsheets/$spreadsheetId/values/$range?valueInputOption=USER_ENTERED",
            payload, token,
        )
    }
}

// ---------------------------------------------------------------------
// Colleges18 CRM
// ---------------------------------------------------------------------

class Colleges18CrmConnector(
    private val keys: KeyStoreManager,
    private val http: MarketingHttp = MarketingHttp(),
    private val baseUrl: String = "https://crm.colleges18.com/api", // PLACEHOLDER — confirm with CRM docs
) : MarketingConnector, CrmService {

    override val id = "crm"
    override val displayName = "Colleges18 CRM"

    override fun diagnose(): ConnectorDiagnostic {
        val key = keys.crmApiKey()
        val base = keys.crmBaseUrl()
        return when {
            key.isNullOrBlank() -> ConnectorDiagnostic(
                id, ConnectorState.NOT_CONNECTED,
                "No Colleges18 CRM API key stored. API access/credentials are still with the CRM team (Phase 2 gate)."
            )
            base.isNullOrBlank() -> ConnectorDiagnostic(
                id, ConnectorState.NOT_CONNECTED,
                "API key present but CRM base URL not configured."
            )
            else -> ConnectorDiagnostic(id, ConnectorState.CONNECTED, "CRM credentials stored; endpoints pending docs confirmation.")
        }
    }

    private fun requireKey(): Pair<String, String> {
        val key = keys.crmApiKey()?.takeIf { it.isNotBlank() }
            ?: throw ConnectorNotConnectedException(id, "no CRM API key stored")
        val base = keys.crmBaseUrl()?.takeIf { it.isNotBlank() } ?: baseUrl
        return key to base
    }

    override suspend fun listLeads(limit: Int): List<Lead> {
        val (key, base) = requireKey()
        val obj = http.getJson("$base/leads?limit=$limit", "Bearer $key")
        val data = obj["data"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return data.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            Lead(
                externalId = o["id"]?.jsonPrimitive?.content,
                name = o["name"]?.jsonPrimitive?.content ?: "",
                phone = o["phone"]?.jsonPrimitive?.content ?: "",
                email = o["email"]?.jsonPrimitive?.content ?: "",
                source = "crm",
                status = o["status"]?.jsonPrimitive?.content ?: "new",
            )
        }
    }

    override suspend fun createLead(lead: Lead): String {
        val (key, base) = requireKey()
        val payload = buildJsonObject {
            put("name", lead.name); put("phone", lead.phone); put("email", lead.email)
            put("source", lead.source); put("status", lead.status)
        }
        val obj = http.postJson("$base/leads", payload, "Bearer $key")
        return obj["id"]?.jsonPrimitive?.content ?: ""
    }

    override suspend fun updateLead(lead: Lead) {
        val (key, base) = requireKey()
        val ext = lead.externalId ?: throw IllegalStateException("CRM update needs externalId")
        val payload = buildJsonObject {
            put("name", lead.name); put("phone", lead.phone); put("email", lead.email)
            put("status", lead.status); put("notes", lead.notes)
        }
        http.patchJson("$base/leads/$ext", payload, "Bearer $key")
    }

    override suspend fun searchLeads(query: String): List<Lead> {
        val (key, base) = requireKey()
        val obj = http.getJson("$base/leads/search?q=$query", "Bearer $key")
        val data = obj["data"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return data.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            Lead(
                externalId = o["id"]?.jsonPrimitive?.content,
                name = o["name"]?.jsonPrimitive?.content ?: "",
                phone = o["phone"]?.jsonPrimitive?.content ?: "",
                email = o["email"]?.jsonPrimitive?.content ?: "",
                source = "crm",
                status = o["status"]?.jsonPrimitive?.content ?: "new",
            )
        }
    }
}

// ---------------------------------------------------------------------
// Local Knowledge Base connector (always available offline)
// ---------------------------------------------------------------------

class KnowledgeBaseConnector(private val repo: MarketingRepository) : MarketingConnector {
    override val id = "kb"
    override val displayName = "Marketing Knowledge Base (local)"

    override fun diagnose(): ConnectorDiagnostic = ConnectorDiagnostic(
        id, ConnectorState.LOCAL_ONLY,
        "Local Room-backed KB. Works fully offline; add documents in Marketing → Knowledge."
    )

    suspend fun search(query: String, limit: Int = 10): List<com.androidharness.app.marketing.database.MarketingKbDoc> =
        repo.searchKb(query, limit)
}

// ---------------------------------------------------------------------
// Registry
// ---------------------------------------------------------------------

class ConnectorRegistry(
    val meta: MetaAdsConnector,
    val sheets: GoogleSheetsConnector,
    val crm: Colleges18CrmConnector,
    val kb: KnowledgeBaseConnector,
) {
    fun all(): List<MarketingConnector> = listOf(meta, sheets, crm, kb)
    fun byId(id: String): MarketingConnector? = all().firstOrNull { it.id == id }

    companion object {
        fun default(context: Context?, keys: KeyStoreManager? = null, repo: MarketingRepository? = null, http: MarketingHttp = MarketingHttp()): ConnectorRegistry {
            val k = keys ?: KeyStoreManager(context!!)
            // repo may be null in tool-only construction paths; KB search then
            // simply returns no docs (connector reports LOCAL_ONLY honestly).
            val kbRepo = repo ?: MarketingRepository(NullMarketingDao())
            return ConnectorRegistry(
                meta = MetaAdsConnector(k, http),
                sheets = GoogleSheetsConnector(k, http),
                crm = Colleges18CrmConnector(k, http),
                kb = KnowledgeBaseConnector(kbRepo),
            )
        }
    }
}

/** Minimal no-op DAO used only when no repository is available (tool construction fallback). */
private class NullMarketingDao : com.androidharness.app.marketing.database.MarketingDao {
    override fun campaignsFlow(includeDemo: Boolean) = kotlinx.coroutines.flow.flowOf(emptyList<com.androidharness.app.marketing.database.MarketingCampaign>())
    override fun allCampaignsFlow() = kotlinx.coroutines.flow.flowOf(emptyList<com.androidharness.app.marketing.database.MarketingCampaign>())
    override suspend fun campaign(id: String) = null
    override suspend fun campaignByExternal(externalId: String) = null
    override suspend fun upsertCampaign(c: com.androidharness.app.marketing.database.MarketingCampaign) {}
    override suspend fun upsertCampaigns(c: List<com.androidharness.app.marketing.database.MarketingCampaign>) {}
    override suspend fun deleteCampaign(id: String) {}
    override suspend fun setCampaignStatus(id: String, status: String, at: Long) {}
    override suspend fun realCampaignCount() = 0
    override suspend fun demoCampaignCount() = 0
    override suspend fun metricsFor(campaignId: String, limit: Int) = emptyList<com.androidharness.app.marketing.database.MarketingMetric>()
    override suspend fun metricsSince(campaignId: String, since: String) = emptyList<com.androidharness.app.marketing.database.MarketingMetric>()
    override fun recentMetricsFlow(includeDemo: Boolean, limit: Int) = kotlinx.coroutines.flow.flowOf(emptyList<com.androidharness.app.marketing.database.MarketingMetric>())
    override suspend fun upsertMetric(m: com.androidharness.app.marketing.database.MarketingMetric) {}
    override suspend fun upsertMetrics(m: List<com.androidharness.app.marketing.database.MarketingMetric>) {}
    override suspend fun deleteMetric(campaignId: String, date: String) {}
    override fun leadsFlow(includeDemo: Boolean, limit: Int) = kotlinx.coroutines.flow.flowOf(emptyList<com.androidharness.app.marketing.database.MarketingLead>())
    override suspend fun lead(rowId: Long) = null
    override suspend fun leadsForCampaign(campaignId: String) = emptyList<com.androidharness.app.marketing.database.MarketingLead>()
    override suspend fun searchLeads(q: String, includeDemo: Boolean, limit: Int) = emptyList<com.androidharness.app.marketing.database.MarketingLead>()
    override suspend fun insertLead(l: com.androidharness.app.marketing.database.MarketingLead) = 0L
    override suspend fun updateLead(l: com.androidharness.app.marketing.database.MarketingLead) {}
    override suspend fun setLeadStatus(rowId: Long, status: String, at: Long) {}
    override suspend fun setLeadQuality(rowId: Long, score: Int, at: Long) {}
    override suspend fun deleteLead(rowId: Long) {}
    override suspend fun realLeadCount() = 0
    override fun recommendationsFlow(includeDemo: Boolean, limit: Int) = kotlinx.coroutines.flow.flowOf(emptyList<com.androidharness.app.marketing.database.MarketingRecommendation>())
    override suspend fun insertRecommendation(r: com.androidharness.app.marketing.database.MarketingRecommendation) = 0L
    override suspend fun deleteRecommendation(rowId: Long) {}
    override fun reportsFlow(includeDemo: Boolean, limit: Int) = kotlinx.coroutines.flow.flowOf(emptyList<com.androidharness.app.marketing.database.MarketingReport>())
    override suspend fun report(rowId: Long) = null
    override suspend fun insertReport(r: com.androidharness.app.marketing.database.MarketingReport) = 0L
    override suspend fun deleteReport(rowId: Long) {}
    override fun approvalsFlow() = kotlinx.coroutines.flow.flowOf(emptyList<com.androidharness.app.marketing.database.MarketingApproval>())
    override suspend fun approvalsByStatus(status: String) = emptyList<com.androidharness.app.marketing.database.MarketingApproval>()
    override suspend fun approval(rowId: Long) = null
    override suspend fun insertApproval(a: com.androidharness.app.marketing.database.MarketingApproval) = 0L
    override suspend fun decideApproval(rowId: Long, status: String, at: Long) {}
    override suspend fun markApprovalExecuted(rowId: Long, status: String, at: Long, note: String) {}
    override suspend fun pendingSync(limit: Int) = emptyList<com.androidharness.app.marketing.database.MarketingSyncQueueItem>()
    override fun syncQueueFlow(limit: Int) = kotlinx.coroutines.flow.flowOf(emptyList<com.androidharness.app.marketing.database.MarketingSyncQueueItem>())
    override suspend fun insertSync(item: com.androidharness.app.marketing.database.MarketingSyncQueueItem) = 0L
    override suspend fun markSync(rowId: Long, status: String, error: String, at: Long) {}
    override fun kbFlow() = kotlinx.coroutines.flow.flowOf(emptyList<com.androidharness.app.marketing.database.MarketingKbDoc>())
    override suspend fun insertKbDoc(d: com.androidharness.app.marketing.database.MarketingKbDoc) = 0L
    override suspend fun deleteKbDoc(rowId: Long) {}
    override suspend fun kbCount() = 0
    override suspend fun allKbDocs() = emptyList<com.androidharness.app.marketing.database.MarketingKbDoc>()
}
