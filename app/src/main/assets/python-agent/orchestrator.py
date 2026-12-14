"""Orchestrator — the single controlled execution lifecycle.

Connects all modules (A–I) through:

    Session Init → Task Planner → Retrieval Guard → Command Guard →
    Approval Check → Execution Engine → Failure Guard (when required) →
    Verification → Memory Update → Final Report

All modules exchange structured results (ModuleResult / typed dataclasses).
No disconnected placeholder functions.
"""

from __future__ import annotations

from typing import Any, Callable, Optional

from .types import (
    CommandSpec,
    ExecutionResult,
    FailureRecord,
    ModuleResult,
    SessionContext,
    Status,
    StatusReport,
    secret_redact,
)

from .env_manager import EnvironmentManager, Environment
from .session import SessionInitializer
from .planner import TaskPlanner, TaskPlan
from .retrieval_guard import RetrievalGuard
from .command_guard import CommandGuard
from .execution_engine import ExecutionEngine
from .failure_guard import FailureGuard
from .memory_engine import MemoryEngine
from .status import AgentStatus


class ApprovalDecision:
    """Outcome of the approval check."""

    def __init__(
        self,
        approved: bool,
        reason: str = "",
        root_authorized: bool = False,
        dry_run: bool = False,
    ):
        self.approved = approved
        self.reason = reason
        self.root_authorized = root_authorized
        self.dry_run = dry_run


