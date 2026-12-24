# Phase 4.1 Testability Improvements — Deferred Report

## Status: DEFERRED — NOT IMPLEMENTED

Date: 2026-12-24

## Current Limitation

The `MarketingDashboardScreen.kt` (953 lines) uses Jetpack Compose with
`TabRow`, `LazyColumn`, `SectionCard`, `Button`, `OutlinedButton`, and
`OutlinedTextField` composables but contains **no stable `Modifier.testTag()`**
or `semantics { testTagsAsResourceId = true }` identifiers on any element.

The only available selectors for UI automation are:
- Visible text content (e.g., "Campaigns", "Leads", "Run agents")
- Content descriptions (e.g., "Open navigation", "More options")
- Numeric bounds from `uiautomator dump` (fragile, coordinate-based)

## Why Coordinate-Based Automation Is Unreliable

1. **Scrollable content:** `LazyColumn` and `horizontalScroll` mean controls
   can be off-screen; their bounds change on every scroll.
2. **Compose recomposition:** Tab switches and state updates cause layout
   changes that invalidate previously captured coordinates.
3. **Device variation:** Bounds depend on screen size, density and orientation.
4. **No semantic anchors:** Without `testTag`, there is no stable selector
   for `uiautomator` or Appium/Maestro to target.

## Proposed Targeted testTags (Future Implementation)

### Navigation Tabs
- `marketing.tab.overview`
- `marketing.tab.campaigns`
- `marketing.tab.leads`
- `marketing.tab.seo`
- `marketing.tab.creative`
- `marketing.tab.reports`
- `marketing.tab.agents`
- `marketing.tab.approvals`
- `marketing.tab.integrations`
- `marketing.tab.settings`

### Lead Intelligence
- `marketing.leads.analyze` — analyze button
- `marketing.leads.result` — result section
- `marketing.leads.classification.hot` — HOT classification indicator
- `marketing.leads.classification.warm` — WARM classification indicator
- `marketing.leads.classification.cold` — COLD classification indicator
- `marketing.leads.classification.unqualified` — UNQUALIFIED indicator

### Campaign Automation
- `marketing.automation.execute` — execute workflow button
- `marketing.automation.status` — execution status text
- `marketing.automation.approval` — approval status indicator
- `marketing.automation.syncqueue` — SyncQueue persistence indicator

### Reports
- `marketing.reports.performance.generate`
- `marketing.reports.leads.generate`
- `marketing.reports.summary.generate`
- `marketing.reports.saved` — saved reports list
- `marketing.reports.view` — open report button

### Persistence Indicators
- `marketing.persist.room.rowid` — displayed Room row ID
- `marketing.persist.workspace.path` — displayed workspace path

## Proposed ViewModel/Unit Tests (Independent of UI)

1. `LeadIntelligenceEngineTest` — test scoring logic with mock leads:
   - HOT classification (score ≥ threshold)
   - WARM classification
   - COLD classification
   - UNQUALIFIED classification
   - Recommendation persistence via `repo.addReport()`

2. `CampaignAutomationEngineTest` — test workflow execution:
   - `executeWorkflow()` returns execution record
   - `listExecutions()` returns persisted records
   - Approval record created with correct status
   - SyncQueue item persisted

3. `ReportingEngineTest` — test report generation:
   - `campaignReport()` returns `GeneratedReport` with correct fields
   - `leadReport()` generates Markdown with lead data
   - `performanceReport()` includes metrics
   - `summaryReport()` includes executive summary
   - `repo.addReport()` called with correct `body` parameter

4. `MarketingDashboardViewModelTest` — test ViewModel state:
   - `generateWorkspaceReport()` updates `_state.value.intelligence`
   - `executeWorkflow()` updates `automationExecutions`
   - `snapshot()` handles null/empty flows

## Required Future CI Build and Instrumentation Validation

1. Add `Modifier.testTag("...")` to all Compose elements listed above.
2. Add `semantics { testTagsAsResourceId = true }` on the `TabRow` and `LazyColumn`.
3. Add instrumentation tests under `app/src/androidTest/.../marketing/ui/`:
   - `MarketingIntelligenceTabsTest` — verify all 10 tab labels are reachable
   - `MarketingIntelligenceNavigationTest` — verify navigation between tabs
   - `LeadIntelligenceScoringTest` — trigger scoring, verify classifications
   - `CampaignAutomationSafeWorkflowTest` — execute safe workflow, verify approval
   - `ReportingEngineTest` — generate reports, verify workspace files
4. Build CI APK and test APK via GitHub Actions.
5. Run instrumentation tests on a working emulator or physical device with ADB.
6. Capture test results, screenshots and log artifacts.

## Current Status

- **DEFERRED — NOT IMPLEMENTED**
- No testTags added to application source
- No instrumentation tests executed
- No additional APK built

## Phase 4 Status

- Implementation: COMPLETE
- Functional Verification: PARTIAL
- Instrumentation Tests: NOT EXECUTED / BLOCKED
- Phase 5: NOT STARTED

## Phase 5

NOT STARTED. Phase 4 functional acceptance criteria are partially satisfied.
