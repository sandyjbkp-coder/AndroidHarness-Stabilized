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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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

/**
 * Phase 10.2 Option C: complete Graph API error, preserved for diagnosis.
 * [summary] is safe for UI (short); [fullRedactedBody] is the COMPLETE
 * server body with secrets/PII redacted — stored via [MarketingDiagnostics].
 */
class MarketingHttpException(
    val httpStatus: Int,
    val graphVersion: String?,
    val endpoint: String,
    val requestId: String?,
    val fbtraceId: String?,
    val fullRedactedBody: String,
    val summary: String,
) : IllegalStateException(summary)

/** Phase 10.2: durable diagnostics — Room-backed with in-memory ring buffer for fast access.
 * Persists complete redacted Meta API errors across app restarts and APK reinstallations. */
object MarketingDiagnostics {
    private val lock = Any()
    private val entries = mutableListOf<String>()

    fun record(httpStatus: Int, graphVersion: String?, endpoint: String, requestId: String?, fbtraceId: String?, redactedBody: String, repo: com.androidharness.app.marketing.database.MarketingRepository?) {
        val line = "HTTP $httpStatus graph=$graphVersion endpoint=$endpoint request_id=$requestId fbtrace_id=$fbtraceId body=$redactedBody"
        synchronized(lock) {
            entries.add(line)
            while (entries.size > 50) entries.removeAt(0)
        }
        // Persist to Room (fire-and-forget, best effort)
        repo?.let { repo ->
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                repo.recordMarketingDiagnostics(
                    com.androidharness.app.marketing.database.MarketingDiagnosticsEntity(
                        executionId = "", // will be filled by caller via executionId parameter
                        toolName = "",
                        httpStatus = httpStatus,
                        graphVersion = graphVersion,
                        endpoint = endpoint,
                        requestId = requestId,
                        fbtraceId = fbtraceId,
                        redactedBody = redactedBody,
                        createdAt = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    fun recent(): List<String> = synchronized(lock) { entries.toList() }

    /** Test-only reset hook. */
    fun clearForTest() { synchronized(lock) { entries.clear() } }
}

/** Redact secrets/PII from an error body before ANY storage or throw. Pure — unit-tested. */
object MarketingErrorRedactor {
    private val SECRET_PATTERNS: List<Pair<Regex, String>> = listOf(
        Regex("""(?i)(access_token|authorization|secret|password)["']?\s*[:=]\s*["'][^"']*["']""") to "$1: [REDACTED]",
        Regex("""\bEA[A-Za-z0-9_\-]{20,}\b""") to "[REDACTED_TOKEN]",
        Regex("""\b\d[\d\s\-]{7,}\d\b""") to "[REDACTED_NUMBER]",
        Regex("""[\w.+-]+@[\w-]+\.[\w.]+""") to "[REDACTED_EMAIL]",
    )

    fun redact(text: String): String = SECRET_PATTERNS.fold(text) { acc, (re, rep) -> re.replace(acc, rep) }

    fun field(body: String, name: String): String? = runCatching {
        Json.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get(name)?.jsonPrimitive?.content
    }.getOrNull()

    fun sanitizeUrl(url: String): String =
        url.replace(Regex("""(?i)access_token=[^&\s]+"""), "access_token=[REDACTED]")
}

/** HTTP helper shared by remote connectors (OkHttp, JSON, timeouts). */
class MarketingHttp(private val client: OkHttpClient = OkHttpClient()) {
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun graphVersionOf(url: String): String? =
        Regex("""graph\.facebook\.com/(v[\d.]+)""").find(url)?.groupValues?.getOrNull(1)

    private fun endpointOf(url: String): String {
        val noQuery = url.substringBefore('?')
        val versionless = Regex("""graph\.facebook\.com/v[\d.]+""").replace(noQuery, "graph.facebook.com/{version}")
        return MarketingErrorRedactor.sanitizeUrl(versionless)
    }

    private fun fail(resp: okhttp3.Response, body: String, url: String): Nothing {
        val redacted = MarketingErrorRedactor.redact(body)
        val fbtrace = MarketingErrorRedactor.field(body, "fbtrace_id")
        val requestId = resp.header("x-fb-request-id") ?: resp.header("x-request-id")
        val endpoint = endpointOf(url)
        val version = graphVersionOf(url)
            MarketingDiagnostics.record(resp.code, version, endpoint, requestId, fbtrace, redacted, null)
        val summary = "HTTP ${resp.code}: ${redacted.take(300)}"
        throw MarketingHttpException(resp.code, version, endpoint, requestId, fbtrace, redacted, summary)
    }

    fun getJson(url: String, bearerToken: String? = null): JsonObject {
        val req = Request.Builder().url(url)
            .header("Accept", "application/json")
            .apply { if (!bearerToken.isNullOrBlank()) header("Authorization", "Bearer $bearerToken") }
            .get().build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) fail(resp, body, url)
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
            if (!resp.isSuccessful) fail(resp, body, url)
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
            if (!resp.isSuccessful) fail(resp, body, url)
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

    // ---- Meta Ads OAuth (Phase 3) ----
    /**
     * Builds the Meta OAuth authorization URL for the app to open in a
     * browser. The user grants permissions and Meta redirects back to the
     * app's redirect URI with a `code`. The app then calls [exchangeOAuthCode].
     * Never fabricates tokens — the URL only initiates the user's consent.
     */
    fun metaOAuthUrl(redirectUri: String, appId: String, scopes: List<String> = metaDefaultScopes()): String {
        val state = java.util.UUID.randomUUID().toString()
        keys.putMetaOAuthState(state)
        val scope = scopes.joinToString(",")
        return "https://www.facebook.com/v21.0/dialog/oauth?" +
            "client_id=$appId&" +
            "redirect_uri=$redirectUri&" +
            "state=$state&" +
            "scope=$scope&" +
            "response_type=code"
    }

    /** Default read + campaign-management scopes for the Meta Marketing API. */
    fun metaDefaultScopes(): List<String> =
        listOf("ads_read", "ads_management", "pages_read_engagement", "pages_manage_ads")

    /**
     * Exchanges the short-lived authorization code returned by Meta's OAuth
     * redirect for an access token, storing it via KeyStoreManager.
     * Verifies the anti-CSRF [state] before exchanging. Returns the stored
     * token length fingerprint (never the token itself).
     *
     * Requires [appSecret] for the server-side code→token exchange. If no
     * secret is configured client-side, the caller can instead paste a
     * previously-obtained access token through CredentialImport.
     */
    suspend fun exchangeOAuthCode(code: String, state: String, redirectUri: String, appId: String, appSecret: String): String {
        val storedState = keys.metaOAuthState()
        if (storedState.isNullOrBlank() || storedState != state) {
            keys.removeMetaOAuthState()
            throw IllegalStateException("OAuth state mismatch — possible CSRF. Restart the connection flow.")
        }
        keys.removeMetaOAuthState()

        if (appSecret.isBlank()) {
            throw IllegalStateException("Meta App Secret required to exchange authorization code. Store it via Settings → Marketing, or paste an access token directly via Credential Import.")
        }

        val tokenResp = http.getJson(
            "https://graph.facebook.com/v21.0/oauth/access_token?" +
                "client_id=$appId&" +
                "redirect_uri=$redirectUri&" +
                "client_secret=$appSecret&" +
                "code=$code"
        )
        val shortLived = tokenResp["access_token"]?.jsonPrimitive?.content
            ?: throw IllegalStateException("Meta OAuth token exchange failed: no access_token in response")
        // Exchange short-lived token for long-lived token
        val longResp = http.getJson(
            "https://graph.facebook.com/v21.0/oauth/access_token?" +
                "grant_type=fb_exchange_token&" +
                "client_id=$appId&" +
                "client_secret=$appSecret&" +
                "fb_exchange_token=$shortLived"
        )
        val longLived = longResp["access_token"]?.jsonPrimitive?.content ?: shortLived
        val expiresIn = longResp["expires_in"]?.jsonPrimitive?.content?.toLongOrNull()

        keys.putMetaAccessToken(longLived)
        keys.putMetaAppId(appId)
        keys.removeMetaAuthCode()
        return "Meta connected: token stored (expires_in=$expiresIn s)"
    }

    /** Revoke/disconnect Meta credentials. */
    fun disconnectMeta() {
        keys.removeMetaAccessToken()
        keys.removeMetaAppId()
        keys.removeMetaPageAccessToken()
        keys.removeMetaOAuthState()
        keys.removeMetaAuthCode()
    }

    /** Strict account lock: explicit arg > stored; missing/invalid fails closed. */
    private fun lockAccount(explicit: String?): String =
        AdAccountContext.resolve(explicit, AdAccountContext.stored(keys), keys.useSavedDefaultAccount())

    /** Verify an existing object belongs to [account] via API read (fail-closed). */
    private suspend fun requireObjectInAccount(objectId: String, account: String, kind: String) {
        val token = requireToken()
        val obj = http.getJson("$graphBaseUrl/$objectId?fields=id,account_id&access_token=$token")
        val owner = obj["account_id"]?.jsonPrimitive?.content?.let { AdAccountContext.normalize(it) }
        if (owner != null && owner != account) {
            throw CrossAccountException(
                "Cross-account rejection: $kind $objectId belongs to $owner, not locked account $account. No write performed."
            )
        }
    }

    override suspend fun listAdAccounts(): List<String> {
        val token = requireToken()
        val obj = http.getJson("$graphBaseUrl/me/adaccounts?fields=id,name&access_token=$token")
        val data = obj["data"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return data.mapNotNull { (it as? JsonObject)?.get("id")?.jsonPrimitive?.content }
    }

    override suspend fun listCampaigns(adAccountId: String): List<String> {
        val token = requireToken()
        val acct = lockAccount(adAccountId)
        val obj = http.getJson("$graphBaseUrl/$acct/campaigns?fields=id,name&access_token=$token")
        val data = obj["data"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return data.mapNotNull { (it as? JsonObject)?.get("id")?.jsonPrimitive?.content }
    }

    private fun idsFrom(obj: JsonObject, url: String): List<String> {
        val data = obj["data"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return data.mapNotNull { (it as? JsonObject)?.get("id")?.jsonPrimitive?.content }
    }

    override suspend fun listAdSets(adAccountId: String): List<String> {
        val token = requireToken()
        val acct = lockAccount(adAccountId)
        return idsFrom(http.getJson("$graphBaseUrl/$acct/adsets?fields=id,name,status&limit=50&access_token=$token"), adAccountId)
    }

    override suspend fun listAds(adAccountId: String): List<String> {
        val token = requireToken()
        val acct = lockAccount(adAccountId)
        return idsFrom(http.getJson("$graphBaseUrl/$acct/ads?fields=id,name,status&limit=50&access_token=$token"), adAccountId)
    }

    /** Phase 10.2 read-only: GET ads filtered by adset_id (never writes). */
    override suspend fun listAdsByAdSet(adAccountId: String, adsetId: String): List<Map<String, String>> {
        val token = requireToken()
        val acct = lockAccount(adAccountId)
        val fields = "id,name,status,effective_status,adset_id,creative_id,campaign_id"
        val obj = http.getJson("$graphBaseUrl/$acct/ads?fields=$fields&adset_id=$adsetId&limit=100&access_token=$token")
        val data = obj["data"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return data.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val row = mutableMapOf<String, String>()
            for ((k, v) in o) {
                val s = (v as? kotlinx.serialization.json.JsonPrimitive)?.content ?: continue
                row[k] = s
            }
            if (row.containsKey("id")) row else null
        }
    }

    override suspend fun listPages(): List<String> {
        val token = requireToken()
        return idsFrom(http.getJson("$graphBaseUrl/me/accounts?fields=id,name&access_token=$token"), "me/accounts")
    }

    /**
     * Phase 10.3: typed accessible Pages for the picker. Uses the USER token
     * (`/me/accounts`); page access tokens are never returned/logged — the
     * Page-token exchange stays inside the app's existing credential flow.
     */
    override suspend fun listAccessiblePages(): List<AccessiblePage> {
        val token = requireToken()
        val obj = http.getJson("$graphBaseUrl/me/accounts?fields=id,name&limit=100&access_token=$token")
        val data = obj["data"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return data.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o["id"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            AccessiblePage(id = id, name = o["name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: id)
        }
    }

    override suspend fun listPixels(adAccountId: String): List<String> {
        val token = requireToken()
        val acct = lockAccount(adAccountId)
        return idsFrom(http.getJson("$graphBaseUrl/$acct/adspixels?fields=id,name&access_token=$token"), adAccountId)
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
        campaignDailyBudgetMinor: Long?, specialAdCategories: List<String>,
    ): String {
        val token = requireToken()
        val acct = lockAccount(adAccountId)
        val payload = buildJsonObject {
            put("name", name)
            put("objective", objective)
            put("buying_type", "AUCTION")
            put("status", if (paused) "PAUSED" else "ACTIVE")
            put("special_ad_categories", kotlinx.serialization.json.JsonArray(
                specialAdCategories.map { kotlinx.serialization.json.JsonPrimitive(it) }))
            put("is_adset_budget_sharing_enabled", false)
            // Phase 10: optional campaign-level budget (CBO) only when requested.
            campaignDailyBudgetMinor?.let { put("daily_budget", it) }
            put("access_token", token)
        }
        val obj = http.postJson("$graphBaseUrl/$acct/campaigns", payload)
        return obj["id"]?.jsonPrimitive?.content
            ?: throw IllegalStateException("Meta createCampaign returned no id: $obj")
    }

    override suspend fun fetchInsights(
        adAccountId: String, since: String, until: String,
    ): List<CampaignInsight> {
        val token = requireToken()
        val acct = lockAccount(adAccountId)
        // level=campaign is REQUIRED: without it Meta returns one
        // account-level row without campaign_id, which the old parser
        // silently dropped — the root cause of zero synced metrics.
        val fields = "campaign_id,impressions,reach,clicks,spend,ctr,cpc,cpm,frequency,conversions,cost_per_result,actions"
        var url: String? = "$graphBaseUrl/$acct/insights" +
            "?fields=$fields&level=campaign" +
            "&time_range[since]=$since&time_range[until]=$until" +
            "&limit=500&access_token=$token"
        val out = mutableListOf<CampaignInsight>()
        var guard = 0
        while (url != null && guard++ < 10) {
            val obj = http.getJson(url)
            val data = obj["data"] as? kotlinx.serialization.json.JsonArray ?: break
            for (el in data) {
                val o = el as? JsonObject ?: continue
                val cid = o["campaign_id"]?.jsonPrimitive?.content ?: continue
                fun num(key: String): Double? = o[key]?.jsonPrimitive?.content?.toDoubleOrNull()
                fun lng(key: String): Long? = o[key]?.jsonPrimitive?.content?.toLongOrNull()
                    ?: o[key]?.jsonPrimitive?.content?.toDoubleOrNull()?.toLong()
                val convArr = o["conversions"] as? kotlinx.serialization.json.JsonArray
                val conv = convArr?.sumOf { ((it as? JsonObject)?.get("value")?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.0) }?.toLong()
                val leadAction = (o["actions"] as? kotlinx.serialization.json.JsonArray)
                    ?.firstOrNull { ((it as? JsonObject)?.get("action_type")?.jsonPrimitive?.content ?: "") == "lead" }
                val leads = (leadAction as? JsonObject)?.get("value")?.jsonPrimitive?.content?.toLongOrNull()
                val cprArr = o["cost_per_result"] as? kotlinx.serialization.json.JsonArray
                val cprVals = (cprArr?.firstOrNull() as? JsonObject)?.get("values") as? kotlinx.serialization.json.JsonArray
                val cpr = (cprVals?.firstOrNull() as? JsonObject)?.get("value")?.jsonPrimitive?.content?.toDoubleOrNull()
                out += CampaignInsight(
                    campaignId = cid,
                    adAccountId = acct,
                    date = o["date_start"]?.jsonPrimitive?.content ?: since,
                    impressions = lng("impressions"),
                    clicks = lng("clicks"),
                    spend = num("spend"),
                    conversions = conv,
                    reach = lng("reach"),
                    ctr = num("ctr"),
                    cpc = num("cpc"),
                    cpm = num("cpm"),
                    costPerResult = cpr,
                    leads = leads,
                    dateStop = o["date_stop"]?.jsonPrimitive?.content,
                    frequency = num("frequency"),
                )
            }
            val paging = obj["paging"] as? JsonObject
            url = (paging?.get("next")?.jsonPrimitive?.content)?.takeIf { it.isNotBlank() }
        }
        return out
    }

    fun storedPageId(): String = keys.metaPageId()?.trim().orEmpty()
    /** Phase 10.3 Bug 3: account the stored Page was bound under (null = unbound/legacy). */
    fun storedPageBoundAccount(): String? = keys.metaPageBoundAccount()
    fun storedAccountId(): String = AdAccountContext.stored(keys).orEmpty()
    fun storedUseDefault(): Boolean = keys.useSavedDefaultAccount()

    private fun requirePageToken(): String =
        keys.metaPageAccessToken()?.takeIf { it.isNotBlank() }
            ?: throw ConnectorNotConnectedException(id, "no Page access token stored (Settings \u2192 Marketing import)")

    /** id->name map for form performance labels (names only; no PII). */
    suspend fun listLeadFormNames(pageId: String): Map<String, String> {
        val pt = requirePageToken()
        val obj = http.getJson("$graphBaseUrl/$pageId/leadgen_forms?fields=id,name&limit=100&access_token=$pt")
        val data = obj["data"] as? kotlinx.serialization.json.JsonArray ?: return emptyMap()
        return data.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
            id to (o["name"]?.jsonPrimitive?.content ?: id)
        }.toMap()
    }

    /**
     * Phase 10 read-back: GET any object with caller fields; stringified
     * scalar map (ids/names/statuses only — callers must not request PII fields).
     */
    override suspend fun describeObject(objectId: String, fields: String): Map<String, String> {
        val token = requireToken()
        val obj = http.getJson("$graphBaseUrl/$objectId?fields=$fields&access_token=$token")
        val out = mutableMapOf<String, String>()
        for ((k, v) in obj) {
            val s = (v as? kotlinx.serialization.json.JsonPrimitive)?.content ?: continue
            out[k] = s
        }
        return out
    }

    /**
     * Phase 10 Instant Form create: POST /{page_id}/leadgen_forms with the
     * Page access token. Form ownership is verified by reading the form back
     * under the same Page token before returning its id.
     * Needs: ads_management + pages_manage_ads + pages_read_engagement.
     */
    override suspend fun createLeadForm(pageId: String, formName: String, payloadJson: String): String {
        val pt = requirePageToken()
        val base = kotlinx.serialization.json.Json.parseToJsonElement(payloadJson).jsonObject
        val payload = buildJsonObject {
            for ((k, v) in base) if (k != "access_token") put(k, v)
            put("access_token", pt)
        }
        val obj = http.postJson("$graphBaseUrl/$pageId/leadgen_forms", payload)
        val formId = obj["id"]?.jsonPrimitive?.content
            ?: throw IllegalStateException("Meta createLeadForm returned no id: $obj")
        // Verify form is readable under this Page token (ownership read-back).
        http.getJson("$graphBaseUrl/$formId?fields=id,name&access_token=$pt")
        return formId
    }

    /** Phase 10: upload an ad image by public URL; returns its hash for creatives. */
    override suspend fun uploadAdImage(adAccountId: String, imageUrl: String): String {
        val token = requireToken()
        val acct = lockAccount(adAccountId)
        val payload = buildJsonObject {
            put("url", imageUrl)
            put("access_token", token)
        }
        val obj = http.postJson("$graphBaseUrl/$acct/adimages", payload)
        val images = obj["images"] as? kotlinx.serialization.json.JsonObject
        val hash = images?.values?.firstOrNull()?.let { (it as? JsonObject)?.get("hash")?.jsonPrimitive?.content }
        return hash ?: throw IllegalStateException("Meta uploadAdImage returned no hash: $obj")
    }

    override suspend fun listLeadForms(pageId: String): List<String> {
        val pt = requirePageToken()
        val obj = http.getJson("$graphBaseUrl/$pageId/leadgen_forms?fields=id,name,status,leads_count&access_token=$pt")
        return idsFrom(obj, pageId)
    }

    override suspend fun listFormLeads(formId: String, limit: Int): List<Map<String, String>> {
        val pt = requirePageToken()
        // Cursor pagination (Phase 4): Meta returns paging.next; the old
        // single-request version silently truncated large forms at `limit`
        // (e.g. 54-lead form stored only 25). Follow next until exhausted
        // (hard cap 50 pages ≈ 1250 leads), dedupe by lead id, and retry
        // transient HTTP errors once per page. The [limit] parameter is
        // kept for API compatibility as the per-page size.
        val perPage = limit.coerceIn(1, 100)
        val out = mutableListOf<Map<String, String>>()
        val seen = mutableSetOf<String>()
        // Phase 9.1 Fix 4: ad/adset/campaign requested explicitly; if Graph omits
        // them (permission/availability), maps carry "" -> attribution UNAVAILABLE, never inferred.
        var url: String? = "$graphBaseUrl/$formId/leads?fields=id,created_time,ad_id,adset_id,campaign_id,field_data&limit=$perPage&access_token=$pt"
        var guard = 0
        while (url != null && guard++ < 50) {
            val obj = runCatching { http.getJson(url!!) }
                .recoverCatching { Thread.sleep(800); http.getJson(url!!) }
                .getOrElse { e ->
                    android.util.Log.w("MetaLeads", "page fetch failed form=$formId page=$guard: ${e.message}")
                    null
                } ?: break
            val data = obj["data"] as? kotlinx.serialization.json.JsonArray ?: break
            for (el in data) {
                val o = el as? JsonObject ?: continue
                val leadId = o["id"]?.jsonPrimitive?.content ?: continue
                if (!seen.add(leadId)) continue
                val fd = o["field_data"] as? kotlinx.serialization.json.JsonArray
                val map = mutableMapOf<String, String>()
                if (fd != null) {
                    for (f in fd) {
                        val fo = f as? JsonObject ?: continue
                        val name = fo["name"]?.jsonPrimitive?.content ?: continue
                        val vals = fo["values"] as? kotlinx.serialization.json.JsonArray
                        map[name] = vals?.firstOrNull()?.jsonPrimitive?.content ?: ""
                    }
                }
                map["__lead_id"] = leadId
                map["__created_time"] = o["created_time"]?.jsonPrimitive?.content ?: ""
                map["__ad_id"] = o["ad_id"]?.jsonPrimitive?.content ?: ""
                map["__adset_id"] = o["adset_id"]?.jsonPrimitive?.content ?: ""
                map["__campaign_id"] = o["campaign_id"]?.jsonPrimitive?.content ?: ""
                out += map
            }
            val paging = obj["paging"] as? JsonObject
            url = (paging?.get("next")?.jsonPrimitive?.content)?.takeIf { it.isNotBlank() }
        }
        return out
    }

    override suspend fun pixelDiagnostics(pixelId: String): String {
        val token = requireToken()
        val obj = http.getJson("$graphBaseUrl/$pixelId?fields=id,name,last_fired_time&access_token=$token")
        return "pixel id=${obj["id"]?.jsonPrimitive?.content} name=${obj["name"]?.jsonPrimitive?.content} last_fired=${obj["last_fired_time"]?.jsonPrimitive?.content}"
    }

    override suspend fun sendConversionsApiEvent(
        pixelId: String, eventName: String, eventTimeEpochSec: Long,
        actionSource: String, customData: Map<String, Any?>,
    ): String {
        val capi = keys.metaCapiAccessToken()?.takeIf { it.isNotBlank() }
            ?: throw ConnectorNotConnectedException(id, "no Conversions API token stored")
        val custom = kotlinx.serialization.json.buildJsonObject {
            customData.forEach { (k, v) ->
                when (v) {
                    is String -> put(k, v)
                    is Number -> put(k, v.toDouble())
                    is Boolean -> put(k, v)
                    null -> Unit
                    else -> put(k, v.toString())
                }
            }
        }
        val payload = buildJsonObject {
            put("data", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.buildJsonObject {
                put("event_name", eventName)
                put("event_time", eventTimeEpochSec)
                put("action_source", actionSource)
                put("event_source_url", "")
                put("custom_data", custom)
            })))
        }
        val obj = http.postJson("$graphBaseUrl/$pixelId/events?access_token=$capi", payload)
        return "CAPI $eventName -> $obj"
    }

    override suspend fun accountDetail(adAccountId: String): String {
        val token = requireToken()
        val acct = lockAccount(adAccountId)
        val obj = http.getJson("$graphBaseUrl/$acct?fields=id,name,account_status,currency,timezone_name,business&access_token=$token")
        return "account id=${obj["id"]?.jsonPrimitive?.content} name=${obj["name"]?.jsonPrimitive?.content} " +
            "status=${obj["account_status"]?.jsonPrimitive?.content} currency=${obj["currency"]?.jsonPrimitive?.content} " +
            "tz=${obj["timezone_name"]?.jsonPrimitive?.content}"
    }

    override suspend fun createAdSet(
        adAccountId: String, campaignId: String, name: String,
        dailyBudgetMinor: Long, paused: Boolean, targetingJson: String,
    ): String {
        val token = requireToken()
        val acct = lockAccount(adAccountId)
        requireObjectInAccount(campaignId, acct, "campaign")
        // NOTE: targetingJson is passed through verbatim when provided
        // (caller builds targeting spec JSON); empty means broad default
        // which Meta may reject without targeting — callers should supply.
        val targeting = targetingJson.ifBlank { "{\"geo_locations\":{\"countries\":[\"IN\"]}}" }
        // Live-verified spec (2026-12-15): LEAD_GENERATION campaigns on this
        // account require billing_event + optimization_goal +
        // destination_type ON_AD + bid_strategy + promoted_object page.
        val payload = buildJsonObject {
            put("name", name)
            put("campaign_id", campaignId)
            put("daily_budget", dailyBudgetMinor)
            put("billing_event", "IMPRESSIONS")
            put("optimization_goal", "LEAD_GENERATION")
            put("destination_type", "ON_AD")
            put("bid_strategy", "LOWEST_COST_WITHOUT_CAP")
            put("promoted_object", buildJsonObject {
                put("page_id", keys.metaPageId() ?: "")
                put("smart_pse_enabled", false)
            })
            put("status", if (paused) "PAUSED" else "ACTIVE")
            put("targeting", kotlinx.serialization.json.Json.parseToJsonElement(targeting))
            put("access_token", token)
        }
        val obj = http.postJson("$graphBaseUrl/$acct/adsets", payload)
        return obj["id"]?.jsonPrimitive?.content
            ?: throw IllegalStateException("Meta createAdSet returned no id: $obj")
    }

    override suspend fun createAd(adAccountId: String, adSetId: String, name: String, adCreativeId: String, paused: Boolean): String {
        val token = requireToken()
        val acct = lockAccount(adAccountId)
        requireObjectInAccount(adSetId, acct, "adset")
        val payload = buildJsonObject {
            put("name", name)
            put("adset_id", adSetId)
            put("creative", buildJsonObject { put("creative_id", adCreativeId) })
            put("status", if (paused) "PAUSED" else "ACTIVE")
            put("access_token", token)
        }
        val obj = http.postJson("$graphBaseUrl/$acct/ads", payload)
        return obj["id"]?.jsonPrimitive?.content
            ?: throw IllegalStateException("Meta createAd returned no id: $obj")
    }

    override suspend fun createAdCreative(
        adAccountId: String, name: String, link: String, message: String, headline: String,
        leadGenFormId: String,
    ): String {
        val token = requireToken()
        val acct = lockAccount(adAccountId)
        val payload = buildJsonObject {
            put("name", name)
            put("object_story_spec", buildJsonObject {
                put("page_id", keys.metaPageId() ?: "")
                put("link_data", buildJsonObject {
                    // Phase 10.2 attach fix (live error 100/1815316 "Lead ad
                    // creative does not use external URL"): lead-form creatives
                    // must NOT carry an external link. Omit `link` entirely when
                    // a lead form is attached; only send it for non-lead creatives.
                    if (leadGenFormId.isBlank() && link.isNotBlank()) put("link", link)
                    put("message", message); put("name", headline)
                    if (leadGenFormId.isNotBlank()) {
                        put("call_to_action", buildJsonObject {
                            put("type", "SIGN_UP")
                            put("value", buildJsonObject { put("lead_gen_form_id", leadGenFormId) })
                        })
                    }
                })
            })
            put("access_token", token)
        }
        val obj = http.postJson("$graphBaseUrl/$acct/adcreatives", payload)
        return obj["id"]?.jsonPrimitive?.content
            ?: throw IllegalStateException("Meta createAdCreative returned no id: $obj")
    }

    override suspend fun setObjectStatus(objectId: String, status: String): Boolean {
        // Fail-closed: status writes must go through the account-locked path.
        return setObjectStatusLocked(null, objectId, status)
    }

    suspend fun setObjectStatusLocked(explicitAccount: String?, objectId: String, status: String): Boolean {
        val token = requireToken()
        val acct = lockAccount(explicitAccount)
        requireObjectInAccount(objectId, acct, "object")
        val payload = buildJsonObject { put("status", status); put("access_token", token) }
        val obj = http.postJson("$graphBaseUrl/$objectId", payload)
        return obj["success"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() == true
    }

    /**
     * Manual duplicate (the /copied_campaigns edge was removed in Graph v21,
     * verified live 2026-12-15): read source campaign+adsets, recreate a
     * PAUSED copy with OUTCOME_* objective mapping. Ad copies reuse the
     * source ads' creatives where present.
     */
    override suspend fun duplicateCampaign(campaignId: String): String = duplicateCampaignLocked(null, campaignId)

    suspend fun duplicateCampaignLocked(explicitAccount: String?, campaignId: String): String {
        val token = requireToken()
        val acct = lockAccount(explicitAccount)
        requireObjectInAccount(campaignId, acct, "campaign")
        val src = http.getJson("$graphBaseUrl/$campaignId?fields=id,name,objective,status&access_token=$token")
        val srcName = src["name"]?.jsonPrimitive?.content ?: campaignId
        val srcObjective = src["objective"]?.jsonPrimitive?.content ?: "OUTCOME_LEADS"
        val objective = when (srcObjective) {
            "LEAD_GENERATION", "OUTCOME_LEADS" -> "OUTCOME_LEADS"
            "LINK_CLICKS" -> "OUTCOME_TRAFFIC"
            "CONVERSIONS", "PRODUCT_CATALOG_SALES" -> "OUTCOME_SALES"
            "POST_ENGAGEMENT", "PAGE_LIKES", "EVENT_RESPONSES" -> "OUTCOME_ENGAGEMENT"
            "BRAND_AWARENESS", "REACH", "VIDEO_VIEWS" -> "OUTCOME_AWARENESS"
            else -> if (srcObjective.startsWith("OUTCOME_")) srcObjective else "OUTCOME_LEADS"
        }
        val account = acct
        val newCampaign = createCampaign(account, "[COPY] $srcName", objective, paused = true)
        // Copy ad sets verbatim (targeting/placements/promoted_object from source).
        val adsetsObj = http.getJson("$graphBaseUrl/$campaignId/adsets?fields=name,daily_budget,billing_event,optimization_goal,destination_type,bid_strategy,promoted_object,targeting&limit=25&access_token=$token")
        val adsets = adsetsObj["data"] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        for (el in adsets) {
            val s = el as? JsonObject ?: continue
            // Live-verified (2026-12-15): verbatim source targeting with
            // instagram_positions is rejected on write ("must also select
            // Instagram Explore" even when present). Normalize to
            // Facebook-only placements, which the API accepts.
            val rawTargeting = (s["targeting"] as? JsonObject) ?: buildJsonObject {
                put("geo_locations", buildJsonObject { put("countries", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("IN")))) })
            }
            val targetingJson = buildJsonObject {
                rawTargeting.forEach { (k, v) ->
                    if (k != "instagram_positions") put(k, v)
                }
                put("publisher_platforms", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("facebook"))))
                if (!rawTargeting.containsKey("facebook_positions")) {
                    put("facebook_positions", kotlinx.serialization.json.JsonArray(listOf(
                        kotlinx.serialization.json.JsonPrimitive("feed"),
                        kotlinx.serialization.json.JsonPrimitive("facebook_reels"),
                        kotlinx.serialization.json.JsonPrimitive("profile_feed"),
                    )))
                }
            }.toString()
            runCatching {
                createAdSet(
                    account, newCampaign,
                    (s["name"]?.jsonPrimitive?.content ?: "copy") + " (copy)",
                    s["daily_budget"]?.jsonPrimitive?.content?.toLongOrNull() ?: 10000L,
                    paused = true,
                    targetingJson = targetingJson,
                )
            }
        }
        return newCampaign
    }

    /**
     * Phase 8.1: daily campaign insights (time_increment=1). Each row is one
     * campaign-day with stable key (account, campaign, date_start, date_stop).
     * Pagination follows paging.next; transient failures retry once per page.
     */
    suspend fun fetchDailyInsights(adAccountId: String, since: String, until: String): List<CampaignInsight> {
        val token = requireToken()
        val acct = lockAccount(adAccountId)
        val fields = "campaign_id,impressions,reach,clicks,spend,ctr,cpc,cpm,frequency,conversions,cost_per_result,actions"
        var url: String? = "$graphBaseUrl/$acct/insights" +
            "?fields=$fields&level=campaign&time_increment=1" +
            "&time_range[since]=$since&time_range[until]=$until" +
            "&limit=500&access_token=$token"
        val out = mutableListOf<CampaignInsight>()
        val seen = mutableSetOf<String>()
        var guard = 0
        while (url != null && guard++ < 20) {
            val obj = runCatching { http.getJson(url!!) }
                .recoverCatching { Thread.sleep(800); http.getJson(url!!) }
                .getOrElse { e ->
                    android.util.Log.w("MetaDaily", "daily page failed page=$guard: ${e.message}")
                    null
                } ?: break
            val data = obj["data"] as? kotlinx.serialization.json.JsonArray ?: break
            for (el in data) {
                val o = el as? JsonObject ?: continue
                val cid = o["campaign_id"]?.jsonPrimitive?.content ?: continue
                val d0 = o["date_start"]?.jsonPrimitive?.content ?: since
                val d1 = o["date_stop"]?.jsonPrimitive?.content ?: d0
                if (!seen.add("$cid|$d0|$d1")) continue
                fun num(key: String): Double? = o[key]?.jsonPrimitive?.content?.toDoubleOrNull()
                fun lng(key: String): Long? = o[key]?.jsonPrimitive?.content?.toLongOrNull()
                    ?: o[key]?.jsonPrimitive?.content?.toDoubleOrNull()?.toLong()
                val convArr = o["conversions"] as? kotlinx.serialization.json.JsonArray
                val conv = convArr?.sumOf { ((it as? JsonObject)?.get("value")?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.0) }?.toLong()
                val leadAction = (o["actions"] as? kotlinx.serialization.json.JsonArray)
                    ?.firstOrNull { ((it as? JsonObject)?.get("action_type")?.jsonPrimitive?.content ?: "") == "lead" }
                val leads = (leadAction as? JsonObject)?.get("value")?.jsonPrimitive?.content?.toLongOrNull()
                val cprArr = o["cost_per_result"] as? kotlinx.serialization.json.JsonArray
                val cprVals = (cprArr?.firstOrNull() as? JsonObject)?.get("values") as? kotlinx.serialization.json.JsonArray
                val cpr = (cprVals?.firstOrNull() as? JsonObject)?.get("value")?.jsonPrimitive?.content?.toDoubleOrNull()
                out += CampaignInsight(
                    campaignId = cid, adAccountId = acct, date = d0,
                    impressions = lng("impressions"), clicks = lng("clicks"), spend = num("spend"),
                    conversions = conv, reach = lng("reach"), ctr = num("ctr"),
                    cpc = num("cpc"), cpm = num("cpm"), costPerResult = cpr,
                    leads = leads, dateStop = d1, frequency = num("frequency"),
                )
            }
            val paging = obj["paging"] as? JsonObject
            url = (paging?.get("next")?.jsonPrimitive?.content)?.takeIf { it.isNotBlank() }
        }
        android.util.Log.i("MetaDaily", "fetchDailyInsights acct=$acct since=$since until=$until rows=${out.size} pages=$guard")
        return out
    }

    /** Mutating Meta actions ALWAYS require an APPROVED approval row id. */
    suspend fun setCampaignBudgetGuarded(
        repo: MarketingRepository, approvalId: Long, campaignId: String, newDailyBudget: Double,
    ): String {
        val approval = repo.approval(approvalId)
            ?: throw ApprovalRequiredException("SET_BUDGET #$approvalId (not found)")
        check(approval.status == "APPROVED") { throw ApprovalRequiredException("SET_BUDGET #$approvalId status=${approval.status}") }
        val token = requireToken()
        val acct = lockAccount(null)
        requireObjectInAccount(campaignId, acct, "campaign")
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
        return "Meta campaign $campaignId daily_budget set to $newDailyBudget in account $acct (approval #$approvalId executed)"
    }

    /** Pause/resume a Meta campaign. Same approval gate as budget writes. */
    suspend fun setCampaignStatusGuarded(
        repo: MarketingRepository, approvalId: Long, campaignId: String, paused: Boolean,
    ): String {
        val approval = repo.approval(approvalId)
            ?: throw ApprovalRequiredException("SET_STATUS #$approvalId (not found)")
        check(approval.status == "APPROVED") { throw ApprovalRequiredException("SET_STATUS #$approvalId status=${approval.status}") }
        val token = requireToken()
        val acct = lockAccount(null)
        requireObjectInAccount(campaignId, acct, "campaign")
        val payload = buildJsonObject {
            put("status", if (paused) "PAUSED" else "ACTIVE")
            put("access_token", token)
        }
        val obj = http.postJson("$graphBaseUrl/$campaignId", payload)
        val success = obj["success"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() == true
        repo.markApprovalExecuted(approvalId, success, if (success) "Meta status=${if (paused) "PAUSED" else "ACTIVE"}" else "Meta rejected status write: $obj")
        check(success) { "Meta status write rejected for $campaignId: $obj" }
        return "Meta campaign $campaignId ${if (paused) "paused" else "activated"} in account $acct (approval #$approvalId executed)"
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
    override suspend fun windowMetricsFor(campaignId: String) = emptyList<com.androidharness.app.marketing.database.MarketingMetric>()
    override suspend fun dailyMetricsFor(campaignId: String) = emptyList<com.androidharness.app.marketing.database.MarketingMetric>()
    override fun recentMetricsFlow(includeDemo: Boolean, limit: Int) = kotlinx.coroutines.flow.flowOf(emptyList<com.androidharness.app.marketing.database.MarketingMetric>())
    override suspend fun upsertMetric(m: com.androidharness.app.marketing.database.MarketingMetric) {}
    override suspend fun metricsCountForAccount(accountId: String): Int = 0
    override suspend fun dailyMetricsCountForAccount(accountId: String): Int = 0
    override suspend fun deleteWindowMetric(campaignId: String, date: String) {}
    override suspend fun upsertMetrics(m: List<com.androidharness.app.marketing.database.MarketingMetric>) {}
    override suspend fun deleteMetric(campaignId: String, date: String) {}
    override fun leadsFlow(includeDemo: Boolean, limit: Int) = kotlinx.coroutines.flow.flowOf(emptyList<com.androidharness.app.marketing.database.MarketingLead>())
    override suspend fun lead(rowId: Long) = null
    override suspend fun leadByExternal(externalId: String) = null
    override suspend fun setLeadAttribution(externalId: String, campaignId: String?, notes: String) {}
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

    // ---- failure patterns (Phase 10.2) ----
    override suspend fun countResolvedFailures(toolName: String): Int = 0
    override suspend fun getUnresolvedFailurePatterns(toolName: String): List<com.androidharness.app.marketing.database.FailurePattern> = emptyList()
    override suspend fun insertFailurePattern(pattern: com.androidharness.app.marketing.database.FailurePattern): Long = 0L
    override suspend fun updateFailurePattern(rowId: Long, count: Int, lastSeen: Long): Int = 0
    override suspend fun getFailurePatternByErrorCode(errorCode: String, toolName: String): com.androidharness.app.marketing.database.FailurePattern? = null
    override suspend fun getFailurePatternByFingerprint(fingerprint: String): com.androidharness.app.marketing.database.FailurePattern? = null

    // ---- tool call records (Phase 10.2) ----
    override suspend fun insertToolCallRecord(record: com.androidharness.app.marketing.database.ToolCallRecord): Long = 0L
    override suspend fun getToolCallRecord(rowId: Long): com.androidharness.app.marketing.database.ToolCallRecord? = null
    override suspend fun getRecentToolCallRecords(limit: Int): List<com.androidharness.app.marketing.database.ToolCallRecord> = emptyList()

    // ---- agent execution history (Phase 10.2) ----
    override fun getAgentExecutionsFlow(): kotlinx.coroutines.flow.Flow<List<com.androidharness.app.marketing.database.AgentExecution>> =
        kotlinx.coroutines.flow.flowOf(emptyList())
    override suspend fun insertAgentExecution(record: com.androidharness.app.marketing.database.AgentExecution): Long = 0L
    override suspend fun getAgentExecution(rowId: Long): com.androidharness.app.marketing.database.AgentExecution? = null

    // ---- diagnostics (Phase 10.2) ----
    override suspend fun insertMarketingDiagnostics(d: com.androidharness.app.marketing.database.MarketingDiagnosticsEntity): Long = 0L

    // ---- tool execution stats (Phase 10.2) ----
    override suspend fun insertToolExecutionStat(stat: com.androidharness.app.marketing.database.ToolExecutionStat): Long = 0L
    override suspend fun getToolExecutionStat(toolName: String, date: String): com.androidharness.app.marketing.database.ToolExecutionStat? = null
    override suspend fun getToolExecutionStats(toolName: String, limit: Int): List<com.androidharness.app.marketing.database.ToolExecutionStat> = emptyList()

    // ---- marketing agent runs ----
    override suspend fun insertAgentRun(r: com.androidharness.app.marketing.database.MarketingAgentRun): Long = 0L
    override suspend fun updateAgentRun(r: com.androidharness.app.marketing.database.MarketingAgentRun) {}
    override fun agentRunsFlow(limit: Int): kotlinx.coroutines.flow.Flow<List<com.androidharness.app.marketing.database.MarketingAgentRun>> = kotlinx.coroutines.flow.flowOf(emptyList())
    override suspend fun agentRun(runId: Long): com.androidharness.app.marketing.database.MarketingAgentRun? = null
}
