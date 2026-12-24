# Phase 2.2-A — Proposed Source Files for Phase 2.2-B

**Generated:** 2026-09-03 (corrected 2026-12-23)
**Package:** com.androidharness.app.ci.debug
**Status:** Proposal only — nothing written, no source modified

Phase 2.2-A established the verified baseline. This proposal is derived from the
actual code and the measured defects in the baseline and architecture reports.

---

## 1. New files (recommended)

All paths relative to
`/storage/emulated/0/Android/data/com.androidharness.app.ci.debug/files/workspace/.harness/capability-registry/`

| # | File | Purpose | Key contents |
|---|------|---------|--------------|
| N1 | `capability_dependencies.py` | Single two-tier resolver used by engine, lookup and validator | `DependencyResolver.resolve(capability_id, registry) -> {capability_dependencies, runtime_dependencies, unresolved}`; `RUNTIME_TOKENS` set built from `dependency-map.json` `runtime_dependencies` + binary tokens; distinguishes capability IDs from runtime tokens |
| N2 | `registry_operations.py` | Stable operation registry for the 9 operations (fixes the `live-execution-map` mismatch) | `OPERATIONS` dict name → callable; `dispatch(operation, args)`; validates unknown names; guarantees `get_metrics` is present |
| N3 | `execution_history.py` | Corrected tracker wrapper (optional; may instead patch `execution_tracker.py`) | Resolves `EXECUTION_HISTORY_PATH` against `REGISTRY_DIR`; adds optional `confirm` to `clear_history` |
| N4 | `bridge_registry_ops.py` | Additive JSONL handlers (proposed; may be inlined into `bridge.py`) | `handle_registry_status`, `handle_registry_lookup`, `handle_registry_execute`; imports `RegistryLookup`, `PermissionValidator`, `ExecutionTracker`; never calls `handle_execute` |

### Why these, and not rewrites

- N1 removes the three-way disagreement (engine, lookup, validator) by making one
  resolver authoritative.
- N2 gives the operation map a generated source of truth, so the 9 operations and
  the JSON endpoint map cannot drift again.
- N3/N4 keep existing modules importable while fixing path/ID defects without
  breaking their public methods.

---

## 2. Modified files (proposed patches, not applied)

| # | File | Change | Rationale (evidence) |
|---|------|--------|----------------------|
| M1 | `registry_engine.py` | `__init__`: `self.reconciled_path = os.path.join(registry_dir, "reconciled-registry.json")`; use it in `load()` | `registry_dir` ignored (R1) |
| M2 | `registry_engine.py` | Replace hardcoded `env_deps` in `get_metrics` with `DependencyResolver`; compute `total_missing_dependencies` | Metrics 0 vs JSON 1 (R3) |
| M3 | `registry_engine.py` | Emit `extra` fields explicitly in `CapabilityRecord.to_dict()` (or document that `extra` holds them) | Category-specific extras (R15) |
| M4 | `permission_validator.py` | Replace `ENV_PERMISSION_STATUS.get(perm, True)` with an explicit table and default-deny for unknown permissions | Fail-open (R4) |
| M5 | `permission_validator.py` | `_check_runtime_environment`: add blocking issue when `execution_environment == "ROOT"` and not `root_authorized` | Root not enforced (R5) |
| M6 | `permission_validator.py` | `_check_dependencies`: delegate to `DependencyResolver`; stop treating runtime tokens as missing | All 55 blocked (R2) |
| M7 | `permission_validator.py` | `validate_capability_for_skill`: accept exact IDs first, then legacy uppercase mapping; report unmapped IDs explicitly | `HARNESS_TOOL_SHELL` vs `SHELL_EXECUTION` (R18) |
| M8 | `permission_validator.py` | Normalise `"DUMP permission_for_logcat"` → `DUMP` before permission lookup | Non-standard permission string |
| M9 | `execution_tracker.py` | `EXECUTION_HISTORY_PATH = os.path.join(REGISTRY_DIR, "execution-history.jsonl")` with absolute `REGISTRY_DIR` | Relative path (R12) |
| M10 | `execution_tracker.py` | Add `confirm` parameter to `clear_history`; require it when deleting | Docstring/behaviour mismatch (R17) |
| M11 | `nlu_intent_router.py` | Raise match floor or require a positive signal so `no_match_reason`/`suggestions` is reachable | No-match branch unreachable (R11) |
| M12 | `bridge.py` | Add `registry_status`, `registry_lookup`, `registry_execute` to `OP_HANDLERS` (10 → 13) | No registry reachable (R16) |
| M13 | `live-execution-map.json` | Regenerate `capability_endpoints` and `supported_categories` from the engine/lookup | Stale categories/endpoints (R9, R10) |
| M14 | `reconciled-registry-metrics.json` | Regenerate from `RegistryEngine.get_metrics()` | 1 vs 0 mismatch (R7) |
| M15 | `capability-registry.json`, `registry-metrics.json` | Mark deprecated (`"deprecated": true`) or remove after 2.2-B sign-off | 25/69 vs 55 (R8) |

