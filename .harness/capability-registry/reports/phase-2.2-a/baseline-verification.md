# Phase 2.2-A — Baseline Verification Report (Corrected)

**Generated:** 2026-09-03 (corrected 2026-12-23 after full re-verification)
**Package:** com.androidharness.app.ci.debug
**Mode:** Read-only inspection — no source files modified

This file supersedes the earlier baseline-verification.md in the same directory.
The earlier version contained several values that were not reproducible from the
reconciled registry and omitted four material findings. Those are corrected below
and listed explicitly in section 8.

---

## 1. File Inventory (verified sizes)

| File | Absolute path | Size | Status |
|------|---------------|------|--------|
| `bridge.py` | `/data/data/com.androidharness.app.ci.debug/files/agent/bridge.py` | 12,736 B | Present; 350 lines; AST-parse OK |
| `orchestrator.py` | `/data/data/com.androidharness.app.ci.debug/files/agent/orchestrator.py` | 13,330 B | Present; 360 lines |
| `planner.py` | `/data/data/com.androidharness.app.ci.debug/files/agent/planner.py` | 8,384 B | Present; 217 lines |
| `execution_engine.py` | `/data/data/com.androidharness.app.ci.debug/files/agent/execution_engine.py` | 8,160 B | Present; 218 lines |
| `command_guard.py` | `/data/data/com.androidharness.app.ci.debug/files/agent/command_guard.py` | 9,895 B | Present |
| `failure_guard.py` | `/data/data/com.androidharness.app.ci.debug/files/agent/failure_guard.py` | 18,102 B | Present |
| `memory_engine.py` | `/data/data/com.androidharness.app.ci.debug/files/agent/memory_engine.py` | 10,480 B | Present |
| `types.py` | `/data/data/com.androidharness.app.ci.debug/files/agent/types.py` | 10,402 B | Present |
| `registry_engine.py` | `.../workspace/.harness/capability-registry/registry_engine.py` | 20,398 B | Present; 564 lines |
| `registry_lookup.py` | `.../capability-registry/registry_lookup.py` | 10,538 B | Present; 315 lines |
| `permission_validator.py` | `.../capability-registry/permission_validator.py` | 18,989 B | Present; 554 lines |
| `execution_tracker.py` | `.../capability-registry/execution_tracker.py` | 10,864 B | Present; 325 lines |
| `nlu_intent_router.py` | `.../capability-registry/nlu_intent_router.py` | 14,281 B | Present; 417 lines |
| `reconciled-registry.json` | `.../capability-registry/reconciled-registry.json` | 71,980 B | Present; 2,318 lines; 55 capabilities |
| `reconciled-registry-metrics.json` | `.../capability-registry/reconciled-registry-metrics.json` | 743 B | Present; 35 lines |
| `capability-registry.json` | `.../capability-registry/capability-registry.json` | 5,651 B | Present; **25** capabilities (stale) |
| `registry-metrics.json` | `.../capability-registry/registry-metrics.json` | 4,074 B | Present; **69**-capability v1.0 metrics (stale) |
| `live-execution-map.json` | `.../capability-registry/live-execution-map.json` | 1,898 B | Present; 10 `capability_endpoints` keys |

### Backup integrity

| Backup | Size | SHA-256 | Live counterpart | Live SHA-256 | Match |
|--------|-----|---------|------------------|--------------|-------|
| `backups/bridge.py.bak` | 12,736 B | `c257ffe84f376dfe7d5c63a07b60a6da619d5c87d6b555ef73b0d68bbfe0a663` | `files/agent/bridge.py` | `c257ffe84f376dfe7d5c63a07b60a6da619d5c87d6b555ef73b0d68bbfe0a663` | ✅ Yes |
| `backups/orchestrator.py.bak` | 13,330 B | `cbf0eb441cbb8de9c45034b5e6a01af92a570e9cd61833bec2f3400cc5d43bcc` | `files/agent/orchestrator.py` | `cbf0eb441cbb8de9c45034b5e6a01af92a570e9cd61833bec2f3400cc5d43bcc` | ✅ Yes |

The earlier report recorded orchestrator.py.bak as "(not computed — file preserved)".
The SHA-256 is now computed and the two files are byte-identical, which is the
strongest available evidence that bridge.py and orchestrator.py were not modified
by any prior phase.

---

## 2. Syntax and AST Verification

