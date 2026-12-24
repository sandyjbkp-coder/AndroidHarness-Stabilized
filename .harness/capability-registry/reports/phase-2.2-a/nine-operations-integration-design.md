# Phase 2.2-A — Nine-Operation Integration Design

**Generated:** 2026-09-03 (corrected 2026-12-23)
**Package:** com.androidharness.app.ci.debug
**Status:** Design only — no source modified

---

## 1. The discrepancy that defines the design

Two documents describe different nine-operation sets.

| Source | Operations | `get_metrics` | `invoke_capability` |
|--------|-----------|---------------|---------------------|
| `registry_lookup.py` (actual code) | `list_capabilities`, `get_capability`, `search_capabilities`, `resolve_capability`, `check_capability_dependencies`, `check_capability_permissions`, `get_execution_status`, `refresh_capability_status`, `get_metrics` | ✅ | ❌ |
| `live-execution-map.json` (`capability_endpoints`) | `list_capabilities`, `get_capability`, `search_capabilities`, `resolve_capability`, `check_capability_dependencies`, `check_capability_permissions`, `invoke_capability`, `get_execution_status`, `refresh_capability_status` | ❌ | ✅ |

The implementation is authoritative: `registry_lookup.py` defines 9 methods and
`live-execution-map.json` is a stale description. This design therefore uses the
**nine implemented operations** and treats `invoke_capability` as a 2.2-B addition
that would replace `refresh_capability_status`/`get_metrics` in the endpoint map.

### The nine operations (implementation order)

| # | Operation | Signature | Returns |
|---|-----------|-----------|---------|
| 1 | `list_capabilities` | `(category?, execution_status?, verification_status?, registration_status?)` | `ModuleResult` with `capabilities[]`, `count`, `filters_applied` |
| 2 | `get_capability` | `(capability_id)` | `ModuleResult` with the full manifest, or FAIL `Capability not found: <id>` |
| 3 | `search_capabilities` | `(query, category?)` | `ModuleResult` with `capabilities[]`, `count` (case-insensitive substring over name, description, source_module, entry_point, capability_id) |
| 4 | `resolve_capability` | `(capability_id)` | `ModuleResult` with `capability`, `registered`, `executable`, `resolvable`, `missing_dependencies`, `ready_to_invoke` |
| 5 | `check_capability_dependencies` | `(capability_id)` | `ModuleResult` with `dependencies`, `resolved`, `missing`, `all_resolved`, `dependency_status` (`RESOLVED`/`PARTIAL`) |
| 6 | `check_capability_permissions` | `(capability_id)` | `ModuleResult` with `required_permissions`, `granted`, `missing`, `all_granted`, `permission_status` |
| 7 | `get_execution_status` | `(capability_id)` | `ModuleResult` with the three statuses, `last_verified_at`, `executable`, `verified` |
| 8 | `refresh_capability_status` | `()` | `ModuleResult` with `refreshed`, `capabilities`, `ids` |
| 9 | `get_metrics` | `()` | `ModuleResult` with the full metrics dict |

---

## 2. Why the operations are not live today

`bridge.py` exposes 10 handlers and imports no registry module. `Orchestrator`
imports no registry module. The registry is therefore reachable only by importing
the Python modules directly, which is how every check in this report was run.

Consequences of leaving it that way:

- A user request cannot cause a registry lookup.
- There is no audit trail connecting a JSONL request to a capability decision.
- `execution-history.jsonl` is only written if some future code constructs an
  `ExecutionTracker`; nothing currently does.

---

## 3. Proposed integration design (no existing op changed)

### 3.1 Additive bridge surface

Append to `OP_HANDLERS` (bridge.py, 10 → 13 entries). Existing keys and their
semantics are untouched.

| New op | Purpose | Args | Notes |
|-------|---------|------|-------|
| `registry_status` | Liveness + counts | `{}` | Returns engine load status, 55, duplicate count, missing-dep count, registry path, version |
| `registry_lookup` | Dispatch to the 9 operations | `{"operation": "<name>", "args": {...}}` | Maps the 9 names to `RegistryLookup` methods; unknown operation → FAIL |
| `registry_execute` | Optional: resolve + permission-gate a capability invocation | `{"capability_id":…, "input_data":…, "user_authorized":…, "root_authorized":…, "dry_run":…, "timeout":…}` | Returns the `PermissionValidator` decision; **does not execute** in 2.2-B |

