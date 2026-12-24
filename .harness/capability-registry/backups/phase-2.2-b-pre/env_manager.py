"""Module A — Environment Manager.

Resolves actual installation paths, validates environment variables,
detects available tools, detects chroot context, and never hardcodes
installation paths. Does not assume a configured tool is installed.
"""

from __future__ import annotations

import os
import shutil
import subprocess
from dataclasses import dataclass, field
from typing import Optional

from .types import ModuleResult, Status


@dataclass
class Environment:
    """Resolved, validated environment snapshot."""

    chroot_root: Optional[str] = None
    chroot_active: bool = False
    root_available: bool = False
    root_uid: Optional[int] = None
    android_sdk_root: Optional[str] = None
    java_home: Optional[str] = None
    gradle_home: Optional[str] = None
    python_bin: Optional[str] = None
    node_bin: Optional[str] = None
    git_bin: Optional[str] = None
    clang_bin: Optional[str] = None
    su_bin: Optional[str] = None
    agent_root: Optional[str] = None
    memory_root: Optional[str] = None
    log_dir: Optional[str] = None
    tools: dict[str, Optional[str]] = field(default_factory=dict)
    env_vars: dict[str, str] = field(default_factory=dict)
    validation_errors: list[str] = field(default_factory=list)


class EnvironmentManager:
    """Resolves and validates the execution environment without hardcoding."""

    # Candidate locations for the chroot rootfs (checked in order).
    CHROOT_CANDIDATES = [
        "/data/local/tmp/moto-linux-env/rootfs",
        "/data/local/tmp/linux-env/rootfs",
        "/data/local/tmp/chroot/rootfs",
        "/opt/chroot/rootfs",
    ]

    # Candidate agent roots relative to this file's workspace.
    AGENT_ROOT_CANDIDATES = [
        os.environ.get("AGENT_ROOT", ""),
        "/storage/emulated/0/.harness",
    ]

    # Required tools and hints for where they might live.
    TOOL_HINTS = {
        "bash": ["/system/bin/bash", "/bin/bash", "/usr/bin/bash"],
        "python3": ["/system/bin/python3", "/bin/python3", "/usr/bin/python3"],
        "node": ["/bin/node", "/usr/bin/node"],
        "git": ["/bin/git", "/usr/bin/git"],
        "gradle": ["/bin/gradle", "/usr/bin/gradle", "/opt/gradle/bin/gradle"],
        "java": ["/bin/java", "/usr/bin/java"],
        "clang": ["/bin/clang", "/usr/bin/clang"],
        "su": ["/system/bin/su", "/sbin/su", "/bin/su"],
    }

    def __init__(self, agent_root: Optional[str] = None):
        self.agent_root = agent_root or self._detect_agent_root()
        self.env = Environment()

    # ------------------------------------------------------------------ #
    # Detection
    # ------------------------------------------------------------------ #
    def _detect_agent_root(self) -> str:
        for candidate in self.AGENT_ROOT_CANDIDATES:
            if candidate and self._is_agent_root(candidate):
                return candidate
        # Fallback: parent of this package's parent (.harness).
        here = os.path.dirname(os.path.abspath(__file__))  # .../.harness/agent
        harness_root = os.path.dirname(here)  # .../.harness
        if self._is_agent_root(harness_root):
            return harness_root
        return os.getcwd()

    @staticmethod
    def _is_agent_root(path: str) -> bool:
        if not path or not os.path.isdir(path):
            return False
        return (
            os.path.isfile(os.path.join(path, "agent.py"))
            or os.path.isdir(os.path.join(path, "agent"))
            or os.path.isdir(os.path.join(path, "memory"))
        )

    def _detect_chroot(self) -> Optional[str]:
        for candidate in self.CHROOT_CANDIDATES:
            if os.path.isdir(candidate) and os.path.isfile(
                os.path.join(candidate, "bin", "bash")
            ):
                return candidate
        return None

    def _is_root(self) -> bool:
        try:
            return os.geteuid() == 0
        except AttributeError:
            # os.geteuid unavailable; fall back to id command.
            try:
                out = subprocess.run(
                    ["id", "-u"], capture_output=True, text=True, timeout=5
                ).stdout.strip()
                return out == "0"
            except Exception:
                return False

    def _find_tool(self, name: str, hints: list[str]) -> Optional[str]:
        # 1. Explicit hint paths.
        for hint in hints:
            if hint and os.path.isfile(hint) and os.access(hint, os.X_OK):
                return hint
        # 2. PATH lookup.
        found = shutil.which(name)
        if found:
            return found
        return None

    def _validate_env_var(self, key: str) -> Optional[str]:
        """Return the value if set and non-empty, else None."""
        val = os.environ.get(key)
        if not val:
            return None
        return val

    # ------------------------------------------------------------------ #
    # Public API
    # ------------------------------------------------------------------ #
    def resolve(self) -> ModuleResult:
        """Resolve and validate the full environment. Returns a ModuleResult
        whose data is an Environment instance."""
        env = Environment()

        # Agent root
        env.agent_root = self.agent_root
        env.memory_root = os.path.join(self.agent_root, "memory")
        env.log_dir = os.path.join(self.agent_root, "logs")

        # Chroot detection
        env.chroot_root = self._detect_chroot()
        env.chroot_active = env.chroot_root is not None
        # Also consider CHROOT_ROOT env var if it points at a real dir.
        chroot_env = os.environ.get("CHROOT_ROOT")
        if chroot_env and os.path.isdir(chroot_env):
            env.chroot_root = chroot_env
            env.chroot_active = True

        # Root availability
        env.root_available = self._is_root()
        env.su_bin = self._find_tool("su", self.TOOL_HINTS["su"])
        try:
            out = subprocess.run(
                ["id", "-u"], capture_output=True, text=True, timeout=5
            )
            env.root_uid = int(out.stdout.strip()) if out.stdout.strip().isdigit() else None
        except Exception:
            env.root_uid = None

        # Tool discovery (never assume installed)
        for tool, hints in self.TOOL_HINTS.items():
            if tool == "su":
                continue
            env.tools[tool] = self._find_tool(tool, hints)

        # Specific important tools
        env.python_bin = env.tools.get("python3")
        env.node_bin = env.tools.get("node")
        env.git_bin = env.tools.get("git")
        env.gradle_home = self._derive_gradle_home(env.tools.get("gradle"))
        env.java_home = self._derive_java_home(env.tools.get("java"))
        env.clang_bin = env.tools.get("clang")

        # Env vars that matter (validated, not assumed)
        for key in (
            "CHROOT_ROOT",
            "ANDROID_SDK_ROOT",
            "ANDROID_HOME",
            "JAVA_HOME",
            "GRADLE_HOME",
            "AGENT_ROOT",
            "MEMORY_ROOT",
            "AGENT_LOG_DIR",
            "AGENT_LOG_LEVEL",
            "AGENT_DRY_RUN",
            "AGENT_SAFETY_STRICT",
            "PATH",
        ):
            val = self._validate_env_var(key)
            if val is not None:
                env.env_vars[key] = val

        # Validation
        errors: list[str] = []
        if not env.root_available:
            errors.append("Root access not available; root/system operations disabled.")
        if not env.su_bin:
            errors.append("su binary not found; cannot elevate to root.")
        if env.chroot_root is None:
            errors.append("No chroot rootfs detected; chroot context unavailable.")
        if env.python_bin is None:
            errors.append("python3 not found; Python-based modules may be unavailable.")
        env.validation_errors = errors

        self.env = env

        status = Status.PASS if not errors else Status.WARN
        return ModuleResult(
            ok=len(errors) == 0,
            status=status,
            data=env,
            error=errors[0] if errors else None,
            metadata={
                "chroot_root": env.chroot_root,
                "chroot_active": env.chroot_active,
                "root_available": env.root_available,
                "tools_found": {
                    k: v is not None for k, v in env.tools.items()
                },
                "validation_errors": errors,
            },
        )

    @staticmethod
    def _derive_gradle_home(gradle_bin: Optional[str]) -> Optional[str]:
        if not gradle_bin:
            return None
        # gradle bin is usually <gradle_home>/bin/gradle
        p = os.path.dirname(os.path.dirname(os.path.abspath(gradle_bin)))
        return p if os.path.isdir(p) else None

    @staticmethod
    def _derive_java_home(java_bin: Optional[str]) -> Optional[str]:
        if not java_bin:
            return None
        p = os.path.dirname(os.path.dirname(os.path.abspath(java_bin)))
        return p if os.path.isdir(p) else None

    def status_report(self) -> ModuleResult:
        """Return a ComponentStatus-style result for the environment."""
        res = self.resolve()
        env = res.data if res.data else Environment()
        details = []
        if env.chroot_root:
            details.append(f"chroot={env.chroot_root}")
        else:
            details.append("chroot=not detected")
        details.append(f"root={'yes' if env.root_available else 'no'}")
        details.append(f"su={env.su_bin or 'not found'}")
        details.append(f"python3={env.python_bin or 'not found'}")
        details.append(f"gradle={env.tools.get('gradle') or 'not found'}")
        details.append(f"java={env.tools.get('java') or 'not found'}")
        if env.validation_errors:
            details.append("errors: " + "; ".join(env.validation_errors))

        return ModuleResult(
            ok=res.ok,
            status=res.status,
            data=env,
            error=res.error,
            metadata={"detail": "; ".join(details)},
        )
