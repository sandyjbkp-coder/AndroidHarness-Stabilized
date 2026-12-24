# Phase 2.2-A — Actual Runtime Architecture and Execution Flow

**Generated:** 2026-09-03 (corrected 2026-12-23)
**Package:** com.androidharness.app.ci.debug
**Status:** Descriptive — no source modified

This report traces what actually runs, from the Android process down to the
Python modules, and separates verified behaviour from aspirational wiring.

---

## 1. Process and storage topology

```
Android app process (uid 10511, untrusted_app_34, SELinux enforcing)
└── /data/data/com.androidharness.app.ci.debug/files/
    ├── agent/                 # Python agent package (executable, root-owned by app)
    │   ├── __init__.py        # exports ModuleResult, Status, SessionContext, ...
    │   ├── types.py           # ModuleResult, Status, SessionContext, CommandSpec,
    │   │                      #   ExecutionResult, FailureRecord, RetryBudget,
    │   │                      #   StatusReport, ComponentStatus, secret_redact
    │   ├── bridge.py          # JSONL stdio server — the only Kotlin-facing entry point
    │   ├── orchestrator.py    # single controlled lifecycle
    │   ├── planner.py         # TaskPlanner / TaskPlan / PlanStep
    │   ├── execution_engine.py# ExecutionEngine (subprocess, budgets, timeouts)
    │   ├── command_guard.py   # CommandGuard
    │   ├── retrieval_guard.py # RetrievalGuard
    │   ├── failure_guard.py   # FailureGuard (12-type taxonomy)
    │   ├── memory_engine.py   # MemoryEngine (session + index)
    │   ├── env_manager.py     # EnvironmentManager / Environment
    │   ├── session.py         # SessionInitializer
    │   └── status.py          # AgentStatus (format_text)
    ├── workspace/             # ACTIVE WORKSPACE (git repo, no commits yet)
    │   └── .harness/
    │       ├── apk-analysis/reports/   # analysis-report.json/.md, knowledge-map.md
    │       ├── self-development/runtime-audit/
    │       └── capability-registry/    # 55-capability reconciled registry + 5 modules
    ├── task-controls/         # per-turn control JSON (initialPrompt, status, provider)
    ├── linux/                 # bundled Linux toolchain (bash, python3.14, node, git, …)
    └── skills/                # currently empty; skills ship in APK assets
```

Key facts established by inspection:

- The **active workspace** is `/storage/emulated/0/Android/data/com.androidharness.app.ci.debug/files/workspace`, not `/data/data/.../files`.
- `registry_engine.py` computes `REGISTRY_DIR` from its own file location, i.e. `.../files/workspace/.harness/capability-registry`, and hardcodes `RECONCILED_REGISTRY` to `<that dir>/reconciled-registry.json`. It **ignores** any `registry_dir` passed to the constructor.
- `execution_tracker.py` computes `REGISTRY_DIR` as the **relative** string `.harness/capability-registry`, so its default history path is CWD-dependent.
- `nlu_intent_router.py` inserts both `/data/data/com.androidharness.app.ci.debug/files/agent` and its own directory onto `sys.path`.
- `permission_validator.py` and `registry_lookup.py` insert only their own directory.
- All five modules import `agent.types` via the absolute `/data/data/com.androidharness.app.ci.debug/files/agent` path (registry_engine and nlu_intent_router) or via the registry dir (registry_lookup, permission_validator, execution_tracker).

---

## 2. The live execution path (Kotlin → bridge → orchestrator)

This is the only path that currently exists at runtime.

```
Kotlin client
  │  JSON line: {"id":"…","op":"execute","args":{"argv":[…],"requires_root":…,"timeout":30}}
  ▼
bridge.py  (main loop)
  │  req_id = req["id"], op = req["op"]
  │  if op not in OP_HANDLERS → emit FAIL "unknown op: …"
  ▼
OP_HANDLERS[op](state, args)          # 10 handlers
  │
  ├─ handle_status      → status report
  ├─ handle_session_init→ SessionInitializer(agent_root).initialize()
  ├─ handle_plan        → TaskPlanner(session).plan(task)
  ├─ handle_retrieve    → RetrievalGuard(session, agent_root).guard(command)
  ├─ handle_guard       → CommandGuard(agent_root, tools).guard(command)
  ├─ handle_approve     → approval decision
  ├─ handle_execute     → ExecutionEngine(...).execute(CommandSpec)
  │                     → records state._last_execution_result
  ├─ handle_failure     → FailureGuard(session, agent_root).handle_failure(...)
  ├─ handle_memory_save → MemoryEngine(agent_root, session).save_session()
  │                     → update_index()
  └─ handle_shutdown    → sets state.shutdown_requested, cancel_all()
  ▼
emit_result(req_id, ModuleResult)     # {"id","ok","status","data","error","metadata"}
```

