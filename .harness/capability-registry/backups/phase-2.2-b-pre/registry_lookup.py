"""Registry Lookup — Capability lookup operations for AndroidHarness.

Provides list_capabilities, get_capability, search_capabilities,
resolve_capability, check_capability_dependencies, and
check_capability_permissions operations.

These operations are designed to be exposed through the JSONL bridge
without breaking existing operations.
"""

from __future__ import annotations

import os
import sys
from typing import Any, Optional

# Allow import when run as standalone or from registry directory
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from registry_engine import (
    REGISTRY_DIR,
    RECONCILED_REGISTRY,
    CapabilityRecord,
    RegistryEngine,
    REQUIRED_FIELDS,
    Status,
    ModuleResult,
    secret_redact,
)


class RegistryLookup:
    """High-level lookup operations over the capability registry."""

    def __init__(self, registry_dir: str = REGISTRY_DIR):
        self.engine = RegistryEngine(registry_dir)
        self._initialized = False

    def _ensure_loaded(self) -> ModuleResult:
        if not self._initialized:
            res = self.engine.load()
            if not res.ok:
                return res
            self._initialized = True
        return ModuleResult(ok=True, status=Status.PASS)

    # ------------------------------------------------------------------ #
    # Public lookup operations
    # ------------------------------------------------------------------ #
    def list_capabilities(
        self,
        category: Optional[str] = None,
        execution_status: Optional[str] = None,
        verification_status: Optional[str] = None,
        registration_status: Optional[str] = None,
    ) -> ModuleResult:
        """List capabilities with optional filtering."""
        res = self._ensure_loaded()
        if not res.ok:
            return res
        return self.engine.list_capabilities(
            category=category,
            execution_status=execution_status,
            verification_status=verification_status,
            registration_status=registration_status,
        )

    def get_capability(self, capability_id: str) -> ModuleResult:
        """Get a single capability by its unique ID."""
        res = self._ensure_loaded()
        if not res.ok:
            return res
        return self.engine.get_capability(capability_id)

    def search_capabilities(
        self,
        query: str,
        category: Optional[str] = None,
    ) -> ModuleResult:
        """Search capabilities by name, description, source module, etc."""
        res = self._ensure_loaded()
        if not res.ok:
            return res
        return self.engine.search_capabilities(query=query, category=category)

    def resolve_capability(self, capability_id: str) -> ModuleResult:
        """Resolve a capability: check registration, executability,
        and dependency availability."""
        res = self._ensure_loaded()
        if not res.ok:
            return res
        return self.engine.resolve_capability(capability_id)

    def check_capability_dependencies(self, capability_id: str) -> ModuleResult:
        """Check whether all dependencies of a capability are available.

        Returns dependency status, missing dependencies, and
        resolution details.
        """
        res = self._ensure_loaded()
        if not res.ok:
            return res

        cap_res = self.engine.get_capability(capability_id)
        if not cap_res.ok:
            return cap_res

        cap = cap_res.data
        dependencies = cap.get("dependencies", [])

        # Known environment dependencies that may be missing
        env_dep_status = {
            "java_runtime": False,
            "gradle_binary": False,
            "su_binary": False,
            "DUMP_permission": False,
            "DUMP": False,
        }

        missing: list[str] = []
        resolved: list[str] = []

        for dep in dependencies:
            if dep in env_dep_status:
                missing.append(dep)
            elif dep in self.engine._capabilities:
                resolved.append(dep)
            else:
                # Unknown dependency — treat as potentially missing
                missing.append(dep)

        all_resolved = len(missing) == 0

        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data={
                "capability_id": capability_id,
                "dependencies": dependencies,
                "resolved": resolved,
                "missing": missing,
                "all_resolved": all_resolved,
                "dependency_status": "RESOLVED" if all_resolved else "PARTIAL",
            },
        )

    def check_capability_permissions(self, capability_id: str) -> ModuleResult:
        """Check whether required permissions for a capability are met.

        Returns permission status, required permissions, and any
        missing/not-granted permissions.
        """
        res = self._ensure_loaded()
        if not res.ok:
            return res

        cap_res = self.engine.get_capability(capability_id)
        if not cap_res.ok:
            return cap_res

        cap = cap_res.data
        required_permissions = cap.get("required_permissions", [])

        # Known permission status for this environment
        permission_status = {
            "INTERNET": True,
            "ACCESS_NETWORK_STATE": True,
            "READ_EXTERNAL_STORAGE": True,
            "WRITE_EXTERNAL_STORAGE": True,
            "DUMP": False,  # Not granted in untrusted_app context
        }

        granted: list[str] = []
        missing: list[str] = []

        for perm in required_permissions:
            if permission_status.get(perm, True):
                granted.append(perm)
            else:
                missing.append(perm)

        all_granted = len(missing) == 0

        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data={
                "capability_id": capability_id,
                "required_permissions": required_permissions,
                "granted": granted,
                "missing": missing,
                "all_granted": all_granted,
                "permission_status": "GRANTED" if all_granted else "PARTIAL",
            },
        )

    def get_execution_status(self, capability_id: str) -> ModuleResult:
        """Get the current execution status of a capability."""
        res = self._ensure_loaded()
        if not res.ok:
            return res

        cap_res = self.engine.get_capability(capability_id)
        if not cap_res.ok:
            return cap_res

        cap = cap_res.data
        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data={
                "capability_id": capability_id,
                "registration_status": cap["registration_status"],
                "execution_status": cap["execution_status"],
                "verification_status": cap["verification_status"],
                "last_verified_at": cap.get("last_verified_at"),
                "executable": cap["execution_status"] == "EXECUTABLE",
                "verified": cap["verification_status"] == "VERIFIED",
            },
        )

    def refresh_capability_status(self) -> ModuleResult:
        """Refresh all capability statuses by reloading from disk.

        Idempotent — repeated refreshes do not create duplicates.
        """
        self.engine._capabilities.clear()
        self.engine._loaded = False
        self.engine._load_errors.clear()
        res = self.engine.load()
        if not res.ok:
            return res
        self._initialized = True
        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data={
                "refreshed": True,
                "capabilities": len(self.engine._capabilities),
                "ids": sorted(self.engine._capabilities.keys()),
            },
        )

    def get_metrics(self) -> ModuleResult:
        """Get registry metrics calculated from actual records."""
        res = self._ensure_loaded()
        if not res.ok:
            return res
        return self.engine.get_metrics()


