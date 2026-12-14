"""Module G — Failure Guard.

After a failure:
- Capture the exact failure (exit code, stdout, stderr).
- Classify the error (12-type taxonomy).
- Search previous failures.
- Generate at least two hypotheses.
- Find matching repair playbook entries.
- Recommend the least invasive fix.
- Require approval before modifications.
- Verify the result after an approved repair.
- Retry only within configured budgets.

No automatic repair execution. No eval. Invalid JSONL is never written.
"""

from __future__ import annotations

import json
import os
import time
import uuid
from dataclasses import asdict
from typing import Any, Optional

from .types import (
    CommandSpec,
    ExecutionResult,
    FailureRecord,
    ModuleResult,
    RetryBudget,
    Status,
    secret_redact,
)

FAILURE_TYPES = {
    "PERMISSION": "FP-PE",
    "MISSING_DEPENDENCY": "FP-MD",
    "WRONG_PATH": "FP-WP",
    "WRONG_SYNTAX": "FP-WS",
    "RATE_LIMIT": "FP-RL",
    "TIMEOUT": "FP-TO",
    "NETWORK": "FP-NW",
    "CONFIGURATION": "FP-CF",
    "VALIDATION": "FP-VA",
    "TRANSIENT": "FP-TR",
    "PERMANENT": "FP-PM",
    "UNKNOWN": "FP-UN",
}

# Least-invasive fix ordering by failure type.
LEAST_INVASIVE = {
    "PERMISSION": [
        "Confirm root authorization and re-run with explicit root approval.",
        "Correct file/directory permissions (chmod) on the target.",
        "Check SELinux/mount options (noexec) blocking execution.",
    ],
    "MISSING_DEPENDENCY": [
        "Install the missing dependency/package.",
        "Add the tool's directory to PATH.",
        "Fix the shebang/interpreter or execute-bit on the script.",
    ],
    "WRONG_PATH": [
        "Use an absolute path that exists on this device.",
        "Run from the correct working directory.",
        "Repair or remove the broken symlink.",
    ],
    "WRONG_SYNTAX": [
        "Correct the command flags/syntax.",
        "Use the right interpreter (python3 vs python).",
        "Match the command to the installed tool version.",
    ],
    "RATE_LIMIT": [
        "Wait for the Retry-After period before retrying.",
        "Batch requests or reduce call frequency.",
    ],
    "TIMEOUT": [
        "Increase the command timeout.",
        "Check whether the remote/device is unresponsive.",
    ],
    "NETWORK": [
        "Verify DNS and connectivity to the endpoint.",
        "Check proxy/firewall configuration.",
    ],
    "CONFIGURATION": [
        "Correct the environment variable or config file.",
        "Supply the missing required value.",
    ],
    "VALIDATION": [
        "Fix the input to match the expected schema/type.",
    ],
    "TRANSIENT": [
        "Retry after a short backoff (within budget).",
    ],
    "PERMANENT": [
        "Do not retry; change code/configuration and re-attempt.",
    ],
    "UNKNOWN": [
        "Gather more diagnostic output before choosing a fix.",
    ],
}


