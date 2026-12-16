package com.androidharness.app.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.androidharness.app.AppContainer
import com.androidharness.app.data.KeyStoreManager
import com.androidharness.app.marketing.integrations.ConnectorRegistry
import com.androidharness.app.marketing.integrations.ConnectorState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Marketing credentials (Meta / Sheets / CRM). Values are written only into
 * KeyStoreManager (EncryptedSharedPreferences) and never shown back — fields
 * start empty with a "stored" hint when a value exists.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MarketingSection(container: AppContainer) {
    val context = LocalContext.current
    val keys = remember(context) { KeyStoreManager(context) }
    val connectors = remember(container) { container.marketingConnectors }
    val scope = rememberCoroutineScope()

    var metaToken by remember { mutableStateOf("") }
    var metaAppId by remember { mutableStateOf("") }
    var googleAccess by remember { mutableStateOf("") }
    var sheetsId by remember { mutableStateOf("") }
    var crmKey by remember { mutableStateOf("") }
    var crmUrl by remember { mutableStateOf("") }
    var statusLine by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var accessibleAccounts by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedAccount by remember { mutableStateOf(keys.metaAdAccountId()) }
    // Phase 10.3 Bug 1/3: Facebook Page picker state (explicit selection only).
    var accessiblePages by remember { mutableStateOf<List<com.androidharness.app.marketing.integrations.AccessiblePage>>(emptyList()) }
    var selectedPageId by remember { mutableStateOf(keys.metaPageId() ?: "") }
    var pageBoundAccount by remember { mutableStateOf(keys.metaPageBoundAccount() ?: "") }
    var pagesLoading by remember { mutableStateOf(false) }
    var pageError by remember { mutableStateOf("") }
    var pagesLoaded by remember { mutableStateOf(false) }
    var useDefault by remember { mutableStateOf(keys.useSavedDefaultAccount()) }
    var accountError by remember { mutableStateOf("") }

    fun refreshStatus() {
        statusLine = connectors.all().joinToString("\n") { c ->
            val d = c.diagnose()
            "• ${c.id}: ${d.state} — ${d.detail}"
        }
    }
    LaunchedEffect(Unit) { refreshStatus() }

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Meta Ads", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Text(
            "Graph API token + App ID unlock live sync (${'$'}marketing_meta_sync) and guarded budget/status writes.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = metaToken, onValueChange = { metaToken = it },
            label = { Text(if (keys.metaAccessToken() != null) "Meta access token (stored)" else "Meta access token") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
        )
        OutlinedTextField(
            value = metaAppId, onValueChange = { metaAppId = it },
            label = { Text(if (keys.metaAppId() != null) "Meta App ID (stored)" else "Meta App ID") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
        )
        Text("Ad account selection", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Text(
            "Every Meta operation runs against ONE explicitly selected account. " +
                "Without an explicit account (and the saved-default opt-in below) execution is rejected — no account is ever auto-selected.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (accountError.isNotEmpty()) {
            Text(accountError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Text(
            if (selectedAccount.isBlank()) "Currently selected: none — commands without an explicit account will be rejected."
            else "Currently selected: $selectedAccount" + if (useDefault) " (saved default: ON)" else " (saved default: OFF — explicit account required)",
            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
        )
        OutlinedButton(
            enabled = !busy,
            onClick = {
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            val ids = connectors.meta.listAdAccounts()
                            val details = ids.map { id ->
                                val detail = runCatching { connectors.meta.accountDetail(id) }.getOrDefault(id)
                                detail
                            }
                            details to ids
                        }.getOrElse { e -> emptyList<String>() to listOf("List failed: ${e.message ?: e.javaClass.simpleName}") }
                    }
                    accessibleAccounts = result.second
                    statusLine = result.first.joinToString("\n").ifBlank { result.second.joinToString("\n") }
                    accountError = if (accessibleAccounts.isEmpty() && result.second.isEmpty()) "No accessible ad accounts returned." else ""
                    busy = false
                }
            },
        ) { Text("List accessible ad accounts") }
        accessibleAccounts.forEach { acct ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(acct, style = MaterialTheme.typography.bodyMedium)
                if (acct == selectedAccount) {
                    Text("SELECTED", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                } else {
                    TextButton(onClick = {
                        keys.putMetaAdAccountId(acct)
                        selectedAccount = acct
                        accountError = ""
                        // Bug 3: changing the account invalidates any Page bound
                        // under the previous account — force a fresh explicit pick.
                        if (pageBoundAccount.isNotBlank() && pageBoundAccount != acct) {
                            keys.clearMetaPageBinding()
                            selectedPageId = ""
                            pageBoundAccount = ""
                            accessiblePages = emptyList()
                            pagesLoaded = false
                            pageError = "Ad account changed — Page binding cleared. List and re-select a Page."
                        }
                    }) { Text("Select") }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Use saved default Meta Ad Account", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "OFF (default): commands must name an account explicitly. ON: the selected account above is used when a command omits it.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = useDefault,
                onCheckedChange = { enabled ->
                    useDefault = enabled
                    keys.putUseSavedDefaultAccount(enabled)
                },
            )
        }

        Text("Facebook Page selection", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Text(
            "Lead ads, forms and creatives run against the selected Page. No Page is auto-selected — pick one explicitly. Expected: 519708137889889 (JB Knowledge Park).",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            when {
                selectedPageId.isBlank() -> "Currently selected Page: none — Page-bound operations will be rejected."
                pageBoundAccount.isNotBlank() && selectedAccount.isNotBlank() &&
                    com.androidharness.app.marketing.integrations.AdAccountContext.normalize(pageBoundAccount) !=
                    com.androidharness.app.marketing.integrations.AdAccountContext.normalize(selectedAccount) ->
                    "STALE binding: Page $selectedPageId was bound under $pageBoundAccount, not $selectedAccount. Re-select."
                else -> "Currently selected Page: $selectedPageId" + if (pageBoundAccount.isNotBlank()) " (bound under $pageBoundAccount)" else " (unbound — re-select to bind)"
            },
            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
        )
        if (pageError.isNotEmpty()) {
            Text(pageError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        OutlinedButton(
            enabled = !busy && !pagesLoading,
            onClick = {
                pagesLoading = true
                pageError = ""
                scope.launch {
                    val result: Result<List<com.androidharness.app.marketing.integrations.AccessiblePage>> =
                        withContext(Dispatchers.IO) { runCatching { connectors.meta.listAccessiblePages() } }
                    result.fold(
                        onSuccess = { pages: List<com.androidharness.app.marketing.integrations.AccessiblePage> ->
                            accessiblePages = pages
                            pagesLoaded = true
                            if (pages.isEmpty()) pageError = "No accessible Pages returned — check Page token/permissions (pages_show_list)."
                        },
                        onFailure = { e: Throwable ->
                            accessiblePages = emptyList()
                            pagesLoaded = true
                            pageError = "Failed to list Pages: ${e.message ?: e.javaClass.simpleName} (token values are never shown)"
                        },
                    )
                    pagesLoading = false
                }
            },
        ) { Text(if (pagesLoading) "Listing Pages…" else "List accessible Pages") }
        if (pagesLoading) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("Loading Pages…", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (pagesLoaded && !pagesLoading && accessiblePages.isEmpty() && pageError.isEmpty()) {
            Text("No Pages available. Grant pages_show_list / admin access, then retry.", style = MaterialTheme.typography.bodySmall)
        }
        accessiblePages.forEach { page ->
            val isSelected = page.id == selectedPageId
            val boundHere = isSelected && pageBoundAccount.isNotBlank() &&
                com.androidharness.app.marketing.integrations.AdAccountContext.normalize(pageBoundAccount) ==
                com.androidharness.app.marketing.integrations.AdAccountContext.normalize(selectedAccount)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(page.name, style = MaterialTheme.typography.bodyMedium)
                    Text("ID: ${page.id}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (boundHere) {
                    Text("SELECTED", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                } else if (isSelected) {
                    TextButton(onClick = {
                        if (selectedAccount.isBlank()) {
                            pageError = "Select an Ad Account first — Page binding requires a bound account."
                        } else {
                            keys.putMetaPageId(page.id)
                            keys.putMetaPageBoundAccount(selectedAccount)
                            selectedPageId = page.id
                            pageBoundAccount = selectedAccount
                            pageError = ""
                        }
                    }) { Text("Bind to account") }
                } else {
                    TextButton(onClick = {
                        if (selectedAccount.isBlank()) {
                            pageError = "Select an Ad Account first — Page binding requires a bound account."
                        } else {
                            keys.putMetaPageId(page.id)
                            keys.putMetaPageBoundAccount(selectedAccount)
                            selectedPageId = page.id
                            pageBoundAccount = selectedAccount
                            pageError = ""
                        }
                    }) { Text("Select Page") }
                }
            }
        }

        Text("Google Sheets / CRM", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        OutlinedTextField(
            value = googleAccess, onValueChange = { googleAccess = it },
            label = { Text(if (keys.googleAccessToken() != null) "Google access token (stored)" else "Google access token") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
        )
        OutlinedTextField(
            value = sheetsId, onValueChange = { sheetsId = it },
            label = { Text(if (keys.sheetsSpreadsheetId() != null) "Sheets spreadsheet ID (stored)" else "Sheets spreadsheet ID") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = crmKey, onValueChange = { crmKey = it },
                label = { Text(if (keys.crmApiKey() != null) "CRM API key (stored)" else "CRM API key") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true, modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
            )
            OutlinedTextField(
                value = crmUrl, onValueChange = { crmUrl = it },
                label = { Text(if (keys.crmBaseUrl() != null) "CRM base URL (stored)" else "CRM base URL") },
                singleLine = true, modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                enabled = !busy,
                onClick = {
                    if (metaToken.isNotBlank()) keys.putMetaAccessToken(metaToken.trim())
                    if (metaAppId.isNotBlank()) keys.putMetaAppId(metaAppId.trim())
                    if (googleAccess.isNotBlank()) keys.putGoogleAccessToken(googleAccess.trim())
                    if (sheetsId.isNotBlank()) keys.putSheetsSpreadsheetId(sheetsId.trim())
                    if (crmKey.isNotBlank()) keys.putCrmApiKey(crmKey.trim())
                    if (crmUrl.isNotBlank()) keys.putCrmBaseUrl(crmUrl.trim())
                    metaToken = ""; googleAccess = ""; crmKey = ""
                    refreshStatus()
                },
            ) { Text("Save credentials") }
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        val msg = withContext(Dispatchers.IO) {
                            runCatching {
                                val report = com.androidharness.app.marketing.integrations.MetaSyncService(
                                    container.marketing, connectors.meta,
                                ).syncAll()
                                report.message
                            }.getOrElse { "Sync failed: ${it.message ?: it.javaClass.simpleName}" }
                        }
                        statusLine = msg + "\n" + connectors.all().joinToString("\n") { c -> "• ${c.id}: ${c.diagnose().state}" }
                        busy = false
                    }
                },
            ) { Text(if (busy) "Syncing…" else "Sync Meta now") }
        }
        OutlinedButton(
            enabled = !busy,
            onClick = {
                busy = true
                scope.launch {
                    val msg = withContext(Dispatchers.IO) {
                        runCatching {
                            // Secure import: reads operator-placed JSON in app cache
                            // (never shell args / git / logs); secret values never returned.
                            val f = java.io.File(context.cacheDir, "meta-creds-import.json")
                            if (!f.exists()) "No import file at cache/meta-creds-import.json — paste token above instead."
                            else {
                                val r = com.androidharness.app.marketing.integrations.CredentialImport
                                    .importMetaCredentials(context, f)
                                f.delete()
                                "Imported: tokenStored=${r.tokenStored} appIdStored=${r.appIdStored} " +
                                    "account=${r.adAccountId} page=${r.pageId} pixel=${r.pixelId} — ${r.diagnoseState}"
                            }
                        }.getOrElse { "Import failed: ${it.message ?: it.javaClass.simpleName}" }
                    }
                    statusLine = msg
                    busy = false
                }
            },
        ) { Text("Import credentials from cache file") }
        if (statusLine.isNotEmpty()) {
            Text(statusLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            "Stored values are never displayed. Paste a new value to replace; leave blank to keep the stored one.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
