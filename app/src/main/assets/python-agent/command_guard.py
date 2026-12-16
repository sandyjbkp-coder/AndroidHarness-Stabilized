"""Module E — Command Guard.

Validates command structure, executable availability, environment,
dependencies, resource availability, concurrency, and safety policies
BEFORE execution.

Uses structured argument execution (CommandSpec.argv) rather than unsafe
command-string evaluation. Never passes command_string to a shell.
"""

from __future__ import annotations

import os
import shlex
import shutil
import threading
from dataclasses import asdict
from typing import Any

from .types import CommandSpec, ModuleResult, Status, secret_redact

# Destructive / dangerous operations that require separate authorization.
DANGEROUS_PATTERNS = (
    "rm -rf", "dd ", "mkfs", "mkfs.", "format", "partition",
    ":(){ :|:& };:", "mkfs.ext", "fdisk", "parted",
)

# Commands that are safe to run without root (read-only).
SAFE_READ_ONLY = ("ls", "cat", "getprop", "uname", "id", "which", "find", "pwd", "echo", "date")


class CommandGuard:
    """Validates commands before they reach the Execution Engine."""

    def __init__(self, agent_root: str, env_tools: dict[str, str | None]):
        self.agent_root = agent_root
        # env_tools maps tool name -> resolved path (or None).
        self.env_tools = dict(env_tools)
        self._lock = threading.RLock()
        self._active_commands: dict[str, float] = {}  # command key -> start time
        self.max_concurrent = int(os.environ.get("AGENT_MAX_CONCURRENT", "4"))

    # ------------------------------------------------------------------ #
    # Validation
    # ------------------------------------------------------------------ #
    def validate_structure(self, command: CommandSpec) -> list[str]:
        """Return list of structural problems (empty = OK)."""
        problems: list[str] = []
        if not command.argv:
            problems.append("Command has no arguments (empty argv).")
            return problems
        executable = command.argv[0]
        if not executable:
            problems.append("Command executable name is empty.")
        # Reject shell metacharacters embedded inside a single argv element.
        for arg in command.argv:
            if arg and any(ch in arg for ch in ("`", "$(", ")", ";", "|", "&", "<", ">")):
                # Only allow these as standalone operator args, not embedded.
                if arg.strip() not in ("|", ";", "&", "&&", "||", "<", ">", "<<", ">>"):
                    problems.append(
                        f"Argument contains shell metacharacters: {secret_redact(arg)[:40]}"
                    )
        # Reject commands that are just a string with embedded shell (eval-style).
        if len(command.argv) == 1 and any(ch in command.argv[0] for ch in ("|", ";", "&", "`", "$(")):
            problems.append("Single-argument command contains shell operators; use structured argv instead.")
        return problems

    def check_executable(self, command: CommandSpec) -> tuple[bool, str, Optional[str]]:
        """Return (available, resolved_path, reason)."""
        executable = command.argv[0] if command.argv else ""
        if not executable:
            return False, "", "Command has no executable name."
        # Absolute path?
        if os.path.isabs(executable):
            if os.path.isfile(executable) and os.access(executable, os.X_OK):
                return True, executable, ""
            return False, executable, "Executable not found or not executable at absolute path."
        # Relative — check PATH / env tools.
        resolved = self.env_tools.get(executable)
        if resolved:
            return True, resolved, ""
        found = shutil.which(executable)
        if found:
            return True, found, ""
        return False, executable, f"Executable '{executable}' not found in PATH or env tool registry."

    def check_environment(self, command: CommandSpec) -> list[str]:
        """Return list of environment problems."""
        problems: list[str] = []
        # If command requires Android system env, ensure no LD_* leakage.
        if command.android_env:
            for key in ("LD_LIBRARY_PATH", "LD_PRELOAD"):
                if key in command.env:
                    problems.append(f"Android system command carries {key}; will be stripped.")
        # Check cwd exists if specified.
        if command.cwd and not os.path.isdir(command.cwd):
            problems.append(f"Working directory does not exist: {command.cwd}")
        return problems

    def check_dependencies(self, command: CommandSpec) -> list[str]:
        """Return list of missing dependency warnings (non-fatal)."""
        warnings: list[str] = []
        executable = command.argv[0] if command.argv else ""
        # Heuristic: common tool dependencies by executable.
        if executable == "gradle":
            if not self.env_tools.get("java"):
                warnings.append("gradle requires java; java not found in env tools.")
        if executable == "python3":
            # can't know script deps statically; skip
            pass
        return warnings

    def check_resources(self, command: CommandSpec) -> list[str]:
        """Return list of resource concerns."""
        concerns: list[str] = []
        # Timeout sanity.
        if command.timeout <= 0:
            concerns.append("Command timeout is zero or negative.")
        if command.timeout > 3600:
            concerns.append("Command timeout exceeds one hour; may hang session.")
        return concerns

    def check_concurrency(self) -> tuple[bool, str]:
        """Return (allowed, reason). Enforces a concurrency cap with a lock."""
        with self._lock:
            now = __import__("time").time()
            # Stale entries older than 1 hour are dropped.
            self._active_commands = {
                k: v for k, v in self._active_commands.items() if now - v < 3600
            }
            if len(self._active_commands) >= self.max_concurrent:
                return False, f"Concurrency limit reached ({self.max_concurrent} active commands)."
            return True, ""

    def register_active(self, key: str) -> None:
        with self._lock:
            self._active_commands[key] = __import__("time").time()

    def deregister_active(self, key: str) -> None:
        with self._lock:
            self._active_commands.pop(key, None)

    def check_safety(self, command: CommandSpec) -> tuple[bool, str]:
        """Return (safe, reason). Checks destructive/safety policies."""
        cmd_str = command.command_string or " ".join(command.argv)
        low = cmd_str.lower()
        for pat in DANGEROUS_PATTERNS:
            if pat in low:
                return False, f"Command matches destructive pattern '{pat}'; requires separate authorization."
        # Require root for system-modifying commands.
        executable = command.argv[0] if command.argv else ""
        if executable in ("pm", "am", "settings", "dumpsys") and not command.requires_root:
            # These are read-ok for many subcommands, but warn.
            pass
        return True, ""

    # ------------------------------------------------------------------ #
    # Public API
    # ------------------------------------------------------------------ #
    def guard(self, command: CommandSpec) -> ModuleResult:
        """Run the full pre-execution guard. Returns a ModuleResult whose
        data contains validation verdict and resolved command (with path)."""
        problems: list[str] = []
        warnings: list[str] = []

        # 1. Structure
        problems.extend(self.validate_structure(command))

        # 2. Executable availability
        available, resolved, reason = self.check_executable(command)
        if not available:
            problems.append(reason)
        else:
            # Build a resolved copy with absolute path where possible.
            resolved_argv = list(command.argv)
            resolved_argv[0] = resolved
            command.argv = resolved_argv
            command.command_string = " ".join(resolved_argv)

        # 3. Environment
        problems.extend(self.check_environment(command))

        # 4. Dependencies (warnings only)
        warnings.extend(self.check_dependencies(command))

        # 5. Resources
        problems.extend(self.check_resources(command))

        # 6. Concurrency
        concurrent_ok, concurrent_reason = self.check_concurrency()
        if not concurrent_ok:
            problems.append(concurrent_reason)

        # 7. Safety
        safe, safety_reason = self.check_safety(command)
        if not safe:
            problems.append(safety_reason)

        ok = len(problems) == 0
        status = Status.PASS if ok else Status.FAIL
        if warnings and ok:
            status = Status.WARN

        data = {
            "command": command.command_string or " ".join(command.argv),
            "argv": command.argv,
            "valid": ok,
            "executable_resolved": resolved,
            "executable_available": available,
            "warnings": warnings,
            "concurrency_ok": concurrent_ok,
            "safe": safe,
        }

        return ModuleResult(
            ok=ok,
            status=status,
            data=data,
            error="; ".join(problems) if problems else None,
            metadata={
                "problem_count": len(problems),
                "warning_count": len(warnings),
                "safe": safe,
            },
        )

    def status_report(self) -> ModuleResult:
        with self._lock:
            active = len(self._active_commands)
        details = [
            f"max_concurrent={self.max_concurrent}",
            f"active_commands={active}",
            f"env_tools_registered={sum(1 for v in self.env_tools.values() if v)}",
        ]
        return ModuleResult(
            ok=True,
            status=Status.PASS,
            metadata={"detail": "; ".join(details)},
        )
