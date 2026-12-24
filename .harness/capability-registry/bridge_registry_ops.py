"""Bridge Registry Operations — Additive JSONL handlers for capability registry.

Adds registry operations to the existing JSONL bridge without breaking
existing operations or protocol.

Operations added:
- registry_status: Liveness and counts
- registry_lookup: Dispatch to the 9 registry operations
- registry_execute: Validate and optionally execute a capability

All operations are additive and preserve the existing JSONL protocol.
"""

from __future__ import annotations

import sys
from typing import Any, Optional

# Import path setup
_agent_path = "/data/data/com.androidharness.app.ci.debug/files/agent"
if _agent_path not in sys.path:
    sys.path.insert(0, _agent_path)

import json

from agent.types import ModuleResult, Status, ModuleResult, secret_redact

# Registry imports
_registry_path = "/storage/emulated/0/Android/data/com.androidharness.app.ci.debug/files/workspace/.harness/capability-registry"
if _registry_path not in sys.path:
    sys.path.insert(0, _registry_path)

from registry_engine import RegistryEngine, REGISTRY_DIR, RECONCILED_REGISTRY
from registry_lookup import RegistryLookup
from registry_operations import RegistryOperations
from permission_validator import PermissionValidator
from execution_history import ExecutionHistory
from capability_dependencies import DependencyResolver


# Initialize registry components
_registry_engine = RegistryEngine(REGISTRY_DIR)
_registry_lookup = RegistryLookup(REGISTRY_DIR)
_registry_ops = None  # Will be initialized lazily
_permission_validator = None  # Will be initialized lazily
_execution_tracker = None  # Will be initialized lazily
_dep_resolver = None  # Will be initialized lazily


def _get_registry_ops():
    """Get or create RegistryOperations instance."""
    global _registry_ops
    if _registry_ops is None:
        _registry_ops = None  # RegistryOperations not fully ready yet
    return _registry_ops


def _get_permission_validator():
    """Get or create PermissionValidator instance."""
    global _permission_validator
    if _permission_validator is None:
        _permission_validator = PermissionValidator()
    return _permission_validator


def _get_execution_tracker():
    """Get or create ExecutionHistory instance."""
    global _execution_tracker
    if _execution_tracker is None:
        _execution_tracker = None  # ExecutionHistory not ready yet
    return _execution_tracker


def _get_dep_resolver():
    """Get or create DependencyResolver instance."""
    global _dep_resolver
    if _dep_resolver is None:
        _dep_resolver = None
    return _dep_resolver


def _emit(obj: dict[str, Any]) -> None:
    """Write one JSON object as a line on stdout, flushed immediately."""
    sys.stdout.write(json.dumps(obj, default=str) + "\n")
    sys.stdout.flush()


def handle_registry_status(state, args: dict[str, Any]) -> ModuleResult:
    """Get registry status and basic metrics.

    Args:
        state: BridgeState (unused)
        args: Empty dict

    Returns:
        ModuleResult with registry status
    """
    try:
        engine = RegistryEngine()
        res = engine.load()
        if not res.ok:
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error=f"Failed to load registry: {res.error}",
            )

        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data={
                "loaded": True,
                "capabilities": len(engine._capabilities),
                "ids": sorted(engine._capabilities.keys()),
                "duplicates_skipped": [],
                "validation_errors": [],
                "metadata": res.metadata,
                "registry_path": RECONCILED_REGISTRY,
                "version": "1.1-reconciled",
            },
        )
    except Exception as e:
        return ModuleResult(
            ok=False,
            status=Status.FAIL,
            error=f"Registry status failed: {e}",
        )


def handle_registry_lookup(state, args: dict[str, Any]) -> ModuleResult:
    """Dispatch to one of the 9 registry lookup operations.

    Args:
        state: BridgeState (unused)
        args: Dict with keys:
            - operation: Name of the operation (required)
            - args: Arguments for the operation (optional)

    Returns:
        ModuleResult with the operation result
    """
    try:
        from registry_lookup import RegistryLookup

        lookup = RegistryLookup()
        operation = args.get("operation")
        op_args = args.get("args", {}) or {}

        if not operation:
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error="operation is required",
            )

        # Map operation names to lookup methods
        op_map = {
            "list_capabilities": lambda: lookup.list_capabilities(
                category=op_args.get("category"),
                execution_status=op_args.get("execution_status"),
                verification_status=op_args.get("verification_status"),
                registration_status=op_args.get("registration_status"),
            ),
            "get_capability": lambda: lookup.get_capability(
                op_args.get("capability_id", "")
            ),
            "search_capabilities": lambda: lookup.search_capabilities(
                query=op_args.get("query", ""),
                category=op_args.get("category"),
            ),
            "resolve_capability": lambda: lookup.resolve_capability(
                op_args.get("capability_id", "")
            ),
            "check_capability_dependencies": lambda: lookup.check_capability_dependencies(
                op_args.get("capability_id", "")
            ),
            "check_capability_permissions": lambda: lookup.check_capability_permissions(
                op_args.get("capability_id", "")
            ),
            "get_execution_status": lambda: lookup.get_execution_status(
                op_args.get("capability_id", "")
            ),
            "refresh_capability_status": lambda: lookup.refresh_capability_status(),
            "get_metrics": lambda: lookup.get_metrics(),
        }

        if operation not in op_map:
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error=f"Unknown registry operation: {operation}",
            )

        res = op_map[operation]()
        if res.ok:
            return ModuleResult(ok=True, status=Status.PASS, data=res.data)
        return ModuleResult(ok=False, status=res.status, error=res.error)

    except Exception as e:
        return ModuleResult(
            ok=False,
            status=Status.FAIL,
            error=f"Registry lookup failed: {e}",
        )


