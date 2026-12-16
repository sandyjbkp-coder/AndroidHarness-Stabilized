# AndroidHarness Marketing System — Discovery Report

- **Date:** 2026-12-14
- **Workspace:** `/storage/emulated/0/ksuctl-KSU_IOCTL_PING`
- **Scope:** Read-only audit of the existing AndroidHarness environment for a proposed Marketing System (Meta Ads, Colleges18 CRM, Google Sheets, marketing dashboard).
- **Method:** Direct code inspection (read_file / grep / shell read-only commands). Subagent delegation failed with HTTP 429, so every finding below was verified by the main agent reading the code.
- **Verification rule:** "Implemented" means the code exists and was read. Runtime behaviour (live API calls, on-device runs) was **not** executed in this audit and is marked accordingly.
- **No existing files were modified.** This report is the only new file created.

---

## 0. Executive Summary

| # | Area | Verdict |
|---|------|---------|
| 1 | Project structure | Single-module Android app (`:app`), 245 Kotlin files, Compose UI, CI flavor. Large duplicate tree `source-tree/` exists — **do not build on it**. |
| 2 | Backend / APIs | **No server backend.** Android-only app + bundled Python agent running inside the on-device Linux toolchain. APIs exist only as outbound HTTP clients (OkHttp) and an MCP OAuth stack. |
| 3 | Agent + tool-calling | **Mature and reusable.** `Tool` interface + `ToolRegistry.default()` (~50 tools) + orchestrator/subagent system. This is the correct foundation for marketing automation tools. |
| 4 | Memory / KB / RAG | Memory = markdown files + JSONL logs + FTS4 chat search. **No embeddings, no vector store, no RAG.** Keyword/substring retrieval only. |
| 5 | Meta Ads integration | **UI placeholder only.** One screen entry + one hardcoded-token Graph call. No Ads Manager API, no insights, no campaign code. |
| 6 | Colleges18 CRM | **Zero code found.** No files, no endpoints, no client. Entirely greenfield. |
| 7 | Google Sheets | **UI placeholder only.** Hardcoded `isConnected = true`, no Sheets API client anywhere. Note: Gmail/Drive are likewise hardcoded-connected with no backend. |
| 8 | Database | Room/SQLite v14, 8 entities, real migrations, FTS4. Solid base; marketing tables do not exist yet. |
| 9 | Local AI models | **No bundled/on-device models.** "Local" support = OpenAI-compatible *remote* endpoints (Ollama/LM Studio/llama.cpp-server on localhost/LAN). No GGUF/TFLite/ONNX files in repo. |
| 10 | Android UI / dashboard | Compose + Navigation. Chat-centric. `LiveSignalDashboardScreen` is a **158-byte placeholder object**. No marketing dashboard exists; `AutomationScreen` + `ConnectorsScreen` are the reusable shells. |

**Bottom line:** The harness (agent loop, tools, automation/worker scheduling, secrets storage, OAuth/MCP, browser control, Python runtime) is genuinely reusable for a marketing system. The marketing domain layer itself (Meta Ads client, CRM client, Sheets client, marketing DB tables, dashboard) does not exist and must be built new — mostly as additional Tools + a Room-backed data layer + one Compose screen, without recreating any existing module.

---

## 1. Project Directory & Folder Structure

**Status: Verified by listing.**

| Path | What it is | Notes |
|------|-----------|-------|
| `settings.gradle.kts` | Gradle settings, `include(":app")`, repos google/mavenCentral/gradlePluginPortal | Single-module project |
| `build.gradle.kts` (root) | Root build script | 1,277 bytes |
| `app/build.gradle.kts` | App module; namespace `com.androidharness.app`, compileSdk 37, minSdk 26, targetSdk 36, version 1.2 (code 16); `ci` product flavor (applicationId `…app.ci`); release signed with debug key, minify off | Dependencies: Compose BOM 2026.08.00, Material3 1.5.0-alpha26, Room 2.8.4, DataStore 1.2.1, WorkManager 2.10.5, OkHttp 4.12.0, kotlinx-serialization 1.9.0, coroutines 1.10.2, security-crypto 1.1.0, biometric, browser (Custom Tabs), webkit, documentfile, sora-editor, jsch, bouncycastle. **No ML/ads/analytics SDKs.** |
| `gradle/libs.versions.toml` | Version catalog (AGP 9.3.1, Kotlin 2.4.10, KSP 2.3.11) | Central dependency versions |
| `app/src/main/java/com/androidharness/app/` | 245 Kotlin files (see §3/§10) | Main source |
| `app/src/main/assets/python-agent/` | Bundled Python agent (bridge + package) | See duplicates §11 |
| `app/src/main/assets/bin/` | Bundled binaries (git/python/node launchers referenced by AgentEngine) | Untracked in git (`??` in status) |
| `app/src/ci/`, `app/src/debug/` | Flavor source sets + debug `TestHostActivity` | CI variant only overrides manifest + host |
| `app/src/test/` + `app/src/androidTest/` | 100 test files (unit + instrumented) | Good test base for new tools |
| `.github/workflows/build.yml`, `nightly.yml` | CI: JDK 17, `./gradlew :app:assembleCiDebug`, APK artifact upload | Note: `AGENT_GUIDE.md` describes an older tarball-extraction CI flow that no longer matches the committed workflow |
| `scripts/` | Helper scripts | Small (2 entries) |
| `source-tree/` | **Full second copy of the project** (231 Kotlin files, its own gradle/.github) | ⚠️ Duplicate — see §11. Its `build.gradle.kts`, `RetryPolicy.kt`, `Llm.kt` etc. are **modified-stale** vs `app/`. |
| `AndroidHarness_CI_Publish_Clean_Source_20261120.tar.gz` | 1.15 MB source archive in repo root | Stale packaging artifact; CI workflow no longer extracts it |
| `video_agent.py` | Untracked standalone script (5.5 KB) | Not wired into the app |
| `.harness/` | Harness runtime state (memory/, env/, bin/, monitoring/) | Runtime, not app source; `.harness/memory/` holds `command-repair-playbook.md` topic |
| `agent/` (git) | Former agent runtime dir — **all files show as deleted (` D`) in `git status`** | Dead; superseded by `.harness/` + bundled python-agent |

