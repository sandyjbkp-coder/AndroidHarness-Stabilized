"""Permission Validator — Capability-level permission checks for AndroidHarness.

Validates every execution request against:
- Capability availability
- User authorization
- Required Android permissions
- Runtime environment
- Dependencies
- Input schema
- Execution timeout

Security rules:
- No mandatory root
- No privilege escalation
- No SELinux bypass
- No execution of untrusted skills
- No automatic dependency installation
- No automatic external account connections
- No secret exposure
- No destructive file operations without explicit approval
- Preserve Android app sandbox
"""

from __future__ import annotations

import os
import sys
from typing import Any, Optional

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from registry_engine import (
    REGISTRY_DIR,
    CapabilityRecord,
    RegistryEngine,
    Status,
    ModuleResult,
    secret_redact,
)

# Import the new dependency resolver
from capability_dependencies import DependencyResolver, ALL_RUNTIME_TOKENS


# Destructive operation patterns that require explicit user approval
DESTRUCTIVE_PATTERNS = (
    "rm -rf",
    "dd ",
    "mkfs",
    "mkfs.",
    "format",
    "partition",
    ":(){ :|:& };:",
    "mkfs.ext",
    "fdisk",
    "parted",
    "> /dev/",
    "chmod 777",
    "chown -R",
)

# Commands safe to run without root (read-only)
SAFE_READ_ONLY_COMMANDS = (
    "ls",
    "cat",
    "getprop",
    "uname",
    "id",
    "which",
    "find",
    "pwd",
    "echo",
    "date",
    "grep",
    "head",
    "tail",
)

# Android permissions known to this environment - FAIL CLOSED by default
ENV_PERMISSION_STATUS = {
    "INTERNET": True,
    "ACCESS_NETWORK_STATE": True,
    "READ_EXTERNAL_STORAGE": True,
    "WRITE_EXTERNAL_STORAGE": True,
    "DUMP": False,  # Not granted in untrusted_app context
}

# Normalize permission names - map common variations
PERMISSION_NORMALIZATION = {
    "DUMP permission_for_logcat": "DUMP",
}

# Environment capabilities
ENV_CAPABILITIES = {
    "root_available": False,
    "selinux_enforcing": True,
    "noexec_mount": True,
    "app_private_storage": True,
    "linker64_available": True,
    "java_available": False,
    "gradle_available": False,
    "su_available": False,
}


