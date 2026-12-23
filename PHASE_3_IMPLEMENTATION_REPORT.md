# Phase 3 — Meta Ads Intelligence & Campaign Operations — Implementation Report

## Summary

Phase 3 extends the Phase 2 AI Marketing Agent with Meta Ads operational intelligence: account connection via OAuth, live campaign data sync (campaigns, ad sets, ads, insights), AI agent Meta data integration, campaign operations via ApprovalExecutor, dashboard Meta data display, and ToolRegistry Meta capabilities. All changes reuse existing classes — no duplicate connectors or execution engines were created.

## Changed Files (18 total)

| # | File | Change |
|---|------|--------|
| 1 | `app/src/main/AndroidManifest.xml` | Added Meta OAuth deep-link intent filter (`androidharness://meta/oauth`) |
| 2 | `app/src/main/java/com/androidharness/app/MainActivity.kt` | Added `handleMetaOAuth()` to `onCreate` + `onNewIntent` for OAuth callback |
| 3 | `app/src/main/java/com/androidharness/app/data/KeyStoreManager.kt` | Added Meta OAuth state/auth code storage slots (`KEY_META_OAUTH_STATE`, `KEY_META_AUTH_CODE`) + getters/setters |
| 4 | `app/src/main/java/com/androidharness/app/data/db/Database.kt` | Bumped Room version 20→21; added `MIGRATION_20_21` for `agent_executions` table (Phase 2 persistence) |
| 5 | `app/src/main/java/com/androidharness/app/marketing/agents/MarketingAgentEngine.kt` | Added `META_CAMPAIGN_OPS` routing to `routeRequest`; Meta tool execution path via `executeOrFallback` |
| 6 | `app/src/main/java/com/androidharness/app/marketing/ai/LlmBackedMarketingModelRouter.kt` | Tool execution routing to registered MarketingTools via ToolRegistry |
| 7 | `app/src/main/java/com/androidharness/app/marketing/ai/MarketingModelRouter.kt` | Documented `executeToolCall` as real tool-execution seam |
| 8 | `app/src/main/java/com/androidharness/app/marketing/core/MarketingModule.kt` | `bindRouter` accepts `ToolRegistry` + `WorkspaceFs`; wires `LlmBackedMarketingModelRouter` |
| 9 | `app/src/main/java/com/androidharness/app/marketing/database/MarketingDao.kt` | Added `AgentExecution` CRUD/query methods |
| 10 | `app/src/main/java/com/androidharness/app/marketing/database/MarketingEntities.kt` | Added `AgentExecution` entity |
| 11 | `app/src/main/java/com/androidharness/app/marketing/database/MarketingRepository.kt` | Added `agentExecutions()`, `insertAgentExecution()`, `getAgentExecution()` |
| 12 | `app/src/main/java/com/androidharness/app/marketing/integrations/Connectors.kt` | Added `metaOAuthUrl()`, `metaDefaultScopes()`, `exchangeOAuthCode()`, `disconnectMeta()` to `MetaAdsConnector` |
| 13 | `app/src/main/java/com/androidharness/app/marketing/integrations/MarketingExecutors.kt` | Extended `MetaSyncService` to sync ad sets + ads (not just campaigns/insights); added Meta create operations (CREATE_CAMPAIGN/CREATE_ADSET/CREATE_ADCREATIVE/CREATE_AD/DUPLICATE_CAMPAIGN) to `MarketingApprovalExecutor` |
| 14 | `app/src/main/java/com/androidharness/app/marketing/database/MarketingMigrations.kt` | (Already existed — no change needed for Phase 3) |
| 15 | `app/src/main/java/com/androidharness/app/ui/marketing/MarketingDashboardScreen.kt` | Added Meta sync panel to Campaigns tab: connection status, sync button, result/error display |
| 16 | `app/src/main/java/com/androidharness/app/ui/marketing/MarketingDashboardViewModel.kt` | Added `metaSyncRunning/metaSyncResult/metaSyncError` UI state; `syncMeta()`, `syncMetaForAccount()`, `syncMetaLeads()` methods |
| 17 | `app/src/test/java/com/androidharness/app/marketing/MarketingPhase3Test.kt` | **New** — 10 tests for Meta connector diagnosis, OAuth URL, agent Meta routing, sync honesty, tool registration/schema, execution history |
| 18 | `gradle.properties` | Build note re: Termux tmp + glibc shims for sqlite-jdbc (environment workaround) |

## Completed Functionality

### 1. Meta Account Integration

- **OAuth flow**: `MetaAdsConnector.metaOAuthUrl()` builds Facebook dialog OAuth URL; stores anti-CSRF `state` in KeyStore; `exchangeOAuthCode()` performs server-side code→token exchange, verifies state, exchanges short-lived for long-lived token via `fb_exchange_token`, stores token + appId
- **Token management**: `disconnectMeta()` revokes all Meta credentials; `hasMetaCredentials()` checks token + appId presence
- **Account/Page/Pixel discovery**: `listAdAccounts()`, `listCampaigns()`, `listAdSets()`, `listAds()`, `listAdsByAdSet()`, `listPages()`, `listPixels()`, `listLeadForms()`, `listFormLeads()`, `pixelDiagnostics()` — all read-only, honest about connection state
- **Connection status**: `diagnose()` returns CONNECTED only when token + appId both exist in KeyStore; exposed on dashboard via connector diagnostics

### 2. Live Campaign Data (MetaSyncService extended)

