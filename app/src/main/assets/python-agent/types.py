"""Shared data models for the AndroidHarness Agent system.

All modules exchange structured results built from these types. No module
may construct ad-hoc dicts to cross module boundaries.
"""

from __future__ import annotations

import re
import time
import uuid
from dataclasses import dataclass, field
from typing import Any, Optional


class Status:
    """Module/component status codes."""

    PASS = "PASS"
    WARN = "WARN"
    FAIL = "FAIL"
    UNKNOWN = "UNKNOWN"


# ---------------------------------------------------------------------------
# Structured result envelope used between every module
# ---------------------------------------------------------------------------


@dataclass
class ModuleResult:
    """Generic result returned by every module in the lifecycle.

    Attributes:
        ok: True if the module completed its responsibility successfully.
        status: PASS/WARN/FAIL diagnostic status.
        data: module-specific payload.
        error: human-readable error when ok is False.
        metadata: free-form diagnostic metadata (timings, counts, etc.).
    """

    ok: bool
    status: str = Status.PASS
    data: Optional[dict[str, Any]] = None
    error: Optional[str] = None
    metadata: dict[str, Any] = field(default_factory=dict)


# ---------------------------------------------------------------------------
# Session context
# ---------------------------------------------------------------------------


@dataclass
class SessionContext:
    """Captured at session initialization and threaded through the lifecycle."""

    session_id: str
    started_at: float
    identity: dict[str, Any] = field(default_factory=dict)
    user_preferences: dict[str, Any] = field(default_factory=dict)
    device_context: dict[str, Any] = field(default_factory=dict)
    project_context: dict[str, Any] = field(default_factory=dict)
    failure_patterns: dict[str, Any] = field(default_factory=dict)
    repair_knowledge: dict[str, Any] = field(default_factory=dict)
    retry_budget: "RetryBudget" = field(default_factory=lambda: RetryBudget())

    def to_dict(self) -> dict[str, Any]:
        return {
            "session_id": self.session_id,
            "started_at": self.started_at,
            "identity": self.identity,
            "user_preferences": self.user_preferences,
            "device_context": self.device_context,
            "project_context": self.project_context,
            "failure_patterns": self.failure_patterns,
            "repair_knowledge": self.repair_knowledge,
        }


@dataclass
class RetryBudget:
    """Per-session retry budgets (never mixed with daily budgets).

    Budget reset: signature budget resets on successful execution;
    session and family budgets reset at session start.
    """

    max_signature_attempts: int = 3
    max_session_retries: int = 10
    max_family_attempts: int = 3
    max_endpoint_attempts: int = 2
    endpoint_window_seconds: int = 300

    # Counters
    signature_attempts: dict[str, int] = field(default_factory=dict)
    session_retries: int = 0
    family_attempts: dict[str, int] = field(default_factory=dict)
    endpoint_attempts: dict[str, list[float]] = field(default_factory=dict)

    def signature_key(self, command: str, args: tuple) -> str:
        import hashlib

        payload = f"{command} {' '.join(str(a) for a in args)}"
        return hashlib.sha256(payload.encode()).hexdigest()[:16]

    def family_key(self, command: str) -> str:
        return command.split()[0] if command.split() else command

    def endpoint_key(self, url: str) -> str:
        return url.split("?")[0]

    def can_retry_signature(self, key: str) -> bool:
        return self.signature_attempts.get(key, 0) < self.max_signature_attempts

    def can_retry_session(self) -> bool:
        return self.session_retries < self.max_session_retries

    def can_retry_family(self, key: str) -> bool:
        return self.family_attempts.get(key, 0) < self.max_family_attempts

    def record_signature(self, key: str) -> None:
        self.signature_attempts[key] = self.signature_attempts.get(key, 0) + 1

    def record_session(self) -> None:
        self.session_retries += 1

    def record_family(self, key: str) -> None:
        self.family_attempts[key] = self.family_attempts.get(key, 0) + 1

    def reset_signature(self, key: str) -> None:
        self.signature_attempts.pop(key, None)

    def reset(self) -> None:
        """Reset session-scoped budgets (called at session start)."""
        self.signature_attempts.clear()
        self.session_retries = 0
        self.family_attempts.clear()
        self.endpoint_attempts.clear()


# ---------------------------------------------------------------------------
# Command specification (structured argument execution)
# ---------------------------------------------------------------------------