| File | Check | Result |
|------|-------|--------|
| `bridge.py` | `ast.parse` | ✅ PASS |
| `bridge.py` | `OP_HANDLERS` entry count (AST) | ✅ **10** |
| `bridge.py` | `OP_HANDLERS` keys | `status, session_init, plan, retrieve, guard, approve, execute, failure, memory_save, shutdown` |
| `bridge.py` | imports mentioning registry/capability | ✅ **none** |
| `registry_engine.py` | import (sys.path insert) | ✅ PASS |
| `registry_lookup.py` | import | ✅ PASS |
| `permission_validator.py` | import | ✅ PASS |
| `execution_tracker.py` | import | ✅ PASS |
| `nlu_intent_router.py` | import | ✅ PASS |
| `permission_validator.PermissionValidator._validate_manifest` (engine) | direct call with bad status | ✅ correctly returns `ok=False`, `status=FAIL`, error `record[0]: invalid execution_status 'EXECUTING' (must be one of [...])` |

`bridge.py` imports exactly: `agent`, `agent.command_guard`, `agent.env_manager`,
`agent.execution_engine`, `agent.failure_guard`, `agent.memory_engine`,
`agent.orchestrator`, `agent.planner`, `agent.retrieval_guard`, `agent.session`,
`agent.status`, plus stdlib `json/os/signal/sys/time/traceback/typing`.
There is no registry import and no registry string anywhere in the file.

---

## 3. Registry Baseline (reconciled-registry.json, recomputed)

| Metric | Value |
|--------|-------|
| Total capabilities | **55** |
| Unique IDs | **55** (no duplicates) |
| Categories | HARNESS_TOOL 10, PYTHON_AGENT 12, SKILL 23, MODEL_PROVIDER 1, SHELL_EXECUTOR 9 |
| Execution status | EXECUTABLE 51, PARTIAL 2, BLOCKED 2 |
| Verification status | VERIFIED 50, PARTIAL 2, UNVERIFIED 3 |
| Registration status | REGISTERED 53, PARTIAL 2 |
| Capabilities with dependencies | 50 of 55 (5 have empty dependency lists) |
| Distinct dependency tokens | 51 |
| Dependencies that are registry capability IDs | 0 of 51 |
| Dependencies that are environment/runtime tokens | 0 of 51 |
| Missing dependencies per `RegistryEngine.get_metrics()` | **0** |
| `total_missing_dependencies` recorded in `reconciled-registry-metrics.json` | **1** (inconsistent — see §8) |
| Duplicate registrations | 0 |
| Records with `last_verified_at = "2026-09-03"` | 45 |
| Records with `last_verified_at = null` | 10 (all 9 SHELL_EXECUTOR pathway records + MODEL_PROVIDER_ADAPTION) |
| `discovery_source` distribution | skill-inventory 23, agent-inventory 12, tool-inventory 10, execution-pathway-map 9, model-provider-inventory 1 |

### Non-manifest keys present in the reconciled records

`last_verified_at`, `discovery_source`, `record_hash`, and four category-specific
extras: `pathway_specific`, `provider_specific`, `skill_specific`. These are
preserved by `CapabilityRecord.extra` and are re-emitted on `to_dict()`.

### The five non-EXECUTABLE / non-VERIFIED / non-REGISTERED records

| Capability ID | Execution | Verification | Registration | Dependencies |
|---------------|-----------|--------------|--------------|--------------|
| `HARNESS_TOOL_ANDROID_AUTOMATION` | PARTIAL | PARTIAL | REGISTERED | `am_binary`, `pm_binary` |
| `SKILL_ANDROID-CRASH` | PARTIAL | PARTIAL | REGISTERED | `logcat_access` |
| `MODEL_PROVIDER_ADAPTION` | EXECUTABLE | UNVERIFIED | REGISTERED | `ADAPTION_API_KEY` |
| `SHELL_EXECUTOR_SYSTEM_ROOT` | BLOCKED | UNVERIFIED | PARTIAL | (none) |
| `SHELL_EXECUTOR_LINUX_ROOT` | BLOCKED | UNVERIFIED | PARTIAL | (none) |

Note: `MODEL_PROVIDER_ADAPTION` is EXECUTABLE but UNVERIFIED — the only record
that is executable without being verified.

---

## 4. BridgeState and OP_HANDLERS baseline

