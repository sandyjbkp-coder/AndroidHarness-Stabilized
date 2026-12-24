# Phase 2.2-A — Risks, Dependencies and Pre-Change Assessment

**Generated:** 2026-09-03 (corrected 2026-12-23)
**Package:** com.androidharness.app.ci.debug
**Status:** Assessment only — no source modified

---

## 1. Verified risks

| ID | Risk | Evidence | Severity | Mitigation |
|----|------|----------|----------|-----------|
| R1 | `registry_dir` is ignored; every `RegistryEngine` reads the hardcoded `RECONCILED_REGISTRY` | `RegistryEngine(tmp)` with a 1-capability fixture still returns 55; `engine.reconciled_path` is the absolute constant | High | Set `reconciled_path` from `registry_dir` in `__init__` |
| R2 | Every dependency is treated as unresolved, so `allowed=False` for all 55 capabilities | `PermissionValidator.validate_execution_request` blocks on `linker64_wrapper, python3.14` etc.; `check_capability_dependencies` returns `all_resolved=false` | High | Two-tier resolver (capability IDs vs runtime tokens) |
| R3 | `get_metrics().total_missing_dependencies` is always 0 by construction (hardcoded env set), contradicting the JSON's 1 | Source lines 534–541; measured 0 | Medium | Derive the count from the same resolver |
| R4 | Fail-open permission check: any unlisted permission string is granted | `ENV_PERMISSION_STATUS.get(perm, True)`; `"DUMP permission_for_logcat"` reported granted | High | Explicit allow/deny table; default deny |
| R5 | `root_authorized` does not block ROOT-environment capabilities when dependencies resolve | Fixture ROOT cap with `dependencies=[]` returned `allowed=True` with `root_authorized=False` | High | Add blocking issue when environment is ROOT and root is not authorized |
| R6 | `last_verified_at` is null for 10 records and always `2026-09-03` for the other 45 — no fresh verification evidence | Reconciled registry inspection | Medium | Stamp verification at execution time; report nulls explicitly |
| R7 | `reconciled-registry-metrics.json` disagrees with computed metrics (missing deps 1 vs 0) | Direct comparison | Medium | Regenerate the metrics file from `get_metrics()` |
| R8 | `capability-registry.json` (25 caps, v1.0) and `registry-metrics.json` (69 caps, v1.0) are stale and contradict the 55-cap reconciled set | File inspection | Medium | Mark deprecated or delete after 2.2-B sign-off |
| R9 | `live-execution-map.json` advertises 8 categories including FILE_OPERATION, PROJECT_OPERATION, MARKETING_INTEGRATION that do not exist | Category counts in reconciled registry | Medium | Regenerate from the engine |
| R10 | `live-execution-map.json` lists `invoke_capability` but omits `get_metrics`; the code does the reverse | Cross-check of the 9 operations | Low | Regenerate from `RegistryLookup` |
| R11 | NLU cannot produce a no-match result on this registry; vague requests route to an arbitrary capability | `"zzzqqq"` → `SKILL_DESIGN-TOKENS` @0.30, 32 matches | Medium | Raise floor / require a positive signal |
| R12 | `execution_tracker.EXECUTION_HISTORY_PATH` is relative, so the audit trail location depends on CWD | Constant is `.harness/capability-registry/execution-history.jsonl` | Medium | Resolve relative to `REGISTRY_DIR` |
| R13 | `SKILL_ANDROID-CRASH` requires `"DUMP permission_for_logcat"` but `DUMP` is not granted in `untrusted_app_34`; the capability is PARTIAL and its dependency `logcat_access` is unresolved | Reconciled record + permission table | Medium | Keep PARTIAL; do not grant; report as a hard dependency on a privileged capability |
| R14 | 10 registry records have `last_verified_at=null` and include all 9 SHELL_EXECUTOR pathways + the model provider | Reconciled registry | Low | Backfill from source inventories with an explicit "source-verified, not execution-verified" note |
| R15 | `reconciled-registry.json` contains category-specific extras (`pathway_specific`, `provider_specific`, `skill_specific`) that `CapabilityRecord.to_dict()` only preserves via `extra`, and `extra` is not emitted unless non-empty | `CapabilityRecord.to_dict` | Low | Flatten or document the extras contract |
| R16 | The bridge has no registry op, so a registry error cannot be surfaced to Kotlin | `OP_HANDLERS` = 10; no registry imports | High | Add additive ops (§ design report) |
| R17 | `ExecutionTracker.clear_history` deletes the audit log with no confirmation parameter despite the docstring claiming one | Source: `clear_history(self)` | Low | Require a confirm flag or keep delete-only in 2.2-B |
| R18 | `PermissionValidator.validate_capability_for_skill` builds IDs by uppercasing tool/agent names (`HARNESS_TOOL_{tool}` / `PYTHON_AGENT_{agent}`), which will not match IDs containing hyphens or suffixes (e.g. `SHELL_EXECUTION`) | Source + measured: passing `"shell"` fails, passing `"SHELL_EXECUTION"` succeeds | Medium | Accept exact IDs or map through a lookup table |

---

## 2. Dependencies (external and internal)