# ----------------------------------------------------------------------
# Standalone test helper
# ----------------------------------------------------------------------


def main() -> None:
    """Simple CLI for testing registry lookup operations."""
    lookup = RegistryLookup()

    print("=== Registry Lookup Test ===\n")

    # Load
    res = lookup.engine.load()
    print(f"Load: ok={res.ok}, status={res.status}")
    if res.data:
        print(f"  Capabilities loaded: {res.data.get('capabilities')}")
        print(f"  IDs: {res.data.get('ids', [])[:5]}...")

    # List all
    res = lookup.list_capabilities()
    print(f"\nList all: count={res.data.get('count') if res.data else 0}")

    # List by category
    res = lookup.list_capabilities(category="HARNESS_TOOL")
    print(f"List HARNESS_TOOL: count={res.data.get('count') if res.data else 0}")

    # Get specific
    res = lookup.get_capability("HARNESS_TOOL_SHELL_EXECUTION")
    print(f"\nGet HARNESS_TOOL_SHELL_EXECUTION: ok={res.ok}")
    if res.data:
        print(f"  Name: {res.data.get('name')}")
        print(f"  Execution: {res.data.get('execution_status')}")
        print(f"  Verified: {res.data.get('verification_status')}")

    # Search
    res = lookup.search_capabilities("shell")
    print(f"\nSearch 'shell': count={res.data.get('count') if res.data else 0}")

    # Resolve
    res = lookup.resolve_capability("HARNESS_TOOL_SHELL_EXECUTION")
    print(f"\nResolve HARNESS_TOOL_SHELL_EXECUTION: ok={res.ok}")
    if res.data:
        print(f"  Ready to invoke: {res.data.get('ready_to_invoke')}")
        print(f"  Missing deps: {res.data.get('missing_dependencies')}")

    # Dependencies
    res = lookup.check_capability_dependencies("SKILL_ANDROID_BUILD")
    print(f"\nCheck deps SKILL_ANDROID_BUILD: all_resolved={res.data.get('all_resolved') if res.data else None}")
    if res.data:
        print(f"  Missing: {res.data.get('missing')}")

    # Permissions
    res = lookup.check_capability_permissions("SKILL_ANDROID_CRASH")
    print(f"\nCheck perms SKILL_ANDROID_CRASH: all_granted={res.data.get('all_granted') if res.data else None}")
    if res.data:
        print(f"  Missing: {res.data.get('missing')}")

    # Metrics
    res = lookup.get_metrics()
    print(f"\nMetrics: {res.data if res.data else res.error}")


if __name__ == "__main__":
    main()
