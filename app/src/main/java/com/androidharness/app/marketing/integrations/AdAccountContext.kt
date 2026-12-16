package com.androidharness.app.marketing.integrations

import com.androidharness.app.data.KeyStoreManager

/**
 * Strict Ad Account isolation (Phase 6).
 *
 * One authoritative account per execution context. Rules:
 * - Normalization: bare numeric ids gain the `act_` prefix; `act_` ids are
 *   kept verbatim. Anything else is invalid.
 * - Resolution order for a *requested* account:
 *   explicit argument > stored (KeyStore) account. NEVER falls back to
 *   "first accessible account" — missing context is an error, by design.
 * - Ownership: when an accessible-accounts list is supplied (sync paths
 *   already fetched it), the resolved account must be in it, otherwise the
 *   operation is rejected before any API write.
 * - Object ownership: campaign/adset/ad ids are verified (via API read)
 *   to belong to the context account before any mutating call that targets
 *   an existing object (pause/resume/budget/duplicate/delete).
 *
 * Every MetaAdsConnector operation resolves its account through here, so
 * tools, sync, executors and NL dispatcher all share one lock. Results
 * include the resolved account id for chat/report attribution.
 */
object AdAccountContext {

    fun normalize(raw: String?): String? {
        val v = raw?.trim().orEmpty()
        if (v.isBlank()) return null
        return when {
            v.startsWith("act_") && v.removePrefix("act_").all { it.isDigit() } && v.length > 4 -> v
            v.all { it.isDigit() } -> "act_$v"
            else -> null
        }
    }

    /**
     * Phase 7 policy (fail-closed):
     * 1. Explicit account in the command  -> use it.
     * 2. Saved default ONLY when the user opted in ([useDefault] true).
     * 3. Otherwise reject before any Meta API request. Never first-account.
     * Existing installs keep their stored account id, but the opt-in flag
     * defaults OFF so nothing silently enables saved-default behaviour.
     */
    fun resolve(explicit: String?, stored: String?, useDefault: Boolean = false): String {
        normalize(explicit)?.let { return it }
        if (useDefault) {
            normalize(stored)?.let { return it }
        }
        throw AccountContextMissingException(
            "No ad account selected. Pass ad_account_id explicitly, or enable 'Use saved default Meta Ad Account' in Settings → Marketing. Refusing to auto-select an account."
        )
    }

    /** Back-compat shim (Phase 6 signature): explicit > stored. */
    fun resolveLegacy(explicit: String?, stored: String?): String =
        normalize(explicit) ?: normalize(stored)
            ?: throw AccountContextMissingException(
                "No ad account selected. Pass ad_account_id explicitly or store one via Settings → Marketing import. Refusing to auto-select an account."
            )

    fun requireValid(raw: String?, label: String = "ad_account_id"): String =
        normalize(raw) ?: throw AccountContextMissingException(
            "Invalid $label: '${raw ?: ""}'. Expected act_<digits> or bare numeric id."
        )

    fun requireOwned(
        resolvedAccount: String,
        accessibleAccounts: List<String>,
        action: String,
    ) {
        val normalized = accessibleAccounts.mapNotNull { normalize(it) }
        if (normalized.isNotEmpty() && resolvedAccount !in normalized) {
            throw CrossAccountException(
                "Cross-account rejection for $action: resolved account $resolvedAccount is not in the accessible accounts list (never switching accounts automatically)."
            )
        }
    }

    /** Stored selected account (KeyStore), normalized; null when unset. */
    fun stored(keys: KeyStoreManager): String? = normalize(keys.metaAdAccountId())
}

class AccountContextMissingException(message: String) : IllegalStateException(message)
class CrossAccountException(message: String) : IllegalStateException(message)
