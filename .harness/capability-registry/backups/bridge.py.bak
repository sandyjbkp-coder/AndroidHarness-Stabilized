#!/usr/bin/env python3
"""AndroidHarness Agent Bridge — JSONL stdio communication layer.

This script is bundled inside the Android APK assets and launched by the
Android app via `su -c python3 bridge.py <agent-root>`. It exposes the
Python Agent modules (A–I) to the Kotlin application through line-delimited
JSON messages on stdout/stdin.

Protocol (one JSON object per line, both directions):

  Client (Kotlin) -> Bridge (Python):
    {"id": "<req-id>", "op": "status"}                    — overall PASS/WARN/FAIL
    {"id": "<req-id>", "op": "session_init"}              — initialize a session
    {"id": "<req-id>", "op": "plan", "task": "..."}       — task planner
    {"id": "<req-id>", "op": "retrieve", "command": "...", "anticipated_error": "...", "exit_code": N}
    {"id": "<req-id>", "op": "guard", "argv": ["cmd", "arg1"], "requires_root": false}
    {"id": "<req-id>", "op": "approve", "root_authorized": true, "dry_run": false}
    {"id": "<req-id>", "op": "execute", "argv": ["cmd", "arg1"], "requires_root": false, "timeout": 30}
    {"id": "<req-id>", "op": "failure", "argv": ["cmd"], "exit_code": N, "stdout": "...", "stderr": "..."}
    {"id": "<req-id>", "op": "memory_save"}
    {"id": "<req-id>", "op": "shutdown"}

  Bridge (Python) -> Client (Kotlin):
    {"id": "<req-id>", "ok": true, "status": "PASS|WARN|FAIL", "data": {...}, "error": null, "metadata": {...}}
    {"id": "<req-id>", "ok": false, "status": "FAIL", "data": null, "error": "...", "metadata": {...}}
    {"id": null, "event": "log", "level": "INFO|WARN|ERROR", "message": "..."}

The bridge never modifies the Android system. It only reads/writes files
under the agent root directory provided on the command line.
"""

from __future__ import annotations

import json
import os
import signal
import sys
import time
import traceback
from typing import Any, Optional

# Ensure the bundled python-agent package is importable.
_BRIDGE_DIR = os.path.dirname(os.path.abspath(__file__))
if _BRIDGE_DIR not in sys.path:
    sys.path.insert(0, _BRIDGE_DIR)

try:
    from agent import (
        ModuleResult,
        Status,
        SessionContext,
        CommandSpec,
        ExecutionResult,
        RetryBudget,
        secret_redact,
    )
    from agent.env_manager import EnvironmentManager
    from agent.session import SessionInitializer
    from agent.planner import TaskPlanner
    from agent.retrieval_guard import RetrievalGuard
    from agent.command_guard import CommandGuard
    from agent.execution_engine import ExecutionEngine
    from agent.failure_guard import FailureGuard
    from agent.memory_engine import MemoryEngine
    from agent.status import AgentStatus
    from agent.orchestrator import Orchestrator, ApprovalDecision
except Exception as exc:  # noqa: BLE001 — report as JSONL error instead of crashing
    sys.stderr.write(f"bridge import error: {exc}\n")
    sys.stderr.flush()
    raise


# --------------------------------------------------------------------------- #
# JSONL helpers
# --------------------------------------------------------------------------- #


def emit(obj: dict[str, Any]) -> None:
    """Write one JSON object as a line on stdout, flushed immediately."""
    sys.stdout.write(json.dumps(obj, default=str) + "\n")
    sys.stdout.flush()


def emit_result(req_id: Optional[str], result: ModuleResult) -> None:
    emit({
        "id": req_id,
        "ok": result.ok,
        "status": result.status,
        "data": result.data,
        "error": result.error,
        "metadata": result.metadata,
    })


def emit_log(level: str, message: str) -> None:
    emit({"id": None, "event": "log", "level": level, "message": message})


# --------------------------------------------------------------------------- #
# Bridge state (one session per bridge process)
# --------------------------------------------------------------------------- #


