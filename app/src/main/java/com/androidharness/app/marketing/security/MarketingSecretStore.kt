package com.androidharness.app.marketing.security

import com.androidharness.app.data.KeyStoreManager

/**
 * Marketing credential facade over the app's single secure store
 * ([KeyStoreManager], Android Keystore + EncryptedSharedPreferences).
 *
 * Phase 0 adds the Meta slots (the previously hardcoded token now lives
 * here - see ConnectorsScreen). Sheets/CRM slots are declared as the
 * integration phases land; tokens are never hardcoded in source.
 */
class MarketingSecretStore(private val keyStore: KeyStoreManager) {

    // ---- Meta ----
    fun putMetaToken(token: String) = keyStore.putMetaAccessToken(token)
    fun metaToken(): String? = keyStore.metaAccessToken()
    fun removeMetaToken() = keyStore.removeMetaAccessToken()
    fun putMetaAppId(appId: String) = keyStore.putMetaAppId(appId)
    fun metaAppId(): String? = keyStore.metaAppId()

    /**
     * True only when BOTH a token and an app id are stored. Read-only demo
     * probes must check this instead of assuming connectivity (the old
     * ConnectorsScreen hardcoded isConnected=true for Sheets/Drive).
     */
    fun hasMetaCredentials(): Boolean =
        !metaToken().isNullOrBlank() && !metaAppId().isNullOrBlank()
}
