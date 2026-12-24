"""Capability Dependencies — Two-tier dependency resolver for AndroidHarness.

Resolves both capability-level dependencies (other registered capabilities) and
runtime/environment dependencies (system binaries, permissions, environment tokens).

Does NOT execute untrusted code. Does NOT automatically install dependencies.
"""

from __future__ import annotations

import json
import os
import sys
from typing import Any

# Import path setup
_agent_path = "/data/data/com.androidharness.app.ci.debug/files/agent"
if _agent_path not in sys.path:
    sys.path.insert(0, _agent_path)

from agent.types import ModuleResult, Status


# Runtime dependency tokens that are environment-level (not capability IDs)
# These come from dependency-map.json and execution-pathway-map.json
RUNTIME_DEPENDENCY_TOKENS = {
    # System/environment dependencies
    "java_runtime",
    "gradle_binary",
    "su_binary",
    "DUMP_permission",
    "DUMP",
    # Binary/executable tokens from execution pathways
    "linker64_wrapper",
    "python3.14",
    "am_binary",
    "pm_binary",
    "git_binary",
    "curl_binary",
    "node_binary",
    # Bridge/service tokens
    "browser_automation_bridge",
    "file_operation_bridge",
    "http_network_bridge",
    "git_bridge",
    "gradle_execution_bridge",
    "shell_execution_bridge",
    "shell_bridge",
    "compose_ui_bridge",
    "logcat_access",
    "apk_analysis_engine",
    "marketing_bridge",
    "code_analysis_bridge",
    "debugging_bridge",
    "test_bridge",
    "task_planning_bridge",
    "env_status_bridge",
    "doctor_bridge",
    "retrieval_guard",
    "command_guard",
    "failure_guard",
    "memory_engine",
    "execution_engine",
    "planner",
    "session_memory",
    "failure_log",
    "command_log",
    "failure_type_taxonomy",
    "repair_playbook",
    "persistent_memory_storage",
    "jsonl_bridge",
    "jsonl_protocol",
    "budget_tracking",
    "executable_lookup",
    "path_validation",
    "shell_metacharacter_check",
    "tool_availability_check",
    "path_detection",
    "device_context_capture",
    "environment_detection",
    "input_output_handling",
    "command_line_interface",
    "per_component_status",
    "risk_assessment",
    "task_breakdown",
    "dependency_analysis",
    "ADAPTION_API_KEY",
}

# Additional tokens from skill definitions
SKILL_SPECIFIC_TOKENS = {
    "am_binary",
    "pm_binary",
    "logcat_access",
    "gradle_execution_bridge",
    "compose_ui_bridge",
    "browser_automation_bridge",
    "http_network_bridge",
    "git_binary",
    "git_bridge",
    "env_status_bridge",
    "shell_bridge",
    "shell_execution_bridge",
    "code_analysis_bridge",
    "debugging_bridge",
    "test_bridge",
    "http_network_bridge",
    "task_planning_bridge",
    "ADAPTION_API_KEY",
}

# Combined set of all known runtime tokens
ALL_RUNTIME_TOKENS = RUNTIME_DEPENDENCY_TOKENS | SKILL_SPECIFIC_TOKENS


