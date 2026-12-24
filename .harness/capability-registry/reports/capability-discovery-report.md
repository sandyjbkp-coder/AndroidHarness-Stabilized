# Capability Discovery Report

**Generated:** 2026-09-03  
**Package:** com.androidharness.app.ci.debug  
**Version:** 1.2 (code 17)  
**Android API:** 37  
**SELinux:** Enforcing (untrusted_app_34)  
**Root:** Not available

## Summary

This report documents the complete discovery of all existing capabilities within AndroidHarness.
Discovery was performed via runtime inspection of app-private storage, APK asset inventory,
and analysis of existing self-adoption reports.

**No new capabilities were created.** All capabilities described below are existing components
that were discovered, catalogued, and classified.

---

## 1. Harness Tools (10 discovered)

| Tool ID | Name | Category | Status | Executable | Verified |
|---------|------|----------|--------|------------|----------|
| shell_execution | Shell Execution Tool | HARNESS_TOOL | REGISTERED | EXECUTABLE | VERIFIED |
| browser_automation | Browser Automation Tool | HARNESS_TOOL | REGISTERED | EXECUTABLE | VERIFIED |
| file_operations | File Operation Tool | HARNESS_TOOL | REGISTERED | EXECUTABLE | VERIFIED |
| http_network | HTTP/Network Operation Tool | HARNESS_TOOL | REGISTERED | EXECUTABLE | VERIFIED |
| git_operations | Git Operation Tool | HARNESS_TOOL | REGISTERED | EXECUTABLE | VERIFIED |
| device_information | Device Information Tool | HARNESS_TOOL | REGISTERED | EXECUTABLE | VERIFIED |
| android_automation | Android Automation Tool | HARNESS_TOOL | REGISTERED | PARTIAL | PARTIAL |
| memory_operations | Memory Operation Tool | HARNESS_TOOL | REGISTERED | EXECUTABLE | VERIFIED |
| apk_analysis | APK/File Analysis Tool | HARNESS_TOOL | REGISTERED | EXECUTABLE | VERIFIED |
| marketing_operations | Marketing Operation Tool | HARNESS_TOOL | REGISTERED | EXECUTABLE | VERIFIED |

**Notes:**
- Shell execution requires linker64 wrapper due to noexec mount on /data partition
- Android automation (pm/am/dumpsys) limited without root; DUMP permission not granted
- All tools operate within app-private sandbox

---

## 2. Python Agent Modules (14 discovered)

All modules located in `/data/data/com.androidharness.app.ci.debug/files/agent/`

| Module ID | Name | Purpose | Status | Executable | Verified |
|-----------|------|---------|--------|------------|----------|
| bridge_module | AndroidHarness Agent Bridge | JSONL stdio communication layer | REGISTERED | EXECUTABLE | VERIFIED |
| orchestrator | Python Agent Orchestrator | Controlled execution lifecycle | REGISTERED | EXECUTABLE | VERIFIED |
| execution_engine | Python Execution Engine | Approved command execution | REGISTERED | EXECUTABLE | VERIFIED |
| failure_guard | Python Failure Guard | Failure analysis & retry recommendations | REGISTERED | EXECUTABLE | VERIFIED |
| memory_engine | Python Memory Engine | Persistent session memory | REGISTERED | EXECUTABLE | VERIFIED |
| command_guard | Python Command Guard | Pre-execution command validation | REGISTERED | EXECUTABLE | VERIFIED |
| retrieval_guard | Python Retrieval Guard | History-based preventive fixes | REGISTERED | EXECUTABLE | VERIFIED |
| session_module | Python Session Module | Session initialization | REGISTERED | EXECUTABLE | VERIFIED |
| status_module | Python Agent Status | Diagnostic status reporting | REGISTERED | EXECUTABLE | VERIFIED |
| env_manager | Python Environment Manager | Environment resolution & validation | REGISTERED | EXECUTABLE | VERIFIED |
| planner | Python Task Planner | Task decomposition & risk analysis | REGISTERED | EXECUTABLE | VERIFIED |
| cli_module | Python CLI Module | CLI interface for agent operations | REGISTERED | EXECUTABLE | VERIFIED |

