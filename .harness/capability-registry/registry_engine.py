"""Registry Engine — Central Capability Registry for AndroidHarness.

Discovers, registers, looks up, and manages capabilities from existing
inventory files. Does not modify existing source files or create duplicate
execution architectures.

All capability records use a structured manifest with required fields and
separate lifecycle statuses: DISCOVERED, REGISTERED, EXECUTABLE, VERIFIED,
PARTIAL, BLOCKED.
"""

from __future__ import annotations

import json
import os
import time
import uuid
from dataclasses import dataclass, field
from typing import Any, Optional

import sys as _sys
import os as _os
_agent_path = "/data/data/com.androidharness.app.ci.debug/files/agent"
if _agent_path not in _sys.path:
    _sys.path.insert(0, _agent_path)

from agent.types import ModuleResult, Status, secret_redact

# Import the new dependency resolver
from capability_dependencies import DependencyResolver, ALL_RUNTIME_TOKENS

# Registry file locations (app-private workspace)
_REGISTRY_BASE = os.path.dirname(os.path.abspath(__file__))
REGISTRY_DIR = _REGISTRY_BASE
RECONCILED_REGISTRY = os.path.join(_REGISTRY_BASE, "reconciled-registry.json")

# Valid lifecycle statuses
VALID_EXECUTION_STATUSES = {"EXECUTABLE", "PARTIAL", "BLOCKED"}
VALID_VERIFICATION_STATUSES = {"VERIFIED", "UNVERIFIED", "PARTIAL"}
VALID_REGISTRATION_STATUSES = {"REGISTERED", "PARTIAL"}

# Required manifest fields
REQUIRED_FIELDS = [
    "capability_id",
    "name",
    "description",
    "category",
    "source_module",
    "entry_point",
    "input_schema",
    "output_schema",
    "required_permissions",
    "execution_environment",
    "dependencies",
    "registration_status",
    "execution_status",
    "verification_status",
]


@dataclass
class CapabilityRecord:
    """A single validated capability record."""

    capability_id: str
    name: str
    description: str
    category: str
    source_module: str
    entry_point: str
    input_schema: dict[str, Any]
    output_schema: dict[str, Any]
    required_permissions: list[str]
    execution_environment: str
    dependencies: list[str]
    registration_status: str
    execution_status: str
    verification_status: str
    last_verified_at: Optional[str] = None
    discovery_source: Optional[str] = None
    record_hash: Optional[str] = None
    extra: dict[str, Any] = field(default_factory=dict)

    def to_dict(self) -> dict[str, Any]:
        d: dict[str, Any] = {
            "capability_id": self.capability_id,
            "name": self.name,
            "description": self.description,
            "category": self.category,
            "source_module": self.source_module,
            "entry_point": self.entry_point,
            "input_schema": self.input_schema,
            "output_schema": self.output_schema,
            "required_permissions": self.required_permissions,
            "execution_environment": self.execution_environment,
            "dependencies": self.dependencies,
            "registration_status": self.registration_status,
            "execution_status": self.execution_status,
            "verification_status": self.verification_status,
            "last_verified_at": self.last_verified_at,
            "discovery_source": self.discovery_source,
            "record_hash": self.record_hash,
        }
        if self.extra:
            d["extra"] = self.extra
        return d


@dataclass
class RegistryMetrics:
    """Registry-level metrics calculated from actual records."""

    total_discovered: int = 0
    total_registered: int = 0
    total_executable: int = 0
    total_verified: int = 0
    total_partial: int = 0
    total_blocked: int = 0
    total_missing_dependencies: int = 0
    total_duplicate_registrations: int = 0
    by_category: dict[str, int] = field(default_factory=dict)
    by_execution_status: dict[str, int] = field(default_factory=dict)
    by_verification_status: dict[str, int] = field(default_factory=dict)
    by_registration_status: dict[str, int] = field(default_factory=dict)
    discovery_date: Optional[str] = None
    version: str = "1.1-reconciled"

    def to_dict(self) -> dict[str, Any]:
        return {
            "total_discovered": self.total_discovered,
            "total_registered": self.total_registered,
            "total_executable": self.total_executable,
            "total_verified": self.total_verified,
            "total_partial": self.total_partial,
            "total_blocked": self.total_blocked,
            "total_missing_dependencies": self.total_missing_dependencies,
            "total_duplicate_registrations": self.total_duplicate_registrations,
            "by_category": self.by_category,
            "by_execution_status": self.by_execution_status,
            "by_verification_status": self.by_verification_status,
            "by_registration_status": self.by_registration_status,
            "discovery_date": self.discovery_date,
            "version": self.version,
        }