`bridge.py` defines `BridgeState` with these attributes (read from source):
`agent_root, env_manager, env, session, plan, retrieval, command_guard, execution,
failure, memory, orchestrator, _last_execution_result, shutdown_requested`.

- `OP_HANDLERS` has exactly **10** entries (see §2).
- No registry field exists on `BridgeState`.
- No registry import exists in `bridge.py`.
- The bridge loop resolves `op not in OP_HANDLERS` to a `FAIL` reply with
  `error = "unknown op: <op>"`.

Consequence: all nine registry operations are **unreachable through the live JSONL
bridge** in the current build. They exist only as Python callables.

---

## 5. Backup and reproducibility checks performed

| Check | Result |
|-------|--------|
| `bridge.py` vs `backups/bridge.py.bak` | byte-identical (SHA-256 match) |
| `orchestrator.py` vs `backups/orchestrator.py.bak` | byte-identical (SHA-256 match) |
| `reconciled-registry.json` loads with 0 validation errors, 0 duplicates | ✅ |
| `RegistryEngine.refresh()` twice | ✅ 55 capabilities both times (idempotent) |
| `RegistryEngine` with a temp directory containing 1 capability | ❌ still loads 55 — `registry_dir` is **ignored**; `reconciled_path` is the hardcoded module constant (see §8) |
| `RegistryEngine` with corrupt JSON | ✅ `ok=False`, `status=FAIL`, `error="Failed to read registry: Expecting property name enclosed in double quotes: line 1 column 2 (char 1)"` |
| `RegistryEngine` with missing file | ✅ `ok=False`, `status=FAIL`, `error="Reconciled registry not found: <path>"` |
| `RegistryEngine._validate_manifest` on a record missing `name` | ✅ returns a problem list (40 entries when run through `load()`, because one bad record is re-validated per index) |
| Duplicate ID injected into a fixture | ✅ second copy skipped: `duplicates_skipped: ['HARNESS_TOOL_SHELL_EXECUTION']`, `valid_records: 55`, `duplicate_count: 1` |
| Empty `capabilities` list | ✅ loads 0 capabilities, `ok=True` (no validation error) |
| `RegistryLookup.refresh_capability_status()` | ✅ `refreshed: true`, 55 IDs |
| `ExecutionTracker` secret redaction | ✅ input `echo SECRET=sk-live-1234567890abcdef` stored as `echo SECRET=[redacted]` |
| `ExecutionTracker` append-only phases | ✅ `started` → `failed` → `completed` all retained for one execution ID |
| `ExecutionTracker.clear_history()` | ✅ deletes the file; subsequent `get_execution_history` returns `ok=True, count=0`; `get_execution_by_id` returns `ok=False, "Execution history file not found"` |
| `NLUIntentRouter.detect_intent_category("banana")` | ✅ `ok=True`, `status=WARN`, `category=None`, `confidence=0.0`, `reason="No category keywords detected"` |
| `NLUIntentRouter.route_request("")` / `"   "` | ✅ `ok=False`, `status=FAIL`, `error="Empty user request"` |

---

## 6. Phase 2.1 module import verification

All five modules import successfully when the registry directory is on `sys.path`:

- `registry_engine.py` → `RegistryEngine`, `CapabilityRecord` (18 fields),
  `RegistryMetrics` (14 fields), `REQUIRED_FIELDS` (14), and the three status sets.
- `registry_lookup.py` → `RegistryLookup` with 9 public methods:
  `list_capabilities`, `get_capability`, `search_capabilities`,
  `resolve_capability`, `check_capability_dependencies`,
  `check_capability_permissions`, `get_execution_status`,
  `refresh_capability_status`, `get_metrics`.
- `permission_validator.py` → `PermissionValidator` with
  `validate_execution_request`, `validate_capability_for_skill`, and private
  `_check_dependencies`, `_check_permissions`, `_check_runtime_environment`,
  `_validate_input_schema`, `_check_destructive_operations`.
- `execution_tracker.py` → `ExecutionTracker` with `start_execution`,
  `complete_execution`, `fail_execution`, `get_execution_history`,
  `get_execution_by_id`, `_append_record`, `clear_history`.
- `nlu_intent_router.py` → `IntentMatch`, `NLUIntentRouter` with
  `route_request`, `detect_intent_category`, and private
  `_evaluate_capability_match`, `_detect_request_category`, `_get_suggestions`.

---

## 7. No source files modified