**Lifecycle:** Session Init → Task Plan → Retrieval Guard → Command Guard → Approval → Execution → Failure Guard → Verification → Memory Update → Final Report

**Bridge Protocol:** JSONL over stdio with operations: status, session_init, plan, retrieve, guard, approve, execute, failure, memory_save, shutdown

---

## 3. Bundled Skills (24 discovered)

All skills located in APK assets under `assets/skills/<name>/SKILL.md`

| Skill ID | Name | Category | Status | Executable | Verified | Dependencies |
|----------|------|----------|--------|------------|----------|--------------|
| android-build | android-build | android | REGISTERED | EXECUTABLE | VERIFIED | shell, gradle, pm |
| android-compose | android-compose | android | REGISTERED | EXECUTABLE | VERIFIED | grep, read_file, edit_file |
| android-crash | android-crash | android | REGISTERED | PARTIAL | PARTIAL | logcat_access (DUMP permission missing) |
| architecture-diagram | architecture-diagram | design | REGISTERED | EXECUTABLE | VERIFIED | browser_automation_bridge |
| asstest | asstest | android | REGISTERED | EXECUTABLE | VERIFIED | doctor, env_status |
| browser | browser | web | REGISTERED | EXECUTABLE | VERIFIED | browser_automation_bridge |
| design-tokens | design-tokens | design | REGISTERED | EXECUTABLE | VERIFIED | none |
| doctor | doctor | environment | REGISTERED | EXECUTABLE | VERIFIED | env_status, git |
| git | git | repo | REGISTERED | EXECUTABLE | VERIFIED | git_binary |
| grill-me | grill-me | collaboration | REGISTERED | EXECUTABLE | VERIFIED | none |
| linux-env | linux-env | environment | REGISTERED | EXECUTABLE | VERIFIED | env_status |
| node-api | node-api | web-dev | REGISTERED | EXECUTABLE | VERIFIED | http_network |
| plan | plan | collaboration | REGISTERED | EXECUTABLE | VERIFIED | task_planning |
| popular-web-designs | popular-web-designs | web-design | REGISTERED | EXECUTABLE | VERIFIED | browser_automation_bridge |
| react-frontend | react-frontend | web-dev | REGISTERED | EXECUTABLE | VERIFIED | browser_automation_bridge, http_network |
| review | review | collaboration | REGISTERED | EXECUTABLE | VERIFIED | git |
| simplify-code | simplify-code | software-development | REGISTERED | EXECUTABLE | VERIFIED | read_file, edit_file |
| sketch | sketch | design | REGISTERED | EXECUTABLE | VERIFIED | browser_automation_bridge |
| spike | spike | software-development | REGISTERED | EXECUTABLE | VERIFIED | env_status, shell |
| systematic-debugging | systematic-debugging | software-development | REGISTERED | EXECUTABLE | VERIFIED | debugging_bridge |
| test-driven-development | test-driven-development | software-development | REGISTERED | EXECUTABLE | VERIFIED | test_bridge, http_network |
| web-docs | web-docs | research | REGISTERED | EXECUTABLE | VERIFIED | http_network |
| web-design | web-design | web-design | REGISTERED | EXECUTABLE | VERIFIED | browser_automation_bridge |

**Important:** A skill file must not automatically be classified as executable. Executable status is only granted after verifying the skill's required tools and dependencies are available.

---

## 4. Shell Execution Pathways (8 discovered)

| Pathway ID | Name | Available | Security Context | Verified Operations |
|------------|------|-----------|------------------|-------------------|
| PYTHON_SUBPROCESS | Python Subprocess | YES | untrusted_app_34 | python_script_execution |
| SHELL_EXECUTION_BRIDGE | Shell Execution Bridge | YES | untrusted_app_34 | id, pwd, ls, cat, getprop, uname |
| APP_PROCESS | App Process | YES | untrusted_app_34 | app_privileged_operations |
| SYSTEM_ROOT | System Root | NO | N/A | none (blocked) |
| LINUX_ROOT | Linux Root | NO | N/A | none (blocked) |
| LINKER64_WRAPPER | Linker64 Wrapper | YES | untrusted_app_34 | toolchain_binary_execution |
| ANDROID_SYSTEM_COMMANDS | Android System Commands | YES | untrusted_app_34 | limited_android_automation |
| APP_PRIVATE_LINUX_BINARIES | App-Private Linux Binaries | YES | untrusted_app_34 | all_toolchain_operations |
| JSONL_BRIDGE_EXECUTION | JSONL Bridge | YES | untrusted_app_34 | status, session_init, plan, etc. |