Verified by AST: `OP_HANDLERS` has exactly 10 entries; the loop catches unknown ops
and per-op exceptions without dying.

`bridge.py` imports `agent.orchestrator.Orchestrator, ApprovalDecision` but the
10 handlers do **not** call `Orchestrator.run`. Orchestration is available as a
class; the JSONL surface exposes its constituent steps individually
(`plan`, `retrieve`, `guard`, `approve`, `execute`, `failure`).

### Orchestrator lifecycle (when instantiated directly)

`Orchestrator.run()` performs, in order:

1. `step_environment` — `EnvironmentManager(agent_root).resolve()`
2. `step_session_init` — `SessionInitializer.initialize()` (reuses injected session)
3. `step_task_plan` — `TaskPlanner(session).plan(task)`; stops if no command
4. `step_retrieval_guard` — `RetrievalGuard.guard(command)` (records `safe_to_proceed`)
5. `step_command_guard` — `CommandGuard.guard(command)`; stops if not ok
6. `step_approval` — `approval_callback` or deny-by-default; stops if not approved
7. `step_execution_engine` — `ExecutionEngine.execute(command)`
8. `step_failure_guard` — only when the execution result is not ok
9. `step_memory_update` — `MemoryEngine.save_session()` + `update_index()`
10. `step_final_report` — `AgentStatus.format_text(report)`

`_pack()` returns `task, command, argv, session_id, root_authorized, dry_run,
lifecycle, results{name:{ok,status,error,data,metadata}}, final_report,
final_report_text`.

---

## 3. The registry path (Python callables — NOT wired to the bridge)

```
RegistryEngine(registry_dir)                      # 564 lines
  load()                                          # reads reconciled-registry.json, validates manifests, dedupes by ID
  list_capabilities(category/execution_status/verification_status/registration_status)   # AND-filtered
  get_capability(id)
  search_capabilities(query, category)             # case-insensitive substring over name, description,
                                                  #   source_module, entry_point, capability_id
  resolve_capability(id)                          # registered? executable? deps resolvable?
                                                  #   → ready_to_invoke
  get_metrics()                                   # counts computed from loaded records
  refresh()                                       # clears in-memory state and reloads (idempotent)
  _validate_manifest(raw, index)                  # 14 REQUIRED_FIELDS + status enumerations
  _capabilities: dict[id, CapabilityRecord]
```

`RegistryLookup` (315 lines) exposes 9 operations that delegate to the engine:

`list_capabilities`, `get_capability`, `search_capabilities`, `resolve_capability`,
`check_capability_dependencies`, `check_capability_permissions`,
`get_execution_status`, `refresh_capability_status`, `get_metrics`.

`PermissionValidator` (554 lines) exposes 2 public operations:
`validate_execution_request(capability_id, input_data, user_authorized,
root_authorized, dry_run, timeout)` and `validate_capability_for_skill(skill_id,
required_tools, required_agents)`, plus five private checks.

`ExecutionTracker` (325 lines) appends JSONL records keyed by `execution_id`
(`exec-` + 12 hex chars) with `request_id` (`req-` + 12 hex chars) and phases
`started` / `completed` / `failed`; secrets are passed through `secret_redact`.

`NLUIntentRouter` (417 lines) scores all capabilities with five signals — name
keyword overlap (×0.3), description overlap (×0.2), category match (+0.2),
execution status (+0.15 EXECUTABLE / +0.05 PARTIAL / −0.2 BLOCKED), verification
(+0.1 VERIFIED), and dependency health (−0.1 per missing token / +0.05 clean) —
then filters to confidence > 0.1 and sorts descending.

### What is NOT wired

- `bridge.py` does not import any registry module and has no registry `OP_HANDLERS` entry.
- `Orchestrator` does not import or query the registry.
- `planner.py` does not consult the registry; it classifies task text and emits steps.
- `execution_engine.py` executes `CommandSpec` argv only; it does not know about capabilities.
- `live-execution-map.json` describes an execution flow that is **not implemented**:
  its `execution_flow.steps` list begins with "NLU / Intent Detection" and includes
  "Capability Registry Lookup" and "Capability Selection", but no module in the
  agent package performs those steps. It is a design document, not a runtime trace.

---

## 4. Actual capability resolution behaviour (measured)

### 4.1 Registry reads

`RegistryEngine.load()` on the real file returns `ok=True`, 55 capabilities,
`duplicates_skipped=[]`, `validation_errors=[]`, metadata
`{total_records: 55, valid_records: 55, duplicate_count: 0}`.

However, `registry_dir` is ignored: constructing `RegistryEngine(tmp)` where `tmp`
contains a one-capability registry still returns 55 and `get_capability("ONLY_ONE")`
fails. `engine.reconciled_path` is the absolute constant
`.../workspace/.harness/capability-registry/reconciled-registry.json`.