class BridgeState:
    def __init__(self, agent_root: str):
        self.agent_root = agent_root
        self.env_manager: Optional[EnvironmentManager] = None
        self.env: Any = None
        self.session: Optional[SessionContext] = None
        self.plan: Any = None
        self.retrieval: Optional[RetrievalGuard] = None
        self.command_guard: Optional[CommandGuard] = None
        self.execution: Optional[ExecutionEngine] = None
        self.failure: Optional[FailureGuard] = None
        self.memory: Optional[MemoryEngine] = None
        self.orchestrator: Optional[Orchestrator] = None
        self._last_execution_result: Optional[ExecutionResult] = None
        self.shutdown_requested = False


# --------------------------------------------------------------------------- #
# Operation handlers
# --------------------------------------------------------------------------- #


def handle_status(state: BridgeState, _args: dict[str, Any]) -> ModuleResult:
    if state.env_manager is None:
        state.env_manager = EnvironmentManager(state.agent_root)
    res = state.env_manager.resolve()
    state.env = res.data if res.data else type("E", (), {"tools": {}})()
    return res


def handle_session_init(state: BridgeState, _args: dict[str, Any]) -> ModuleResult:
    init = SessionInitializer(state.agent_root)
    res = init.initialize()
    if res.ok and res.data:
        state.session = res.data
    return res


def handle_plan(state: BridgeState, args: dict[str, Any]) -> ModuleResult:
    if state.session is None:
        return ModuleResult(ok=False, status=Status.FAIL, error="Session not initialized.")
    planner = TaskPlanner(state.session)
    res = planner.plan(args.get("task", ""))
    if res.ok and res.data:
        state.plan = res.data
    return res


def handle_retrieve(state: BridgeState, args: dict[str, Any]) -> ModuleResult:
    if state.session is None:
        return ModuleResult(ok=False, status=Status.FAIL, error="Session not initialized.")
    cmd_str = args.get("command", "")
    argv = args.get("argv", cmd_str.split()) if cmd_str else args.get("argv", [])
    cmd = CommandSpec.from_argv(argv) if argv else CommandSpec.from_argv([])
    guard = RetrievalGuard(state.session, state.agent_root)
    state.retrieval = guard
    return guard.guard(
        cmd,
        anticipated_error=args.get("anticipated_error", ""),
        exit_code=args.get("exit_code", 1),
    )


def handle_guard(state: BridgeState, args: dict[str, Any]) -> ModuleResult:
    argv = args.get("argv", [])
    cmd = CommandSpec.from_argv(argv)
    cmd.requires_root = bool(args.get("requires_root", False))
    cmd.android_env = bool(args.get("android_env", False))
    cmd.timeout = int(args.get("timeout", 30))
    guard = CommandGuard(state.agent_root, (state.env.tools if state.env else {}))
    state.command_guard = guard
    return guard.guard(cmd)


def handle_approve(state: BridgeState, args: dict[str, Any]) -> ModuleResult:
    decision = ApprovalDecision(
        approved=bool(args.get("approved", True)),
        reason=args.get("reason", "bridge approval"),
        root_authorized=bool(args.get("root_authorized", False)),
        dry_run=bool(args.get("dry_run", False)),
    )
    state.root_authorized = decision.root_authorized
    state.dry_run = decision.dry_run
    return ModuleResult(
        ok=decision.approved,
        status=Status.PASS if decision.approved else Status.FAIL,
        data={
            "approved": decision.approved,
            "reason": decision.reason,
            "root_authorized": decision.root_authorized,
            "dry_run": decision.dry_run,
        },
    )