**Git state (verified):** branch `main`, HEAD `1d2ab36 "fix(ui): restore missing Scaffold…"`. Working tree is dirty: deletions under `agent/`, modifications in `app/.../HarnessApp.kt`, `tools/Tool.kt`, several `source-tree/` files; untracked `app/src/main/assets/python-agent/`, `app/src/main/assets/bin/`, `tools/python/`, `tools/OpenUrlTool.kt`, `video_agent.py`. **Discovery made no changes to this state.**

**Reusable:** version catalog, CI flavor pattern, test layout (100 tests), `.harness/memory` topic pattern.
**Missing/blockers:** none for structure; the dirty tree + `source-tree/` divergence is a process blocker (§11).

---

## 2. Backend Architecture & Available APIs

**Status: No backend server exists. Android-only + on-device Python.**

| Component | Exact path | Status / functionality |
|-----------|-----------|------------------------|
| App entry / services | `app/.../HarnessApp.kt`, `MainActivity.kt` (284 lines), `AgentService.kt` (453 lines, foreground service) | Android Application/Activity/Service; `HarnessApp` copies bundled `python-agent` assets to writable storage at startup |
| Outbound HTTP client | OkHttp 4.12.0 (`gradle/libs.versions.toml`, `app/build.gradle.kts`) + `tools/NetTools.kt` (`HttpRequestTool`, line 157) | HTTP tool: GET/POST/PUT/PATCH/DELETE, custom headers, auto GitHub-token attach for `api.github.com` only (token via lambda, explicit `Authorization` header wins). **This is the pattern a Meta/CRM/Sheets client should follow.** |
| Local (in-app) "server" surfaces | MCP client stack `tools/mcp/` (1,835 lines: `McpManager`, `McpTransport`, `McpOAuth`, `McpToolAdapter`, `McpReconnectPolicy`, `McpConnection`, `McpModels`) | Client-side MCP (Model Context Protocol) with full OAuth 2.0/PKCE discovery, Custom Tabs auth (`libs.browser`), token refresh. **Reusable as the OAuth template for Google/Meta.** |
| Python agent bridge | `tools/python/PythonAgentBridge.kt` (188 lines), `tools/python/PythonAgentTool.kt` (204 lines), assets `python-agent/bridge.py` | Kotlin↔Python subprocess bridge; `PythonAgentTool` exposes the Python agent as an agent tool. Python modules: `orchestrator`, `planner`, `execution_engine`, `session`, `memory_engine`, `command_guard`, `failure_guard`, `retrieval_guard`, `env_manager`, `status`, `types`, `cli` |
| On-device Linux toolchain | `data/env/LinuxEnvironment.kt` (1,814 lines), `ShellTierRouter.kt`, `RootManager.kt`, `CodeGraphManager.kt`, `TermuxSsh.kt` | Full Linux userspace (bash, python3+pip, node+npm, git, gh) installed on device; packages incl. `python`, `python-pip`, `nodejs`, `npm`, `gh`. Python has network/pip → `gspread`/Meta SDK could run from Python, but Kotlin-native is preferred (see plan) |
| Browser automation | `browser/BrowserController.kt`, `tools/BrowserTools.kt` (479 lines) | In-app WebView control (navigate/click/type/screenshot/console). Backup path for services without APIs |
| LLM provider APIs | `llm/Llm.kt` (`interface LlmProvider`, `streamChat(..., tools: List<ToolSchema>)`, line 132; `ProviderType` enum line 25), `OpenAiCompatProvider.kt`, `OpenAiResponsesProvider.kt`, `AnthropicProvider.kt`, `GeminiProvider.kt`, `GeminiCliProvider.kt`/`GeminiManager.kt`, `HarnessProvider.kt`, `ModelCatalog.kt`/`ModelsDev.kt` | Streaming chat + tool-calling abstraction over remote providers; OpenAI-compatible covers Ollama/LM Studio/llama.cpp-servers. `HarnessProvider` (line 13) is a **remote** free-pool gateway (`opencode.ai/zen`, Kilo, Pollinations) — not local inference |
| SSH workspace backend | `workspace/SshFs.kt`, `SshJobs.kt`, `SshConnections.kt`, `data/env/TermuxSsh.kt`, jsch 2.28.7 | Remote folder support via SSH |
| Deep-link scheme | `app/build.gradle.kts` placeholders `deepLinkScheme`/`deepLinkHost` (`androidharness-ci`/`mcp`), `app/src/ci/AndroidManifest.xml` | MCP deep links for CI flavor |

**Existing functionality (verified in code):** outbound REST via OkHttp; MCP client + OAuth/PKCE + token storage/refresh pattern; Python subprocess runtime with pip; shell tiers (app/Shizuku/root); WebView browser control; SSH.

**Missing:** any inbound HTTP server (none — app cannot receive webhooks; Meta/CRM webhooks would need either polling or an external relay); any marketing REST client; any push-notification backend integration (only local notifications via `POST_NOTIFICATIONS` + `NotificationActionReceiver.kt`).

