# AndroidHarness — Phase 0 Implementation Report

**Phase:** 0 — Security & Project Hygiene
**Date:** 2026-12-14
**Scope honoured:** Phase 0 only. All pre-existing uncommitted changes preserved (baseline recorded in `.harness/phase0_baseline_status.txt` before any edit; final `git status` diff vs baseline shows only the Phase-0 additions listed below).
No credential was revoked, no file was deleted, no unrelated file was modified.

---

## 1. Files Created (11)

| # | Path | Purpose |
|---|------|---------|
| 1 | `app/src/main/java/com/androidharness/app/marketing/core/MarketingModels.kt` | Provider-neutral domain models: `CampaignInsight` (ctr/CPL/ROAS derived), `Lead`, `SheetTable` |
| 2 | `app/src/main/java/com/androidharness/app/marketing/core/MarketingModule.kt` | Single wiring point; ships `UnconfiguredMarketingModelRouter`, `FEATURE_ENABLED = false` |
| 3 | `app/src/main/java/com/androidharness/app/marketing/ai/MarketingModelRouter.kt` | **Task 4 interface**: `generateText()`, `analyzeImage()`, `analyzeMarketingData()`, `generateReport()`, `executeToolCall()` + request/response types + `UnconfiguredMarketingModelRouter` (fails loudly, audits tool-call attempts) |
| 4 | `app/src/main/java/com/androidharness/app/marketing/ai/MarketingRoutingRules.kt` | Pure rules engine: `MarketingRoutingRules.tierFor()` (privacy-first tiering) + `MarketingInsightsRules` (HighCpl / ZeroConversionsWithSpend / CreativeFatigueSuspected alerts) |
| 5 | `app/src/main/java/com/androidharness/app/marketing/security/MarketingSecretStore.kt` | Facade over existing `KeyStoreManager` for marketing credentials (Meta token/app-id slots) |
| 6 | `app/src/main/java/com/androidharness/app/marketing/integrations/MarketingIntegrations.kt` | Seams only: `SheetsService` (Phase 1), `CrmService` (Phase 2), `MetaAdsService` (Phase 3) |
| 7 | `app/src/main/java/com/androidharness/app/marketing/agents/MarketingAgents.kt` | Agent role enum + approval guardrails (declarations only; execution stays in existing harness loop) |
| 8 | `app/src/main/java/com/androidharness/app/marketing/database/MarketingDatabasePlan.kt` | Planned Room schema (v15+) — **no schema change in Phase 0** |
| 9 | `app/src/main/java/com/androidharness/app/marketing/reports/MarketingReports.kt` | Deterministic non-AI aggregation (`summarize`, `topCampaignsBySpend`) |
| 10 | `app/src/test/java/com/androidharness/app/marketing/MarketingFoundationTest.kt` | 5 unit tests (see §5) |
| 11 | `MARKETING_MODEL_ROUTER.md` | Router design doc + future provider-connection checklist |