def handle_execute(state: BridgeState, args: dict[str, Any]) -> ModuleResult:
    if state.session is None:
        return ModuleResult(ok=False, status=Status.FAIL, error="Session not initialized.")
    argv = args.get("argv", [])
    cmd = CommandSpec.from_argv(argv)
    cmd.requires_root = bool(args.get("requires_root", False))
    cmd.android_env = bool(args.get("android_env", False))
    cmd.timeout = int(args.get("timeout", 30))

    engine = ExecutionEngine(
        retry_budget=state.session.retry_budget,
        environment=(state.env.tools if state.env else {}),
        root_authorized=bool(getattr(state, "root_authorized", False)),
        dry_run=bool(getattr(state, "dry_run", False)),
    )
    state.execution = engine
    res = engine.execute(cmd)
    state._last_execution_result = res
    return ModuleResult(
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


def handle_failure(state: BridgeState, args: dict[str, Any]) -> ModuleResult:
    if state.session is None:
        return ModuleResult(ok=False, status=Status.FAIL, error="Session not initialized.")
    argv = args.get("argv", [])
    cmd = CommandSpec.from_argv(argv)
    result = ExecutionResult(
        command=cmd,
        ok=False,
        exit_code=int(args.get("exit_code", 1)),
        stdout=args.get("stdout", ""),
        stderr=args.get("stderr", ""),
    )
    guard = FailureGuard(state.session, state.agent_root)
    state.failure = guard
    return guard.handle_failure(cmd, result, auto_retry_allowed=bool(args.get("auto_retry_allowed", False)))


def handle_memory_save(state: BridgeState, _args: dict[str, Any]) -> ModuleResult:
    if state.session is None:
        return ModuleResult(ok=False, status=Status.FAIL, error="Session not initialized.")
    mem = MemoryEngine(state.agent_root, state.session)
    state.memory = mem
    res = mem.save_session()
    if res.ok:
        idx_res = mem.update_index()
        if not idx_res.ok:
            return idx_res
    return res


def handle_shutdown(state: BridgeState, _args: dict[str, Any]) -> ModuleResult:
    state.shutdown_requested = True
    if state.execution is not None:
        state.execution.cancel_all()
    return ModuleResult(ok=True, status=Status.PASS, data={"shutdown": True})


# --------------------------------------------------------------------------- #
# Main loop
# --------------------------------------------------------------------------- #

OP_HANDLERS = {
    "status": handle_status,
    "session_init": handle_session_init,
    "plan": handle_plan,
    "retrieve": handle_retrieve,
    "guard": handle_guard,
    "approve": handle_approve,
    "execute": handle_execute,
    "failure": handle_failure,
    "memory_save": handle_memory_save,
    "shutdown": handle_shutdown,
}


def main() -> int:
    agent_root = sys.argv[1] if len(sys.argv) > 1 else os.environ.get("AGENT_ROOT", "/storage/emulated/0/.harness")
    emit_log("INFO", f"bridge starting, agent_root={agent_root}")
    state = BridgeState(agent_root)

    # Handle SIGTERM/SIGINT gracefully.
    def _handle_signal(signum, frame):
        emit_log("WARN", f"received signal {signum}, shutting down")
        state.shutdown_requested = True

    signal.signal(signal.SIGTERM, _handle_signal)
    signal.signal(signal.SIGINT, _handle_signal)

    try:
        for line in sys.stdin:
            line = line.strip()
            if not line:
                continue
            try:
                req = json.loads(line)
            except json.JSONDecodeError as exc:
                emit_log("ERROR", f"invalid JSON: {exc}")
                continue

            req_id = req.get("id")
            op = req.get("op")

            if op not in OP_HANDLERS:
                emit({
                    "id": req_id,
                    "ok": False,
                    "status": "FAIL",
                    "data": None,
                    "error": f"unknown op: {op}",
                    "metadata": {},
                })
                continue

            try:
                result = OP_HANDLERS[op](state, req.get("args", {}) or {})
                emit_result(req_id, result)
            except Exception as exc:  # noqa: BLE001 — never crash the bridge loop
                emit_log("ERROR", f"op {op} failed: {traceback.format_exc()}")
                emit({
                    "id": req_id,
                    "ok": False,
                    "status": "FAIL",
                    "data": None,
                    "error": str(exc),
                    "metadata": {},
                })

            if state.shutdown_requested:
                break
    except BrokenPipeError:
        pass
    except Exception as exc:  # noqa: BLE001
        emit_log("FATAL", f"bridge loop error: {traceback.format_exc()}")
        return 1

    emit_log("INFO", "bridge stopped")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