**Dependencies/blockers:** `INTERNET` + `ACCESS_NETWORK_STATE` permissions already granted in `AndroidManifest.xml`. No server = no always-on listener; WorkManager polling (§10) is the scheduling mechanism.

---

## 3. Agent Modules & Tool-Calling System

**Status: Implemented (code-verified), mature. This is the primary reuse foundation.**

| Component | Exact path | Functionality |
|-----------|-----------|---------------|
| Tool contract | `tools/Tool.kt` (201 lines) | `interface Tool { name; description; parametersSchema; isAvailable(ctx); suspend execute(args, ctx): ToolResult }`, `ToolContext` (line 13), `ToolResult` (line 24), `ToolFailure` (line 34), `ToolRegistry` (line 47) with JSON-schema emission, `Schema` helpers (line 167) |
| Tool registry | `Tool.kt:63-163` — `ToolRegistry.default(...)` | Registers ~50 tools in one list: file tools (`FileTools.kt`, 962 lines — list/read/write/edit/multi-edit/patch/search/grep), `ShellTool`/`ShellBackgroundTool` (`ShellTool.kt`, 256; `ShellPolicy.kt`, 653 lines command guard), browser tools (navigate/click/type/screenshot/eval/scroll/logs…), `HttpRequestTool`, `WebFetchTool`/`WebSearchTool` (incl. `tools/web/ExaSearchTool.kt`, `SearchBackends.kt` 302 lines), git tools (`GitTools.kt`, 617), pkg tools, doctor/env tools, memory tools, skill tools, MCP adapter tools, `PythonAgentTool`, `OpenUrlTool`, orchestrator/subagent tool when configured. **New marketing capabilities should be added here as new `Tool` classes — no engine changes needed.** |
| Agent loop | `agent/AgentEngine.kt` (largest agent file), `TaskOrchestrator.kt`, `RunManager.kt`, `TaskControl.kt`, `AndroidHarnessExecutionController.kt` | Streaming LLM loop with tool dispatch, run lifecycle, cancellation |
| Planning | `agent/CollaborativePlanBuilder.kt`, `ExecutionPlanStore.kt`, `PlanValidator.kt` (note: odd package dir `com/androidharness.app.agent/`), `TodoStore`/`TodoPrompt.kt` | Plan build/validate/execute, todo tracking |
| Reliability | `agent/RetryPolicy.kt`, `StreamRetrier.kt`, `GlobalFailureGuard.kt`, `ResultVerifier.kt`, `ContextHygiene.kt` | Retry/backoff, stream resume, failure guard, result verification, context compaction |
| Subagents | `agent/SubagentModelResolver.kt`, `tools/SubagentTools.kt` (task tool with model selection), `ResearchCoordinator.kt` | Delegated subagent execution with per-model routing (note: subagent calls currently hit provider rate limits — the 429 observed during this audit) |
| Capability gating | `agent/CapabilityMapper.kt`, `RememberedGrants.kt`, `ui/modals/CapabilityDialog.kt`, `ui/llm/LlmCapabilityDialog.kt` | Agent requests user-granted capabilities via modal; grants remembered. **Directly reusable for "approve posting spend / sending leads" UX.** |
| Python agent | `tools/python/PythonAgentBridge.kt`, `PythonAgentTool.kt`; `assets/python-agent/{bridge,cli,orchestrator,planner,execution_engine,session,memory_engine,command_guard,failure_guard,retrieval_guard,env_manager,status,types}.py` | Kotlin↔Python bridge; Python side has its own orchestrator/planner/guards/memory (parallel agent brain — see §11 caution) |

**Reusable for marketing:** `Tool` interface + registry pattern; `Schema` helpers; `HttpRequestTool` auth-header pattern; `CapabilityDialog`/`RememberedGrants` approval UX; `RetryPolicy`/`GlobalFailureGuard`; `TaskOrchestrator` for multi-step campaign workflows; WorkManager automation (§10) to run marketing tools on schedule; `SecretRedactor.kt` (141 lines) for token-safe logs.

**Missing:** any marketing tool (ads/crm/sheets); any read-only vs mutate tool separation enforced for spend actions (would need new policy in `ShellPolicy`-style guard or tool `isAvailable`).

**Blockers:** none architectural. Provider rate limits affect subagents (observed 429), not the main loop design.

---

## 4. Memory & Knowledge Base / RAG

**Status: Keyword/file-based memory. No RAG, no embeddings, no vector store (verified: grep for `embedding|vector.?store|faiss|chroma|pinecone|qdrant|retriever|RAG|cosine|tfidf` across `app/src` + `video_agent.py` returned zero hits).**