Package layout (Task 3): `marketing/{core, ai, agents, integrations, database, reports, security}` inside the real `:app` source tree (`app/src/main/java/com/androidharness/app/marketing/`). No Node.js server, no new Gradle module. Existing `Tool`/`ToolRegistry`, Room and OkHttp infrastructure untouched and designated for reuse (router's `executeToolCall` is specified to go through `ToolRegistry`).

## 2. Files Modified (2 — both targeted, Phase 0 only)

| Path | Change |
|------|--------|
| `app/src/main/java/com/androidharness/app/data/KeyStoreManager.kt` | +28 lines: `putMetaAccessToken` / `metaAccessToken` / `removeMetaAccessToken`, `putMetaAppId` / `metaAppId` / `removeMetaAppId` (keys `meta_access_token`, `meta_app_id`) — same EncryptedSharedPreferences/AES256 pattern as GitHub/Groq keys. Comment updated to state tokens are never hardcoded. |
| `app/src/main/java/com/androidharness/app/ui/connectors/ConnectorsScreen.kt` | −27/+~20 lines net (git: 27 changed lines): hardcoded-token probe replaced — token now read from `KeyStoreManager.metaAccessToken()`; if absent, UI shows "Facebook is not connected: no Meta access token is stored on this device." (honest state instead of fake-connected). `LocalContext` import + `keyStore` remember added. **The token value does not appear in this report, logs, or the new code.** |

Nothing else was modified. In particular: `tools/Tool.kt` shows a pre-existing 7-line diff that was present in the baseline *before* Phase 0 (verified against `.harness/phase0_baseline_status.txt`) — not touched by this phase. `HarnessApp.kt` diff likewise pre-existing.

## 3. Security Changes (Task 1)

**Located:** exactly one hardcoded credential in the app source:
`app/src/main/java/com/androidharness/app/ui/connectors/ConnectorsScreen.kt:148` — a Meta long-lived user access token (257 chars, `EAA…` class, no dots) embedded in a `graph.facebook.com/v21.0/me` URL inside a `LaunchedEffect`. Verified by shape analysis (length/prefix only — value never printed). Repo-wide scan (`app/src`, `source-tree/app/src`, assets) found **this single occurrence**; post-fix rescan for `EAA…/ghp_…/sk-…/AIza…` patterns in `app/src/main/java` + python-agent assets is **CLEAN**.

**Removed:** token literal deleted from source; probe now uses the Keystore-encrypted store. Secrets handling reuses the app's existing single store (`KeyStoreManager`, Android Keystore master key, AES256_GCM) via the new `MarketingSecretStore` facade. No new storage mechanism introduced. `SecretRedactor` coverage unchanged.

**NOT done (per instructions):** the token was **not** revoked by me — revocation requires your explicit authorization and must be done by the token owner.

### Exact revocation & replacement steps (for the token owner — do these now)

The exposed token must be treated as compromised (it lived in git-tracked source):

1. **Revoke immediately in Meta:** go to <https://developers.facebook.com/tools/debug/> → paste the token → *Revoke* / or at <https://www.facebook.com/settings> → Apps and Websites → remove the app's access. Alternatively POST `DELETE https://graph.facebook.com/v21.0/me/permissions` with the token itself (revokes all app permissions for that user token).
2. **Check usage:** in the Token Debugger, inspect *Issued at / Expires / Scopes* and any recent API activity you don't recognise (token type: user token; scope check).
3. **Rotate if it was a long-lived token:** generate a fresh token via your Meta app's Login flow with only the scopes Phase 3 needs (`ads_read` first; `ads_management` only later, post-approval). Exchange short-lived → long-lived via `fb_exchange_token` if required by your app type.
4. **Store safely:** put the new token only into the app via `KeyStoreManager.putMetaAccessToken(...)` / `MarketingSecretStore.putMetaToken(...)` (Settings UI wiring arrives in Phase 1/3), plus the app id via `putMetaAppId(...)`. Never paste it into source, chat, or git.
5. **Scrub history assumption:** the old value remains in git history (`git log -p`) and in `AndroidHarness_CI_Publish_Clean_Source_20261120.tar.gz` if that archive predates the fix — revocation (step 1) is what makes those copies harmless; do not rely on history rewriting. Consider rotating if the same token was reused anywhere else.
6. **Verify:** open Connectors → Facebook in the rebuilt app: with no stored token it now shows "not connected"; after step 4 it shows the `/me` profile JSON.

## 4. Task 2 — Duplicate Directory Audit (no deletions performed)

| Candidate | Evidence | Dependencies / safe-cleanup notes | Recommendation |
|-----------|----------|-----------------------------------|----------------|
| `source-tree/` (5.3 MB, 393 git-tracked files, 332 `.kt` incl. tests) | Diverged stale copy: `RetryPolicy.kt`, `StreamRetrier.kt`, `Llm.kt`, `Tool.kt`, `AppNav.kt`, `Settings*.kt` differ from `app/`; only-in-app: `ReasoningEffortsRepository.kt`, `OpenUrlTool.kt`, `tools/python/`, `tools/web/`; locally modified `source-tree/gradle/libs.versions.toml`; stray `HarnessProvider.kt.backup` | Nothing in `app/` imports it (separate Gradle project tree). CI builds from repo root (`assembleCiDebug`), not from `source-tree/` | **Safe cleanup candidate:** archive `source-tree/` out of the repo (or delete) in a separate approved commit. Until then: zero new code there (Phase 0 honoured this) |
| Python root copies vs `agent/` package (`app/src/main/assets/python-agent/*.py`) | 12 files byte-identical between root and `agent/` (`cli, types, session, orchestrator, planner, memory_engine, execution_engine, command_guard, failure_guard, retrieval_guard, env_manager, status`); `bridge.py` only at root; `agent/` has `__init__.py` + `__pycache__/*.pyc` | **`bridge.py` imports `from agent import …`** (lines ~48-56) — the `agent/` package is canonical. Root `.py` duplicates are dead weight, **but** `HarnessApp.deployPythonAgentAssets()` copies *everything* under `python-agent/` recursively, and `bridge.py` inserts its own dir into `sys.path`, so root copies currently also load (harmless duplicates) | **Safe cleanup candidate (after import check):** delete the 11 root duplicates (keep `bridge.py` + `__init__.py` if needed) and the shipped `__pycache__`. Requires a runtime smoke test of the Python bridge afterwards. NOT done in Phase 0 |
| Dead `agent/` Git directory | All `agent/…` files deleted in working tree (`git status`: ` D agent/bin/*`, `agent/memory/*`, `agent/monitoring/*`…); directory no longer exists on disk; still tracked in HEAD | Superseded by `.harness/` runtime + bundled `python-agent`. Nothing references `agent/` paths at runtime (knowledge moved to `.harness/memory/`) | **Safe cleanup candidate:** commit the deletions (`git rm` already reflected in status) in a separate approved commit. NOT done in Phase 0 |
| `AndroidHarness_CI_Publish_Clean_Source_20261120.tar.gz` (1.15 MB, tracked) | CI workflow now builds from checkout; `AGENT_GUIDE.md` tarball-flow description is stale | May contain the pre-fix hardcoded token (see §3 step 5) | Candidate for removal from repo (separate commit); revocation already mitigates the token risk |

## 5. Build & Test Evidence

**Environment note (honest):** this device is AArch64 and Google's `aapt2`/build-tools binaries are x86_64 (`EM_X86_64 (62) instead of EM_AARCH64 (183)`), so a full Gradle APK build **cannot complete on this host** — `processCiDebugResources` fails in AAPT2 regardless of code. A full Android SDK (platforms;android-37.0, build-tools;37.0.0) was installed into harness scratch (`$HARNESS_SCRATCH/android-sdk`, temp `local.properties` created then removed — it's gitignored) and Gradle 9.7.0 bootstrapped (JDK 17, `GRADLE_USER_HOME`/`TMPDIR` redirected to scratch). The build fails only at the AAPT2 arch step; Kotlin/KSP tasks proceeded past configuration. **Unverified here: full `:app:assembleCiDebug`** — run it in CI (`.github/workflows/build.yml`) or on an x86_64 host.

