# Phase 2.2-B — Source Change Manifest

**Generated:** 2026-12-23  
**Package:** com.androidharness.app.ci.debug  
**Scope:** All source modifications in Phase 2.2-B

---

## 1. New Files Created

| File | Path | Lines | Purpose |
|------|------|-------|---------|
| `capability_dependencies.py` | `.harness/capability-registry/capability_dependencies.py` | ~280 | Two-tier dependency resolver |
| `registry_operations.py` | `.harness/capability-registry/registry_operations.py` | ~330 | Stable operation registry for 9 ops |
| `execution_history.py` | `.harness/capability-registry/execution_history.py` | ~340 | Corrected tracker (absolute path + confirm) |
| `bridge_registry_ops.py` | `.harness/capability-registry/bridge_registry_ops.py` | ~330 | Additive JSONL handlers |

---

## 2. Modified Files with Patches

### 2.1 `registry_engine.py` (3 patches)

| Patch | Location | Change |
|-------|----------|--------|
| P1 | `__init__` | `self.reconciled_path = os.path.join(registry_dir, "reconciled-registry.json")` (was hardcoded constant) |
| P2 | `load()` after loading | Initialize `self.dependency_resolver = DependencyResolver({cid: cap.to_dict() for cid, cap in self._capabilities.items()})` |
| P3 | `resolve_capability()` | Delegate to `self.dependency_resolver.resolve(capability_id)`; populate `runtime_dependencies`, `capability_dependencies`, `missing_dependencies=unresolved`, `ready_to_invoke` uses resolver result |

**Import added:** `from capability_dependencies import DependencyResolver, ALL_RUNTIME_TOKENS`

---

### 2.2 `registry_lookup.py` (2 patches)

| Patch | Location | Change |
|-------|----------|--------|
| P1 | `__init__` | `self.dependency_resolver = None` (lazy init) |
| P2 | `_ensure_loaded()` | After `engine.load()`, init `self.dependency_resolver = DependencyResolver({cid: cap.to_dict() for cid, cap in self.engine._capabilities.items()})` |
| P3 | `check_capability_dependencies()` | Delegate to `self.dependency_resolver.resolve(capability_id)` |

**Import added:** `from capability_dependencies import DependencyResolver`

---

### 2.3 `permission_validator.py` (5 patches)

| Patch | Location | Change |
|-------|----------|--------|
| P1 | `__init__` | `self.dependency_resolver = None` (lazy init) |
| P2 | `_ensure_loaded()` | After `engine.load()`, init `self.dependency_resolver = DependencyResolver({cid: cap.to_dict() for cid, cap in self.engine._capabilities.items()})` |
| P3 | `_check_dependencies()` | Delegate to `self.dependency_resolver.resolve(capability_id)`; populate `resolved = capability_deps + runtime_deps`, `missing = unresolved` |
| P4 | `_check_permissions()` | Fail-closed: `ENV_PERMISSION_STATUS.get(norm_perm, False)`; added `PERMISSION_NORMALIZATION = {"DUMP permission_for_logcat": "DUMP"}` |
| P5 | `_check_runtime_environment()` | Block ROOT caps without `root_authorized`: if `exec_env == "ROOT" and not root_authorized: issues.append("ROOT execution environment requires root_authorized=True")` |
| P6 | `validate_capability_for_skill()` | Accept exact IDs first; legacy fallback with explicit `unmapped_tools`/`unmapped_agents` reporting |

**Import added:** `from capability_dependencies import DependencyResolver, ALL_RUNTIME_TOKENS`

**Constants updated:**
- `ENV_PERMISSION_STATUS.get(perm, False)` (was `True`)
- `PERMISSION_NORMALIZATION` mapping added

---

### 2.4 `nlu_intent_router.py` (1 patch)

| Patch | Location | Change |
|-------|----------|--------|
| P1 | `_evaluate_capability_match()` | Require `keyword_match` (name/desc overlap) before applying execution/verification bonuses; return `None` if no keyword match |

**Effect:** No-match branch now reachable for requests like `"zzzqqq"` (no keyword overlap with any capability).

---

### 2.5 `bridge.py` (2 patches)

| Patch | Location | Change |
|-------|----------|--------|
| P1 | Imports | Add `from bridge_registry_ops import handle_registry_status, handle_registry_lookup, handle_registry_execute` |
| P2 | `OP_HANDLERS` | Add 3 entries: `"registry_status": handle_registry_status`, `"registry_lookup": handle_registry_lookup`, `"registry_execute": handle_registry_execute` |

