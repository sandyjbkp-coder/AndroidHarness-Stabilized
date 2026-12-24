"""Execution History — Corrected tracker wrapper for capability execution history.

Fixes:
- Resolves EXECUTION_HISTORY_PATH against REGISTRY_DIR (not CWD)
- Adds confirm parameter to clear_history
- Maintains backward compatibility with ExecutionTracker
"""

from __future__ import annotations

import json
import os
import sys
import time
import uuid
from typing import Any, Optional

# Import path setup
_agent_path = "/data/data/com.androidharness.app.ci.debug/files/agent"
if _agent_path not in sys.path:
    sys.path.insert(0, _agent_path)

from agent.types import ModuleResult, Status, secret_redact


# Use absolute path based on this file's location
_REGISTRY_BASE = os.path.dirname(os.path.abspath(__file__))
REGISTRY_DIR = _REGISTRY_BASE
EXECUTION_HISTORY_PATH = os.path.join(REGISTRY_DIR, "execution-history.jsonl")


class ExecutionHistory:
    """Tracks capability execution history in JSONL format.

    Each record includes correlation ID, timestamps, results, and
    redacted secrets. Append-only — never modifies existing records.

    Uses absolute path based on registry directory location.
    """

    def __init__(self, history_path: str = None):
        """Initialize execution history tracker.

        Args:
            history_path: Optional custom path. If None, uses
                REGISTRY_DIR/execution-history.jsonl
        """
        self.history_path = history_path or EXECUTION_HISTORY_PATH
        # Ensure directory exists
        os.makedirs(os.path.dirname(self.history_path), exist_ok=True)

    # ------------------------------------------------------------------ #
    # Public tracking operations
    # ------------------------------------------------------------------ #
    def start_execution(
        self,
        capability_id: str,
        request_id: Optional[str] = None,
        input_data: Optional[dict[str, Any]] = None,
        permission_result: Optional[dict[str, Any]] = None,
        dependency_result: Optional[dict[str, Any]] = None,
        input_validation_result: Optional[dict[str, Any]] = None,
    ) -> str:
        """Start tracking a capability execution.

        Returns a unique execution ID that can be used to complete
        the tracking record later.
        """
        execution_id = f"exec-{uuid.uuid4().hex[:12]}"
        request_id = request_id or f"req-{uuid.uuid4().hex[:12]}"
        start_time = time.time()

        # Redact secrets from input data before storing
        safe_input = {}
        if input_data:
            for k, v in input_data.items():
                safe_input[k] = secret_redact(str(v)) if isinstance(v, str) else v

        record = {
            "execution_id": execution_id,
            "request_id": request_id,
            "capability_id": capability_id,
            "phase": "started",
            "started_at": start_time,
            "started_at_iso": time.strftime(
                "%Y-%m-%dT%H:%M:%SZ", time.gmtime(start_time)
            ),
            "input_validation_result": input_validation_result or {},
            "permission_result": permission_result or {},
            "dependency_result": dependency_result or {},
            "safe_input": safe_input,
        }

        self._append_record(record)
        return execution_id

    def complete_execution(
        self,
        execution_id: str,
        output_status: str,
        output_data: Optional[dict[str, Any]] = None,
        verification_result: Optional[dict[str, Any]] = None,
        error_info: Optional[dict[str, Any]] = None,
        duration_ms: Optional[float] = None,
    ) -> None:
        """Complete tracking for a started execution.

        Appends a completion record linked by execution_id.
        """
        end_time = time.time()
        safe_output = {}
        if output_data:
            for k, v in output_data.items():
                safe_output[k] = secret_redact(str(v)) if isinstance(v, str) else v

        record = {
            "execution_id": execution_id,
            "phase": "completed",
            "completed_at": end_time,
            "completed_at_iso": time.strftime(
                "%Y-%m-%dT%H:%M:%SZ", time.gmtime(end_time)
            ),
            "output_status": output_status,
            "output_data": safe_output,
            "verification_result": verification_result or {},
            "error_info": error_info or {},
            "duration_ms": duration_ms,
        }

        self._append_record(record)

    def fail_execution(
        self,
        execution_id: str,
        error_info: dict[str, Any],
        duration_ms: Optional[float] = None,
    ) -> None:
        """Record a failed execution."""
        end_time = time.time()
        safe_error = {}
        for k, v in error_info.items():
            safe_error[k] = secret_redact(str(v)) if isinstance(v, str) else v

        record = {
            "execution_id": execution_id,
            "phase": "failed",
            "failed_at": end_time,
            "failed_at_iso": time.strftime(
                "%Y-%m-%dT%H:%M:%SZ", time.gmtime(end_time)
            ),
            "error_info": safe_error,
            "duration_ms": duration_ms,
        }

        self._append_record(record)

    def get_execution_history(
        self,
        capability_id: Optional[str] = None,
        limit: int = 100,
    ) -> ModuleResult:
        """Retrieve execution history records.

        Args:
            capability_id: Filter by capability ID (optional).
            limit: Maximum number of records to return.

        Returns:
            ModuleResult with data containing the history records.
        """
        if not os.path.isfile(self.history_path):
            return ModuleResult(
                ok=True,
                status=Status.PASS,
                data={"records": [], "count": 0, "capability_id": capability_id},
            )

        records: list[dict[str, Any]] = []
        try:
            with open(self.history_path, "r", encoding="utf-8") as fh:
                for line in fh:
                    line = line.strip()
                    if not line:
                        continue
                    try:
                        record = json.loads(line)
                        if capability_id is None or record.get("capability_id") == capability_id:
                            records.append(record)
                    except json.JSONDecodeError:
                        # Skip corrupt lines
                        continue
        except OSError as exc:
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error=f"Failed to read execution history: {exc}",
            )

        # Return most recent first, limited
        records = records[-limit:]

        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data={
                "records": records,
                "count": len(records),
                "capability_id": capability_id,
                "limit": limit,
            },
        )

    def get_execution_by_id(self, execution_id: str) -> ModuleResult:
        """Get all records for a specific execution ID."""
        if not os.path.isfile(self.history_path):
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error="Execution history file not found",
            )

        records: list[dict[str, Any]] = []
        try:
            with open(self.history_path, "r", encoding="utf-8") as fh:
                for line in fh:
                    line = line.strip()
                    if not line:
                        continue
                    try:
                        record = json.loads(line)
                        if record.get("execution_id") == execution_id:
                            records.append(record)
                    except json.JSONDecodeError:
                        continue
        except OSError as exc:
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error=f"Failed to read execution history: {exc}",
            )

        if not records:
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error=f"Execution not found: {execution_id}",
            )

        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data={
                "execution_id": execution_id,
                "records": records,
                "count": len(records),
            },
        )

    def clear_history(self, confirm: bool = False) -> ModuleResult:
        """Clear execution history (destructive — use with caution).

        Requires explicit confirmation via the confirm parameter.
        """
        if not confirm:
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error="clear_history requires confirm=True",
            )

        if os.path.isfile(self.history_path):
            try:
                os.remove(self.history_path)
            except OSError as exc:
                return ModuleResult(
                    ok=False,
                    status=Status.FAIL,
                    error=f"Failed to clear history: {exc}",
                )
        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data={"cleared": True},
        )

    # ------------------------------------------------------------------ #
    # Private helpers
    # ------------------------------------------------------------------ #
    def _append_record(self, record: dict[str, Any]) -> None:
        """Append a single JSONL record to the history file."""
        with open(self.history_path, "a", encoding="utf-8") as fh:
            fh.write(json.dumps(record, default=str) + "\n")