class PermissionValidator:
    """Validates capability execution requests against security and
    permission rules.

    Never silently elevates permissions. Never executes destructive
    operations without explicit approval.
    """

    def __init__(self, registry_dir: str = REGISTRY_DIR):
        self.engine = RegistryEngine(registry_dir)
        self._initialized = False
        # Initialize dependency resolver after engine is loaded
        self.dependency_resolver = None

    def _ensure_loaded(self) -> ModuleResult:
        if not self._initialized:
            res = self.engine.load()
            if not res.ok:
                return res
            # Initialize dependency resolver after engine is loaded
            if self.dependency_resolver is None:
                self.dependency_resolver = DependencyResolver(
                    {cid: cap.to_dict() for cid, cap in self.engine._capabilities.items()}
                )
            self._initialized = True
        return ModuleResult(ok=True, status=Status.PASS)

    # ------------------------------------------------------------------ #
    # Public validation operations
    # ------------------------------------------------------------------ #
    def validate_execution_request(
        self,
        capability_id: str,
        input_data: Optional[dict[str, Any]] = None,
        user_authorized: bool = True,
        root_authorized: bool = False,
        dry_run: bool = False,
        timeout: int = 30,
    ) -> ModuleResult:
        """Full validation of a capability execution request.

        Returns a validation result with permission decision and
        any blocking issues.

        Args:
            capability_id: The capability to execute.
            input_data: Input parameters to validate against schema.
            user_authorized: Whether the user has authorized this request.
            root_authorized: Whether root is authorized (default False).
            dry_run: If True, no actual execution will occur.
            timeout: Requested execution timeout in seconds.

        Returns:
            ModuleResult with data containing:
                - allowed: bool — whether execution is permitted
                - reason: str — human-readable reason
                - checks: dict — individual check results
        """
        res = self._ensure_loaded()
        if not res.ok:
            return res

        checks: dict[str, Any] = {}
        blocking_issues: list[str] = []

        # 1. Capability availability
        cap_res = self.engine.get_capability(capability_id)
        if not cap_res.ok:
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error=f"Capability not found: {capability_id}",
            )
        cap_dict: dict[str, Any] = cap_res.data  # type: ignore[assignment]

        checks["capability_available"] = {
            "ok": True,
            "capability_id": cap_dict.get("capability_id"),
            "name": cap_dict.get("name"),
            "category": cap_dict.get("category"),
        }

        # 2. Registration status
        checks["registration"] = {
            "ok": cap_dict.get("registration_status") == "REGISTERED",
            "status": cap_dict.get("registration_status"),
            "detail": (
                "Capability is registered"
                if cap_dict.get("registration_status") == "REGISTERED"
                else f"Capability is {cap_dict.get('registration_status')} — may have limited execution"
            ),
        }
        if cap_dict.get("registration_status") != "REGISTERED":
            blocking_issues.append(
                f"Capability {capability_id} is not fully registered "
                f"({cap_dict.get('registration_status')})"
            )

        # 3. Execution status
        checks["execution_status"] = {
            "ok": cap_dict.get("execution_status") == "EXECUTABLE",
            "status": cap_dict.get("execution_status"),
            "detail": (
                "Capability is executable"
                if cap_dict.get("execution_status") == "EXECUTABLE"
                else f"Capability is {cap_dict.get('execution_status')}"
            ),
        }
        if cap_dict.get("execution_status") == "BLOCKED":
            blocking_issues.append(
                f"Capability {capability_id} is blocked at execution time"
            )
        elif cap_dict.get("execution_status") == "PARTIAL":
            blocking_issues.append(
                f"Capability {capability_id} is partially executable "
                f"({cap_dict.get('execution_status')})"
            )

        # 4. Dependencies
        dep_check = self._check_dependencies(cap_dict)
        checks["dependencies"] = dep_check
        if not dep_check["ok"]:
            blocking_issues.extend(dep_check.get("missing", []))

        # 5. Permissions
        perm_check = self._check_permissions(cap_dict)
        checks["permissions"] = perm_check
        if not perm_check["ok"]:
            blocking_issues.extend(perm_check.get("missing", []))

        # 6. User authorization
        checks["user_authorization"] = {
            "ok": user_authorized,
            "authorized": user_authorized,
            "detail": "User authorized" if user_authorized else "User not authorized",
        }
        if not user_authorized:
            blocking_issues.append("User authorization required but not granted")

        # 7. Runtime environment
        env_check = self._check_runtime_environment(cap_dict, root_authorized)
        checks["runtime_environment"] = env_check
        if not env_check["ok"]:
            blocking_issues.extend(env_check.get("issues", []))

        # 8. Input schema validation
        input_check = self._validate_input_schema(cap_dict, input_data or {})
        checks["input_schema"] = input_check
        if not input_check["ok"]:
            blocking_issues.extend(input_check.get("errors", []))

        # 9. Destructive operation detection
        destructive_check = self._check_destructive_operations(
            cap_dict, input_data or {}
        )
        checks["destructive_operations"] = destructive_check
        if destructive_check.get("destructive_detected") and not dry_run:
            blocking_issues.append(
                "Destructive operation detected — requires explicit user approval"
            )

        # 10. Timeout validation
        checks["timeout"] = {
            "ok": timeout > 0 and timeout <= 300,
            "timeout": timeout,
            "detail": f"Timeout {timeout}s is within allowed range (1-300s)",
        }
        if timeout <= 0 or timeout > 300:
            blocking_issues.append(f"Invalid timeout: {timeout}s")

        allowed = len(blocking_issues) == 0

        # Redact any secrets from input_data before including in result
        safe_input = {}
        if input_data:
            for k, v in input_data.items():
                safe_input[k] = secret_redact(str(v)) if isinstance(v, str) else v

        return ModuleResult(
            ok=allowed,
            status=Status.PASS if allowed else Status.FAIL,
            data={
                "allowed": allowed,
                "capability_id": capability_id,
                "reason": (
                    "Execution permitted"
                    if allowed
                    else "; ".join(blocking_issues)
                ),
                "checks": checks,
                "blocking_issues": blocking_issues,
                "user_authorized": user_authorized,
                "root_authorized": root_authorized,
                "dry_run": dry_run,
                "timeout": timeout,
                "safe_input": safe_input,
            },
        )

    # ------------------------------------------------------------------ #
    # Private check methods
    # ------------------------------------------------------------------ #
    def _check_dependencies(self, cap: dict[str, Any]) -> dict[str, Any]:
        """Check that all dependencies are available using the dependency resolver."""
        capability_id = cap.get("capability_id")
        if not capability_id:
            return {
                "ok": False,
                "dependencies": [],
                "resolved": [],
                "missing": ["capability_id missing"],
                "detail": "Capability ID missing",
            }

        # Use the dependency resolver for accurate resolution
        dep_result = self.dependency_resolver.resolve(capability_id)

        return {
            "ok": dep_result["all_resolved"],
            "dependencies": cap.get("dependencies", []),
            "resolved": dep_result["capability_dependencies"] + dep_result["runtime_dependencies"],
            "missing": dep_result["unresolved"],
            "detail": dep_result["detail"],
        }

    def _check_permissions(self, cap: dict[str, Any]) -> dict[str, Any]:
        """Check that required Android permissions are granted - FAIL CLOSED."""
        granted: list[str] = []
        missing: list[str] = []

        for perm in cap.get("required_permissions", []):
            # Normalize permission name
            norm_perm = PERMISSION_NORMALIZATION.get(perm, perm)
            if ENV_PERMISSION_STATUS.get(norm_perm, False):  # FAIL CLOSED: default False
                granted.append(perm)
            else:
                missing.append(perm)

        return {
            "ok": len(missing) == 0,
            "required_permissions": cap.get("required_permissions", []),
            "granted": granted,
            "missing": missing,
            "detail": (
                "All permissions granted"
                if not missing
                else f"Missing: {', '.join(missing)}"
            ),
        }

    def _check_runtime_environment(
        self, cap: dict[str, Any], root_authorized: bool
    ) -> dict[str, Any]:
        """Check runtime environment constraints."""
        issues: list[str] = []

        # Root check for ROOT environment capabilities
        exec_env = cap.get("execution_environment")
        if exec_env == "ROOT" and not root_authorized:
            issues.append("ROOT execution environment requires root_authorized=True")

        # Root check for APP_PROCESS
        if exec_env == "APP_PROCESS" and root_authorized:
            issues.append("Root not required for APP_PROCESS — root_authorized ignored")

        # SELinux check — no bypass allowed
        if ENV_CAPABILITIES["selinux_enforcing"]:
            pass  # Expected — no bypass needed

        # Noexec mount — linker64 required for toolchain binaries
        if ENV_CAPABILITIES["noexec_mount"]:
            pass  # Expected — linker64 wrapper used

        ok = len(issues) == 0

        return {
            "ok": ok,
            "environment": exec_env,
            "root_available": ENV_CAPABILITIES["root_available"],
            "selinux_enforcing": ENV_CAPABILITIES["selinux_enforcing"],
            "issues": issues,
            "detail": "Runtime environment validated — no SELinux bypass, no root escalation"
            if ok
            else "; ".join(issues),
        }

    def _validate_input_schema(
        self, cap: dict[str, Any], input_data: dict[str, Any]
    ) -> dict[str, Any]:
        """Validate input data against capability's input schema."""
        schema = cap.get("input_schema", {})
        errors: list[str] = []

        if not schema:
            return {
                "ok": True,
                "errors": [],
                "detail": "No input schema defined — input not validated",
            }

        # Check required fields
        for field_name, field_spec in schema.items():
            if isinstance(field_spec, dict) and field_spec.get("required", False):
                if field_name not in input_data:
                    errors.append(f"Missing required input field: {field_name}")

        return {
            "ok": len(errors) == 0,
            "errors": errors,
            "detail": "Input schema validated",
        }

    def _check_destructive_operations(
        self, cap: dict[str, Any], input_data: dict[str, Any]
    ) -> dict[str, Any]:
        """Check for destructive operation patterns in input."""
        destructive_detected = False
        matched_patterns: list[str] = []

        # Check command field for destructive patterns
        command = input_data.get("command", "")
        if isinstance(command, str):
            cmd_lower = command.lower()
            for pattern in DESTRUCTIVE_PATTERNS:
                if pattern.lower() in cmd_lower:
                    destructive_detected = True
                    matched_patterns.append(pattern)

        # Check argv for destructive patterns
        argv = input_data.get("argv", [])
        if isinstance(argv, list):
            for arg in argv:
                if isinstance(arg, str):
                    arg_lower = arg.lower()
                    for pattern in DESTRUCTIVE_PATTERNS:
                        if pattern.lower() in arg_lower:
                            destructive_detected = True
                            matched_patterns.append(pattern)

        return {
            "destructive_detected": destructive_detected,
            "matched_patterns": matched_patterns,
            "requires_approval": destructive_detected,
            "detail": (
                "Destructive operation detected"
                if destructive_detected
                else "No destructive operations detected"
            ),
        }

    def validate_capability_for_skill(
        self,
        skill_id: str,
        required_tools: Optional[list[str]] = None,
        required_agents: Optional[list[str]] = None,
    ) -> ModuleResult:
        """Validate whether a skill can be safely activated.

        Checks that all required tools and agents are registered and
        executable. Does NOT execute the skill.

        Args:
            skill_id: The skill identifier
            required_tools: List of tool capability IDs (e.g., "SHELL_EXECUTION")
            required_agents: List of agent capability IDs (e.g., "EXECUTION_ENGINE")

        Note: Accepts exact capability IDs. Legacy short names (e.g., "shell")
        will be attempted with standard prefixes but exact IDs are preferred.
        """
        res = self._ensure_loaded()
        if not res.ok:
            return res

        issues: list[str] = []
        unmapped_tools: list[str] = []
        unmapped_agents: list[str] = []

        # Check required tools
        if required_tools:
            for tool_id in required_tools:
                # Try exact ID first
                cap_id = tool_id
                if not cap_id.startswith("HARNESS_TOOL_") and not cap_id.startswith("PYTHON_AGENT_") and not cap_id.startswith("SKILL_"):
                    # Legacy short name - try with prefix
                    cap_id = f"HARNESS_TOOL_{tool_id.upper()}"
                    unmapped_tools.append(tool_id)

                cap_res = self.engine.get_capability(cap_id)
                if not cap_res.ok:
                    issues.append(f"Required tool not registered: {tool_id} (tried {cap_id})")
                else:
                    cap = cap_res.data
                    if cap.get("execution_status") != "EXECUTABLE":
                        issues.append(f"Required tool not executable: {tool_id} ({cap_id})")

        # Check required agents
        if required_agents:
            for agent_id in required_agents:
                # Try exact ID first
                cap_id = agent_id
                if not cap_id.startswith("PYTHON_AGENT_") and not cap_id.startswith("HARNESS_TOOL_") and not cap_id.startswith("SKILL_"):
                    # Legacy short name - try with prefix
                    cap_id = f"PYTHON_AGENT_{agent_id.upper()}"
                    unmapped_agents.append(agent_id)

                cap_res = self.engine.get_capability(cap_id)
                if not cap_res.ok:
                    issues.append(f"Required agent not registered: {agent_id} (tried {cap_id})")
                else:
                    cap = cap_res.data
                    if cap.get("execution_status") != "EXECUTABLE":
                        issues.append(f"Required agent not executable: {agent_id} ({cap_id})")

        allowed = len(issues) == 0

        return ModuleResult(
            ok=allowed,
            status=Status.PASS if allowed else Status.WARN,
            data={
                "allowed": allowed,
                "skill_id": skill_id,
                "issues": issues,
                "unmapped_tools": unmapped_tools,
                "unmapped_agents": unmapped_agents,
                "reason": (
                    "Skill activation permitted"
                    if allowed
                    else "; ".join(issues)
                ),
            },
        )