class FailureGuard:
    """Classifies failures, recommends repairs, and verifies approved fixes."""

    def __init__(self, session_context: Any, agent_root: str):
        self.session = session_context
        self.agent_root = agent_root
        self.logs_root = os.path.join(agent_root, "logs")
        self.failure_log = os.path.join(self.logs_root, "failures.jsonl")
        self.repair_log = os.path.join(self.logs_root, "repairs.jsonl")
        self.retry_budget = session_context.retry_budget

    # ------------------------------------------------------------------ #
    # Capture + classify
    # ------------------------------------------------------------------ #
    @staticmethod
    def classify(exit_code: int, stdout: str, stderr: str) -> tuple[str, str]:
        text = ((stderr or "") + " " + (stdout or "")).lower()
        if any(k in text for k in ("permission denied", "not permitted", "access denied")):
            return "PERMISSION", FAILURE_TYPES["PERMISSION"]
        if any(k in text for k in ("command not found", "not found", "no such file", "no such directory")):
            return "MISSING_DEPENDENCY", FAILURE_TYPES["MISSING_DEPENDENCY"]
        if any(k in text for k in ("429", "rate limit", "too many requests")):
            return "RATE_LIMIT", FAILURE_TYPES["RATE_LIMIT"]
        if "timeout" in text or "timed out" in text or exit_code in (124, 137):
            return "TIMEOUT", FAILURE_TYPES["TIMEOUT"]
        if any(k in text for k in ("connection refused", "connection reset", "network", "dns", "resolve")):
            return "NETWORK", FAILURE_TYPES["NETWORK"]
        if any(k in text for k in ("syntax error", "invalid option", "unrecognized argument")):
            return "WRONG_SYNTAX", FAILURE_TYPES["WRONG_SYNTAX"]
        if any(k in text for k in ("wrong path", "invalid path", "path does not exist")):
            return "WRONG_PATH", FAILURE_TYPES["WRONG_PATH"]
        if any(k in text for k in ("configuration", "config", "misconfig", "invalid input", "malformed")):
            return "CONFIGURATION", FAILURE_TYPES["CONFIGURATION"]
        if any(k in text for k in ("validation", "schema", "type error", "constraint")):
            return "VALIDATION", FAILURE_TYPES["VALIDATION"]
        return "UNKNOWN", FAILURE_TYPES["UNKNOWN"]

    @staticmethod
    def _hypotheses(failure_type: str, command: CommandSpec) -> list[str]:
        base = command.command_string or " ".join(command.argv)
        table = {
            "PERMISSION": [
                f"The command '{base}' requires privileges not currently held.",
                "The target lacks required read/write/execute permissions.",
                "SELinux or a noexec mount may be blocking execution.",
            ],
            "MISSING_DEPENDENCY": [
                f"The tool '{command.argv[0] if command.argv else base}' is not installed.",
                "The tool is installed but not on PATH.",
                "The binary lacks the execute bit or has a bad shebang.",
            ],
            "WRONG_PATH": [
                "A relative path does not resolve from the current working directory.",
                "The absolute path target does not exist.",
                "A symlink is broken.",
            ],
            "WRONG_SYNTAX": [
                "Invalid flags or arguments for the installed tool version.",
                "Wrong interpreter (e.g. python vs python3).",
            ],
            "RATE_LIMIT": [
                "The endpoint returned HTTP 429.",
                "The local endpoint budget is exhausted.",
            ],
            "TIMEOUT": [
                "The command exceeded its configured timeout.",
                "The endpoint/device is unresponsive.",
            ],
            "NETWORK": [
                "DNS resolution or connectivity failed.",
                "A proxy or firewall is blocking the connection.",
            ],
        }
        hyps = table.get(failure_type, [
            f"The command '{base}' failed for an unclassified reason.",
            "Insufficient information to determine root cause.",
        ])
        # Guarantee at least two distinct hypotheses.
        if len(hyps) < 2:
            hyps.append("No clear root cause identified from available output.")
        return hyps[:4]

    # ------------------------------------------------------------------ #
    # Repair matching (read-only; recommends, never applies)
    # ------------------------------------------------------------------ #
    def _find_repair_match(self, failure_type: str, command: CommandSpec) -> Optional[dict[str, Any]]:
        text = (self.session.repair_knowledge.get("text") or "") + "\n" + (
            self.session.failure_patterns.get("text") or ""
        )
        text_l = text.lower()
        # Match FIX entries relevant to this failure type.
        type_to_fix_hint = {
            "PERMISSION": ["chmod", "su", "root", "permission", "selinux", "noexec"],
            "MISSING_DEPENDENCY": ["install", "path", "shebang", "execute bit", "pkg"],
            "WRONG_PATH": ["absolute path", "working directory", "symlink"],
            "WRONG_SYNTAX": ["syntax", "flags", "interpreter", "python3"],
            "RATE_LIMIT": ["retry-after", "rate limit", "429", "batch"],
            "TIMEOUT": ["timeout", "unresponsive"],
            "NETWORK": ["dns", "connectivity", "proxy", "firewall"],
        }
        hints = type_to_fix_hint.get(failure_type, [])
        for hint in hints:
            if hint in text_l:
                return {
                    "fix_id": None,
                    "source": self.session.repair_knowledge.get(
                        "source", "command-repair-playbook.md"
                    ),
                    "relevance": f"keyword_match:{hint}",
                    "note": (
                        f"Found repair keyword '{hint}' in knowledge; "
                        f"verify applicability before applying."
                    ),
                }
        return None

    def _least_invasive_fix(self, failure_type: str) -> list[str]:
        return list(LEAST_INVASIVE.get(failure_type, [
            "Investigate the failure before making changes.",
            "Apply the least invasive fix and verify.",
        ]))

    # ------------------------------------------------------------------ #
    # Public API
    # ------------------------------------------------------------------ #
    def handle_failure(
        self,
        command: CommandSpec,
        result: ExecutionResult,
        auto_retry_allowed: bool = False,
    ) -> ModuleResult:
        """Process a failed execution.

        Returns a ModuleResult whose data is a FailureRecord. It does NOT
        apply any repair unless a separate approve_repair() call is made.
        """
        failure_type, code = self.classify(
            result.exit_code, result.stdout, result.stderr
        )
        hypotheses = self._hypotheses(failure_type, command)
        repair_match = self._find_repair_match(failure_type, command)
        least_invasive = self._least_invasive_fix(failure_type)

        # Budget check: can we retry at all?
        sig_key = self.retry_budget.signature_key(
            command.command_string or " ".join(command.argv),
            tuple(command.argv),
        )
        can_retry_sig = self.retry_budget.can_retry_signature(sig_key)
        can_retry_sess = self.retry_budget.can_retry_session()
        can_retry_fam = self.retry_budget.can_retry_family(
            self.retry_budget.family_key(command.argv[0] if command.argv else "")
        )

        record = FailureRecord(
            session_id=self.session.session_id,
            command=command,
            exit_code=result.exit_code,
            stdout=result.stdout,
            stderr=result.stderr,
            failure_type=failure_type,
            classification_code=code,
            hypotheses=hypotheses,
            repair_match=repair_match,
            recommended_fix=least_invasive[0] if least_invasive else None,
            requires_approval=True,
            verified_after_repair=False,
        )

        # Persist failure record as valid JSONL.
        self._append_jsonl(
            self.failure_log,
            {
                "session_id": record.session_id,
                "timestamp": record.timestamp,
                "command": record.command.argv,
                "command_string": record.command.command_string,
                "exit_code": record.exit_code,
                "stdout": secret_redact(record.stdout),
                "stderr": secret_redact(record.stderr),
                "failure_type": record.failure_type,
                "classification_code": record.classification_code,
                "hypotheses": record.hypotheses,
                "repair_match": record.repair_match,
                "recommended_fix": record.recommended_fix,
                "verified_after_repair": record.verified_after_repair,
            },
        )

        # Budget exhausted?
        budget_exhausted = not (can_retry_sig and can_retry_sess and can_retry_fam)

        data = {
            "failure": record.to_dict(),
            "budget_exhausted": budget_exhausted,
            "can_retry": (
                can_retry_sig and can_retry_sess and can_retry_fam
                and auto_retry_allowed
                and failure_type in ("TRANSIENT", "TIMEOUT", "NETWORK", "RATE_LIMIT")
            ),
            "least_invasive_fixes": least_invasive,
            "hypotheses": hypotheses,
            "repair_match": repair_match,
            "requires_approval": True,
            "auto_retry_allowed": auto_retry_allowed,
        }

        status = Status.FAIL if budget_exhausted else Status.WARN
        return ModuleResult(
            ok=False,
            status=status,
            data=data,
            error=f"Command failed ({failure_type}/{code}): {secret_redact(result.stderr or result.stdout)[:200]}",
            metadata={
                "failure_type": failure_type,
                "classification_code": code,
                "budget_exhausted": budget_exhausted,
                "requires_approval": True,
            },
        )

    def approve_repair(
        self,
        record: FailureRecord,
        approved_fix: str,
        verification_command: Optional[CommandSpec] = None,
    ) -> ModuleResult:
        """Record an approved repair. The actual fix is applied by the
        caller (outside this module); this module only records and verifies.

        Returns a ModuleResult with verification status.
        """
        # Mark the record as approved (requires approval gate already passed).
        record.requires_approval = False

        verified = False
        verification_output = ""
        if verification_command is not None:
            # Verification is performed by the Execution Engine; here we just
            # record the intent. The caller passes the result back via
            # mark_verified().
            verification_output = (
                f"Verification command queued: {verification_command.command_string}"
            )

        self._append_jsonl(
            self.repair_log,
            {
                "session_id": self.session.session_id,
                "timestamp": time.time(),
                "fix_id": record.repair_match.get("fix_id") if record.repair_match else None,
                "approved_fix": secret_redact(approved_fix),
                "verification_command": (
                    verification_command.command_string if verification_command else None
                ),
                "verified": verified,
                "verification_output": secret_redact(verification_output),
            },
        )

        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data={
                "fix_recorded": True,
                "fix_id": record.repair_match.get("fix_id") if record.repair_match else None,
                "approved_fix": secret_redact(approved_fix),
                "verification_required": verification_command is not None,
                "verification_output": verification_output,
            },
            metadata={"approved": True},
        )

    def mark_verified(self, record: FailureRecord, ok: bool, detail: str = "") -> None:
        """Mark that an approved repair was verified (called by the lifecycle
        after the Execution Engine confirms the fix worked)."""
        record.verified_after_repair = bool(ok)
        self._append_jsonl(
            self.repair_log,
            {
                "session_id": self.session.session_id,
                "timestamp": time.time(),
                "event": "repair_verification",
                "fix_id": record.repair_match.get("fix_id") if record.repair_match else None,
                "verified": bool(ok),
                "detail": secret_redact(detail),
            },
        )

    def _append_jsonl(self, path: str, record: dict) -> None:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        line = json.dumps(record)
        with open(path, "a", encoding="utf-8") as fh:
            fh.write(line + "\n")

    def retry_within_budget(
        self,
        command: CommandSpec,
        execute_callable,
    ) -> ModuleResult:
        """Retry a command only if budgets allow. execute_callable is invoked
        with the command and must return an ExecutionResult. Returns the
        execution result wrapped in a ModuleResult, or a budget-exhausted
        result without calling execute_callable."""
        sig_key = self.retry_budget.signature_key(
            command.command_string or " ".join(command.argv), tuple(command.argv)
        )
        fam_key = self.retry_budget.family_key(command.argv[0] if command.argv else "")
        if not (self.retry_budget.can_retry_signature(sig_key)
                and self.retry_budget.can_retry_session()
                and self.retry_budget.can_retry_family(fam_key)):
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error="Retry budget exhausted; refusing to retry.",
                metadata={"budget_exhausted": True},
            )
        # Record the retry attempt.
        self.retry_budget.record_signature(sig_key)
        self.retry_budget.record_session()
        self.retry_budget.record_family(fam_key)
        result = execute_callable(command)
        return ModuleResult(
            ok=result.ok,
            status=Status.PASS if result.ok else Status.FAIL,
            data=result.to_dict(),
        )

    def status_report(self) -> ModuleResult:
        details = [
            f"failure_log={self.failure_log} (exists={os.path.isfile(self.failure_log)})",
            f"repair_log={self.repair_log} (exists={os.path.isfile(self.repair_log)})",
            f"classifications={len(FAILURE_TYPES)}",
            f"budget(session={self.retry_budget.session_retries}/{self.retry_budget.max_session_retries})",
        ]
        return ModuleResult(
            ok=True,
            status=Status.PASS,
            metadata={"detail": "; ".join(details)},
        )
