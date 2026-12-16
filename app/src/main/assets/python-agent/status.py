"""Module I — Agent Status.

Produces a diagnostic report covering Environment, Session Initialization,
Memory, Retrieval Guard, Command Guard, Execution Engine, Failure Guard,
Retry system, Logging and Dependencies. Returns PASS/WARN/FAIL per
component plus an overall status.
"""

from __future__ import annotations

import json
from typing import Any, Optional

from .types import ComponentStatus, ModuleResult, StatusReport, Status, secret_redact


class AgentStatus:
    """Aggregates per-component status into a single diagnostic report."""

    def __init__(self, agent_root: str):
        self.agent_root = agent_root
        self.components: list[ComponentStatus] = []

    def _add(
        self,
        name: str,
        status: str,
        ok: bool,
        detail: str = "",
        evidence: Optional[dict[str, Any]] = None,
    ) -> ComponentStatus:
        comp = ComponentStatus(
            name=name, status=status, ok=ok, detail=detail, evidence=evidence
        )
        self.components.append(comp)
        return comp

    def _overall(self) -> str:
        if not self.components:
            return Status.UNKNOWN
        if any(c.status == Status.FAIL for c in self.components):
            return Status.FAIL
        if any(c.status == Status.WARN for c in self.components):
            return Status.WARN
        return Status.PASS

    def report(self, module_results: dict[str, ModuleResult]) -> StatusReport:
        """Build the full status report from per-module results.

        module_results maps component name -> ModuleResult from each module's
        status_report() call.
        """
        self.components = []

        def comp(name: str, res: ModuleResult) -> None:
            self._add(
                name=name,
                status=res.status if res.status else Status.UNKNOWN,
                ok=res.ok,
                detail=(res.metadata or {}).get("detail", ""),
                evidence=(res.metadata or {}).get("evidence"),
            )

        # Environment
        comp("Environment", module_results.get("environment", ModuleResult(ok=False, status=Status.FAIL)))
        # Session initialization
        comp("Session Initialization", module_results.get("session", ModuleResult(ok=False, status=Status.FAIL)))
        # Memory availability
        comp("Memory", module_results.get("memory", ModuleResult(ok=False, status=Status.FAIL)))
        # Retrieval Guard
        comp("Retrieval Guard", module_results.get("retrieval_guard", ModuleResult(ok=False, status=Status.FAIL)))
        # Command Guard
        comp("Command Guard", module_results.get("command_guard", ModuleResult(ok=False, status=Status.FAIL)))
        # Execution Engine
        comp("Execution Engine", module_results.get("execution_engine", ModuleResult(ok=False, status=Status.FAIL)))
        # Failure Guard
        comp("Failure Guard", module_results.get("failure_guard", ModuleResult(ok=False, status=Status.FAIL)))
        # Retry system
        comp("Retry System", module_results.get("retry", ModuleResult(ok=False, status=Status.FAIL)))
        # Logging
        comp("Logging", module_results.get("logging", ModuleResult(ok=False, status=Status.FAIL)))
        # Dependencies
        comp("Dependencies", module_results.get("dependencies", ModuleResult(ok=False, status=Status.FAIL)))

        overall = self._overall()
        report = StatusReport(overall=overall, components=list(self.components))
        # Redact any secrets that may have leaked into details/evidence,
        # in place (keeping typed ComponentStatus objects intact).
        for comp in report.components:
            if comp.detail:
                comp.detail = secret_redact(comp.detail)
            if comp.evidence is not None:
                comp.evidence = self._redact_value(comp.evidence)
        return report

    @staticmethod
    def _redact_value(value: Any) -> Any:
        if isinstance(value, str):
            return secret_redact(value)
        if isinstance(value, dict):
            return {k: AgentStatus._redact_value(v) for k, v in value.items()}
        if isinstance(value, list):
            return [AgentStatus._redact_value(v) for v in value]
        return value

    @staticmethod
    def format_text(report: StatusReport) -> str:
        """Human-readable rendering of the status report."""
        lines = [
            f"AndroidHarness Agent Status",
            f"Overall: {report.overall}",
            f"{'-' * 40}",
        ]
        for c in report.components:
            # Components are ComponentStatus objects (typed) or dicts after
            # JSON round-trip; handle both.
            name = getattr(c, "name", None) or c.get("name") if isinstance(c, dict) else None
            ok = getattr(c, "ok", None) or c.get("ok") if isinstance(c, dict) else None
            status = getattr(c, "status", None) or c.get("status") if isinstance(c, dict) else None
            detail = getattr(c, "detail", "") or c.get("detail", "") if isinstance(c, dict) else ""
            mark = "✓" if ok else "✗"
            lines.append(f"[{mark}] {name}: {status}")
            if detail:
                lines.append(f"    {detail}")
        return "\n".join(lines)