class DependencyResolver:
    """Resolves capability dependencies into capability IDs and runtime tokens.

    Two-tier resolution:
    1. Capability dependencies - IDs that exist in the registry
    2. Runtime dependencies - tokens that must be available in the environment
    """

    def __init__(self, registry: dict[str, dict], runtime_tokens: set[str] = None):
        """Initialize with registry and optional additional runtime tokens.

        Args:
            registry: Dictionary of capability_id -> capability dict
            runtime_tokens: Optional additional runtime tokens beyond built-ins
        """
        self.registry = registry
        self.registry_ids = set(registry.keys())
        self.runtime_tokens = (runtime_tokens or set()) | ALL_RUNTIME_TOKENS

    def resolve(self, capability_id: str) -> dict[str, Any]:
        """Resolve all dependencies for a capability.

        Returns a dict with:
        - capability_dependencies: List of capability IDs found in registry
        - runtime_dependencies: List of runtime tokens resolved
        - unresolved: List of tokens not found in either registry or runtime
        - all_resolved: True if no unresolved dependencies
        - dependency_status: "RESOLVED" | "PARTIAL"
        """
        cap = self.registry.get(capability_id)
        if not cap:
            return {
                "capability_id": capability_id,
                "capability_dependencies": [],
                "runtime_dependencies": [],
                "unresolved": [],
                "all_resolved": False,
                "dependency_status": "UNKNOWN",
                "detail": f"Capability not found: {capability_id}",
            }

        # Handle both dict and CapabilityRecord objects
        if hasattr(cap, 'to_dict'):
            deps = cap.dependencies
        else:
            deps = cap.get("dependencies", [])
        capability_deps = []
        runtime_deps = []
        unresolved = []

        for dep in deps:
            if dep in self.registry_ids:
                capability_deps.append(dep)
            elif dep in self.runtime_tokens:
                runtime_deps.append(dep)
            else:
                unresolved.append(dep)

        all_resolved = len(unresolved) == 0
        status = "RESOLVED" if all_resolved else "PARTIAL"

        return {
            "capability_id": capability_id,
            "capability_dependencies": capability_deps,
            "runtime_dependencies": runtime_deps,
            "unresolved": unresolved,
            "all_resolved": all_resolved,
            "dependency_status": status,
            "detail": (
                "All dependencies resolved"
                if all_resolved
                else f"Unresolved: {', '.join(unresolved)}"
            ),
        }

    def resolve_all(self) -> dict[str, dict[str, Any]]:
        """Resolve dependencies for all capabilities in the registry.

        Returns a dict mapping capability_id to resolution result.
        """
        return {cid: self.resolve(cid) for cid in self.registry_ids}

    def get_missing_runtime_tokens(self) -> set[str]:
        """Get all runtime tokens that are referenced but not in runtime_tokens set."""
        missing = set()
        for cap in self.registry.values():
            for dep in cap.get("dependencies", []):
                if dep not in self.registry_ids and dep not in self.runtime_tokens:
                    missing.add(dep)
        return missing

    def get_all_runtime_tokens_referenced(self) -> set[str]:
        """Get all runtime tokens referenced across all capabilities."""
        tokens = set()
        for cap in self.registry.values():
            for dep in cap.get("dependencies", []):
                if dep not in self.registry_ids:
                    tokens.add(dep)
        return tokens


def load_runtime_tokens_from_dependency_map(map_path: str) -> set[str]:
    """Load runtime tokens from dependency-map.json.

    Args:
        map_path: Path to dependency-map.json

    Returns:
        Set of runtime dependency tokens
    """
    tokens = set()
    if not os.path.isfile(map_path):
        return tokens

    try:
        with open(map_path, "r", encoding="utf-8") as f:
            data = json.load(f)

        # Extract from runtime_dependencies section
        for dep in data.get("runtime_dependencies", []):
            tokens.add(dep.get("dependency_id", ""))

        # Extract from capability_dependencies that are not in registry
        for dep in data.get("capability_dependencies", []):
            dep_id = dep.get("dependency_id", "")
            # We can't easily distinguish, but if it's in our known runtime tokens
            if dep_id in ALL_RUNTIME_TOKENS:
                tokens.add(dep_id)

    except (json.JSONDecodeError, OSError):
        pass

    return tokens


def create_resolver_from_files(
    registry_path: str,
    dependency_map_path: str = None,
    execution_pathway_path: str = None,
) -> DependencyResolver:
    """Create a DependencyResolver from registry and optional dependency map files.

    Args:
        registry_path: Path to reconciled-registry.json
        dependency_map_path: Optional path to dependency-map.json
        execution_pathway_path: Optional path to execution-pathway-map.json

    Returns:
        Initialized DependencyResolver
    """
    with open(registry_path, "r", encoding="utf-8") as f:
        registry_data = json.load(f)

    registry = {c["capability_id"]: c for c in data.get("capabilities", [])}

    runtime_tokens = set(ALL_RUNTIME_TOKENS)

    if dependency_map_path and os.path.isfile(dependency_map_path):
        runtime_tokens.update(load_runtime_tokens_from_dependency_map(dependency_map_path))

    if execution_pathway_path and os.path.isfile(execution_pathway_path):
        try:
            with open(execution_pathway_path, "r", encoding="utf-8") as f:
                data = json.load(f)
            for pathway in data.get("pathways", []):
                for cmd in pathway.get("executable_commands", []):
                    runtime_tokens.add(cmd)
        except (json.JSONDecodeError, OSError):
            pass

    return DependencyResolver(registry, runtime_tokens)