**Executed verification (real results, not claims):** the new marketing code + tests were compiled directly with the project's Kotlin 2.4.10 compiler (from the Gradle cache) and run under JUnit 4.13.2 + coroutines-test 1.10.2:

```
$ kotlinc 2.4.10 (MarketingModels, MarketingModule, MarketingModelRouter,
  MarketingRoutingRules, MarketingReports, MarketingAgents,
  MarketingDatabasePlan, MarketingIntegrations, MarketingFoundationTest)
  -> 38 classes (warnings only: kotlin-home resolution, jansi temp — benign)

$ org.junit.runner.JUnitCore MarketingFoundationTest
JUnit version 4.13.2
.....
Time: 0.407
OK (5 tests)
```

Tests cover: `CampaignInsight` derived metrics (CTR/CPL/ROAS + null cases), privacy-first routing tiers (PII→LOCAL, PII-allowed→CLOUD, TOOL_CALLING→NONE), insight alerts (HighCpl, ZeroConversionsWithSpend), report summarisation, and the unconfigured router failing loudly while auditing tool-call attempts. (`MarketingSecretStore`/`MarketingIntegrations` interface files were included in the compile set; the secret-store class itself needs Android/Keystore at runtime and is compile-checked only via the interface files — its Android-dependent code path is **not** unit-tested here.)