# Alias for backward compatibility
ExecutionTracker = ExecutionHistory
EXECUTION_HISTORY_PATH = os.path.join(REGISTRY_DIR, "execution-history.jsonl")


def main() -> None:
    """Simple CLI for testing execution tracker."""
    tracker = ExecutionHistory()

    print("=== Execution History Test ===\n")

    # Start execution
    exec_id = tracker.start_execution(
        capability_id="HARNESS_TOOL_SHELL_EXECUTION",
        input_data={"command": "id", "requires_root": False, "timeout": 10},
        permission_result={"allowed": True, "all_granted": True},
        dependency_result={"all_resolved": True, "missing": []},
        input_validation_result={"ok": True, "errors": []},
    )
    print(f"Started execution: {exec_id}")

    # Complete execution
    tracker.complete_execution(
        execution_id=exec_id,
        output_status="SUCCESS",
        output_data={"exit_code": 0, "stdout": "uid=10511(u0_a511)"},
        verification_result={"ok": True, "verified": True},
        duration_ms=45.2,
    )
    print(f"Completed execution: {exec_id}")

    # Retrieve history
    res = tracker.get_execution_history(limit=10)
    print(f"\nHistory: count={res.data.get('count') if res.data else 0}")
    if res.data:
        for r in res.data.get("records", []):
            print(f"  {r.get('phase')} — {r.get('execution_id')} — {r.get('capability_id')}")

    # Get by ID
    res = tracker.get_execution_by_id(exec_id)
    print(f"\nBy ID: count={res.data.get('count') if res.data else 0}")


if __name__ == "__main__":
    main()