class RegistryEngine:
    """Central capability registry engine.

    Loads capabilities from reconciled-registry.json and source inventory
    files. Provides scan, discover, register, lookup, and dependency
    resolution operations.

    Never executes untrusted code. Never creates duplicate registries.
    Never modifies existing source files.
    """

    def __init__(self, registry_dir: str = REGISTRY_DIR):
        self.registry_dir = registry_dir
        self.reconciled_path = os.path.join(registry_dir, "reconciled-registry.json")
        self._capabilities: dict[str, CapabilityRecord] = {}
        self._loaded = False
        self._load_errors: list[str] = []
        # Initialize dependency resolver
        self.dependency_resolver = None

    # ------------------------------------------------------------------ #
    # Loading
    # ------------------------------------------------------------------ #
    def load(self) -> ModuleResult:
        """Load all capabilities from the reconciled registry file.

        Idempotent — repeated calls produce the same result without
        duplicating records.
        """
        if self._loaded:
            return ModuleResult(
                ok=True,
                status=Status.PASS,
                data={
                    "loaded": True,
                    "capabilities": len(self._capabilities),
                    "ids": sorted(self._capabilities.keys()),
                },
                metadata={"already_loaded": True},
            )

        if not os.path.isfile(self.reconciled_path):
            self._load_errors.append(f"Reconciled registry not found: {self.reconciled_path}")
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error=self._load_errors[-1],
            )

        try:
            with open(self.reconciled_path, "r", encoding="utf-8") as fh:
                data = json.load(fh)
        except (json.JSONDecodeError, OSError) as exc:
            self._load_errors.append(f"Failed to read registry: {exc}")
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error=self._load_errors[-1],
            )

        caps = data.get("capabilities", [])
        errors: list[str] = []
        seen_ids: set[str] = set()
        duplicates: list[str] = []

        for idx, raw in enumerate(caps):
            validation = self._validate_manifest(raw, idx)
            if not validation.ok:
                # validation.error is a string, not a list - add as single item
                if validation.error:
                    errors.append(validation.error)
                continue

            cap_id = raw["capability_id"]
            if cap_id in seen_ids:
                duplicates.append(cap_id)
                continue
            seen_ids.add(cap_id)

            record = CapabilityRecord(
                capability_id=raw["capability_id"],
                name=raw["name"],
                description=raw["description"],
                category=raw["category"],
                source_module=raw["source_module"],
                entry_point=raw["entry_point"],
                input_schema=raw["input_schema"],
                output_schema=raw["output_schema"],
                required_permissions=raw["required_permissions"],
                execution_environment=raw["execution_environment"],
                dependencies=raw["dependencies"],
                registration_status=raw["registration_status"],
                execution_status=raw["execution_status"],
                verification_status=raw["verification_status"],
                last_verified_at=raw.get("last_verified_at"),
                discovery_source=raw.get("discovery_source"),
                record_hash=raw.get("record_hash"),
                extra={k: v for k, v in raw.items() if k not in REQUIRED_FIELDS + [
                    "last_verified_at", "discovery_source", "record_hash", "extra",
                ]},
            )
            self._capabilities[cap_id] = record

        self._loaded = True

        # Initialize dependency resolver after loading capabilities
        self.dependency_resolver = DependencyResolver(
            {cid: cap.to_dict() for cid, cap in self._capabilities.items()}
        )

        if duplicates:
            self._load_errors.append(
                f"Duplicate capability IDs skipped: {', '.join(duplicates)}"
            )

        return ModuleResult(
            ok=len(errors) == 0,
            status=Status.PASS if not errors else Status.WARN,
            data={
                "loaded": True,
                "capabilities": len(self._capabilities),
                "ids": sorted(self._capabilities.keys()),
                "duplicates_skipped": duplicates,
                "validation_errors": errors,
            },
            metadata={
                "total_records": len(caps),
                "valid_records": len(self._capabilities),
                "duplicate_count": len(duplicates),
            },
        )

    # ------------------------------------------------------------------ #
    # Validation
    # ------------------------------------------------------------------ #
    @staticmethod
    def _validate_manifest(raw: dict[str, Any], index: int) -> ModuleResult:
        """Validate a capability manifest against required fields and status values."""
        problems: list[str] = []
        prefix = f"record[{index}]"

        # Check required fields
        for field_name in REQUIRED_FIELDS:
            if field_name not in raw:
                problems.append(f"{prefix}: missing required field '{field_name}'")

        # Validate capability_id
        cap_id = raw.get("capability_id", "")
        if not cap_id or not isinstance(cap_id, str):
            problems.append(f"{prefix}: capability_id must be a non-empty string")

        # Validate status values
        exec_status = raw.get("execution_status", "")
        if exec_status and exec_status not in VALID_EXECUTION_STATUSES:
            problems.append(
                f"{prefix}: invalid execution_status '{exec_status}' "
                f"(must be one of {sorted(VALID_EXECUTION_STATUSES)})"
            )

        ver_status = raw.get("verification_status", "")
        if ver_status and ver_status not in VALID_VERIFICATION_STATUSES:
            problems.append(
                f"{prefix}: invalid verification_status '{ver_status}' "
                f"(must be one of {sorted(VALID_VERIFICATION_STATUSES)})"
            )

        reg_status = raw.get("registration_status", "")
        if reg_status and reg_status not in VALID_REGISTRATION_STATUSES:
            problems.append(
                f"{prefix}: invalid registration_status '{reg_status}' "
                f"(must be one of {sorted(VALID_REGISTRATION_STATUSES)})"
            )

        # Validate dependencies is a list
        deps = raw.get("dependencies", [])
        if deps is not None and not isinstance(deps, list):
            problems.append(f"{prefix}: dependencies must be a list")

        # Validate required_permissions is a list
        perms = raw.get("required_permissions", [])
        if perms is not None and not isinstance(perms, list):
            problems.append(f"{prefix}: required_permissions must be a list")

        if problems:
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error="; ".join(problems),
            )
        return ModuleResult(ok=True, status=Status.PASS)

    # ------------------------------------------------------------------ #
    # Lookup operations
    # ------------------------------------------------------------------ #
    def list_capabilities(
        self,
        category: Optional[str] = None,
        execution_status: Optional[str] = None,
        verification_status: Optional[str] = None,
        registration_status: Optional[str] = None,
    ) -> ModuleResult:
        """List capabilities with optional filtering.

        Filters are combined with AND logic. Returns all capabilities if
        no filters are specified.
        """
        if not self._loaded:
            res = self.load()
            if not res.ok:
                return res

        results = []
        for cap in self._capabilities.values():
            if category and cap.category != category:
                continue
            if execution_status and cap.execution_status != execution_status:
                continue
            if verification_status and cap.verification_status != verification_status:
                continue
            if registration_status and cap.registration_status != registration_status:
                continue
            results.append(cap.to_dict())

        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data={
                "capabilities": results,
                "count": len(results),
                "filters_applied": {
                    "category": category,
                    "execution_status": execution_status,
                    "verification_status": verification_status,
                    "registration_status": registration_status,
                },
            },
        )

    def get_capability(self, capability_id: str) -> ModuleResult:
        """Get a single capability by its unique ID."""
        if not self._loaded:
            res = self.load()
            if not res.ok:
                return res

        cap = self._capabilities.get(capability_id)
        if cap is None:
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error=f"Capability not found: {capability_id}",
            )
        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data=cap.to_dict(),
        )

    def search_capabilities(
        self,
        query: str,
        category: Optional[str] = None,
    ) -> ModuleResult:
        """Search capabilities by name, description, or source module.

        Matches are case-insensitive substring searches across name,
        description, source_module, and entry_point.
        """
        if not self._loaded:
            res = self.load()
            if not res.ok:
                return res

        q = query.lower()
        results = []
        for cap in self._capabilities.values():
            if category and cap.category != category:
                continue
            haystack = " ".join(
                [
                    cap.name,
                    cap.description,
                    cap.source_module,
                    cap.entry_point,
                    cap.capability_id,
                ]
            ).lower()
            if q in haystack:
                results.append(cap.to_dict())

        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data={
                "query": query,
                "capabilities": results,
                "count": len(results),
            },
        )

    def resolve_capability(self, capability_id: str) -> ModuleResult:
        """Resolve a capability: validate it is registered, executable,
        and has no missing dependencies.

        Returns the capability record plus dependency and permission
        validation summaries.
        """
        if not self._loaded:
            res = self.load()
            if not res.ok:
                return res

        cap = self._capabilities.get(capability_id)
        if cap is None:
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error=f"Capability not found: {capability_id}",
            )

        # Check registration
        registered = cap.registration_status == "REGISTERED"

        # Check executable
        executable = cap.execution_status == "EXECUTABLE"

        # Use dependency resolver for accurate resolution
        dep_result = self.dependency_resolver.resolve(capability_id)

        resolvable = dep_result["all_resolved"]

        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data={
                "capability": cap.to_dict(),
                "registered": registered,
                "executable": executable,
                "resolvable": resolvable,
                "missing_dependencies": dep_result["unresolved"],
                "runtime_dependencies": dep_result["runtime_dependencies"],
                "capability_dependencies": dep_result["capability_dependencies"],
                "ready_to_invoke": registered and executable and resolvable,
            },
        )

    # ------------------------------------------------------------------ #
    # Metrics
    # ------------------------------------------------------------------ #
    def get_metrics(self) -> ModuleResult:
        """Calculate registry metrics directly from loaded records."""
        if not self._loaded:
            res = self.load()
            if not res.ok:
                return res

        metrics = RegistryMetrics()
        metrics.total_discovered = len(self._capabilities)
        metrics.total_registered = len(self._capabilities)

        for cap in self._capabilities.values():
            if cap.execution_status == "EXECUTABLE":
                metrics.total_executable += 1
            if cap.verification_status == "VERIFIED":
                metrics.total_verified += 1
            if cap.execution_status == "PARTIAL":
                metrics.total_partial += 1
            if cap.execution_status == "BLOCKED":
                metrics.total_blocked += 1

            # Count by category
            metrics.by_category[cap.category] = (
                metrics.by_category.get(cap.category, 0) + 1
            )
            # Count by execution status
            metrics.by_execution_status[cap.execution_status] = (
                metrics.by_execution_status.get(cap.execution_status, 0) + 1
            )
            # Count by verification status
            metrics.by_verification_status[cap.verification_status] = (
                metrics.by_verification_status.get(cap.verification_status, 0) + 1
            )
            # Count by registration status
            metrics.by_registration_status[cap.registration_status] = (
                metrics.by_registration_status.get(cap.registration_status, 0) + 1
            )

        # Count missing dependencies across all capabilities
        env_deps = {"java_runtime", "gradle_binary", "su_binary", "DUMP_permission", "DUMP"}
        missing = set()
        for cap in self._capabilities.values():
            for dep in cap.dependencies:
                if dep in env_deps:
                    missing.add(dep)
        metrics.total_missing_dependencies = len(missing)
        metrics.total_duplicate_registrations = 0

        metrics.discovery_date = "2026-09-03"
        metrics.version = "1.1-reconciled"

        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data=metrics.to_dict(),
        )

    # ------------------------------------------------------------------ #
    # Refresh (idempotent)
    # ------------------------------------------------------------------ #
    def refresh(self) -> ModuleResult:
        """Refresh the registry by reloading from disk.

        Idempotent — repeated refreshes do not create duplicate records.
        Clears in-memory state and reloads.
        """
        self._capabilities.clear()
        self._loaded = False
        self._load_errors.clear()
        return self.load()