### 4.2 Dependency resolution — the central defect

`RegistryEngine.resolve_capability` and `PermissionValidator._check_dependencies`
both treat a dependency as satisfied **only if it is another capability ID in the
registry**. All 51 distinct dependency tokens in the reconciled registry are
environment/runtime tokens (`linker64_wrapper`, `python3.14`, `am_binary`,
`pm_binary`, `gradle_execution_bridge`, `logcat_access`, `ADAPTION_API_KEY`,
`git_binary`, …), never capability IDs. Result:

| Operation | Result on the real registry |
|-----------|-----------------------------|
| `RegistryEngine.resolve_capability("HARNESS_TOOL_SHELL_EXECUTION")` | `ready_to_invoke = false`, `missing_dependencies = ["linker64_wrapper","python3.14"]` |
| `RegistryLookup.check_capability_dependencies("HARNESS_TOOL_SHELL_EXECUTION")` | `all_resolved = false`, `dependency_status = "PARTIAL"` |
| `RegistryLookup.check_capability_permissions("SKILL_ANDROID-CRASH")` | `all_granted = true` (permission is `"DUMP permission_for_logcat"`, which is not in `ENV_PERMISSION_STATUS`, so the `.get(perm, True)` default treats it as granted) |
| `RegistryEngine.get_metrics().total_missing_dependencies` | 0 (it only counts a hardcoded set of environment names that appear nowhere in the registry) |
| `PermissionValidator.validate_execution_request(...)` for every capability | `allowed = false`, with blocking issues listing the dependency tokens |

The permission default `ENV_PERMISSION_STATUS.get(perm, True)` is also a
fail-open: any permission string not explicitly listed (including the
non-standard `"DUMP permission_for_logcat"`) is treated as granted.

### 4.3 ExecutionTracker

`start_execution` returns an ID and appends a `started` record with `safe_input`
(redacted). `complete_execution` appends a `completed` record; `fail_execution`
appends a `failed` record. Records are keyed by `execution_id`, so
`get_execution_by_id` returns all phases for that ID. History is append-only and
corrupt lines are skipped. `clear_history` deletes the file.

Default path caveat: `.harness/capability-registry/execution-history.jsonl` is
relative, so behaviour depends on the process working directory.

### 4.4 NLU routing

`route_request` never returns `no_match_reason` for ordinary free text because
every capability that is EXECUTABLE (+0.15) and VERIFIED (+0.1) plus a category
match (+0.2) already scores ≥ 0.30 with no keyword overlap, and the filter is
`confidence > 0.1`. Measured results:

| Request | Best match | Confidence | Total matches |
|---------|-----------|-----------|---------------|
| "Execute the id command" | `SHELL_EXECUTOR_PYTHON_SUBPROCESS` | 0.40 | 37 |
| "Read a file from the workspace" | `HARNESS_TOOL_FILE_OPERATIONS` | 0.47 | 35 |
| "Run a git status check" | `HARNESS_TOOL_GIT_OPERATIONS` | 0.49 | 34 |
| "Build the Android project" | `SKILL_DESIGN-TOKENS` | 0.55 | 41 |
| "Plan a task" | `SKILL_PLAN` | 0.38 | 45 |
| "Check model provider status" | `HARNESS_TOOL_GIT_OPERATIONS` | 0.40 | 33 |
| "Do something that does not exist" | `SKILL_DESIGN-TOKENS` | 0.30 | 32 |
| "" / "   " | — | — | FAIL "Empty user request" |

`detect_intent_category` returns WARN with `category=None` when no keyword fires,
and a confidence equal to the top category's share of keyword hits otherwise.

---

## 5. End-to-end summary

| Layer | Exists? | Wired to bridge? | Wired to orchestrator? |
|-------|---------|------------------|------------------------|
| JSONL bridge (10 ops) | ✅ | — | ❌ (calls modules directly) |
| Orchestrator lifecycle | ✅ | ❌ | — |
| Planner | ✅ | via `plan` op | ✅ step 3 |
| Retrieval / Command Guard | ✅ | via `retrieve` / `guard` ops | ✅ steps 4–5 |
| Execution Engine | ✅ | via `execute` op | ✅ step 7 |
| Failure Guard | ✅ | via `failure` op | ✅ step 8 |
| Memory Engine | ✅ | via `memory_save` op | ✅ step 9 |
| Capability Registry (5 modules) | ✅ | ❌ | ❌ |
| NLU Intent Router | ✅ | ❌ | ❌ |
| Permission Validator | ✅ | ❌ | ❌ |
| Execution Tracker | ✅ | ❌ | ❌ |
| UI dashboard integration | source-level only | ❌ | ❌ (requires APK rebuild) |

The registry is a working, independently testable library. It is not yet part of
the runtime execution graph. Phase 2.2-B must bridge that gap without altering
the ten existing JSONL operations.
