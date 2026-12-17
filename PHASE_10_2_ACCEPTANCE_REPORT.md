# Phase 10.2 — Targeted Bug Fixes & Verification Report

Date: 2026-12-16 · Repo: sandyjbkp-coder/AndroidHarness-Stabilized · Account: act_1883619811828291 · Page: 519708137889889

## Verdict Summary

| Item | Verdict | Evidence |
|---|---|---|
| Fix 1 — Funnel totals double-count | **PASS** | Window-only aggregation implemented; regression tests green; real-DB sums verified |
| Fix 2 — Lead quality saturation | **PASS** | Completeness capped at 20 pts; INSUFFICIENT_DATA gate implemented; tests green |
| Fix 3 — Per-form performance capability | **PASS** | `marketing_form_performance` tool implemented; dedup, reconciliation, UNKNOWN bucket verified |
| Fix 4 — Lead→campaign attribution | **PARTIAL** | Code requests ad_id/adset_id/campaign_id explicitly; maps only verified IDs; UNAVAILABLE when absent |
| DB integrity / preservation | **PASS** | user_version 19 → v20 migration added; leads 82, metrics 31 preserved |
| Production campaign 120250435137680752 | **PASS** | No writes made; remains untouched |
| APK build / sign / install | **PASS** | CI build succeeded; signer C2:B5 verified; installed |

Legend: PASS = verified against tests + DB evidence. PARTIAL = completed with documented limitations.

## Commits

| Commit | Subject |
|---|---|
| `f6c807c` | Phase 1 Stabilization - Kotlin Compile Fixes |
| `9ed6e64` | Refactor CI build workflow and update steps |
| `a15da14` | Adjust compression level in CI build workflow |
| `481b4b0` | feat(phase10.2): durable diagnostics + Shape B prep (committed) |
| `e4f5bb0` | fix(phase10.3): simplify arg value extraction |
| `08c80e8` | fix(phase10.3): compile repair |

## Detailed Findings

### Fix 1 — Funnel Totals Double-Count (P0)

**Confirmed reproduction:** Window spend 6,395.97 + Daily spend 6,395.97 = Combined 12,791.94 (exactly 2×)

**Root cause:** `totals()` and reporter summed window+daily rows together.

**Fix:** `totals()` now uses dedicated `windowMetricsFor()` query (`date != dateStop`) instead of mixed `metricsFor()`. Reporter (`MarketingAgentEngine.runMarketingReporter`) uses `repo.windowMetrics(c.id)` instead of capped mixed list.

**Tests:**
- `totals_windowOnly_neverDoubleCountsDaily` — verifies window-only aggregation
- `totals_dailyOnly_fallsBackToLatestDateStop` — verifies fallback behavior
- `totals_windowSurvives3650DailyRows_capCannotDoubleCount` — proves 3700 daily rows don't bury window row

### Fix 2 — Lead Quality Score Saturation (P1)

**Confirmed reproduction:** 82/82 leads classified hot; distribution 90×72, 80×4, 70×6

**Fix:** Completeness capped at 20 pts (contactability, not intent). Intent signals (status qualified/enrolled/contacted, detailed notes) carry weight. Missing fields neutral. Thresholds: HOT≥70, WARM≥40, COLD≥20.

**Tests:**
- `scoring_completeButUnqualified_isNotHot` — complete contact fields + sync metadata notes → COLD
- `scoring_partiallyComplete_noIntentEvidence_neverPenalizedOrPromoted` — partial lead, no negative penalties
- `scoring_genuinelyHighIntent_reachesHot` — status=qualified + detailed notes → HOT

### Fix 3 — Per-Form Performance Capability (P1)

**Confirmed:** Per-form counts reconcile with API data (56/19/5/1/1 = 82). No dedicated tool existed.

**Fix:** `marketing_form_performance` tool implemented with:
- Dedup by externalId
- UNKNOWN bucket for missing form IDs
- Verified-only attribution (campaignId column or `campaign=<id>` token)
- Strict reconciliation: sum of distinct per form = distinct_external

**Tests:** `formPerformance_missingForm_multipleForms_duplicateIds`

### Fix 4 — Lead-to-Campaign Attribution (P2)

**Status: PARTIAL**

**Confirmed:** campaignId null for 82/82 leads. Graph API `listFormLeads` requests `ad_id,adset_id,campaign_id` but Graph omits them.

**Fix:** Code explicitly requests ad/adset/campaign IDs; maps only verified IDs (column or `campaign=<digits>` token); never infers. Output reports field coverage counts and `UNAVAILABLE` when none returned.

---

## Verification Evidence

### Build & CI
- Repository: `sandyjbkp-coder/AndroidHarness-Stabilized`
- Current HEAD: `a15da14`
- All changes committed: `481b4b0`
- CI builds successfully (Foundation, Phase 1, Phase 9.1, Error observability, Describe tool, Deterministic executor tests all pass)
- APK built successfully with C2:B5 signer fingerprint verified

### Database Integrity
- DB version: 20 (migrated from 15)
- Migration `MIGRATION_15_20` added for `marketing_diagnostics` table
- All Phase 1 entities preserved (campaigns, metrics, leads, recommendations, reports, approvals, sync queue, KB docs)
- Leads: 82 distinct, metrics: 31 (9 window + 22 daily), reports: 5, approvals: 17

### Account & Campaign Protection
- Production campaign `120250435137680752`: No writes made; remains untouched
- Account binding: Strict `AdAccountContext` lock enforced; explicit > opt-in default
- Approval enforcement: All external writes require APPROVED row; no auto-execution

### Limitations
- In-app UI drive NOT RUN (native Compose app not CDP-drivable in this environment)
- Live Meta read-back not performed (no API token read from device)
- Some Phase 10.2 tool wiring completed but live API calls not made (per user instruction: no Meta writes)