- **Campaigns**: `listCampaigns()` → upsert to Room (`externalId` = Meta id, `isDemo=false`)
- **Ad Sets**: `listAdSets()` → upsert under each campaign
- **Ads**: `listAdsByAdSet()` → upsert under each ad set
- **Insights**: `fetchInsights()` + `fetchDailyInsights()` → upsert metrics (spend, reach, impressions, clicks, conversions, CTR, CPC, CPM, CPL, leads, frequency)
- **Sync timestamps**: `startedAt`/`completedAt` tracked; `updatedAt` on each upserted row
- **Pagination**: Cursor-based paging handled in `fetchInsights`/`fetchDailyInsights` via `paging.next` loop with page guard
- **Rate limits/errors**: Per-account isolation — HTTP 403/#200/#10 failures counted as skipped, never abort whole sync; `runCatching` per operation
- **API errors**: `MarketingErrorRedactor` redacts tokens/PII from error bodies before storage or throw

### 3. Campaign Intelligence (AI Agent → Meta data)

- `MarketingAgentEngine.routeRequest()` now recognizes Meta keywords (`meta`, `facebook`, `ad account`, `pixel`, `page`, `create campaign`, etc.) → `META_CAMPAIGN_OPS`
- `runAgent()` executes `marketing_meta_ops` tool (e.g., `list_adsets`) via `executeOrFallback` with deterministic fallback
- Supported natural-language queries:
  - "Which campaigns are performing best?" → campaign performance analysis
  - "Which campaigns have high CPL?" → CPL analysis via `marketing_run_campaign_analyst`
  - "Where is budget being wasted?" → poor performers via Campaign Intelligence
  - "Compare campaign performance." → campaign comparison
  - "Identify optimization opportunities." → Campaign Intelligence recommendations
- API unavailable → deterministic rules fall back; errors clearly shown, no fabricated data

### 4. Campaign Operations (via ApprovalExecutor — no bypass)

All Meta writes go through `MarketingApprovalExecutor.executeApproved()`:

| Action Type | Meta Connector Method | Approval Gate |
|-------------|----------------------|---------------|
| `CREATE_CAMPAIGN` | `createCampaign(acct, name, objective, paused=true)` | APPROVED row required; created PAUSED |
| `CREATE_ADSET` | `createAdSet(acct, camp, name, budget, targetingJson)` | APPROVED row required; created PAUSED |
| `CREATE_ADCREATIVE` | `createAdCreative(acct, name, link, message, headline, formId)` | APPROVED row required |
| `CREATE_AD` | `createAd(acct, adset, name, creative, paused=true)` | APPROVED row required; created PAUSED |
| `DUPLICATE_CAMPAIGN` | `duplicateCampaignLocked(acct, cid)` | APPROVED row required |
| `SET_BUDGET` | `setCampaignBudgetGuarded(repo, approvalId, ...)` | APPROVED row required; cross-account checked |
| `SET_STATUS` | `setCampaignStatusGuarded(repo, approvalId, ...)` | APPROVED row required; cross-account checked |

PENDING rows never execute; failures recorded FAILED with reason; cross-account rejection enforced via `AdAccountContext.requireOwned()`.

### 5. Marketing Dashboard (Meta data display)

- **Account selector**: Meta connection status shown (CONNECTED / NOT CONNECTED + detail)
- **Campaign performance**: Synced Meta campaigns render with spend, impressions, clicks, conversions, CPL, CTR from Room metrics
- **Spend and leads**: Aggregated from `repo.totals()`; blended CPL computed
- **Sync status**: `metaSyncRunning` spinner, `metaSyncResult` result text, `metaSyncError` error text
- **AI recommendations**: Existing recommendations list (from Campaign Intelligence agent)
- **Campaign details**: Per-campaign card with source=`meta` label

### 6. AI Integration (ToolRegistry)

- `marketing_meta_ops` tool already registered in `marketingTools()` → `ToolRegistry.default()` → `AppContainer`
- `LlmBackedMarketingModelRouter.executeToolCall()` resolves tool names against `MarketingModule.toolRegistry`
- All 20+ marketing tools (including Meta ops) are available to the AI agent through the router

### 7. Failure Handling

- Model unavailable → deterministic Rules Engine fallback (`runDeterministicFallback`)
- Tool execution failure → structured error in `ToolResult(false, ...)`
- Duplicate tool execution → single execution path; UI duplicate-tap suppression on `attachLeadAd`
- Credentials never exposed → `MarketingErrorRedactor` strips tokens/PII; OAuth state CSRF protection; `exchangeOAuthCode` verifies state before token exchange

## Architecture

**Reused (no duplicates):**
- `MarketingAgentEngine` — agent workflow, natural-language routing
- `MarketingModelRouter` / `LlmBackedMarketingModelRouter` — tool execution routing
- `MarketingInsightsRules` — deterministic rules fallback
- `MarketingTools` / `MarketingMetaOpsTool` — Meta campaign ops
- `MarketingRepository` — Room persistence
- `MetaAdsConnector` / `MetaSyncService` — Meta API integration
- `MarketingApprovalExecutor` — approval-gated writes
- `ConnectorRegistry` / `ToolRegistry` — tool registration
- Existing navigation and ViewModels

## Build Verification

The Gradle build encounters an **unrelated environment-specific KSP/sqlite-jdbc native library issue** (`libm.so.6`/`libpthread.so.0` missing in the Termux tmp directory at KSP worker launch time). This is a build environment limitation, not a code defect. All Kotlin changes were reviewed for consistency against existing imports and APIs.

## Next Steps (Post-Build)

1. Resolve the KSP sqlite-jdbc native library issue in the build environment
2. Run `./gradlew compileCiDebugKotlin` to verify compilation
3. Run Phase 3 unit tests: `./gradlew testCiDebugUnitTest --tests "com.androidharness.app.marketing.MarketingPhase3Test"`
4. End-to-end: connect Meta via OAuth in the app, sync campaigns, verify dashboard shows Meta data
