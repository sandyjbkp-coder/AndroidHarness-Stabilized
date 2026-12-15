package com.androidharness.app.marketing.integrations

import android.content.Context
import com.androidharness.app.data.KeyStoreManager
import java.io.File
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Secure credential import for Meta (production readiness).
 *
 * Reads a JSON file written by the operator (never from shell args, git, or
 * logs) containing {accessToken, appId, adAccountId, pageId, pixelId} and
 * stores token+appId through [KeyStoreManager] (EncryptedSharedPreferences).
 * Non-secret identifiers (ad account/page/pixel) are returned for status
 * display; secret values are never returned, logged, or included in results
 * beyond length fingerprints computed by callers.
 *
 * The JSON file must be deleted by the caller after import; this helper only
 * reads it and does not copy secret values anywhere else.
 */
object CredentialImport {

    data class ImportResult(
        val tokenStored: Boolean,
        val appIdStored: Boolean,
        val adAccountId: String,
        val pageId: String,
        val pixelId: String,
        val diagnoseState: String,
    )

    fun importMetaCredentials(context: Context, jsonFile: File): ImportResult {
        require(jsonFile.exists()) { "credential file not found" }
        val raw = jsonFile.readText()
        val obj = kotlinx.serialization.json.Json.parseToJsonElement(raw).jsonObject
        fun str(key: String): String =
            obj[key]?.jsonPrimitive?.content?.trim().orEmpty()

        val keys = KeyStoreManager(context)
        val token = str("accessToken")
        val appId = str("appId")
        if (token.isNotBlank()) keys.putMetaAccessToken(token)
        if (appId.isNotBlank()) keys.putMetaAppId(appId)
        str("pageAccessToken").takeIf { it.isNotBlank() }?.let { keys.putMetaPageAccessToken(it) }
        str("adAccountId").takeIf { it.isNotBlank() }?.let { keys.putMetaAdAccountId(it) }
        str("pixelId").takeIf { it.isNotBlank() }?.let { keys.putMetaPixelId(it) }
        str("pageId").takeIf { it.isNotBlank() }?.let { keys.putMetaPageId(it) }

        // Read-back verification through the secure interface (lengths only).
        val backToken = keys.metaAccessToken()
        val backApp = keys.metaAppId()
        val diag = MetaAdsConnector(keys).diagnose()
        return ImportResult(
            tokenStored = backToken != null && backApp != null,
            appIdStored = !backApp.isNullOrBlank(),
            adAccountId = str("adAccountId"),
            pageId = str("pageId"),
            pixelId = str("pixelId"),
            diagnoseState = "${diag.state}: ${diag.detail}",
        )
    }
}