| Layer | Exact path | How it works |
|-------|-----------|--------------|
| Core memory (always loaded) | `.harness/memory.md` (harness runtime) + `agent/MemoryNotes.kt` (38 lines), `agent/MemoryTopics.kt` (39 lines) | Small markdown notes + topic files under `.harness/memory/<topic>.md`; `memory_write`/`memory_read`/`memory_search` tools (`tools/MemoryTools.kt`) |
| Conversation context | `agent/ConversationContextStore.kt` (179 lines) | Per-conversation context persistence/compaction |
| Chat search | `data/db/Database.kt` `message_fts` FTS4 entity (line 64) + `data/db/ChatSearch.kt` (108 lines) | FTS4 `MATCH` word search (prefix tokens) + LIKE fuzzy substring mode, snippet extraction. **Best existing full-text substrate.** |
| Python memory engine | `assets/python-agent/memory_engine.py` (267 lines) | JSONL append logs (`session.jsonl`, failure/repair logs) + `memory-index.json` + per-session JSON snapshots; secret redaction (`_redact_dict`, line 239). No scoring/ranking beyond recency |
| Python retrieval guard | `assets/python-agent/retrieval_guard.py` (338 lines) | Error classification + hypothesis generation + repair matching over JSONL failure/repair records (`_find_repair_match`, line 154). Domain-specific command-repair retrieval, **not** general KB retrieval |
| Repo knowledge | `data/env/CodeGraphManager.kt`, `CodeGraphTools.kt`, `CodeGraphMcp.kt`, `CodeGraphPatches.kt`; `repomap/RepoMapGenerator.kt`, `RepoSymbolExtractor.kt`, `RepoMapCache.kt` | Code-graph/MCP + symbol maps for codebase questions. Analogous pattern exists, but it indexes code, not documents |
| Snippets | `data/db/Database.kt` `SnippetEntity` (line 90), `data/SnippetRepository.kt`, `ui/chat/SlashCommands.kt` | User snippets store |
| Skills | `skills/Skill.kt`, `SkillStore.kt`, `SkillParser.kt`, `tools/SkillTools.kt` | SKILL.md-based reusable workflows (bundled skill catalog) |
| Runtime knowledge | `.harness/memory/knowledge/` (`command-repair-playbook.md`), `indexes/`, `autostart/` | Markdown KB topics; git copy under old `agent/memory/` is deleted in working tree |

**Existing functionality:** layered markdown memory (core + topics), JSONL event logs with redaction, FTS4 chat search, code-graph retrieval, snippet/skill stores.

**Missing for marketing KB:** document ingestion/chunking, embeddings, vector index, semantic retrieval, ranking. A marketing KB (brand/USP/FAQ/ad-copy corpus) would be net-new: either (a) FTS4 tables in Room mirroring `message_fts` (fastest, on-pattern), or (b) a Python-side embedding pipeline using the on-device toolchain (pip available) — heavier, needs a model download decision (§9).

**Blockers:** none for FTS4 path; embedding path needs model/runtime choice (see phased plan).

---

## 5. Meta Ads Integration

**Status: NOT IMPLEMENTED. UI placeholder + one hardcoded demo call. Verified by grep + reading the full file.**

| Evidence | Path |
|----------|------|
| Connector entry: `id="meta_ads"`, name "Meta Ads", `isConnected=false`, capabilities = hardcoded strings ("Ads Manager API access", "Campaign performance analytics", "Ad account management", "Audience insights") | `app/src/main/java/com/androidharness/app/ui/connectors/ConnectorsScreen.kt:78-79` (+ capability list ~lines 80-90) |
| Nav subtitle mentions "Meta Ads" | `app/src/main/java/com/androidharness/app/ui/AppNav.kt:650` |
| Only Graph call in repo: `GET https://graph.facebook.com/v21.0/me?fields=id,name&access_token=[hardcoded]` via `java.net.URL.readText()` in a `LaunchedEffect`, triggered when the **facebook** connector dialog opens; result shown in an `AlertDialog` | `ConnectorsScreen.kt:148`, dialog wiring lines 290-310 |
| No other hits for `meta ads/facebook ads/marketing api/graph.facebook/adset/act_` in Kotlin/Python (grep) | — |

**Existing functionality:** a connector card + capability dialog; a one-off "who am I" Graph probe with a **hardcoded access token embedded in source** (flagged: security issue, token should be revoked/rotated and moved to `KeyStoreManager`).

**Missing:** everything functional — Meta Login/OAuth flow, Marketing API client (campaigns/adsets/ads CRUD), Insights API (impressions/CTR/CPA/spend), pagination, rate-limit handling, token lifecycle (long-lived token exchange), business/ad-account discovery, budget guardrails, any Room persistence of campaigns/leads.

**Reusable:** `McpOAuth.kt` OAuth2/PKCE pattern (discovery, verifier/challenge, exchange, refresh — lines 30-230) as template for Meta Login; `KeyStoreManager.kt` encrypted secret storage; `HttpRequestTool` header pattern; `AppNav` connectors route (`composable("connectors")`, line 868) as the settings home; `CapabilityDialog` for spend approvals.

**Dependencies/blockers:** Meta developer app + App Review for Marketing API permissions (`ads_read`, `ads_management`); a Meta Business + ad account owned by the user; long-lived token strategy; compliance with Meta's automation policies (read/analytics first, mutating actions gated).

---

## 6. Colleges18 CRM Integration

**Status: ZERO code. Verified: grep for `colleges18|college18|colleges.?18|\bcrm\b|lead.?capture|lead.?sync` across the repo (excluding `.git/`, `source-tree/`) returned no hits.**

- No CRM client, no endpoints, no lead models, no sync jobs, no settings UI.
- The only related strings in the working conversation are the user's own form details (Affiliation: "Colleges18") submitted to Meta's gated-model form — not code.

**Existing functionality:** none specific. Generic substrates that would be reused: Room (`Database.kt`) for lead/contact tables + migrations pattern; WorkManager automation (`automation/`) for scheduled sync; OkHttp + `HttpRequestTool` pattern for REST; `KeyStoreManager` for API keys; FTS4 for lead search (`ChatSearch.kt` pattern).

**Missing:** entire integration — auth method (API key vs OAuth — **unknown, needs Colleges18 CRM API docs/access**), lead schema, endpoints, webhook/polling design, dedupe/conflict policy, Sheets handoff.

