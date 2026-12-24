# Phase 2.2-A — Verification Results and Consolidated Findings

**Generated:** 2026-09-03 (corrected 2026-12-23)
**Package:** com.androidharness.app.ci.debug
**Scope:** Read-only verification; no source files modified

---

## 1. How verification was performed

All checks ran inside the workspace toolchain (bash + python3) against the real
files under
`/storage/emulated/0/Android/data/com.androidharness.app.ci.debug/files/`.
The bundled Linux interpreter (`files/linux/bin/python3.14`) is not directly
executable (EACCES without the `/system/bin/linker64` wrapper), so the harness
`python3` was used for imports; module code itself is interpreter-agnostic.

Fixture tests wrote only to `tempfile.mkdtemp()` directories and deleted them.
No file under `.harness/`, `files/agent/`, or the workspace source was written.

---

## 2. Verification matrix

| # | Check | Method | Result |
|---|-------|--------|--------|
| V1 | `bridge.py` parses and has 10 OP_HANDLERS | `ast.parse` + AST walk of the `OP_HANDLERS` assignment | ✅ PASS (10 keys exactly) |
| V2 | `bridge.py` has no registry imports/strings | AST import scan | ✅ PASS (none) |
| V3 | `bridge.py` / `orchestrator.py` == backups | SHA-256 | ✅ PASS (both match) |
| V4 | `reconciled-registry.json` has 55 unique IDs and all 14 required fields | Python json + field check | ✅ PASS (55/55, 0 missing) |
| V5 | Status distributions | `collections.Counter` | ✅ EXECUTABLE 51 / PARTIAL 2 / BLOCKED 2; VERIFIED 50 / PARTIAL 2 / UNVERIFIED 3; REGISTERED 53 / PARTIAL 2 |
| V6 | Category counts | Counter | ✅ HARNESS_TOOL 10, PYTHON_AGENT 12, SKILL 23, MODEL_PROVIDER 1, SHELL_EXECUTOR 9 |
| V7 | All dependency tokens are runtime tokens, none are capability IDs | Set difference against IDs | ✅ 0 of 51 are IDs; 0 of 51 are the hardcoded env names |
| V8 | `RegistryEngine.load()` on real file | Direct call | ✅ ok=True, 55, 0 dups, 0 errors |
| V9 | `refresh()` idempotence | Two consecutive calls | ✅ 55 both times |
| V10 | Corrupt JSON handling | Temp fixture | ✅ ok=False, FAIL, "Failed to read registry: Expecting property name…" |
| V11 | Missing file handling | Temp fixture | ✅ ok=False, FAIL, "Reconciled registry not found: <path>" |
| V12 | Duplicate ID detection | Temp fixture with duplicated record | ✅ second skipped; `duplicate_count=1`, `valid_records=55` |
| V13 | Invalid status/field rejection | Temp fixtures | ✅ `ok=False`, `caps=54`, validation errors reported (one per record index, so counts inflate — see V20) |
| V14 | Empty capabilities list | Temp fixture | ✅ loads 0, ok=True |
| V15 | `registry_dir` honoured | Temp fixture with 1 capability | ❌ **FAIL**: still 55; `reconciled_path` hardcoded (R1) |
| V16 | `RegistryLookup` operations | Direct calls | ✅ list 55 / category 10 / PARTIAL 2; get ok; search "shell" 10; resolve blocked false; refresh 55; metrics 55 |
| V17 | `check_capability_dependencies` | Direct call | ⚠️ `HARNESS_TOOL_SHELL_EXECUTION` → `all_resolved=false`, missing 2 (R2) |
| V18 | `check_capability_permissions` | Direct call | ⚠️ `SKILL_ANDROID-CRASH` → `all_granted=true` for `"DUMP permission_for_logcat"` (fail-open, R4) |
| V19 | `PermissionValidator` 10 cases (fixture: shell/root/partial, deps removed) | Direct calls | ✅ T1 allow; T2 allow with root_authorized=False (R5 — root not enforced); T3 destructive blocked; T4 skill allowed with real IDs; T5 missing cap FAIL; T6 timeout 0 blocked; T7 missing input blocked; T8/T9 PARTIAL blocked |
| V20 | Invalid manifests through `load()` | Temp fixtures | ⚠️ Errors are returned as **lists of characters** (`['r','e','c','o','r','d','[','0',']',':',' ',…]`) because `validation.error` is a single string that is iterated with `extend`. Functionally detected, but the error payload is unusable (new defect) |
| V21 | `ExecutionTracker` redaction | Start with `SECRET=sk-live-…`, read raw file | ✅ stored as `[redacted]` |
| V22 | `ExecutionTracker` phases / by-ID / filter / clear | Direct calls | ✅ started→failed→completed retained; filter works; clear deletes; missing file behaves as documented |
| V23 | `NLUIntentRouter` keyword routing | 7 requests + 2 empty | ✅ best matches and confidences as reported in architecture report; empty → FAIL "Empty user request" |
| V24 | `NLUIntentRouter.detect_intent_category` | Direct calls | ✅ "banana" → WARN, category None, confidence 0.0 |
| V25 | `NLUIntentRouter` no-match branch | `"zzzqqq"` | ⚠️ Returns `SKILL_DESIGN-TOKENS` @0.30, 32 matches, no `no_match_reason` (R11) |
| V26 | `RegistryEngine._validate_manifest` direct | Direct call with bad status | ✅ ok=False, FAIL, precise message |
| V27 | Backup hashes | hashlib | ✅ bridge `c257ffe8…`, orchestrator `cbf0eb44…`, both equal live |
| V28 | 9-operation contract | Compare `RegistryLookup` methods with `live-execution-map.json` | ⚠️ Mismatch (R10): code has `get_metrics`, map has `invoke_capability` |
| V29 | Category advertisement | `live-execution-map.json` vs registry | ⚠️ 3 non-existent categories (R9) |
| V30 | Stale registry/metrics files | Sizes/counts | ⚠️ 25 caps (v1.0) and 69 (v1.0) vs 55 (v1.1) (R8) |