def main() -> None:
    """Simple CLI for testing permission validator."""
    validator = PermissionValidator()

    print("=== Permission Validator Test ===\n")

    # Load
    res = validator.engine.load()
    print(f"Load: ok={res.ok}, status={res.status}")

    # Test 1: Valid shell execution request
    res = validator.validate_execution_request(
        capability_id="HARNESS_TOOL_SHELL_EXECUTION",
        input_data={"command": "id", "requires_root": False, "timeout": 10},
        user_authorized=True,
        dry_run=True,
    )
    print(f"\nTest 1 - Valid shell (dry_run): allowed={res.data.get('allowed') if res.data else None}")
    if res.data:
        print(f"  Reason: {res.data.get('reason')}")

    # Test 2: Root-required without authorization
    res = validator.validate_execution_request(
        capability_id="HARNESS_TOOL_SHELL_EXECUTION",
        input_data={"command": "pm list packages", "requires_root": True, "timeout": 10},
        user_authorized=True,
        root_authorized=False,
    )
    print(f"\nTest 2 - Root without auth: allowed={res.data.get('allowed') if res.data else None}")
    if res.data:
        print(f"  Reason: {res.data.get('reason')}")

    # Test 3: Destructive command without approval
    res = validator.validate_execution_request(
        capability_id="HARNESS_TOOL_SHELL_EXECUTION",
        input_data={"command": "rm -rf /data/system", "requires_root": False, "timeout": 10},
        user_authorized=True,
        dry_run=False,
    )
    print(f"\nTest 3 - Destructive without approval: allowed={res.data.get('allowed') if res.data else None}")
    if res.data:
        print(f"  Reason: {res.data.get('reason')}")

    # Test 4: Skill validation
    res = validator.validate_capability_for_skill(
        skill_id="android-build",
        required_tools=["shell", "gradle", "pm"],
        required_agents=["execution_engine", "command_guard"],
    )
    print(f"\nTest 4 - Skill android-build: allowed={res.data.get('allowed') if res.data else None}")
    if res.data:
        print(f"  Issues: {res.data.get('issues')}")


if __name__ == "__main__":
    main()
