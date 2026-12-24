"""Registry Operations — Stable operation registry for the 9 capability operations.

Provides a stable operation registry for the 9 capability registry operations.
This is the single source of truth for operation names and implementations.

Ensures the operation map and the JSON endpoint map cannot drift again.
"""

from __future__ import annotations

from typing import Any

# Import the registry modules
import sys
_agent_path = "/data/data/com.androidharness.app.ci.debug/files/agent"
if _agent_path not in sys.path:
    sys.path.insert(0, _agent_path)

from registry_engine import RegistryEngine, REGISTRY_DIR
from registry_lookup import RegistryLookup
from capability_dependencies import DependencyResolver


class RegistryOperations:
    """Stable operation registry for the 9 capability registry operations.

    This is the single source of truth for operation names and implementations.
    """

    def __init__(self, registry_dir: str = REGISTRY_DIR):
        """Initialize the registry operations.

        Args:
            registry_dir: Path to the capability registry directory
        """
        self.registry_dir = registry_dir
        self.lookup = RegistryLookup(registry_dir)

        # Load registry for dependency resolution
        engine = RegistryEngine(registry_dir)
        res = engine.load()
        if res.ok:
            self.registry = {c.capability_id: c.to_dict() for c in engine._capabilities.values()}
        else:
            self.registry = {}

        # Initialize dependency resolver
        from capability_dependencies import DependencyResolver
        self.dependency_resolver = DependencyResolver(self.registry)

    def _ensure_loaded(self) -> bool:
        """Ensure the lookup is loaded."""
        res = self.lookup._ensure_loaded()
        return res.ok

    # ------------------------------------------------------------------ #
    # Operation implementations
    # ------------------------------------------------------------------ #

    def list_capabilities(self, args: dict[str, Any]) -> dict[str, Any]:
        """List capabilities with optional filtering.

        Args:
            args: Dict with optional keys:
                - category: Filter by category
                - execution_status: Filter by execution status
                - verification_status: Filter by verification status
                - registration_status: Filter by registration status

        Returns:
            Dict with capabilities list, count, and filters_applied
        """
        if not self._ensure_loaded():
            return {"ok": False, "error": "Failed to load registry"}

        res = self.lookup.list_capabilities(
            category=args.get("category"),
            execution_status=args.get("execution_status"),
            verification_status=args.get("verification_status"),
            registration_status=args.get("registration_status"),
        )
        if res.ok:
            return {"ok": True, "data": res.data}
        return {"ok": False, "error": res.error}

    def get_capability(self, args: dict[str, Any]) -> dict[str, Any]:
        """Get a single capability by its unique ID.

        Args:
            args: Dict with required key "capability_id"

        Returns:
            Dict with the full capability manifest, or error
        """
        if not self._ensure_loaded():
            return {"ok": False, "error": "Failed to load registry"}

        capability_id = args.get("capability_id")
        if not capability_id:
            return {"ok": False, "error": "capability_id is required"}

        res = self.lookup.get_capability(capability_id)
        if res.ok:
            return {"ok": True, "data": res.data}
        return {"ok": False, "error": res.error}

    def search_capabilities(self, args: dict[str, Any]) -> dict[str, Any]:
        """Search capabilities by query string.

        Args:
            args: Dict with keys:
                - query: Search query string (required)
                - category: Optional category filter

        Returns:
            Dict with matching capabilities list and count
        """
        if not self._ensure_loaded():
            return {"ok": False, "error": "Failed to load registry"}

        query = args.get("query")
        if not query:
            return {"ok": False, "error": "query is required"}

        res = self.lookup.search_capabilities(
            query=query,
            category=args.get("category"),
        )
        if res.ok:
            return {"ok": True, "data": res.data}
        return {"ok": False, "error": res.error}

    def resolve_capability(self, args: dict[str, Any]) -> dict[str, Any]:
        """Resolve a capability: check registration, executability, and dependencies.

        Args:
            args: Dict with required key "capability_id"

        Returns:
            Dict with capability, registered, executable, resolvable,
            missing_dependencies, ready_to_invoke
        """
        if not self._ensure_loaded():
            return {"ok": False, "error": "Failed to load registry"}

        capability_id = args.get("capability_id")
        if not capability_id:
            return {"ok": False, "error": "capability_id is required"}

        # Use lookup for basic resolution
        res = self.lookup.resolve_capability(capability_id)
        if not res.ok:
            return {"ok": False, "error": res.error}

        # Enhance with dependency resolver
        dep_res = self.dependency_resolver.resolve(capability_id)
        res.data.update(dep_res)

        return {"ok": True, "data": res.data}

    def check_capability_dependencies(self, args: dict[str, Any]) -> dict[str, Any]:
        """Check whether all dependencies of a capability are available.

        Args:
            args: Dict with required key "capability_id"

        Returns:
            Dict with dependencies, resolved, missing, all_resolved, dependency_status
        """
        if not self._ensure_loaded():
            return {"ok": False, "error": "Failed to load registry"}

        capability_id = args.get("capability_id")
        if not capability_id:
            return {"ok": False, "error": "capability_id is required"}

        res = self.lookup.check_capability_dependencies(capability_id)
        if res.ok:
            # Enhance with dependency resolver
            dep_res = self.dependency_resolver.resolve(capability_id)
            res.data.update(dep_res)
            return {"ok": True, "data": res.data}
        return {"ok": False, "error": res.error}

    def check_capability_permissions(self, args: dict[str, Any]) -> dict[str, Any]:
        """Check that required Android permissions are granted.

        Args:
            args: Dict with required key "capability_id"

        Returns:
            Dict with required_permissions, granted, missing, all_granted, permission_status
        """
        if not self._ensure_loaded():
            return {"ok": False, "error": "Failed to load registry"}

        capability_id = args.get("capability_id")
        if not capability_id:
            return {"ok": False, "error": "capability_id is required"}

        res = self.lookup.check_capability_permissions(capability_id)
        if res.ok:
            return {"ok": True, "data": res.data}
        return {"ok": False, "error": res.error}

    def get_execution_status(self, args: dict[str, Any]) -> dict[str, Any]:
        """Get execution status of a capability.

        Args:
            args: Dict with required key "capability_id"

        Returns:
            Dict with capability_id, registration_status, execution_status,
            verification_status, last_verified_at, executable, verified
        """
        if not self._ensure_loaded():
            return {"ok": False, "error": "Failed to load registry"}

        capability_id = args.get("capability_id")
        if not capability_id:
            return {"ok": False, "error": "capability_id is required"}

        res = self.lookup.get_execution_status(capability_id)
        if res.ok:
            return {"ok": True, "data": res.data}
        return {"ok": False, "error": res.error}

    def refresh_capability_status(self, args: dict[str, Any]) -> dict[str, Any]:
        """Refresh all capability statuses by reloading from disk.

        Args:
            args: Empty dict

        Returns:
            Dict with refreshed, capabilities count, and list of IDs
        """
        if not self._ensure_loaded():
            return {"ok": False, "error": "Failed to load registry"}

        res = self.lookup.refresh_capability_status()
        if res.ok:
            return {"ok": True, "data": res.data}
        return {"ok": False, "error": res.error}

    def get_metrics(self, args: dict[str, Any]) -> dict[str, Any]:
        """Get registry metrics calculated from actual records.

        Args:
            args: Empty dict

        Returns:
            Dict with full metrics including counts by category, status, etc.
        """
        if not self._ensure_loaded():
            return {"ok": False, "error": "Failed to load registry"}

        res = self.lookup.get_metrics()
        if res.ok:
            return {"ok": True, "data": res.data}
        return {"ok": False, "error": res.error}

    # ------------------------------------------------------------------ #
    # Operation registry
    # ------------------------------------------------------------------ #

    # The definitive list of operations - single source of truth
    OPERATIONS = {
        "list_capabilities": list_capabilities,
        "get_capability": get_capability,
        "search_capabilities": search_capabilities,
        "resolve_capability": resolve_capability,
        "check_capability_dependencies": check_capability_dependencies,
        "check_capability_permissions": check_capability_permissions,
        "get_execution_status": get_execution_status,
        "refresh_capability_status": refresh_capability_status,
        "get_metrics": get_metrics,
    }

    def get_operation_names(self) -> list[str]:
        """Get list of all operation names."""
        return list(self.OPERATIONS.keys())

    def dispatch(self, operation: str, args: dict[str, Any]) -> dict[str, Any]:
        """Dispatch an operation by name.

        Args:
            operation: Operation name
            args: Arguments for the operation

        Returns:
            Result dict with ok/error/data
        """
        if operation not in self.OPERATIONS:
            return {"ok": False, "error": f"Unknown operation: {operation}"}

        try:
            return self.OPERATIONS[operation](self, args)
        except Exception as e:
            return {"ok": False, "error": f"Operation {operation} failed: {e}"}


def create_operations_registry(registry_dir: str = REGISTRY_DIR) -> RegistryOperations:
    """Factory function to create a RegistryOperations instance."""
    return RegistryOperations(registry_dir)


# For backward compatibility and direct usage
def list_operations() -> list[str]:
    """Get list of all 9 operation names."""
    return [
        "list_capabilities",
        "get_capability",
        "search_capabilities",
        "resolve_capability",
        "check_capability_dependencies",
        "check_capability_permissions",
        "get_execution_status",
        "refresh_capability_status",
        "get_metrics",
    ]
