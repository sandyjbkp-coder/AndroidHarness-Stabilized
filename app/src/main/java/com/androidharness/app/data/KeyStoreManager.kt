package com.androidharness.app.data

import android.content.Context
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.GeneralSecurityException

/** API keys are stored in EncryptedSharedPreferences backed by the Android Keystore. */
open class KeyStoreManager(context: Context) {

    private val prefs = openPrefs(context)

    /**
     * The prefs file is wrapped by an AndroidKeyStore master key, so keystore
     * loss (credential reset, backup restore onto another install) makes it
     * undecryptable. Creating it would then throw from Application.onCreate
     * and crash-loop the app forever; reset the file once and start over
     * empty instead. The stored secrets are gone either way at that point.
     */
    protected open fun openPrefs(context: Context): android.content.SharedPreferences =
        try {
            createPrefs(context)
        } catch (e: GeneralSecurityException) {
            Log.w("KeyStoreManager", "Encrypted prefs are undecryptable (keystore reset?); resetting them", e)
            context.deleteSharedPreferences(PREFS_NAME)
            createPrefs(context)
        }

    private fun createPrefs(context: Context) = EncryptedSharedPreferences.create(
        context,
        PREFS_NAME,
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    fun putKey(providerId: String, apiKey: String) {
        prefs.edit().putString(providerId, apiKey).apply()
    }

    fun getKey(providerId: String): String? = prefs.getString(providerId, null)

    fun removeKey(providerId: String) {
        prefs.edit().remove(providerId).apply()
    }

    /** GitHub access token used for push/PR/private-repo access from the toolchain. */
    fun putGitHubToken(token: String) {
        prefs.edit().putString(KEY_GITHUB, token.trim()).apply()
    }

    fun githubToken(): String? = prefs.getString(KEY_GITHUB, null)?.trim()?.ifBlank { null }

    fun removeGitHubToken() {
        prefs.edit().remove(KEY_GITHUB).apply()
    }

    /** GitHub login name captured when a token was verified against /user. */
    fun putGitHubLogin(login: String) {
        prefs.edit().putString(KEY_GITHUB_LOGIN, login.trim()).apply()
    }

    fun githubLogin(): String? = prefs.getString(KEY_GITHUB_LOGIN, null)?.trim()?.ifBlank { null }

    fun removeGitHubLogin() {
        prefs.edit().remove(KEY_GITHUB_LOGIN).apply()
    }

    /**
     * Search API keys used by the web_search tool, one slot per provider
     * (brave/tavily) so switching providers keeps both keys. The pre-split
     * single key lives in [KEY_SEARCH_API] until [migrateLegacySearchKey].
     */
    fun putSearchApiKey(provider: String, key: String) {
        prefs.edit().putString(searchKeySlot(provider), key.trim()).apply()
    }

    fun searchApiKey(provider: String): String? =
        prefs.getString(searchKeySlot(provider), null)?.trim()?.ifBlank { null }

    fun removeSearchApiKey(provider: String) {
        prefs.edit().remove(searchKeySlot(provider)).apply()
    }

    /** One-time: attribute the pre-split single key to [provider]'s slot. */
    fun migrateLegacySearchKey(provider: String) {
        val legacy = prefs.getString(KEY_SEARCH_API, null)?.trim()?.ifBlank { null } ?: return
        prefs.edit()
            .putString(searchKeySlot(provider), legacy)
            .remove(KEY_SEARCH_API)
            .apply()
    }

    private fun searchKeySlot(provider: String) = "${KEY_SEARCH_API}_$provider"

    /**
     * Per-server MCP OAuth state (discovered endpoints + tokens) as a JSON
     * blob, kept in the app's KeyStore-encrypted prefs like every other
     * credential.
     */
    fun putMcpOAuthState(server: String, stateJson: String) {
        prefs.edit().putString(mcpOAuthSlot(server), stateJson).apply()
    }

    fun mcpOAuthState(server: String): String? =
        prefs.getString(mcpOAuthSlot(server), null)?.trim()?.ifBlank { null }

    fun removeMcpOAuthState(server: String) {
        prefs.edit().remove(mcpOAuthSlot(server)).apply()
    }

    private fun mcpOAuthSlot(server: String) =
        "${KEY_MCP_OAUTH}_${McpServerNameSanitizer.sanitize(server)}"

    /**
     * Meta (Facebook) Graph access token for the marketing connectors.
     * Stored Keystore-encrypted like every other credential; never
     * hardcode tokens in source (Phase 0 security fix).
     */
    fun putMetaAccessToken(token: String) {
        prefs.edit().putString(KEY_META_ACCESS, token.trim()).apply()
    }

    fun metaAccessToken(): String? = prefs.getString(KEY_META_ACCESS, null)?.trim()?.ifBlank { null }

    fun removeMetaAccessToken() {
        prefs.edit().remove(KEY_META_ACCESS).apply()
    }

    /** Meta app id paired with [metaAccessToken] (for token exchange/debug). */
    fun putMetaAppId(appId: String) {
        prefs.edit().putString(KEY_META_APP_ID, appId.trim()).apply()
    }

    fun metaAppId(): String? = prefs.getString(KEY_META_APP_ID, null)?.trim()?.ifBlank { null }

    fun putMetaPageAccessToken(token: String) { prefs.edit().putString(KEY_META_PAGE_ACCESS, token.trim()).apply() }
    fun metaPageAccessToken(): String? = prefs.getString(KEY_META_PAGE_ACCESS, null)?.trim()?.ifBlank { null }
    fun removeMetaPageAccessToken() { prefs.edit().remove(KEY_META_PAGE_ACCESS).apply() }

    // ---- Meta OAuth ----
    /** Stored OAuth state value (anti-CSRF nonce) for Meta authorization flow. */
    fun putMetaOAuthState(state: String) { prefs.edit().putString(KEY_META_OAUTH_STATE, state.trim()).apply() }
    fun metaOAuthState(): String? = prefs.getString(KEY_META_OAUTH_STATE, null)?.trim()?.ifBlank { null }
    fun removeMetaOAuthState() { prefs.edit().remove(KEY_META_OAUTH_STATE).apply() }

    /** Stored short-lived authorization code returned by Meta redirect. */
    fun putMetaAuthCode(code: String) { prefs.edit().putString(KEY_META_AUTH_CODE, code.trim()).apply() }
    fun metaAuthCode(): String? = prefs.getString(KEY_META_AUTH_CODE, null)?.trim()?.ifBlank { null }
    fun removeMetaAuthCode() { prefs.edit().remove(KEY_META_AUTH_CODE).apply() }
    fun putMetaCapiAccessToken(token: String) { prefs.edit().putString(KEY_META_CAPI_ACCESS, token.trim()).apply() }
    fun metaCapiAccessToken(): String? = prefs.getString(KEY_META_CAPI_ACCESS, null)?.trim()?.ifBlank { null }
    fun putMetaPixelId(id: String) { prefs.edit().putString(KEY_META_PIXEL, id.trim()).apply() }
    fun metaPixelId(): String? = prefs.getString(KEY_META_PIXEL, null)?.trim()?.ifBlank { null }
    fun putMetaPageId(id: String) { prefs.edit().putString(KEY_META_PAGE, id.trim()).apply() }
    /** Phase 10.3 Bug 3: account the selected Page was bound under (normalized act_...). */
    fun putMetaPageBoundAccount(accountId: String) { prefs.edit().putString(KEY_META_PAGE_ACCOUNT, accountId.trim()).apply() }
    fun metaPageBoundAccount(): String? = prefs.getString(KEY_META_PAGE_ACCOUNT, null)?.trim()?.ifBlank { null }
    fun clearMetaPageBinding() { prefs.edit().remove(KEY_META_PAGE).remove(KEY_META_PAGE_ACCOUNT).apply() }
    fun putMetaAdAccountId(id: String) { prefs.edit().putString("meta_ad_account_id", id.trim()).apply() }
    fun metaAdAccountId(): String = prefs.getString("meta_ad_account_id", null)?.trim().orEmpty()
    /** Phase 7: saved default is used ONLY when the user explicitly opted in. Default OFF. */
    fun putUseSavedDefaultAccount(enabled: Boolean) { prefs.edit().putBoolean("meta_use_default_account", enabled).apply() }
    fun useSavedDefaultAccount(): Boolean = prefs.getBoolean("meta_use_default_account", false)

    fun metaPageId(): String? = prefs.getString(KEY_META_PAGE, null)?.trim()?.ifBlank { null }

    fun removeMetaAppId() {
        prefs.edit().remove(KEY_META_APP_ID).apply()
    }

    // ---- Marketing integrations (Phase 1) ----
    fun putGoogleAccessToken(token: String) { prefs.edit().putString(KEY_GOOGLE_ACCESS, token.trim()).apply() }
    fun googleAccessToken(): String? = prefs.getString(KEY_GOOGLE_ACCESS, null)?.trim()?.ifBlank { null }
    fun removeGoogleAccessToken() { prefs.edit().remove(KEY_GOOGLE_ACCESS).apply() }

    fun putGoogleRefreshToken(token: String) { prefs.edit().putString(KEY_GOOGLE_REFRESH, token.trim()).apply() }
    fun googleRefreshToken(): String? = prefs.getString(KEY_GOOGLE_REFRESH, null)?.trim()?.ifBlank { null }
    fun removeGoogleRefreshToken() { prefs.edit().remove(KEY_GOOGLE_REFRESH).apply() }

    fun putSheetsSpreadsheetId(id: String) { prefs.edit().putString(KEY_SHEETS_ID, id.trim()).apply() }
    fun sheetsSpreadsheetId(): String? = prefs.getString(KEY_SHEETS_ID, null)?.trim()?.ifBlank { null }

    fun putCrmApiKey(key: String) { prefs.edit().putString(KEY_CRM_API, key.trim()).apply() }
    fun crmApiKey(): String? = prefs.getString(KEY_CRM_API, null)?.trim()?.ifBlank { null }
    fun removeCrmApiKey() { prefs.edit().remove(KEY_CRM_API).apply() }

    fun putCrmBaseUrl(url: String) { prefs.edit().putString(KEY_CRM_BASE, url.trim()).apply() }
    fun crmBaseUrl(): String? = prefs.getString(KEY_CRM_BASE, null)?.trim()?.ifBlank { null }

    /** Groq API key used for high-speed Whisper speech-to-text transcriptions. */
    fun putGroqApiKey(key: String) {
        prefs.edit().putString(KEY_GROQ_API, key.trim()).apply()
    }

    fun groqApiKey(): String? = prefs.getString(KEY_GROQ_API, null)?.trim()?.ifBlank { null }

    fun removeGroqApiKey() {
        prefs.edit().remove(KEY_GROQ_API).apply()
    }

    private object McpServerNameSanitizer {
        fun sanitize(raw: String): String =
            raw.trim().lowercase().replace(Regex("[^a-z0-9_]+"), "_")
                .trim('_').takeIf { it.isNotEmpty() } ?: "x"
    }

    private companion object {
        const val PREFS_NAME = "api_keys"
        const val KEY_GITHUB = "github_pat"
        const val KEY_GITHUB_LOGIN = "github_login"
        const val KEY_SEARCH_API = "search_api_key"
        const val KEY_MCP_OAUTH = "mcp_oauth"
        const val KEY_GROQ_API = "groq_api_key"
        const val KEY_META_ACCESS = "meta_access_token"
        const val KEY_META_APP_ID = "meta_app_id"
        const val KEY_META_PAGE_ACCESS = "meta_page_access_token"
        const val KEY_META_CAPI_ACCESS = "meta_capi_access_token"
        const val KEY_META_PIXEL = "meta_pixel_id"
        const val KEY_META_PAGE = "meta_page_id"
        const val KEY_META_PAGE_ACCOUNT = "meta_page_bound_account"
        const val KEY_META_OAUTH_STATE = "meta_oauth_state"
        const val KEY_META_AUTH_CODE = "meta_auth_code"
        const val KEY_GOOGLE_ACCESS = "google_access_token"
        const val KEY_GOOGLE_REFRESH = "google_refresh_token"
        const val KEY_SHEETS_ID = "sheets_spreadsheet_id"
        const val KEY_CRM_API = "crm_api_key"
        const val KEY_CRM_BASE = "crm_base_url"
    }
}
