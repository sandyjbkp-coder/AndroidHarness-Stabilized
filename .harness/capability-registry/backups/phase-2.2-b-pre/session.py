"""Module B — Session Initialization.

Loads Agent identity and rules, user preferences, device and project
context, failure patterns and repair knowledge, creates a session ID, and
produces a SessionContext threaded through the lifecycle.

Safety rules:
- Never execute Markdown files as shell scripts (they are parsed as text only).
- Never automatically delete memory or logs.
"""

from __future__ import annotations

import os
import subprocess
import time
import uuid
from dataclasses import asdict
from pathlib import Path
from typing import Any

from .types import (
    ModuleResult,
    RetryBudget,
    SessionContext,
    Status,
    secret_redact,
)

# Default budget values (configurable via env).
DEFAULT_MAX_SIGNATURE = 3
DEFAULT_MAX_SESSION = 10
DEFAULT_MAX_FAMILY = 3
DEFAULT_MAX_ENDPOINT = 2
DEFAULT_ENDPOINT_WINDOW = 300


class SessionInitializer:
    """Initializes an agent session by loading memory and context."""

    def __init__(self, agent_root: str):
        self.agent_root = agent_root
        self.memory_root = os.path.join(agent_root, "memory")
        self.autostart_root = os.path.join(self.memory_root, "autostart")
        self.knowledge_root = os.path.join(self.memory_root, "knowledge")

    # ------------------------------------------------------------------ #
    # Helpers (read-only, never source/execute markdown)
    # ------------------------------------------------------------------ #
    @staticmethod
    def _read_text(path: str) -> str:
        try:
            with open(path, "r", encoding="utf-8", errors="replace") as fh:
                return fh.read()
        except FileNotFoundError:
            return ""
        except Exception:
            return ""

    @staticmethod
    def _run(cmd: list[str]) -> str:
        try:
            out = subprocess.run(
                cmd, capture_output=True, text=True, timeout=10
            )
            return (out.stdout or "").strip()
        except Exception:
            return ""

    def _capture_device_context(self) -> dict[str, Any]:
        ctx: dict[str, Any] = {}
        ctx["model"] = self._run(["getprop", "ro.product.model"]) or "unknown"
        ctx["brand"] = self._run(["getprop", "ro.product.brand"]) or "unknown"
        ctx["android_version"] = self._run(["getprop", "ro.build.version.release"]) or "unknown"
        ctx["kernel"] = self._run(["uname", "-r"]) or "unknown"
        ctx["root_available"] = os.geteuid() == 0 if hasattr(os, "geteuid") else False
        ctx["su_available"] = bool(self._run(["which", "su"]))
        ctx["chroot_active"] = bool(
            os.environ.get("CHROOT_ROOT")
            and os.path.isdir(os.environ.get("CHROOT_ROOT", ""))
        )
        return ctx

    def _capture_project_context(self) -> dict[str, Any]:
        ctx: dict[str, Any] = {}
        ctx["agent_root"] = self.agent_root
        ctx["memory_root"] = self.memory_root
        ctx["has_knowledge"] = os.path.isdir(self.knowledge_root)
        ctx["has_autostart"] = os.path.isdir(self.autostart_root)
        # List knowledge files present (read-only inventory).
        knowledge_files: list[str] = []
        if os.path.isdir(self.knowledge_root):
            for name in sorted(os.listdir(self.knowledge_root)):
                if name.endswith((".md", ".json")):
                    knowledge_files.append(name)
        ctx["knowledge_files"] = knowledge_files
        return ctx

    def _load_identity(self) -> dict[str, Any]:
        identity: dict[str, Any] = {}
        # Look for AGENT_RULES.md in known locations without executing it.
        candidates = [
            os.path.join(self.agent_root, "skills", "AGENT_RULES.md"),
            os.path.join(self.memory_root, "AGENT_RULES.md"),
            os.path.join(self.agent_root, "AGENT_RULES.md"),
        ]
        for path in candidates:
            if os.path.isfile(path):
                text = self._read_text(path)
                identity["source"] = path
                identity["rules_text"] = secret_redact(text[:4000])
                # Extract simple key: value lines without sourcing.
                for line in text.splitlines():
                    line = line.strip()
                    if ":" in line and not line.startswith("#"):
                        key, _, val = line.partition(":")
                        key = key.strip().lower().replace(" ", "_")
                        if key and len(key) < 60:
                            identity[key] = val.strip()
                break
        identity["agent_name"] = identity.get("agent_name", "AndroidHarness Agent")
        identity["version"] = identity.get("version", "1.0.0")
        return identity

    def _load_user_preferences(self) -> dict[str, Any]:
        prefs: dict[str, Any] = {}
        candidates = [
            os.path.join(self.memory_root, "sessions", "user-preferences.md"),
            os.path.join(self.memory_root, "sessions", "current-user.md"),
            os.path.join(self.memory_root, "user-preferences.md"),
        ]
        for path in candidates:
            if os.path.isfile(path):
                text = self._read_text(path)
                prefs["source"] = path
                prefs["preferences_text"] = secret_redact(text[:4000])
                break
        return prefs

    def _load_failure_patterns(self) -> dict[str, Any]:
        patterns: dict[str, Any] = {}
        candidates = [
            os.path.join(self.knowledge_root, "failure-patterns.md"),
            os.path.join(self.memory_root, "failure-patterns.md"),
        ]
        for path in candidates:
            if os.path.isfile(path):
                text = self._read_text(path)
                patterns["source"] = path
                patterns["text"] = secret_redact(text[:8000])
                patterns["pattern_count"] = text.count("FP-") + text.count("PATTERN-")
                break
        return patterns

    def _load_repair_knowledge(self) -> dict[str, Any]:
        repair: dict[str, Any] = {}
        candidates = [
            os.path.join(self.knowledge_root, "command-repair-playbook.md"),
            os.path.join(self.memory_root, "command-repair-playbook.md"),
        ]
        for path in candidates:
            if os.path.isfile(path):
                text = self._read_text(path)
                repair["source"] = path
                repair["text"] = secret_redact(text[:8000])
                repair["fix_count"] = text.count("FIX-")
                break
        return repair

    # ------------------------------------------------------------------ #
    # Public API
    # ------------------------------------------------------------------ #
    def initialize(self) -> ModuleResult:
        """Run the full session initialization sequence.

        Returns a ModuleResult whose data is a SessionContext.
        """
        session_id = f"sess-{int(time.time())}-{uuid.uuid4().hex[:8]}"

        budget = RetryBudget(
            max_signature_attempts=int(
                os.environ.get("AGENT_RETRY_MAX_ATTEMPTS", DEFAULT_MAX_SIGNATURE)
            ),
            max_session_retries=int(
                os.environ.get("AGENT_RETRY_SESSION_BUDGET", DEFAULT_MAX_SESSION)
            ),
            max_family_attempts=int(
                os.environ.get("AGENT_RETRY_FAMILY_BUDGET", DEFAULT_MAX_FAMILY)
            ),
            max_endpoint_attempts=int(
                os.environ.get("AGENT_RETRY_ENDPOINT_BUDGET", DEFAULT_MAX_ENDPOINT)
            ),
            endpoint_window_seconds=int(
                os.environ.get("AGENT_RETRY_ENDPOINT_WINDOW", DEFAULT_ENDPOINT_WINDOW)
            ),
        )
        budget.reset()  # session-scoped reset

        context = SessionContext(
            session_id=session_id,
            started_at=time.time(),
            identity=self._load_identity(),
            user_preferences=self._load_user_preferences(),
            device_context=self._capture_device_context(),
            project_context=self._capture_project_context(),
            failure_patterns=self._load_failure_patterns(),
            repair_knowledge=self._load_repair_knowledge(),
            retry_budget=budget,
        )

        # Validate that minimum context loaded.
        missing: list[str] = []
        if not context.identity:
            missing.append("agent identity")
        if not context.device_context:
            missing.append("device context")

        status = Status.PASS if not missing else Status.WARN
        return ModuleResult(
            ok=not missing,
            status=status,
            data=context,
            error=(
                f"Partial initialization: missing {', '.join(missing)}" if missing else None
            ),
            metadata={
                "session_id": session_id,
                "memory_root": self.memory_root,
                "knowledge_loaded": bool(context.failure_patterns.get("text")),
                "repair_loaded": bool(context.repair_knowledge.get("text")),
                "budget": asdict(budget),
            },
        )

    def status_report(self, context: Optional[SessionContext] = None) -> ModuleResult:
        details: list[str] = []
        ok = True
        if context:
            details.append(f"session_id={context.session_id}")
            details.append(f"identity_loaded={bool(context.identity)}")
            details.append(f"device_context_loaded={bool(context.device_context)}")
            details.append(f"project_context_loaded={bool(context.project_context)}")
            details.append(f"failure_patterns_loaded={bool(context.failure_patterns)}")
            details.append(f"repair_knowledge_loaded={bool(context.repair_knowledge)}")
            details.append(
                f"budget(session={context.retry_budget.session_retries}, "
                f"signature={context.retry_budget.max_signature_attempts})"
            )
        else:
            details.append("session not initialized")
            ok = False
        return ModuleResult(
            ok=ok,
            status=Status.PASS if ok else Status.FAIL,
            data=context.to_dict() if context else None,
            metadata={"detail": "; ".join(details)},
        )