---

## 3. Proposed API contracts

### N1 `capability_dependencies.py`

```python
class DependencyResolver:
    def __init__(self, registry: dict[str, dict], runtime_tokens: set[str]): ...
    def resolve(self, capability_id: str) -> dict:
        # returns {
        #   "capability_dependencies": [...],     # IDs present in registry
        #   "runtime_dependencies": [...],        # tokens in runtime_tokens
        #   "unresolved": [...],                  # tokens in neither
        #   "all_resolved": bool,
        #   "dependency_status": "RESOLVED" | "PARTIAL",
        # }
```

Runtime token source: `dependency-map.json` → `runtime_dependencies` (verify key
name at implementation time) plus an explicit binary allow-list
(`linker64_wrapper`, `python3.14`, `am_binary`, `pm_binary`, `git_binary`,
`http_network_bridge`, `file_operation_bridge`, `browser_automation_bridge`,
`logcat_access`, `gradle_execution_bridge`, `ADAPTION_API_KEY`).

### M12 bridge ops (additive)

```
{"id":"…","op":"registry_status","args":{}}
  → {"ok":true,"status":"PASS","data":{"loaded":true,"capabilities":55,
     "duplicates":0,"missing_dependencies":N,"registry_path":"…","version":"1.1-reconciled"}}

{"id":"…","op":"registry_lookup","args":{"operation":"get_capability",
    "args":{"capability_id":"HARNESS_TOOL_SHELL_EXECUTION"}}}
  → passes through the RegistryLookup ModuleResult envelope

{"id":"…","op":"registry_execute","args":{"capability_id":"…","input_data":{…},
    "user_authorized":true,"root_authorized":false,"dry_run":true,"timeout":30}}
  → PermissionValidator.validate_execution_request result; does not execute
```

### N2 `registry_operations.py`

```python
OPERATIONS = {
  "list_capabilities": lambda lk, a: lk.list_capabilities(**a),
  ...
  "get_metrics": lambda lk, a: lk.get_metrics(),
}
def dispatch(operation: str, args: dict) -> ModuleResult: ...
```

---

## 4. Test plan for 2.2-B (must pass before merge)

1. `RegistryEngine(tmp_dir)` with a 1-capability registry loads 1 (fixes R1).
2. `resolve_capability` on all 51 EXECUTABLE records returns `ready_to_invoke=true`
   after the resolver change (or an explicit, documented exception list).
3. `check_capability_dependencies` agrees with `resolve_capability` on every record.
4. `get_metrics().total_missing_dependencies` equals the resolver count and the
   regenerated metrics file.
5. `validate_execution_request` returns `allowed=true` for a clean EXECUTABLE record
   with empty input (where the schema permits) and `allowed=false` for the same
   record with a destructive command and `dry_run=false`.
6. ROOT-environment capability with `root_authorized=false` is blocked; with
   `root_authorized=true` and user authorization is allowed (or explicitly denied
   if the environment still reports no root — decide and document).
7. `validate_capability_for_skill("android-build", ["SHELL_EXECUTION"], ["EXECUTION_ENGINE"])`
   returns allowed; `["shell"]` produces a clear unmapped-ID issue.
8. Unknown capability → FAIL `Capability not found: <id>`; empty request →
   FAIL `Empty user request`.
9. `NLUIntentRouter.route_request("zzzqqq")` returns `no_match_reason` and
   `suggestions` after the floor change.
10. `ExecutionTracker()` default history path is inside the registry directory and
    writes there; `clear_history` requires confirm.
11. Bridge: 10 original ops still return identical shapes; 3 new ops respond;
    unknown op still FAILs.
12. No source file outside the proposed M-list is modified; backups remain
    byte-identical for `bridge.py` / `orchestrator.py` until M12 is applied.

---

## 5. Files that must NOT change in 2.2-A

`bridge.py`, `orchestrator.py`, `planner.py`, `execution_engine.py`,
`command_guard.py`, `failure_guard.py`, `memory_engine.py`, `types.py`,
`session.py`, `env_manager.py`, `status.py`, `retrieval_guard.py`, `cli.py`,
`__init__.py`, and every existing JSONL/DB schema. Only report generation and
read-only verification occurred in 2.2-A.
