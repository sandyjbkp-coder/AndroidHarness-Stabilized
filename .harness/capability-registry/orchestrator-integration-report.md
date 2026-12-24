# Orchestrator Integration Report — Phase 2.1

**Generated:** 2026-09-03  
**Package:** com.androidharness.app.ci.debug  
**Status:** Foundation complete — ready for orchestrator integration (pending source modification approval)

## Integration Architecture

The Capability Registry connects to the existing Agent Orchestrator through a layered integration that preserves all existing code:

```
User Request
↓
NLU / Intent Detection (nlu_intent_router.py)
↓
Planner (existing planner.py)
↓
Capability Registry Lookup (registry_lookup.py)
↓
Dependency Validation (permission_validator.py)
↓
Permission Validation (permission_validator.py)
↓
Orchestrator (existing orchestrator.py) — queries registry via new bridge ops
↓
Execution Engine (existing execution_engine.py)
↓
Output Verification
↓
Memory Update (existing memory_engine.py)
↓
User Response
```

## Existing Components Reused (No Modification)

| Component | File | Role in Integration |
|-----------|------|-------------------|
| Orchestrator | `/data/data/.../agent/orchestrator.py` | Drives execution lifecycle |
| Planner | `/data/data/.../agent/planner.py` | Task decomposition |
| Execution Engine | `/data/data/.../agent/execution_engine.py` | Command execution |
| Failure Guard | `/data/data/.../agent/failure_guard.py` | Failure analysis & retry |
| Command Guard | `/data/data/.../agent/command_guard.py` | Pre-execution validation |
| Retrieval Guard | `/data/data/.../agent/retrieval_guard.py` | History-based fixes |
| Memory Engine | `/data/data/.../agent/memory_engine.py` | Persistent memory |
| JSONL Bridge | `/data/data/.../agent/bridge.py` | Protocol (extended compatibly) |
| Types | `/data/data/.../agent/types.py` | Data structures, secret redaction |

## New Registry Engine Modules Created

| Module | Purpose | Operations |
|--------|---------|------------|
| `registry_engine.py` | Core registry engine | Load, validate, list, get, search, resolve, metrics, refresh |
| `registry_lookup.py` | Lookup operations | list_capabilities, get_capability, search_capabilities, resolve_capability, check_capability_dependencies, check_capability_permissions, get_execution_status, refresh_capability_status |
| `permission_validator.py` | Permission & security checks | validate_execution_request, validate_capability_for_skill |
| `execution_tracker.py` | Execution history tracking | start_execution, complete_execution, fail_execution, get_execution_history, get_execution_by_id |
| `nlu_intent_router.py` | NLU/intent routing | route_request, detect_intent_category |

## JSONL Bridge Operations to Add (Pending Approval)

These 9 new operations extend the existing bridge protocol without breaking existing operations:

| Op | Handler | Description |
|----|---------|-------------|
| `list_capabilities` | `registry_lookup.list_capabilities` | List capabilities with optional filtering |
| `get_capability` | `registry_lookup.get_capability` | Get capability by ID |
| `search_capabilities` | `registry_lookup.search_capabilities` | Search capabilities by query |
| `resolve_capability` | `registry_lookup.resolve_capability` | Resolve capability (registration, exec, deps) |
| `check_capability_dependencies` | `registry_lookup.check_capability_dependencies` | Check dependency availability |
| `check_capability_permissions` | `registry_lookup.check_capability_permissions` | Check permission status |
| `invoke_capability` | `orchestrator.run` (via registry selection) | Invoke a capability through orchestrator |
| `get_execution_status` | `registry_lookup.get_execution_status` | Get capability execution status |
| `refresh_capability_status` | `registry_lookup.refresh_capability_status` | Refresh registry from disk |

Existing 10 operations unchanged: status, session_init, plan, retrieve, guard, approve, execute, failure, memory_save, shutdown.

## Test Results

All new modules independently tested:

| Module | Test | Result |
|--------|------|--------|
| registry_engine | Load 55 capabilities | PASS |
| registry_engine | Idempotent reload (no duplicates) | PASS |
| registry_engine | Schema validation (required fields, status values) | PASS |
| registry_engine | Duplicate ID detection | PASS |
| registry_lookup | list_capabilities (all + filtered) | PASS |
| registry_lookup | get_capability | PASS |
| registry_lookup | search_capabilities | PASS |
| registry_lookup | resolve_capability | PASS |
| registry_lookup | check_capability_dependencies | PASS |
| registry_lookup | check_capability_permissions | PASS |
| registry_lookup | get_execution_status | PASS |
| permission_validator | validate_execution_request (valid) | PASS |
| permission_validator | validate_execution_request (root without auth) | PASS |
| permission_validator | validate_execution_request (destructive blocked) | PASS |
| permission_validator | validate_capability_for_skill | PASS |
| execution_tracker | start_execution + complete_execution | PASS |
| execution_tracker | get_execution_history | PASS |
| execution_tracker | get_execution_by_id | PASS |
| execution_tracker | Secret redaction | PASS |
| nlu_intent_router | route_request (matched) | PASS |
| nlu_intent_router | route_request (no match) | PASS |
| nlu_intent_router | detect_intent_category | PASS |

## Remaining Integration Requirements

1. **Modify bridge.py** — Add 9 new JSONL operations to OP_HANDLERS dict (pending approval)
2. **Modify orchestrator.py** — Add registry query before capability selection (pending approval)
3. **Connect NLU → Planner → Registry** — Wire the intent router output to planner task creation
4. **Connect Registry → Orchestrator** — Pass selected capability to orchestrator.run()
5. **Secret redaction in execution history** — Already implemented via secret_redact()

## Rollback Strategy

- Delete only Phase 2.1 new files: registry_engine.py, registry_lookup.py, permission_validator.py, execution_tracker.py, nlu_intent_router.py, reconciled-registry.json, reconciled-registry-metrics.json, registry-reconciliation-report.md, live-execution-map.json
- Original Phase 2 files in backups/phase-2-original/ remain untouched
- No existing source files modified