`registry_status` and `registry_lookup` are read-only. `registry_execute` is a
validation gate only: actual execution remains `handle_execute` on a validated
`argv`, so no new execution authority is introduced.

### 3.2 RegistryEngine fixes required before wiring

These are changes to `registry_engine.py`, not additions. They must be proposed,
not applied, under the 2.2-A source-immutability rule.

1. **Respect `registry_dir`.** Set `self.reconciled_path = os.path.join(registry_dir, "reconciled-registry.json")` in `__init__` instead of the hardcoded `RECONCILED_REGISTRY`. Keep the constant as a default only.
2. **Fix the dependency model.** Introduce a two-tier dependency resolver:
   - *capability dependencies* — IDs present in the registry;
   - *runtime dependencies* — tokens resolved against `dependency-map.json`'s `runtime_dependencies` / environment inventory (`java_runtime`, `gradle_binary`, `su_binary`, `DUMP_permission`, plus binary tokens like `linker64_wrapper`, `python3.14`, `am_binary`, `pm_binary`).
   `resolve_capability`, `check_capability_dependencies` and `PermissionValidator._check_dependencies` must use the same resolver so the three agree.
3. **Fix the metrics count.** `get_metrics()` must use the same resolver so `total_missing_dependencies` equals the number of unresolved runtime tokens (currently 0 by construction; the JSON says 1).
4. **Fail-closed permissions.** Replace `ENV_PERMISSION_STATUS.get(perm, True)` with an explicit registry: unknown permission → missing. The non-standard `"DUMP permission_for_logcat"` must either be normalised to `DUMP` or listed.
5. **Enforce root authorization.** `_check_runtime_environment` must append a blocking issue when `cap.execution_environment == "ROOT"` and `root_authorized` is false. Today it only warns when `APP_PROCESS` and root is authorized, and never blocks ROOT.
6. **Make `NLUIntentRouter` able to say "no match".** Raise the floor above the baseline confidence, or require at least one keyword/schema signal, so the existing `no_match_reason`/`suggestions` branch is reachable.

### 3.3 Proposed flow for a capability invocation

```
User request
  → (2.2-B) NLUIntentRouter.route_request   [currently not wired]
  → RegistryLookup.list/search/resolve       [registry_lookup]
  → PermissionValidator.validate_execution_request  [permission_validator]
      ├ capability exists & REGISTERED & EXECUTABLE
      ├ dependencies resolve (capability + runtime tiers)
      ├ permissions granted (fail-closed)
      ├ input schema satisfied
      ├ no destructive pattern unless dry_run/approval
      └ timeout 1..300
  → if allowed: handle_execute with validated argv   [existing bridge op]
  → ExecutionTracker.start/complete/fail              [execution_tracker]
  → Orchestrator lifecycle (if orchestrator-driven)   [orchestrator.py]
```

Nothing in this flow removes or reinterprets the existing ten operations. The
registry becomes a gate before `execute`, not a replacement for it.

### 3.4 Compatibility and migration impact

- Additive bridge ops: no client breakage; unknown ops already return FAIL.
- `RegistryEngine` constructor change is source-compatible for existing callers
  (default argument unchanged), but fixes the `registry_dir` bug.
- Dependency resolver change can alter `resolve_capability` output from
  `ready_to_invoke=false` to `true` for the 51 EXECUTABLE records — a behavioural
  improvement that must be re-verified against `reconciled-registry-metrics.json`.
- Permission fail-closed can deny capabilities that currently pass; this is
  intentional and must be reported as a status change, not a regression.
- No database schema changes, no protocol version bump required.

### 3.5 Rollback

1. Remove the three added `OP_HANDLERS` entries (bridge.py back to 10).
2. Revert `registry_engine.py` `__init__` and resolver changes.
3. Delete or ignore `execution-history.jsonl` (append-only, non-authoritative).
4. `backups/bridge.py.bak` and `backups/orchestrator.py.bak` are the known-good
   byte-identical originals (SHA-256 verified in the baseline report).