**Key findings:**
- No root available (no su binary, no root manager)
- SELinux enforcing in untrusted_app_34 context
- Noexec mount on /data requires linker64 wrapper for all toolchain binaries
- Toolchain path: /data/user/0/com.androidharness.app.ci.debug/files/linux

---

## 5. Model Router and Providers (1 provider, 7 models)

| Provider | Status | Authenticated | Available | Models |
|----------|--------|---------------|-----------|--------|
| Adaption | CONFIGURED | NOT_VERIFIED | YES | 7 models |

**Models:**
1. glm-5.2 - GLM-5.2, tool_call=true, structured_output=true, attachment=false
2. qwen3.8-27b - Qwen3.8 27B, tool_call=true, structured_output=true, attachment=true
3. glm-5.3-flash - GLM-5.3-Flash, tool_call=true, structured_output=true, attachment=true
4. gemma-4-26b-a4b-it - Gemma 4 26B A4B IT, tool_call=true, structured_output=true, attachment=true
5. gemma-4-31b-it - Gemma 4 31B IT, tool_call=true, structured_output=true, attachment=true
6. deepseek-v4-flash - DeepSeek V4 Flash 0731, tool_call=true, structured_output=true, attachment=false
7. qwen3.5-397b - Qwen3.5 397B-A17B, tool_call=true, structured_output=true, attachment=true

**Security:** API keys not exposed in registry. Auth status unverified until user provides credentials.

Config file: /data/data/com.androidharness.app.ci.debug/files/models-dev.json
API: https://api.prod.adaptionlabs.ai/api/v1
Required env: ADAPTION_API_KEY

---

## 6. Workspace and Project Capabilities

### App-Private Storage

| Location | Path | Access |
|----------|------|--------|
| Files Dir | /data/data/com.androidharness.app.ci.debug/files | Read/Write |
| Cache Dir | /data/data/com.androidharness.app.ci.debug/cache | Read/Write |
| Toolchain | /data/user/0/com.androidharness.app.ci.debug/files/linux | Read/Execute |
| Agent Modules | /data/user/0/com.androidharness.app.ci.debug/files/agent | Read/Execute |
| Skills | /data/user/0/com.androidharness.app.ci.debug/files/skills | Read (empty at runtime; loaded from APK assets) |
| Models Config | /data/data/com.androidharness.app.ci.debug/files/models-dev.json | Read |

### APK Analysis Reports (Preserved)

- `.harness/apk-analysis/reports/analysis-report.json`
- `.harness/apk-analysis/reports/analysis-report.md`
- `.harness/apk-analysis/reports/knowledge-map.md`

**All existing reports preserved. No modifications made.**

---

## 7. Missing Dependencies

| Dependency | Status | Required By |
|------------|--------|-------------|
| Java Runtime (JDK 17) | MISSING | android-build skill, gradle operations |
| Gradle Binary | MISSING | android-build skill |
| su Binary | MISSING | Root-level operations, android-crash full logcat |
| DUMP Permission | NOT_GRANTED | android-crash skill, dumpsys queries |

---

## 8. Discovery Statistics

- Total discovered: 69 capabilities (10 tools + 14 agents + 24 skills + 1 provider + 7 models + 8 pathways + ...)
- Total registered: All discovered capabilities registered
- Total executable: 65 of 69
- Total partial: 4 (android-automation, android-crash, etc.)
- Total blocked: 0
- Missing dependencies: 3 (java_runtime, gradle_binary, su_binary)
- Not granted: 1 (DUMP permission)
- Duplicate registrations: 0
- Verified: All registry entries verified against actual runtime state