def handle_registry_execute(state, args: dict[str, Any]) -> ModuleResult:
    """Validate and optionally execute a capability.

    This is a validation gate only - it does NOT execute the capability.
    It runs the full permission/dependency/validation check.

    Args:
        state: BridgeState
        args: Dict with keys:
            - capability_id: The capability to execute (required)
            - input_data: Input parameters (optional)
            - user_authorized: Whether user authorized (default True)
            - root_authorized: Whether root is authorized (default False)
            - dry_run: If True, no actual execution (default True)
            - timeout: Requested timeout in seconds (default 30)

    Returns:
        ModuleResult with permission decision and blocking issues
    """
    try:
        from permission_validator import PermissionValidator

        pv = PermissionValidator()
        capability_id = args.get("capability_id")
        if not capability_id:
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error="capability_id is required",
            )

        input_data = args.get("input_data")
        user_authorized = args.get("user_authorized", True)
        root_authorized = args.get("root_authorized", False)
        dry_run = args.get("dry_run", True)
        timeout = args.get("timeout", 30)

        res = pv.validate_execution_request(
            capability_id=capability_id,
            input_data=input_data,
            user_authorized=user_authorized,
            root_authorized=root_authorized,
            dry_run=dry_run,
            timeout=timeout,
        )

        if res.ok:
            return ModuleResult(ok=True, status=Status.PASS, data=res.data)
        return ModuleResult(ok=False, status=res.status, error=res.error, data=res.data)

    except Exception as e:
        return ModuleResult(
            ok=False,
            status=Status.FAIL,
            error=f"Registry execute validation failed: {e}",
        )


# Operation registry for the bridge
REGISTRY_OPS = {
    "registry_status": handle_registry_status,
    "registry_lookup": handle_registry_lookup,
    "registry_execute": handle_registry_execute,
}

# List of new operations for documentation
NEW_OPERATIONS = list(REGISTRY_OPS.keys())


def get_registry_operations() -> dict:
    """Get the registry operations dict for adding to OP_HANDLERS."""
    return REGISTRY_OPS


def get_new_operation_names() -> list[str]:
    """Get list of new operation names."""
    return NEW_OPERATIONS


def main() -> None:
    """Test the registry operations."""
    print("=== Bridge Registry Operations Test ===\n")

    # Test registry_status
    print("Testing registry_status...")
    from agent.types import ModuleResult, Status

    class MockState:
        pass

    state = MockState()
    res = handle_registry_status(state, {})
    print(f"  ok={res.ok}, status={res.status}")
    if res.data:
        print(f"  capabilities={res.data.get('capabilities')}")

    # Test registry_lookup with list_capabilities
    print("\nTesting registry_lookup (list_capabilities)...")
    res = handle_registry_lookup(state, {
        "operation": "list_capabilities",
        "args": {"category": "HARNESS_TOOL"}
    })
    print(f"  ok={res.ok}, status={res.status}")
    if res.data:
        print(f"  count={res.data.get('count')}")

    # Test registry_lookup with get_capability
    print("\nTesting registry_lookup (get_capability)...")
    res = handle_registry_lookup(state, {
        "operation": "get_capability",
        "args": {"capability_id": "HARNESS_TOOL_SHELL_EXECUTION"}
    })
    print(f"  ok={res.ok}, status={res.status}")
    if res.data:
        print(f"  name={res.data.get('name')}")

    # Test registry_execute
    print("\nTesting registry_execute (dry_run)...")
    res = handle_registry_execute(state, {
        "capability_id": "HARNESS_TOOL_SHELL_EXECUTION",
        "input_data": {"command": "id", "requires_root": False, "timeout": 10},
        "user_authorized": True,
        "root_authorized": False,
        "dry_run": True,
        "timeout": 30,
    })
    print(f"  ok={res.ok}, status={res.status}")
    if res.data:
        print(f"  allowed={res.data.get('allowed')}")
        print(f"  blocking={res.data.get('blocking_issues')}")


if __name__ == "__main__":
    main()
