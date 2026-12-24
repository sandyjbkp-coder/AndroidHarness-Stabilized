# Capability Integration Report

**Generated:** 2026-09-03  
**Package:** com.androidharness.app.ci.debug  
**Status:** Integration planning complete

## Integration Architecture

The Capability Registry connects existing capabilities through a unified interface without replacing any existing systems.

### Execution Flow

```
User Request
↓
NLU / Intent Router (existing)
↓
Agent Orchestrator (existing) → queries Capability Registry
↓
Capability Selection → Dependency Validation → Permission Validation
↓
Existing Tool / Agent / Skill / Model Provider
↓
Execution Engine (existing)
↓
Output Validation → Verification Engine
↓
Memory / Workspace (existing)
```

### Integration Requirements Status

| # | Requirement | Status | Details |
|---|-------------|--------|---------|
| 1 | Agent Orchestrator queries Registry before selecting capabilities | PLANNED | Orchestrator enhanced to query `.harness/capability-registry/` |
| 2 | Intent Router identifies relevant registered capabilities | PLANNED | Intent router maps to capability_id |
| 3 | Skills declare required tools and dependencies | COMPLETE | All 24 skills have dependencies listed in skill-inventory.json |
| 4 | Tools expose structured input/output schemas | COMPLETE | All 10 tools have input_schema and output_schema |
| 5 | Model Router exposes provider availability | COMPLETE | model-provider-inventory.json documents 1 provider, 7 models |
| 6 | Workspace operations use authorized file capabilities | COMPLETE | file_operation capability with READ_EXTERNAL_STORAGE/WRITE_EXTERNAL_STORAGE |
| 7 | JSONL bridge exposes registry operations | PLANNED | Add registry_status, registry_lookup operations to bridge |
| 8 | Failure Guard handles execution failures | EXISTING | failure_guard module already handles failures with 12-type taxonomy |
| 9 | Retry logic integrated for safe retryable operations | EXISTING | execution_engine maintains retry budgets |
| 10 | Prevent duplicate registrations | PLANNED | Capability ID uniqueness check before registration |
| 11 | Detect missing dependencies | COMPLETE | dependency-map.json lists all missing dependencies |
| 12 | Structured execution results with correlation IDs | EXISTING | JSONL bridge includes "id" field for correlation |
| 13 | Record execution history without logging secrets | PLANNED | execution-history.jsonl with secret redaction |

---

## Registry Engine Design

### Core Components

1. **Capability Registry Engine** (`capability_registry.py`)
   - Scan approved runtime locations
   - Discover existing tools, agents, skills
   - Read manifests and interfaces
   - Identify execution handlers
   - Detect duplicate capability IDs
   - Validate required metadata
   - Register eligible capabilities
   - Resolve dependencies
   - Update capability status
   - Preserve existing registrations

2. **Registry Lookup** (`registry_lookup.py`)
   - Lookup by capability_id
   - Filter by category (HARNESS_TOOL, PYTHON_AGENT, SKILL, MODEL_PROVIDER, etc.)
   - Filter by status (REGISTERED, EXECUTABLE, VERIFIED, PARTIAL, BLOCKED)
   - Return structured results

3. **Permission Validator** (`permission_validator.py`)
   - Check capability availability
   - Validate user authorization
   - Check required Android permissions
   - Validate runtime environment
   - Validate input schema
   - Check execution timeout

4. **Execution Security** (`execution_security.py`)
   - No mandatory root
   - No privilege escalation
   - No SELinux bypass
   - No execution of untrusted skills
   - No automatic dependency installation
   - No automatic external account connections
   - No secret exposure
   - No destructive file operations without explicit approval

5. **Verification Engine** (`verification_engine.py`)
   - Controlled execution tests
   - Output validation
   - Error handling
   - Record results without secrets

---

## Source Change Approval Gate

### Implementation Plan

**Phase A: Create registry data files** (completed)
- capability-registry.json
- tool-inventory.json
- agent-inventory.json
- skill-inventory.json
- model-provider-inventory.json
- execution-pathway-map.json
- dependency-map.json
- Reports: discovery, integration, verification

**Phase B: Create registry engine Python modules** (pending approval)
- `.harness/capability-registry/capability_registry.py`
- `.harness/capability-registry/registry_lookup.py`
- `.harness/capability-registry/permission_validator.py`
- `.harness/capability-registry/execution_security.py`
- `.harness/capability-registry/verification_engine.py`

**Phase C: Integrate with existing orchestrator** (pending approval)
- Modify orchestrator.py to query registry before selecting capabilities
- Add registry_lookup operation to JSONL bridge
- Add registry_status operation to status module

**Phase D: Marketing Intelligence UI integration** (pending approval)
- Source-level integration for Agents, Integrations, Settings sections
- Requires future APK build (installed APK cannot receive UI changes dynamically)

### Compatibility Impact

- No existing modules replaced
- No existing registrations removed
- All existing reports preserved under `.harness/apk-analysis/reports/`
- Registry stored in app-private storage under `.harness/capability-registry/`
- JSONL bridge extended (not replaced) with registry operations

### Rollback Requirements

- Delete `.harness/capability-registry/` directory to remove all registry data
- No modifications to existing source files (pending user approval for Phase B+)
- All existing functionality preserved

---

## Approval Required

Before proceeding to Phase B (creating registry engine Python modules) and Phase C (modifying existing source files):

1. **Create registry engine modules** - New files only, no modifications to existing code
2. **Modify orchestrator.py** - Add registry query before capability selection
3. **Extend JSONL bridge** - Add registry_lookup and registry_status operations
4. **Source-level UI integration** - Marketing Intelligence dashboard integration (requires future APK build)

**Note:** The installed APK cannot receive UI source changes dynamically. Marketing Intelligence integration will be source-level only and requires a future APK build and install.
