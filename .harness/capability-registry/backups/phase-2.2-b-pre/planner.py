"""Module C — Task Planner.

Understands the requested task, breaks it into logical steps, identifies
dependencies and risks, produces an execution plan, and keeps a record of
task progress. All plans are structured data (never shell scripts).
"""

from __future__ import annotations

import time
import uuid
from dataclasses import asdict, dataclass, field
from typing import Any

from .types import ModuleResult, Status


@dataclass
class PlanStep:
    step_id: str
    description: str
    module: str  # which module is responsible (e.g. "execution_engine")
    command: Optional[dict[str, Any]] = None  # CommandSpec-compatible dict
    dependencies: list[str] = field(default_factory=list)
    risk: str = "low"  # low | medium | high
    status: str = "pending"  # pending | in_progress | completed | failed | skipped
    result: Optional[dict[str, Any]] = None
    started_at: Optional[float] = None
    completed_at: Optional[float] = None

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


@dataclass
class TaskPlan:
    plan_id: str
    task: str
    created_at: float
    steps: list[PlanStep] = field(default_factory=list)
    dependencies: list[dict[str, Any]] = field(default_factory=list)
    risks: list[str] = field(default_factory=list)
    status: str = "pending"  # pending | in_progress | completed | failed
    current_step: Optional[str] = None

    def to_dict(self) -> dict[str, Any]:
        return {
            "plan_id": self.plan_id,
            "task": self.task,
            "created_at": self.created_at,
            "steps": [s.to_dict() for s in self.steps],
            "dependencies": self.dependencies,
            "risks": self.risks,
            "status": self.status,
            "current_step": self.current_step,
        }

    def step(self, step_id: str) -> Optional[PlanStep]:
        for s in self.steps:
            if s.step_id == step_id:
                return s
        return None

    def mark_started(self, step_id: str) -> None:
        s = self.step(step_id)
        if s:
            s.status = "in_progress"
            s.started_at = time.time()
            self.current_step = step_id
            self.status = "in_progress"

    def mark_completed(self, step_id: str, result: Optional[dict[str, Any]] = None) -> None:
        s = self.step(step_id)
        if s:
            s.status = "completed"
            s.completed_at = time.time()
            s.result = result
        # advance
        self._recompute_status()

    def mark_failed(self, step_id: str, result: Optional[dict[str, Any]] = None) -> None:
        s = self.step(step_id)
        if s:
            s.status = "failed"
            s.completed_at = time.time()
            s.result = result
        self._recompute_status()

    def _recompute_status(self) -> None:
        states = [s.status for s in self.steps]
        if not states:
            self.status = "pending"
        elif all(s == "completed" for s in states):
            self.status = "completed"
        elif any(s == "failed" for s in states):
            self.status = "failed"
        else:
            self.status = "in_progress"


class TaskPlanner:
    """Produces an execution plan from a natural-language task description."""

    def __init__(self, session_context: Any):
        self.session = session_context

    # ------------------------------------------------------------------ #
    # Task understanding heuristics (keyword-based, no external NLP dep)
    # ------------------------------------------------------------------ #
    def _classify(self, task: str) -> dict[str, Any]:
        t = task.lower()
        domains = {
            "device": ["device", "model", "android", "battery", "root", "kernel", "prop"],
            "file": ["file", "folder", "directory", "list", "copy", "move", "delete", "read", "write"],
            "command": ["run", "execute", "command", "shell", "su", "pm", "am", "dumpsys"],
            "build": ["gradle", "build", "compile", "java", "kotlin", "apk"],
            "network": ["network", "wifi", "curl", "http", "api", "dns"],
            "memory": ["memory", "recall", "failure", "repair", "session"],
        }
        matched = [d for d, kws in domains.items() if any(k in t for k in kws)]
        risky = any(
            w in t for w in ("rm ", "rm -rf", "dd ", "mkfs", "format", "partition", "su -c")
        )
        return {
            "domains": matched or ["general"],
            "risky": risky,
            "needs_root": any(w in t for w in ("root", "su ", "system", "partition", "boot")),
        }

    def _build_steps(self, task: str, classification: dict[str, Any]) -> list[PlanStep]:
        steps: list[PlanStep] = []
        step_ids = []

        def add(desc, module, command=None, deps=None, risk="low"):
            sid = f"step-{len(steps)+1:02d}"
            step_ids.append(sid)
            steps.append(
                PlanStep(
                    step_id=sid,
                    description=desc,
                    module=module,
                    command=command,
                    dependencies=deps or [],
                    risk=risk,
                )
            )

        add("Retrieval Guard: search previous failures and repair patterns", "retrieval_guard")
        add("Command Guard: validate structure, executable, environment, safety", "command_guard", risk="low")
        add("Approval Check: present plan and await authorization", "approval", risk="low")
        add("Execution Engine: execute approved command(s)", "execution_engine", risk="high" if classification["needs_root"] else "medium")
        add("Failure Guard: classify failure and recommend repair (if failed)", "failure_guard", risk="medium")
        add("Verification: confirm result after repair/execution", "verification", risk="low")
        add("Memory Update: persist session memory and repair knowledge", "memory", risk="low")
        add("Final Report: produce structured status report", "report", risk="low")

        # Wire dependencies: each step depends on the previous.
        for i in range(1, len(steps)):
            steps[i].dependencies = [steps[i - 1].step_id]

        return steps

    def plan(self, task: str) -> ModuleResult:
        """Create a TaskPlan for the given task."""
        classification = self._classify(task)
        plan = TaskPlan(
            plan_id=f"plan-{uuid.uuid4().hex[:8]}",
            task=task,
            created_at=time.time(),
        )
        plan.steps = self._build_steps(task, classification)
        plan.dependencies = classification
        plan.risks = []
        if classification["risky"]:
            plan.risks.append("Task contains potentially destructive operations")
        if classification["needs_root"]:
            plan.risks.append("Task requires root access; must be separately authorized")
        if not classification["domains"] or classification["domains"] == ["general"]:
            plan.risks.append("Task domain unclear; execution may require clarification")

        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data=plan,
            metadata={
                "plan_id": plan.plan_id,
                "step_count": len(plan.steps),
                "classification": classification,
                "risk_count": len(plan.risks),
            },
        )

    def status_report(self, plan: Optional[TaskPlan] = None) -> ModuleResult:
        if not plan:
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error="No plan available",
            )
        completed = sum(1 for s in plan.steps if s.status == "completed")
        failed = sum(1 for s in plan.steps if s.status == "failed")
        details = [
            f"plan_id={plan.plan_id}",
            f"status={plan.status}",
            f"steps={len(plan.steps)} completed={completed} failed={failed}",
            f"risks={len(plan.risks)}",
        ]
        return ModuleResult(
            ok=plan.status in ("pending", "in_progress", "completed"),
            status=(
                Status.PASS if plan.status == "completed"
                else Status.WARN if plan.status == "failed"
                else Status.PASS
            ),
            data=plan.to_dict(),
            metadata={"detail": "; ".join(details)},
        )