**Dependencies/blockers:** 🔴 Requires Colleges18 CRM API documentation + credentials/test account from the user. Cannot be designed beyond the generic client pattern until the API surface is known. This is the single largest unknown in the marketing system.

---

## 7. Google Sheets Integration

**Status: NOT IMPLEMENTED. UI placeholder with hardcoded connected state.**

| Evidence | Path |
|----------|------|
| Connector entry: `id="sheets"`, name "Google Sheets", provider "Google Workspace", **`isConnected = true` (hardcoded)**, capabilities = hardcoded strings ("Read and write spreadsheets", "Append lead data", "Real-time sync") | `ConnectorsScreen.kt:109` (entry ~lines 108-118) |
| Same pattern for Gmail (`isConnected=false`) and Drive (`isConnected=true` hardcoded) | `ConnectorsScreen.kt` connector list |
| Grep for `sheets api|spreadsheets.values|gspread|service_account|googleapis.com/sheets` → **no client code anywhere** | — |
| No Google API client libraries in `gradle/libs.versions.toml` / `app/build.gradle.kts` (no `google-api-client`, no Play Services auth) | — |

**Existing functionality:** connector card + dialog only. The `isConnected=true` flags are **display fiction** — no token, no account, no calls.

**Missing:** Google OAuth (or service account) flow, Sheets API client (read/append/update ranges), spreadsheet discovery, batch writes, error/quota handling (Sheets API quotas), credential storage.

**Reusable:** `McpOAuth.kt` PKCE/OAuth template (Google supports discovery + PKCE; Custom Tabs via `libs.browser` already used for MCP); `KeyStoreManager` for refresh tokens; on-device Python (`pip` available via `LinuxEnvironment.kt`) as fallback (`gspread`) if Kotlin client is deferred; WorkManager for scheduled appends.

**Dependencies/blockers:** Google Cloud project + OAuth consent + Sheets API enablement (user-owned); redirect handling on Android (app-specific scheme vs loopback — the `androidharness-ci` deep-link placeholders show the app already has a scheme pattern); quota design for bulk lead appends.

---

## 8. Database Architecture

**Status: Implemented, Room/SQLite, version 14 with hand-written migrations. Code-verified.**

| Item | Exact path | Detail |
|------|-----------|--------|
| Entities & DAOs | `app/src/main/java/com/androidharness/app/data/db/Database.kt` (557 lines) | 8 entities: `sessions` (line 18), `messages` + index (37), `message_fts` FTS4 (64), `projects` (69), `checkpoints` (78), `snippets` (90), `usage_events` (98), `file_edits` (117), `SessionFileChangeEntity` (137). DAOs with `@Query` (lines 176+). FTS + LIKE search in `ChatSearch.kt` (108 lines) |
| Migrations | `Database.kt` lines ~430-557 | `MIGRATION_4_5` … `migration(13,14)` hand-written `Migration` objects; no destructive fallback in the paths checked |
| Repositories | `data/SessionRepository.kt`, `ProviderRepository.kt`, `SnippetRepository.kt`, `SettingsRepository.kt`, `CheckpointStore.kt`, `BgProcessStore.kt`, `ImageStore.kt`, `KeyStoreManager.kt`, `SettingsBackup.kt`/`ChatBackup.kt` (with `BackupEncryption.kt`) | Repository-per-domain pattern; encrypted backup exists |
| Preferences/simple stores | DataStore Preferences (`libs.datastore.preferences`) | Settings/UI state |
| Runtime JSONL (non-Room) | `assets/python-agent/memory_engine.py` (JSONL + `memory-index.json`) | Python-side session/failure/repair logs |

**Existing functionality:** versioned Room DB with FTS4, migrations, repositories, encrypted backup/import, DataStore prefs.

**Missing for marketing:** any marketing tables (campaigns, ad insights snapshots, leads, CRM sync state, Sheets append log, KB documents). No sync-state/outbox pattern exists yet.

**Reusable:** entity/DAO/migration pattern (add `MIGRATION_14_15` etc.), FTS4 for lead/KB search, `BackupEncryption` for export, repository pattern.

**Blockers:** none; schema additions are additive. Care: DB version bumps must ship migrations (existing discipline is good).

---

## 9. Available Local AI Models & Inference Engines

**Status: No on-device models. "Local" = remote OpenAI-compatible endpoints. Verified: repo contains zero `.gguf/.tflite/.onnx/.safetensors/.bin` model files; grep for `llama.cpp|gguf|tflite|onnx|mediapipe|mlkit|litert` hits only provider-compatibility code/comments.**

| Component | Exact path | Detail |
|-----------|-----------|--------|
| Provider abstraction | `llm/Llm.kt` (`LlmProvider.streamChat` line 132, `ProviderType` line 25, `ToolSchema` line 60) | Streaming + tool-calling over providers |
| OpenAI-compatible provider | `llm/OpenAiCompatProvider.kt` | Explicitly supports **llama.cpp-server / Ollama / LM Studio** endpoints (comments lines 32, 98, 320, 356, 362; strips unknown fields older local servers reject). Preset in `ui/settings/ProviderSheet.kt:99`: Ollama `http://127.0.0.1:11434/v1`. `ui/settings/SettingsScreen.kt:2935` credits llama.cpp. Unit tests cover local-server compatibility (`OpenAiCompatParsingTest.kt:163`) |
| Other providers | `AnthropicProvider.kt`, `OpenAiResponsesProvider.kt`, `GeminiProvider.kt`, `GeminiCliProvider.kt`, `HarnessProvider.kt` (remote free-pool gateway: `opencode.ai/zen/v1`, Kilo, Pollinations — line 15/31/55) | All remote HTTP |
| Model catalog | `llm/ModelCatalog.kt`, `ModelsDev.kt`, `ModelPrices.kt` | Remote catalog/pricing from models.dev |
| Speech | `data/audio/GroqWhisperClient.kt` | Remote Whisper API |
| Embeddings/vector | — | **None** (§4) |
| On-device ML deps | — | None in `libs.versions.toml` (no ML Kit / TFLite / LiteRT / llama.cpp JNI) |