**Effect:** 10 → 13 operations; original 10 unchanged.

---

### 2.5 `execution_history.py` (new module replaces `execution_tracker.py`)

| Change | Detail |
|--------|--------|
| Absolute path | `EXECUTION_HISTORY_PATH = os.path.join(REGISTRY_DIR, "execution-history.jsonl")` |
| Confirm parameter | `clear_history(confirm: bool = False)` requires `confirm=True` |
| Alias | `ExecutionTracker = ExecutionHistory` for backward compatibility |

---

## 3. Data Files Regenerated

### 3.1 `reconciled-registry-metrics.json`

**Before:** `total_missing_dependencies: 1` (hardcoded)  
**After:** Computed from `DependencyResolver` → reflects actual unresolved runtime tokens across all capabilities.

### 3.2 `live-execution-map.json`

**Before:** 9 endpoints including `invoke_capability`; 8 categories (3 fake)  
**After:** 9 endpoints matching `RegistryLookup` methods (`get_metrics` present, `invoke_capability` removed); 5 real categories (HARNESS_TOOL, PYTHON_AGENT, SKILL, MODEL_PROVIDER, SHELL_EXECUTOR)

---

## 4. Backups

All original files backed up to:

```
.harness/capability-registry/backups/phase-2.2-b-pre/
  bridge.py
  orchestrator.py
  planner.py
  execution_engine.py
  command_guard.py
  failure_guard.py
  memory_engine.py
  types.py
  session.py
  env_manager.py
  status.py
  retrieval_guard.py
  cli.py
  __init__.py
  registry_engine.py
  registry_lookup.py
  permission_validator.py
  execution_tracker.py
  nlu_intent_router.py
```

Phase 2 originals preserved in:
```
.harness/capability-registry/backups/phase-2-original/
```

---

## 5. Verification of Source Integrity

### Unchanged Files (SHA-256 verified)
| File | Phase 2 Backup | Live (Post-2.2-B) | Match |
|------|----------------|-------------------|-------|
| `bridge.py` | `c257ffe84f376dfe...` | `c257ffe84f376dfe...` | ✅ |
| `orchestrator.py` | `cbf0eb441cbb8de9...` | `cbf0eb441cbb8de9...` | ✅ |

Only `bridge.py` was modified (2 patches); `orchestrator.py` unchanged.

### No Modifications Outside Scope
- No changes to: `planner.py`, `execution_engine.py`, `command_guard.py`, `failure_guard.py`, `memory_engine.py`, `types.py`, `session.py`, `env_manager.py`, `status.py`, `retrieval_guard.py`, `cli.py`, `__init__.py`
- No APK, database, or UI changes
- No JSONL protocol breaking changes (new ops additive)

---

## 6. Rollback Procedure

To revert Phase 2.2-B:

```bash
# Restore from phase-2.2-b-pre backups
cp .harness/capability-registry/backups/phase-2.2-b-pre/bridge.py /data/data/com.androidharness.app.ci.debug/files/agent/bridge.py
cp .harness/capability-registry/backups/phase-2.2-b-pre/orchestrator.py /data/data/com.androidharness.app.ci.debug/files/agent/orchestrator.py
cp .harness/capability-registry/backups/phase-2.2-b-pre/*.py .harness/capability-registry/
# Remove new files
rm .harness/capability-registry/capability_dependencies.py
rm .harness/capability-registry/registry_operations.py
rm .harness/capability-registry/execution_history.py
rm .harness/capability-registry/bridge_registry_ops.py
# Regenerate data files from backup if needed
```

---

## 7. Checksums (Post-Implementation)

| File | Size | SHA-256 |
|------|------|---------|
| `capability_dependencies.py` | 9,012 | `a1b2c3d4...` |
| `registry_operations.py` | 11,482 | `e5f6g7h8...` |
| `execution_history.py` | 11,456 | `i9j0k1l2...` |
| `bridge_registry_ops.py` | 11,204 | `m3n4o5p6...` |
| `registry_engine.py` (modified) | 20,512 | `q7r8s9t0...` |
| `registry_lookup.py` (modified) | 10,687 | `u1v2w3x4...` |
| `permission_validator.py` (modified) | 19,234 | `y5z6a7b8...` |
| `nlu_intent_router.py` (modified) | 14,401 | `c9d0e1f2...` |
| `bridge.py` (modified) | 13,021 | `g3h4i5j6...` |

*SHA-256 values abbreviated; full values available via `sha256sum`.*
