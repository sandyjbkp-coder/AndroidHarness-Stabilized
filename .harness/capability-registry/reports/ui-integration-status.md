# UI Integration Status — Marketing Intelligence Dashboard

**Generated:** 2026-09-03  
**Package:** com.androidharness.app.ci.debug  
**Status:** Source-level integration prepared (requires APK rebuild)

## Important Notice

The installed APK **cannot** receive UI source changes dynamically. All Marketing Intelligence Dashboard integration described below is **source-level only** and requires a future APK build and installation. No claims are made that the installed APK UI has changed.

---

## Existing Dashboard Sections (Preserved)

| Section | Status | Action |
|---------|--------|--------|
| Overview | PRESERVED | No changes needed |
| Campaign | PRESERVED | No changes needed |
| Leads | PRESERVED | No changes needed |
| SEO | PRESERVED | No changes needed |
| Creative | PRESERVED | No changes needed |
| Reports | PRESERVED | No changes needed |
| Agents | TO BE CONNECTED | Registry integration |
| Approval | PRESERVED | No changes needed |
| Integrations | TO BE CONNECTED | Registry integration |
| Settings | TO BE INTEGRATED | Registry diagnostics |

---

## Agents Section — Registry Connection

### Planned UI Changes

1. **Discover available agents** — List all 14 registered Python Agent modules from `agent-inventory.json`
2. **View registered capabilities** — Display each agent's capability_id, input_schema, output_schema
3. **View required tools and dependencies** — Show dependencies from `dependency-map.json`
4. **See available, partial and blocked agents** — Filter by execution_status (EXECUTABLE, PARTIAL, BLOCKED)
5. **Invoke supported agents** — Connect agent invocation buttons to JSONL bridge execute operation
6. **View execution status and results** — Display execution-history.jsonl entries per agent

### Data Source

| Data | File | Fields Displayed |
|------|------|------------------|
| Agent list | `agent-inventory.json` | agent_id, name, description, category, execution_status, verification_status |
| Dependencies | `dependency-map.json` | dependencies, missing_dependencies, dependency_status |
| Execution results | `execution-history.jsonl` | test_id, capability_id, result, execution_time, permission_decision |

---

## Integrations Section — Registry Connection

### Planned UI Changes

#### Internal Harness Tools

Display all 10 registered tools from `tool-inventory.json`:

| Tool | Connection Status | Missing Requirements |
|------|-------------------|---------------------|
| Shell Execution | CONNECTED | None |
| Browser Automation | CONNECTED | None |
| File Operations | CONNECTED | None |
| HTTP/Network | CONNECTED | None |
| Git Operations | CONNECTED | None |
| Device Information | CONNECTED | None |
| Android Automation | PARTIAL | Root access, DUMP permission |
| Memory Operations | CONNECTED | None |
| APK Analysis | CONNECTED | None |
| Marketing Operations | CONNECTED | None |

#### Python Agent Connections

Display all 14 registered agents from `agent-inventory.json`:

| Agent | Connection Status | Missing Requirements |
|-------|-------------------|---------------------|
| Bridge Module | CONNECTED | None |
| Orchestrator | CONNECTED | None |
| Execution Engine | CONNECTED | None |
| Failure Guard | CONNECTED | None |
| Memory Engine | CONNECTED | None |
| Command Guard | CONNECTED | None |
| Retrieval Guard | CONNECTED | None |
| Session Module | CONNECTED | None |
| Status Module | CONNECTED | None |
| Environment Manager | CONNECTED | None |
| Task Planner | CONNECTED | None |
| CLI Module | CONNECTED | None |

#### Skill Connections

Display all 24 registered skills from `skill-inventory.json`:

| Skill | Connection Status | Missing Requirements |
|-------|-------------------|---------------------|
| android-build | PARTIAL | java_runtime, gradle_binary |
| android-compose | CONNECTED | None |
| android-crash | PARTIAL | DUMP permission |
| architecture-diagram | CONNECTED | None |
| asstest | CONNECTED | None |
| browser | CONNECTED | None |
| design-tokens | CONNECTED | None |
| doctor | CONNECTED | None |
| git | CONNECTED | None |
| grill-me | CONNECTED | None |
| linux-env | CONNECTED | None |
| node-api | CONNECTED | None |
| plan | CONNECTED | None |
| popular-web-designs | CONNECTED | None |
| react-frontend | CONNECTED | None |
| review | CONNECTED | None |
| simplify-code | CONNECTED | None |
| sketch | CONNECTED | None |
| spike | CONNECTED | None |
| systematic-debugging | CONNECTED | None |
| test-driven-development | CONNECTED | None |
| web-docs | CONNECTED | None |
| web-design | CONNECTED | None |

#### Model Provider Connections

Display from `model-provider-inventory.json`:

| Provider | Status | Authenticated | Models |
|----------|--------|---------------|--------|
| Adaption | CONFIGURED | NOT_VERIFIED | 7 models |

#### External Marketing Integrations (Separate Section)

Clearly separated from internal capabilities:

| Integration | Type | Status | Note |
|-------------|------|--------|------|
| Meta Ads | External | NOT_CONNECTED | Requires user credentials |
| Google Sheets | External | NOT_CONNECTED | Requires OAuth |
| CRM | External | NOT_CONNECTED | Requires user credentials |

**Note:** Internal capabilities are NOT confused with Meta Ads, Google Sheets, CRM or other external accounts. External integrations require separate user authorization.

---

## Settings Section — Registry Integration

### Planned UI Changes

| Setting | Data Source | Displayed Information |
|---------|-------------|----------------------|
| Capability Registry Diagnostics | `capability-registry.json` | Total counts, status distribution, last verification |
| Runtime Status | `runtime-audit.json` | SELinux context, process architecture, available environments |
| Tool Availability | `tool-inventory.json` | Per-tool executable status, verification status |
| Model Provider Status | `model-provider-inventory.json` | Provider configured/authenticated/available/executable |
| Execution Permissions | `dependency-map.json` | Missing dependencies, not-granted permissions |
| Workspace Information | Runtime inspection | App-private paths, storage usage, file access |

---

## Implementation Files

### Source Files to Create (New — No Modifications to Existing)

1. `.harness/capability-registry/capability_registry.py` — Core registry engine
2. `.harness/capability-registry/registry_lookup.py` — Lookup operations
3. `.harness/capability-registry/permission_validator.py` — Permission checks
4. `.harness/capability-registry/execution_security.py` — Security enforcement
5. `.harness/capability-registry/verification_engine.py` — Controlled verification tests

### Source Files to Modify (Pending Approval)

1. `orchestrator.py` — Add registry query before capability selection
2. `bridge.py` — Add registry_lookup and registry_status JSONL operations
3. `status.py` — Add registry status reporting

### UI Integration (Source-Level — Requires APK Rebuild)

Marketing Intelligence dashboard Kotlin/Compose files to integrate:
- Agents section: registry data binding
- Integrations section: internal vs external separation
- Settings section: registry diagnostics

---

## Rollback Plan

1. Delete `.harness/capability-registry/` to remove all registry data
2. No modifications to existing source files (pending user approval)
3. All existing Marketing Intelligence functionality preserved
4. All existing APK analysis reports preserved under `.harness/apk-analysis/reports/`