**Existing functionality:** chat/tool inference against any OpenAI-compatible server — including a user's own Ollama/LM Studio/llama.cpp server reachable on LAN (loopback preset assumes same-device server, which does not exist in-app) — plus major cloud providers.

**Missing for marketing AI features:** embeddings for KB (§4), any bundled small model (e.g., for lead classification/summarisation offline), content-generation models are already covered via providers.

**Dependencies/blockers:** on-device inference would need a new runtime dependency (LiteRT/llama.cpp-android) + model packaging/download strategy + minSdk/perf validation on target devices. LAN-server path needs the server running elsewhere (user infra), not provided by this app.

---

## 10. Android UI & Dashboard Architecture

**Status: Compose + Navigation, chat-centric. No marketing dashboard. One dashboard file is a placeholder.**

| Component | Exact path | Detail |
|-----------|-----------|--------|
| Entry | `MainActivity.kt` (284 lines), `HarnessApp.kt` | Compose activity |
| Navigation | `ui/AppNav.kt` (1,497 lines) `NavHost` (line 674) | Routes verified: `chat` (691), `chat/{sessionId}?messageId={messageId}` (719), terminal (772), `files` (775), `changes/{sessionId}` (788), `automation` (818), `build-test` (823), `settings` (838), `skills` (848), `stats` (851), `providers` (857), `setup` (860), `connectors` (868). Connectors subtitle (line 650) advertises "Gmail, Chrome, Meta Ads, Facebook, Sheets, Drive" — aspirationalcopy |
| Chat UI | `ui/chat/ChatScreen.kt`, `ChatViewModel.kt`, `MarkdownText.kt`, `MarkdownTableLayout.kt`, `ContextPanel.kt`, `SlashCommands.kt`, attachments/PDF/diff sheets | Primary surface; ViewModel + state |
| Live dashboard | `ui/LiveSignalDashboardScreen.kt` | ⚠️ **158-byte placeholder**: `// Placeholder - original implementation had compile errors; preserved for future repair.` + `object LiveSignalDashboardScreen`. Not a screen. Do not build on it without full rewrite |
| Automation UI + engine | `ui/automation/AutomationScreen.kt`; `automation/AutomationManager.kt` (WorkManager: periodic hourly/daily lines 35/44, one-time 56/74, execute with mutex line 91), `AutomationWorker.kt`, `AutomationRepository.kt`, `AutomationAiPlanner.kt`, `AutomationNetworkOptimizer*.kt` | **Reusable scheduling/status shell for campaign reports & lead syncs.** Runs agent prompts on schedule |
| Connectors UI | `ui/connectors/ConnectorsScreen.kt` (311 lines), `ui/modals/CapabilityDialog.kt`, `ui/llm/LlmCapabilityDialog.kt` | Hardcoded connector list + capability dialog + the single FB Graph probe (§5) |
| Theme/design system | `ui/theme/Theme.kt`, `Color.kt`, `Type.kt`, `Shape.kt`, `Motion.kt`; Material3 1.5.0-alpha26 + Compose BOM | Existing M3 theme |
| Other screens | `ui/buildtest/BuildTestScreen.kt`, `ui/update/UpdateDialog.kt`, settings/provider sheets (`ui/settings/`) | Build-test diagnostics, updates, provider/settings management |
| App-control adapters | `appcontrol/ChatGptAppAdapter.kt` (66 lines — **stub**: methods return defaults, `getStatus` = "adapter stub: not fully implemented"), `PerplexityAppAdapter.kt` (480), `PerplexityUiMap.kt` (158); `tools/ChatGptAppTool.kt` (14 lines); `llm/PerplexityConversationManager.kt` (356) | UI-automation adapters for third-party apps; Perplexity side is real, ChatGPT side is stub |

**Existing functionality:** full Compose nav, chat+ViewModel, terminal/files/changes screens, automation scheduling UI, connectors hub (display-only), capability approval dialogs, M3 theming, 100 tests.