---

## 3. Test results summary

- **Passed cleanly:** V1–V11, V16, V21–V27, V29(partially — the check itself ran).
- **Failed / defective:** V15 (registry_dir ignored), V20 (character-list error payload), V25 (no-match unreachable).
- **Behavioural mismatches with documentation:** V17, V18, V19-T2, V28, V29, V30.
- **Source modified:** none.

---

## 4. Consolidated findings

1. The registry library is sound for reading and lookup (55 records, valid
   manifests, idempotent refresh, duplicate detection, corrupt/missing file
   handling) but **not safe to gate execution on** without fixes: dependency
   resolution has no runtime tier, permissions are fail-open, root is not
   enforced, and `registry_dir` is ignored.
2. The nine operations exist as Python methods but are unreachable from the JSONL
   bridge and the orchestrator.
3. The NLU router's no-match path is effectively dead code on this registry.
4. `permission_validator` has a real bug in error propagation (character list) that
   will surface in any UI or bridge error display.
5. Several JSON artifacts are stale or inconsistent (25/69 vs 55, 1 vs 0 missing
   deps, 8 categories vs 5 real, 9 endpoints vs 9 methods in a different order).

---

## 5. Deliverables produced in this phase

| Report | Path |
|--------|------|
| Baseline verification (corrected) | `.harness/capability-registry/reports/phase-2.2-a/baseline-verification.md` |
| Runtime architecture | `.harness/capability-registry/reports/phase-2.2-a/runtime-architecture-report.md` |
| Nine-operation integration design | `.harness/capability-registry/reports/phase-2.2-a/nine-operations-integration-design.md` |
| Risks and dependencies | `.harness/capability-registry/reports/phase-2.2-a/risks-and-dependencies.md` |
| 2.2-B proposed source files | `.harness/capability-registry/reports/phase-2.2-a/phase-2.2-b-proposed-source-files.md` |
| Verification results | `.harness/capability-registry/reports/phase-2.2-a/phase-2.2-a-verification-results.md` (this file) |

The earlier `baseline-verification.md` was replaced by the corrected version; its
ten inaccuracies and four limitations are enumerated in its §8.

---

## 6. Blockers for 2.2-B

1. No bridge/orchestrator wiring exists (R16).
2. Dependency resolver and permission fail-closed/root enforcement are code changes
   requiring the 2.2-B approval gate.
3. The bundled Python 3.14 binary cannot be executed without the linker64 wrapper,
   so end-to-end harness tests must use a consistent interpreter.
4. `SKILL_ANDROID-CRASH` depends on `DUMP`, which is not granted; it must remain
   PARTIAL and must not be presented as executable.
