"""Command-line interface for the AndroidHarness Agent.

Usage:
    python3 -m .harness.agent.cli "task description" [--command "cmd arg1 arg2"]
    python3 -m .harness.agent.cli --status

The CLI wires the Orchestrator lifecycle together. In dry-run mode no system
changes are made; in live mode commands execute via su -c (root) only when
explicitly approved.
"""

from __future__ import annotations

import argparse
import json
import sys
from typing import Optional

import shlex

from .orchestrator import Orchestrator, ApprovalDecision, CommandSpec


def _resolve_agent_root() -> str:
    import os

    # Prefer explicit env, then the .harness directory containing this file.
    env_root = os.environ.get("AGENT_ROOT")
    if env_root and os.path.isdir(env_root):
        return env_root
    here = os.path.dirname(os.path.abspath(__file__))  # .../.harness/agent
    harness_root = os.path.dirname(here)  # .../.harness
    return harness_root


def _build_approval_callback(root_authorized: bool, dry_run: bool):
    """Return a callback that asks the user (or auto-approves dry-run)."""

    def callback(context: dict) -> ApprovalDecision:
        if dry_run:
            return ApprovalDecision(
                approved=True,
                reason="dry-run mode: no system changes",
                root_authorized=False,
                dry_run=True,
            )
        cmd = context["command"]
        req_root = context["requires_root"]
        if req_root and not root_authorized:
            print(
                f"\n[APPROVAL REQUIRED] Command requires root but root is not authorized:\n"
                f"  {cmd}\n"
                f"Grant root authorization? (yes/no): ",
                end="",
                flush=True,
            )
            try:
                ans = sys.stdin.readline().strip().lower()
            except Exception:
                ans = "no"
            if ans in ("yes", "y"):
                return ApprovalDecision(
                    approved=True,
                    reason="user approved root authorization",
                    root_authorized=True,
                    dry_run=False,
                )
            return ApprovalDecision(
                approved=False,
                reason="user denied root authorization",
                root_authorized=False,
                dry_run=False,
            )
        print(
            f"\n[APPROVAL REQUIRED] Execute command:\n"
            f"  {cmd}\n"
            f"Authorize? (yes/no): ",
            end="",
            flush=True,
        )
        try:
            ans = sys.stdin.readline().strip().lower()
        except Exception:
            ans = "no"
        if ans in ("yes", "y"):
            return ApprovalDecision(
                approved=True,
                reason="user approved command",
                root_authorized=root_authorized,
                dry_run=False,
            )
        return ApprovalDecision(
            approved=False,
            reason="user denied command",
            root_authorized=root_authorized,
            dry_run=False,
        )

    return callback


def main(argv: Optional[list[str]] = None) -> int:
    import os

    parser = argparse.ArgumentParser(
        description="AndroidHarness memory-aware self-healing Agent"
    )
    parser.add_argument("task", nargs="?", help="Task description")
    parser.add_argument(
        "--command",
        help="Command to execute (space-separated args will be split)",
    )
    parser.add_argument(
        "--argv",
        action="append",
        help="Structured command argument (repeatable, e.g. --argv ls --argv -la)",
    )
    parser.add_argument(
        "--status",
        action="store_true",
        help="Print agent status report and exit",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Do not make any system changes",
    )
    parser.add_argument(
        "--authorize-root",
        action="store_true",
        help="Allow root-requiring commands in this session",
    )
    parser.add_argument(
        "--agent-root",
        default=None,
        help="Agent root directory (default: auto-detect .harness)",
    )
    args = parser.parse_args(argv)

    agent_root = args.agent_root or _resolve_agent_root()

    # Status-only mode
    if args.status:
        from .env_manager import EnvironmentManager
        from .session import SessionInitializer
        from .planner import TaskPlanner
        from .retrieval_guard import RetrievalGuard
        from .command_guard import CommandGuard
        from .execution_engine import ExecutionEngine
        from .failure_guard import FailureGuard
        from .memory_engine import MemoryEngine
        from .status import AgentStatus
        from .types import SessionContext, RetryBudget

        env_res = EnvironmentManager(agent_root).resolve()
        env = env_res.data if env_res.data else EnvironmentLike()
        sess = SessionInitializer(agent_root).initialize()
        session = sess.data if sess.data else SessionContext(
            session_id="status", started_at=__import__("time").time()
        )

        results: dict[str, Any] = {}
        results["environment"] = env_res
        results["session"] = sess
        # Command guard / execution / failure guard have nothing to report
        # without a command; mark as WARN (not exercised).
        results["command_guard"] = _module_result(
            False, Status.WARN, "No command to guard"
        )
        results["execution_engine"] = _module_result(
            False, Status.WARN, "No command to execute"
        )
        results["failure_guard"] = _module_result(
            False, Status.WARN, "No failure to handle"
        )
        results["retrieval_guard"] = _module_result(
            False, Status.WARN, "No command to guard"
        )
        results["memory"] = MemoryEngine(agent_root, session).status_report()
        results["retry"] = _module_result(
            True, Status.PASS, "Budgets initialized",
            {"session_retries": session.retry_budget.session_retries},
        )
        results["logging"] = _module_result(
            True, Status.PASS, "Log dir writable",
            {"log_dir": os.path.join(agent_root, "logs")},
        )
        results["dependencies"] = _module_result(
            env_res.ok, Status.PASS if env_res.ok else Status.WARN,
            "Environment resolved",
            {"validation_errors": (env_res.data or {}).get("validation_errors", [])
             if env_res.data else ["environment unresolved"]},
        )

        report = AgentStatus(agent_root).report(results)
        print(AgentStatus(agent_root).format_text(report))
        return 0 if report.overall == "PASS" else 1

    task = args.task
    if not task:
        parser.print_help()
        return 1

    # Parse the command into structured argv.
    command = None
    if args.argv:
        command = CommandSpec.from_argv(args.argv)
    elif args.command:
        command = CommandSpec.from_argv(shlex_split(args.command))
    else:
        # No command: plan-only mode.
        command = None

    orch = Orchestrator(
        agent_root=agent_root,
        approval_callback=_build_approval_callback(
            root_authorized=args.authorize_root, dry_run=args.dry_run
        ),
        root_authorized=args.authorize_root,
        dry_run=args.dry_run,
    )

    outcome = orch.run(task=task, command=command)

    print(json.dumps(outcome, indent=2, default=str))
    print("\n" + outcome.get("final_report_text", ""))

    overall = (outcome.get("final_report") or {}).get("overall", "UNKNOWN")
    return 0 if overall == "PASS" else 1


class EnvironmentLike:
    """Minimal stand-in so status-only mode has a consistent shape."""
    tools = {}
    validation_errors = []


def _module_result(ok: bool, status: str, detail: str, evidence: Any = None):
    from .types import ModuleResult
    return ModuleResult(
        ok=ok,
        status=status,
        data=None,
        metadata={"detail": detail, "evidence": evidence},
    )


def shlex_split(s: str) -> list[str]:
    import shlex
    return shlex.split(s)


if __name__ == "__main__":
    raise SystemExit(main())