**Missing for marketing:** dashboard screen (KPIs: spend/leads/CPL trend, campaign table, sync status), connector auth flows (the cards exist; wiring doesn't), charts (no chart library in deps — would add one or hand-roll with Canvas).

**Reusable:** `AppNav` route pattern (add `marketing` composable), `AutomationScreen` list/status patterns, `ConnectorsScreen` card/dialog patterns, `CapabilityDialog` approvals, `ChatViewModel` state patterns, theme tokens.

**Blockers:** `LiveSignalDashboardScreen` placeholder (rewrite, don't extend); navigation-compose 2.9.8 fine; no charting dep yet.

---

## 11. Duplicate Modules — Do NOT Recreate

| Duplicate | Evidence | Recommendation |
|-----------|----------|----------------|
| **`source-tree/` full project copy** (231 Kotlin files vs 245 in `app/`; `HarnessApp.kt`, `AgentEngine.kt`, `RetryPolicy.kt`, `StreamRetrier.kt`, `Settings*.kt`, `HarnessProvider.kt`, `Llm.kt`, `Tool.kt`, `AppNav.kt` all differ; only in app: `ReasoningEffortsRepository.kt`, `OpenUrlTool.kt`, `tools/python/`, `tools/web/`; stray `HarnessProvider.kt.backup` in source-tree) | `diff -rq app/src/main/java source-tree/app/src/main/java` | Treat **`app/` as canonical**. Do not add marketing code to `source-tree/`. Ideally archive/delete `source-tree/` in a separate, user-approved cleanup (out of scope here). Also its `gradle/libs.versions.toml` is locally modified — divergent deps risk |
| **python-agent root vs `agent/` subpackage** | `app/src/main/assets/python-agent/*.py` vs `app/src/main/assets/python-agent/agent/*.py`: all 12 shared files **byte-identical** (`cli, types, session, orchestrator, planner, memory_engine, execution_engine, command_guard, failure_guard, retrieval_guard, env_manager, status`); `bridge.py` + `__init__.py` only at root; `agent/` also contains `__pycache__/` shipped in assets | `HarnessApp.kt:54-68` copies assets recursively (`copyAssetDir`), so both trees ship. Keep one canonical tree (the `agent/` package, since `bridge.py` presumably imports it) and drop the root duplicates — **separate cleanup task, needs import verification in `bridge.py` first. Do not recreate a third copy for marketing.** |
| **`agent/` (git) runtime dir** | All files deleted in working tree (`git status` shows ` D agent/...`), including `agent/memory/knowledge/*`, `agent/bin/*` | Dead. Superseded by `.harness/` runtime + bundled python-agent. Do not resurrect |
| **CI tarball** `AndroidHarness_CI_Publish_Clean_Source_20261120.tar.gz` | Repo root, 1.15 MB; committed `.github/workflows/build.yml` now builds from checkout (`assembleCiDebug`) — `AGENT_GUIDE.md`'s tarball-extraction description is stale | Ignore for marketing work; packaging cleanup separate |
| **Two agent brains** | Kotlin agent (`agent/*` + `tools/*`) and Python agent (`assets/python-agent/*` with own orchestrator/planner/guards) both exist, bridged via `PythonAgentBridge` | For marketing, extend the **Kotlin tool system** (primary). Use Python only if a needed library (e.g., `gspread`) is Python-only. Do not build a third orchestrator |
| **Parallel app adapters** | `appcontrol/ChatGptAppAdapter.kt` (stub, 66 lines) vs `PerplexityAppAdapter.kt` (480 lines real) + `PerplexityConversationManager.kt` | ChatGPT adapter is a stub — not a template. BrowserController (§2) is the reliable UI-automation path |
| **`LiveSignalDashboardScreen`** | 158-byte placeholder object | Placeholder, not a duplicate framework. Marketing dashboard = new screen in `ui/` on the `AppNav` pattern |

---

## 12. Proposed Implementation Plan (Phased)

> Principle: **add, don't recreate.** New code = marketing Tools + Room tables + one dashboard screen + connector wiring. Existing engine/registry/OAuth/scheduler/secrets are reused as-is. Each phase is independently shippable and verifiable with the existing test setup (100 test files; add tool unit tests per phase).

### Phase 0 — Hygiene & credentials foundation (no user-facing features)
- Remove/rotate the hardcoded Facebook token in `ConnectorsScreen.kt:148`; move all tokens to `KeyStoreManager` (add `putMetaToken`/`putGoogleTokens`/`putCrmApiKey` following existing `putGitHubToken`/`putGroqApiKey` patterns, `KeyStoreManager.kt:49-123`). Log-scrub via `SecretRedactor`.
- Marketing feature flag + `marketing` nav route stub in `AppNav.kt`; replace connector `isConnected` hardcodes with real state backed by a new `ConnectorStateStore` (DataStore).
- Decide canonical trees (§11) and freeze `source-tree/` (no new code there).
- **Exit criteria:** no secrets in source; connector cards show truthful disconnected state; unit tests for token store.

### Phase 1 — Google Sheets (lead sink, lowest API risk)
- Kotlin Sheets client (OkHttp, `spreadsheets.values` REST) + OAuth2/PKCE reusing the `McpOAuth.kt` pattern (discovery → Custom Tabs → exchange → refresh; store refresh token in `KeyStoreManager`).
- Tools: `sheets_read_range`, `sheets_append_rows`, `sheets_update_range` registered in `ToolRegistry.default()` with `Schema` helpers; read-only default, writes gated by `CapabilityDialog`/`RememberedGrants`.
- Room: `sheet_sync_log` (append idempotency keys) via new migration.
- **Exit criteria:** append/read round-trip against a test sheet; duplicate-append protection; tests with mock HTTP.

### Phase 2 — Colleges18 CRM client (blocked on API access)
- ⏸ **Gate:** obtain Colleges18 CRM API docs + test credentials (auth method, lead schema, endpoints, rate limits, webhook vs polling).
- Client + tools mirroring Phase 1 patterns: `crm_list_leads`, `crm_create_lead`, `crm_update_lead`, `crm_search_leads` (FTS4 over local mirror).
- Room: `crm_leads` mirror + `crm_sync_state` (last-sync cursor, outbox for offline creates).
- Scheduled sync via existing `AutomationManager`/`AutomationWorker` (WorkManager periodic).
- **Exit criteria:** two-way sync on test account with dedupe by external id; conflict policy documented.

### Phase 3 — Meta Ads read/analytics
- Meta Login via the OAuth template; long-lived token exchange; store in `KeyStoreManager`. Remove Facebook "whoami" probe hack; replace with a real `FacebookConnector` service class (new file under `app/.../connectors/` or `data/ads/` — note `AGENT_GUIDE.md`'s described `connectors/` package with `Connector` interface/FacebookConnector/AdsConnector **does not exist in code**; only docs claim it).
- Marketing API read tools: `meta_list_campaigns`, `meta_insights` (spend/impressions/CTR/CPL by day/campaign), `meta_list_ad_accounts`. Pagination + 429/backoff via existing retry patterns.
- Room: `ad_campaigns`, `ad_insight_daily` snapshots (append-only; enables trend/CPL history offline).
- **Exit criteria:** insights for a real ad account render in-app; token refresh works; read-only (no spend mutation).

### Phase 4 — Marketing dashboard UI
- New `ui/marketing/MarketingDashboardScreen.kt` (+ ViewModel) registered in `AppNav`: KPI cards (spend, leads, CPL, CTR), campaign table, sync-status (Sheets/CRM/Meta last-run from Phase 1–3 logs), connector connect/disconnect wired to Phase 0 state store.
- Charts: add a charting dependency **or** Canvas-drawn sparklines (decide by dep audit; prefer no heavy dep).
- Reuse `AutomationScreen` status-row patterns; deep-link from connector cards.
- **Exit criteria:** dashboard renders Phase 3 snapshots + Phase 1/2 sync states; dark/light theme via existing M3 tokens.

### Phase 5 — Knowledge base & agent assistance (optional, after 1–4)
- KB v1 (on-pattern, no ML risk): Room FTS4 `kb_documents`/`kb_chunks` (brand voice, USPs, FAQs, past ad copy) + `kb_search` tool mirroring `ChatSearch` (FTS MATCH + LIKE fallback).
- KB v2 (only if v1 insufficient): embeddings via an OpenAI-compatible embeddings endpoint through the existing provider layer (no on-device model needed); store vectors in Room (BLOB) with cosine scan in Kotlin — acceptable at KB scale; revisit dedicated vector store only beyond ~10k chunks.
- Preflight drafts: agent generates ad-copy/lead-followup drafts into a review queue (Room table) — **human approval via `CapabilityDialog` before any send/post**; mutating Meta actions (pause/budget) only in a later phase with explicit guardrails + audit log.
- **Exit criteria:** `kb_search` tool answers from indexed docs in tests; draft→approve flow works end-to-end in the simulator/emulator.

### Phase 6 — Hardening
- E2E tests (instrumented) for sync jobs; WorkManager constraints (network/battery) review; token-expiry alerts via existing notification path; backup/export of marketing tables through existing encrypted-backup pattern (`BackupEncryption.kt`); Play/console policy check for Meta automation disclosures.

**Explicit non-goals / do-not-recreate list:** no new agent engine, no new tool registry, no new OAuth stack, no new scheduler (use WorkManager automation), no new secrets store (use `KeyStoreManager`), no code in `source-tree/`, no third Python copy, no extension of the `LiveSignalDashboardScreen` placeholder.

---

## Appendix A — Search Evidence (negative results matter)

| Query | Scope | Result |
|-------|-------|--------|
| `colleges18\|college18\|crm\|lead.*sync` | repo excl. `.git`, `source-tree` | **0 hits** |
| `meta ads\|facebook ads\|marketing api\|graph.facebook\|act_\|adset` | `app/src`, `video_agent.py`, docs | 3 hits, all in `ConnectorsScreen.kt`/`AppNav.kt` (§5) |
| `google sheets\|sheets api\|spreadsheets.values\|gspread\|service_account` | repo excl. `.git`, `source-tree` | 1 hit: connector display name (§7) |
| `embedding\|vector store\|faiss\|chroma\|pinecone\|qdrant\|retriever\|RAG\|cosine\|tfidf` | `app/src`, `video_agent.py` | **0 hits** |
| `*.gguf/*.tflite/*.onnx/*.safetensors/*.bin` files | repo | **none** |
| `llama.cpp/gguf/tflite/onnx/mediapipe/mlkit/litert` | `app/src`, gradle | hits only in `OpenAiCompatProvider` comments/tests + Ollama preset (§9) |

## Appendix B — Key File Index

| Area | Files |
|------|-------|
| Tool system | `tools/Tool.kt`, `tools/NetTools.kt`, `tools/ShellPolicy.kt`, `tools/SecretRedactor.kt`, `tools/python/*`, `tools/mcp/*` |
| Agent core | `agent/AgentEngine.kt`, `TaskOrchestrator.kt`, `RetryPolicy.kt`, `ResultVerifier.kt`, `GlobalFailureGuard.kt`, `CapabilityMapper.kt`, `RememberedGrants.kt` |
| LLM | `llm/Llm.kt`, `OpenAiCompatProvider.kt`, `HarnessProvider.kt`, `GeminiManager.kt` |
| Data/DB | `data/db/Database.kt`, `data/db/ChatSearch.kt`, `data/KeyStoreManager.kt`, `data/env/LinuxEnvironment.kt` |
| UI | `ui/AppNav.kt`, `ui/connectors/ConnectorsScreen.kt`, `ui/modals/CapabilityDialog.kt`, `ui/automation/AutomationScreen.kt`, `ui/LiveSignalDashboardScreen.kt` (placeholder), `ui/chat/*`, `ui/theme/*` |
| Automation | `automation/AutomationManager.kt`, `AutomationWorker.kt`, `AutomationRepository.kt` |
| Python agent | `assets/python-agent/bridge.py`, `agent/*` (canonical) — root duplicates flagged §11 |
| Build/CI | `app/build.gradle.kts`, `gradle/libs.versions.toml`, `.github/workflows/build.yml` |

*End of report. Discovery only — no existing project files were modified; runtime behaviour was not executed and nothing above claims a live feature works.*