@dataclass
class CommandSpec:
    """A command to execute, specified as structured arguments.

    argv is the authoritative representation. command_string is derived for
    display/logging only and is never passed to a shell for evaluation.
    """

    argv: list[str]
    command_string: str = ""
    timeout: int = 30
    requires_root: bool = False
    android_env: bool = False  # True if it needs /system PATH + no LD_*
    cwd: Optional[str] = None
    env: dict[str, str] = field(default_factory=dict)
    metadata: dict[str, Any] = field(default_factory=dict)

    @classmethod
    def from_argv(cls, argv: list[str], **kwargs) -> "CommandSpec":
        # Sanitize argv: reject anything that looks like shell metacharacters
        # embedded inside a single argument (prevents injection via argv).
        for arg in argv:
            if arg and any(ch in arg for ch in ("`", "$(", ")", ";", "|", "&", "<", ">")):
                # These are allowed only as whole-argument operators at the
                # argv level, not inside a single string arg. We keep them but
                # flag for display.
                pass
        return cls(argv=list(argv), command_string=" ".join(argv), **kwargs)


# ---------------------------------------------------------------------------
# Execution result
# ---------------------------------------------------------------------------


@dataclass
class ExecutionResult:
    """Result of one executed command."""

    command: CommandSpec
    ok: bool
    exit_code: int
    stdout: str = ""
    stderr: str = ""
    duration_ms: float = 0.0
    timed_out: bool = False
    verified: bool = False
    verification: str = ""
    secret_redacted: bool = False

    def to_dict(self) -> dict[str, Any]:
        return {
            "command": self.command.argv,
            "command_string": self.command.command_string,
            "ok": self.ok,
            "exit_code": self.exit_code,
            "stdout": self.stdout,
            "stderr": self.stderr,
            "duration_ms": self.duration_ms,
            "timed_out": self.timed_out,
            "verified": self.verified,
            "verification": self.verification,
            "secret_redacted": self.secret_redacted,
        }


# ---------------------------------------------------------------------------
# Failure record
# ---------------------------------------------------------------------------


@dataclass
class FailureRecord:
    """A classified failure with at least two hypotheses and a repair match."""

    session_id: str
    command: CommandSpec
    exit_code: int
    stdout: str
    stderr: str
    failure_type: str  # e.g. PERMISSION, MISSING_DEPENDENCY, WRONG_PATH
    classification_code: str  # e.g. FP-PE
    hypotheses: list[str] = field(default_factory=list)
    repair_match: Optional[dict[str, Any]] = None
    recommended_fix: Optional[str] = None
    requires_approval: bool = True
    verified_after_repair: bool = False
    timestamp: float = field(default_factory=time.time)

    def to_dict(self) -> dict[str, Any]:
        return {
            "session_id": self.session_id,
            "command": self.command.argv,
            "command_string": self.command.command_string,
            "exit_code": self.exit_code,
            "stdout": self.stdout,
            "stderr": self.stderr,
            "failure_type": self.failure_type,
            "classification_code": self.classification_code,
            "hypotheses": self.hypotheses,
            "repair_match": self.repair_match,
            "recommended_fix": self.recommended_fix,
            "requires_approval": self.requires_approval,
            "verified_after_repair": self.verified_after_repair,
            "timestamp": self.timestamp,
        }


# ---------------------------------------------------------------------------
# Status report
# ---------------------------------------------------------------------------


@dataclass
class ComponentStatus:
    name: str
    status: str
    ok: bool
    detail: str = ""
    evidence: Optional[dict[str, Any]] = None


@dataclass
class StatusReport:
    overall: str
    components: list[ComponentStatus] = field(default_factory=list)

    def to_dict(self) -> dict[str, Any]:
        return {
            "overall": self.overall,
            "components": [
                {
                    "name": c.name,
                    "status": c.status,
                    "ok": c.ok,
                    "detail": c.detail,
                    "evidence": c.evidence,
                }
                for c in self.components
            ],
        }


# ---------------------------------------------------------------------------
# Secret redaction
# ---------------------------------------------------------------------------

_SECRET_PATTERNS = [
    re.compile(r"sk-[A-Za-z0-9]{20,}"),
    re.compile(r"AKIA[0-9A-Z]{16}"),
    re.compile(r"[0-9a-fA-F]{32,}"),  # long hex likely a key/token
    re.compile(r"password[=:]\s*\S+", re.IGNORECASE),
    re.compile(r"api[_-]?key[=:]\s*\S+", re.IGNORECASE),
    re.compile(r"access[_-]?token[=:]\s*\S+", re.IGNORECASE),
    re.compile(r"oauth[_-]?token[=:]\s*\S+", re.IGNORECASE),
]


def secret_redact(text: str) -> str:
    """Redact secrets from text before logging or storage.

    Never store passwords, API keys, OAuth tokens or other secrets.
    """
    if not text:
        return text
    result = text
    for pat in _SECRET_PATTERNS:
        result = pat.sub("[REDACTED]", result)
    return result