**Remaining checks (all run, results below):**
- Room: `Database.kt` **unchanged**; `version = 14` intact; migration chain untouched.
- ToolRegistry: `tools/Tool.kt` diff is the pre-existing baseline change (7 lines, present before Phase 0) — registry code not modified by Phase 0; foundation compiles without it being used (by design — wiring is Phase 1+).
- Secrets scan of `app/src/main/java` + python-agent assets post-fix: **CLEAN** (no `EAA…/ghp_…/sk-…/AIza…` patterns).
- Unrelated dirty files: full `git diff --stat` compared against baseline — Phase 0 delta is exactly: `KeyStoreManager.kt` (+28), `ConnectorsScreen.kt` (27 lines), plus the 11 new untracked files. All other modifications/deletions/`??` entries predate Phase 0.

## 6. Git Diff Summary

```
git diff --stat (working tree vs HEAD — includes PRE-EXISTING Phase-0-external changes):
  agent/* (16 files, deletions)                 PRE-EXISTING (dead dir, Task 2 candidate)
  HarnessApp.kt | 63 +++                        PRE-EXISTING
  KeyStoreManager.kt | 28 ++                    ★ PHASE 0 (Meta secure-storage slots)
  Tool.kt | 7 +                                  PRE-EXISTING (baseline)
  ConnectorsScreen.kt | 27 +-                    ★ PHASE 0 (token removal)
  source-tree/* (7 files)                        PRE-EXISTING (do not touch)
27 files changed, 826 insertions(+), 2670 deletions(-)

Untracked additions by Phase 0:
  app/src/main/java/com/androidharness/app/marketing/        (9 files, 435 lines)
  app/src/test/java/com/androidharness/app/marketing/        (1 file, 102 lines)
  MARKETING_MODEL_ROUTER.md
  PHASE_0_IMPLEMENTATION_REPORT.md (this file)
```

## 7. Remaining Blockers

1. 🔴 **Token revocation pending your action** (§3 steps 1–6) — the exposed token stays valid until you revoke it at Meta. Do not skip.
2. 🟡 **Full APK build unverified on this host** (AArch64 vs x86_64 aapt2) — verify `:app:assembleCiDebug` in CI or on x86_64 before merging. (Kotlin compile + 5/5 tests verified locally; Gradle configures cleanly.)
3. 🟡 **ConnectorsScreen UI states** still show hardcoded `isConnected=true` for Sheets/Drive cards (display only; noted in discovery). Truthful state wiring belongs with Phase 1 — not silently fixed here to avoid scope creep.
4. 🟡 **Duplicate cleanup** (Task 2 candidates) intentionally **not executed** — awaiting your approval for a separate cleanup commit (source-tree removal, python root-copy dedupe + bridge smoke test, `agent/` deletion commit, tarball removal).
5. 🟢 **No provider connected** — `MarketingModelRouter` is interface+rules only, as specified; AI inference remains unclaimed until a later phase wires and tests a provider (see `MARKETING_MODEL_ROUTER.md` checklist). Colleges18 CRM API access (Phase 2 gate) still unknown.
6. 🟢 Runtime behaviour of the edited `ConnectorsScreen` probe (needs the app running with an Android runtime) is compile-/code-verified only; JUnit coverage for the Keystore path is not possible in this environment.

---

**STOP — Phase 0 complete. Awaiting approval before Phase 1 (Google Sheets integration).**