class Orchestrator:
    """Drives the Agent lifecycle for a single task."""

    def __init__(
        self,
        agent_root: str,
        approval_callback: Optional[Callable[[dict[str, Any]], ApprovalDecision]] = None,
        root_authorized: bool = False,
        dry_run: bool = False,
    ):
        self.agent_root = agent_root
        self.approval_callback = approval_callback
        self.root_authorized = root_authorized
        self.dry_run = dry_run

        # Module instances (created lazily as the lifecycle progresses)
        self.env_manager: Optional[EnvironmentManager] = None
        self.env: Optional[Environment] = None
        self.session: Optional[SessionContext] = None
        self.plan: Optional[TaskPlan] = None
        self.retrieval: Optional[RetrievalGuard] = None
        self.command_guard: Optional[CommandGuard] = None
        self.execution: Optional[ExecutionEngine] = None
        self.failure: Optional[FailureGuard] = None
        self.memory: Optional[MemoryEngine] = None
        self.status_mod: Optional[AgentStatus] = None

        self.results: dict[str, ModuleResult] = {}
        self.final_report: Optional[StatusReport] = None

    # ------------------------------------------------------------------ #
    # Lifecycle steps
    # ------------------------------------------------------------------ #
    def step_session_init(self) -> ModuleResult:
        """Session Initialization (Module B).

        If a session was already injected (e.g. in tests), it is reused
        instead of creating a new one.
        """
        if self.session is not None:
            res = self.session_init_module.status_report(self.session)
            self.results["session"] = res
            return res
        res = self.session_init_module.initialize()
        self.results["session"] = res
        if res.ok and res.data:
            self.session = res.data
        return res

    @property
    def session_init_module(self) -> SessionInitializer:
        if self._session_init is None:
            self._session_init = SessionInitializer(self.agent_root)
        return self._session_init

    _session_init: Optional[SessionInitializer] = None

    def step_environment(self) -> ModuleResult:
        """Environment Manager (Module A)."""
        mgr = EnvironmentManager(self.agent_root)
        self.env_manager = mgr
        res = mgr.resolve()
        self.env = res.data if res.data else Environment()
        self.results["environment"] = res
        return res

    def step_task_plan(self, task: str) -> ModuleResult:
        """Task Planner (Module C)."""
        if not self.session:
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error="Session not initialized; cannot plan.",
            )
        planner = TaskPlanner(self.session)
        res = planner.plan(task)
        self.results["task_planner"] = res
        if res.ok and res.data:
            self.plan = res.data
        return res

    def step_retrieval_guard(self, command: CommandSpec) -> ModuleResult:
        """Retrieval Guard (Module D)."""
        if not self.session:
            return ModuleResult(ok=False, status=Status.FAIL, error="No session.")
        guard = RetrievalGuard(self.session, self.agent_root)
        self.retrieval = guard
        res = guard.guard(command)
        self.results["retrieval_guard"] = res
        return res

    def step_command_guard(self, command: CommandSpec) -> ModuleResult:
        """Command Guard (Module E)."""
        guard = CommandGuard(
            self.agent_root,
            {k: v for k, v in (self.env.tools if self.env else {}).items()},
        )
        self.command_guard = guard
        res = guard.guard(command)
        self.results["command_guard"] = res
        return res

    def step_approval(self, task: str, command: CommandSpec) -> ApprovalDecision:
        """Approval Check — separate, explicit authorization gate.

        Uses the injected approval_callback if provided; otherwise denies
        (safe default: no automatic approval).
        """
        context = {
            "task": task,
            "command": command.command_string or " ".join(command.argv),
            "argv": command.argv,
            "requires_root": command.requires_root,
            "root_authorized": self.root_authorized,
            "dry_run": self.dry_run,
        }
        if self.approval_callback:
            decision = self.approval_callback(context)
        else:
            # Safe default: deny unless dry_run (no system changes).
            decision = ApprovalDecision(
                approved=self.dry_run,
                reason="No approval callback; auto-approve only in dry-run.",
                root_authorized=self.root_authorized,
                dry_run=self.dry_run,
            )
        self.results["approval"] = ModuleResult(
            ok=decision.approved,
            status=Status.PASS if decision.approved else Status.FAIL,
            data={
                "approved": decision.approved,
                "reason": decision.reason,
                "root_authorized": decision.root_authorized,
                "dry_run": decision.dry_run,
            },
        )
        return decision

    def step_execute(self, command: CommandSpec) -> ModuleResult:
        """Execution Engine (Module F)."""
        if not self.session:
            return ModuleResult(ok=False, status=Status.FAIL, error="No session.")
        engine = ExecutionEngine(
            retry_budget=self.session.retry_budget,
            environment=(self.env.tools if self.env else {}),
            root_authorized=self.root_authorized,
            dry_run=self.dry_run,
        )
        self.execution = engine
        res = engine.execute(command)
        self.results["execution_engine"] = ModuleResult(
            ok=res.ok,
            status=Status.PASS if res.ok else Status.FAIL,
            data=res.to_dict(),
            metadata={
                "exit_code": res.exit_code,
                "duration_ms": res.duration_ms,
                "timed_out": res.timed_out,
                "secret_redacted": res.secret_redacted,
            },
        )
        # Convert ExecutionResult into a ModuleResult-compatible object for
        # downstream modules by attaching it.
        self._last_execution_result = res
        return self.results["execution_engine"]

    def step_failure_guard(self, command: CommandSpec, result: ExecutionResult) -> ModuleResult:
        """Failure Guard (Module G) — invoked only when execution failed."""
        guard = FailureGuard(self.session, self.agent_root)
        self.failure = guard
        res = guard.handle_failure(command, result, auto_retry_allowed=False)
        self.results["failure_guard"] = res
        return res

    def step_memory_update(self) -> ModuleResult:
        """Memory Update (Module H) — persist session + failures + repairs."""
        if not self.session:
            return ModuleResult(ok=False, status=Status.FAIL, error="No session.")
        mem = MemoryEngine(self.agent_root, self.session)
        self.memory = mem
        res = mem.save_session()
        self.results["memory"] = res
        # Also update the index.
        idx_res = mem.update_index()
        self.results["memory_index"] = idx_res
        return res

    def step_final_report(self) -> StatusReport:
        """Final Report (Module I) — aggregate status across all modules."""
        status_mod = AgentStatus(self.agent_root)
        self.status_mod = status_mod
        report = status_mod.report(self.results)
        self.final_report = report
        return report

    # ------------------------------------------------------------------ #
    # Top-level entry point
    # ------------------------------------------------------------------ #
    def run(
        self,
        task: str,
        command: Optional[CommandSpec] = None,
    ) -> dict[str, Any]:
        """Run the full lifecycle for a task.

        Returns a dict with every module result and the final status report.
        """
        lifecycle: list[tuple[str, str]] = []

        # 1. Environment Manager
        res = self.step_environment()
        lifecycle.append(("environment", res.status))

        # 2. Session Initialization
        res = self.step_session_init()
        lifecycle.append(("session_init", res.status))
        if not res.ok:
            return self._pack(task, command, lifecycle)

        # 3. Task Planner
        res = self.step_task_plan(task)
        lifecycle.append(("task_planner", res.status))
        if not res.ok:
            return self._pack(task, command, lifecycle)

        # If no command was specified, stop after planning (report).
        if command is None:
            return self._pack(task, command, lifecycle)

        # 4. Retrieval Guard
        res = self.step_retrieval_guard(command)
        lifecycle.append(("retrieval_guard", res.status))

        # If retrieval says unsafe, we still allow the caller to decide; but
        # we record it. The approval gate is the hard stop.
        safe = (res.data or {}).get("safe_to_proceed", True)

        # 5. Command Guard
        res = self.step_command_guard(command)
        lifecycle.append(("command_guard", res.status))
        if not res.ok:
            # Command invalid — stop before execution.
            return self._pack(task, command, lifecycle)

        # 6. Approval Check
        decision = self.step_approval(task, command)
        lifecycle.append(("approval", "PASS" if decision.approved else "FAIL"))
        if not decision.approved:
            return self._pack(task, command, lifecycle)

        # Apply root authorization from decision to engine.
        self.root_authorized = decision.root_authorized or self.root_authorized

        # 7. Execution Engine
        res = self.step_execute(command)
        lifecycle.append(("execution_engine", res.status))
        exec_result = getattr(self, "_last_execution_result", None)

        # 8. Failure Guard (only on failure)
        if exec_result and not exec_result.ok:
            res = self.step_failure_guard(command, exec_result)
            lifecycle.append(("failure_guard", res.status))

        # 9. Memory Update
        res = self.step_memory_update()
        lifecycle.append(("memory_update", res.status))

        # 10. Final Report
        report = self.step_final_report()
        lifecycle.append(("final_report", report.overall))

        return self._pack(task, command, lifecycle, report=report)

    # ------------------------------------------------------------------ #
    # Output packing
    # ------------------------------------------------------------------ #
    def _pack(
        self,
        task: str,
        command: Optional[CommandSpec],
        lifecycle: list[tuple[str, str]],
        report: Optional[StatusReport] = None,
    ) -> dict[str, Any]:
        return {
            "task": task,
            "command": (command.command_string or " ".join(command.argv)) if command else None,
            "argv": command.argv if command else None,
            "session_id": self.session.session_id if self.session else None,
            "root_authorized": self.root_authorized,
            "dry_run": self.dry_run,
            "lifecycle": lifecycle,
            "results": {
                name: {
                    "ok": r.ok,
                    "status": r.status,
                    "error": r.error,
                    "data": r.data,
                    "metadata": r.metadata,
                }
                for name, r in self.results.items()
            },
            "final_report": report.to_dict() if report else None,
            "final_report_text": AgentStatus(self.agent_root).format_text(report)
            if report
            else "",
        }