This inspection phase made zero changes to any source file. The bridge and
orchestrator files are byte-identical to their Phase 2 backups (SHA-256 match).
No registry data file was written or modified during verification; all fixture
tests used `tempfile.mkdtemp()` directories.

---

## 8. Corrections to the earlier baseline-verification.md

| # | Earlier claim | Corrected finding |
|---|---------------|-------------------|
| 1 | "Missing dependencies: 1 (java_runtime, gradle_binary, su_binary, DUMP permission)" | The reconciled registry contains **0** environment-dependency tokens. The "1" comes from `reconciled-registry-metrics.json`, while `RegistryEngine.get_metrics()` computes **0**. The four names listed are actually 4 tokens plus a DUMP permission string, and they belong to the older 69-capability v1.0 metrics (`registry-metrics.json`), not the reconciled set. |
| 2 | `orchestrator.py.bak` SHA "(not computed — file preserved)" | SHA-256 is `cbf0eb441cbb8de9c45034b5e6a01af92a570e9cd61833bec2f3400cc5d43bcc` and equals the live `orchestrator.py`. |
| 3 | Registry modules described only as "importable" | In addition, `RegistryEngine` **ignores its `registry_dir` argument** and always reads the hardcoded `RECONCILED_REGISTRY` path. Passing a different directory silently loads the real registry. This is a material limitation for any future 2.2-B redesign. |
| 4 | Not covered | `permission_validator._check_dependencies` treats **every** dependency string that is not a registry capability ID as missing — including genuine runtime tokens such as `linker64_wrapper`, `python3.14`, `am_binary`, `pm_binary`, `gradle_execution_bridge`. Consequently `validate_execution_request` returns `allowed=False` for **all 55** real capabilities, including the 51 EXECUTABLE ones. Verified: `HARNESS_TOOL_SHELL_EXECUTION` → blocked by `linker64_wrapper, python3.14`; `SKILL_ANDROID-BUILD` → blocked by `gradle_execution_bridge, pm_binary`. |
| 5 | Not covered | `root_authorized` has **no effect** on the decision for ROOT-environment capabilities when dependencies resolve: a fixture `SHELL_EXECUTOR_SYSTEM_ROOT` with `execution_environment=ROOT`, `REGISTERED`, `EXECUTABLE`, `dependencies=[]` returns `allowed=True` with `root_authorized=False`. `user_authorized=False` is enforced (`blocked: ["User authorization required but not granted"]`). |
| 6 | Not covered | `ExecutionTracker.EXECUTION_HISTORY_PATH` is the **relative** path `.harness/capability-registry/execution-history.jsonl`, resolved against the process CWD — not against the registry directory. The default constructor therefore does not necessarily write next to the registry data. |
| 7 | Not covered | `capability-registry.json` holds **25** capabilities at version 1.0 and `registry-metrics.json` reports **69** at version 1.0. Both are superseded by `reconciled-registry.json` (55, v1.1-reconciled). `reconciled-registry-metrics.json` still carries the stale `total_missing_dependencies: 1`. |
| 8 | Not covered | The nine-operation contract is inconsistent: `live-execution-map.json` lists 9 endpoints including `invoke_capability` and omitting `get_metrics`; `registry_lookup.py` implements 9 methods including `get_metrics` and omitting `invoke_capability`. See the nine-operations report. |
| 9 | Not covered | `live-execution-map.json` advertises `supported_categories` containing FILE_OPERATION, PROJECT_OPERATION and MARKETING_INTEGRATION, none of which exists in the reconciled registry (only HARNESS_TOOL, PYTHON_AGENT, SKILL, MODEL_PROVIDER, SHELL_EXECUTOR). |
| 10 | Not covered | `NLUIntentRouter.route_request` contains a `no_match_reason`/`suggestions` branch, but it is effectively unreachable on the current registry: every EXECUTABLE+VERIFIED capability with resolvable dependencies scores ≥ 0.30 before keyword overlap, and 51 of 55 are EXECUTABLE. Requests such as `"zzzqqq"` still return `best_match = SKILL_DESIGN-TOKENS` at confidence 0.30 with `total_matches = 32` and no `no_match_reason`. |

---

## 9. Success condition for this inspection phase

✅ Baseline re-verified against actual source and data.
✅ Four previously unstated limitations and ten inaccuracies documented.
✅ No source file modified; backups byte-identical.
✅ All registry data writes confined to throwaway temporary directories.