### Internal code dependencies

| Module | Imports | Used by |
|--------|---------|--------|
| `registry_engine.py` | `agent.types` (`ModuleResult`, `Status`, `secret_redact`), stdlib json/os/time/uuid/dataclasses | `registry_lookup`, `permission_validator`, `nlu_intent_router`, `execution_tracker` (via engine) |
| `registry_lookup.py` | `registry_engine` | bridge (proposed), UI (proposed) |
| `permission_validator.py` | `registry_engine` | bridge (proposed) |
| `execution_tracker.py` | `agent.types` (absolute path insert) | bridge (proposed) |
| `nlu_intent_router.py` | `registry_engine`, `agent.types` (via engine) | bridge (proposed) |
| `agent.types` | stdlib re/time/uuid/dataclasses | all agent modules |

### Runtime / environment dependencies

| Dependency | Status | Impact |
|------------|--------|--------|
| Python 3.14 at `/data/user/0/com.androidharness.app.ci.debug/files/linux/bin/python3.14` | Present but **not executable directly** — the wrapper needs `/system/bin/linker64`; direct exec returns EACCES. The harness's `python3` can import the modules but is a different interpreter | Any 2.2-B test must use the linker64 wrapper or the harness interpreter consistently |
| `/data/data/com.androidharness.app.ci.debug/files/agent` | Present; contains the agent package | Required for `agent.types` imports |
| `.harness/capability-registry/reconciled-registry.json` | Present, 55 valid records | Registry load |
| `dependency-map.json` | Present, 25 capability dependencies, 3 missing env deps, 1 not-granted permission (v1.0) | Proposed runtime dependency resolver input |
| `execution-pathway-map.json` | Present, 8 pathways, 7 available, 1 blocked | Proposed pathway resolution |
| Java runtime / Gradle / su | **Missing** | `SKILL_ANDROID-BUILD`, Android automation, root paths |
| `DUMP` Android permission | **Not granted** | `SKILL_ANDROID-CRASH` full logcat |
| Root | Not available | Root shell operations; `SHELL_EXECUTOR_*_ROOT` BLOCKED |
| Installed APK | Not modified; UI changes require rebuild | Any dashboard work is source-level only |

### Data dependencies

- `reconciled-registry.json` is the single load source (55 records).
- `reconciled-registry-metrics.json` is a derived snapshot and currently disagrees with `get_metrics()`.
- `execution-history.jsonl` does not exist in the registry directory; the tracker's default path is relative and would create it under the process CWD.
- `backups/phase-2-original/` holds the original inventory JSONs (6-capability `capability-registry.json`, 6 inventories) — not the live registry.

---

## 3. Change-risk matrix for Phase 2.2-B

| Change | Files | Risk | Mitigation |
|--------|-------|------|-----------|
| Add 3 bridge ops | `bridge.py` | Low (additive) | Keep 10 existing keys; unknown-op path unchanged |
| Respect `registry_dir` | `registry_engine.py` | Low–medium | Default arg unchanged; add a regression test with a temp dir |
| Two-tier dependency resolver | `registry_engine.py`, `permission_validator.py` | Medium | Shared resolver; re-run all 9 operations; diff metrics |
| Fail-closed permissions | `permission_validator.py` | Medium (may deny more) | Explicit table; report per-capability deltas |
| Enforce ROOT blocking | `permission_validator.py` | Low | Add blocking issue; verify fixture |
| NLU floor | `nlu_intent_router.py` | Low | Keep `no_match_reason` branch reachable; regression-test 7 requests |
| Tracker path fix | `execution_tracker.py` | Low | Resolve relative to `REGISTRY_DIR`; test default path |
| Fix `validate_capability_for_skill` ID mapping | `permission_validator.py` | Low | Accept exact IDs; keep legacy uppercasing as fallback |
| Regenerate metrics/live map | JSON files only | Low | Derive from engine; do not hand-edit |

---

## 4. Rollback and safety

- `bridge.py` and `orchestrator.py` are byte-identical to
  `backups/bridge.py.bak` / `backups/orchestrator.py.bak` (SHA-256 verified).
- All verification was read-only; fixture registries were built in `tempfile`
  directories and deleted.
- No APK, no database schema, no JSONL protocol change in 2.2-A.
- Recommended 2.2-B sequencing: (1) engine path + resolver, (2) permission
  fail-closed/root enforcement, (3) tracker path + skill ID mapping, (4) bridge
  additive ops, (5) metrics/map regeneration, (6) NLU floor, then re-run the
  full 9-operation matrix.

---

## 5. Unresolved blockers

1. No registry operation is reachable through the bridge or orchestrator.
2. `registry_dir` is ignored, so the registry cannot be pointed at an alternate
   store without a code change.
3. Dependency resolution has no runtime tier, blocking every capability.
4. Permission checking is fail-open for unknown permission strings.
5. Root authorization is not enforced for ROOT-environment capabilities.
6. Direct execution of the bundled `python3.14` binary returns EACCES without the
   linker64 wrapper, which complicates harness-level integration tests.
7. The installed APK cannot receive UI changes without a rebuild.
