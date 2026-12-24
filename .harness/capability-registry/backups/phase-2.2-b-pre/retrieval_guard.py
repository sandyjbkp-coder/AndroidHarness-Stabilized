"""Module D — Retrieval Guard.

Before execution:
- Search previous failures.
- Search matching repair patterns.
- Check command history.
- Check retry budgets.
- Check endpoint rate-limit history.
- Recommend preventive fixes.

Retrieval must NOT automatically apply configuration or filesystem changes.
All outputs are recommendations only.
"""

from __future__ import annotations

import json
import os
import time
from dataclasses import asdict
from typing import Any

from .types import (
    CommandSpec,
    ModuleResult,
    RetryBudget,
    SessionContext,
    Status,
    secret_redact,
)

# Classification taxonomy (12 types) — mirrors failure-patterns.md.
CLASSIFICATIONS = {
    "TRANSIENT": "FP-TR",
    "PERMANENT": "FP-PM",
    "CONFIGURATION": "FP-CF",
    "MISSING_DEPENDENCY": "FP-MD",
    "WRONG_PATH": "FP-WP",
    "WRONG_SYNTAX": "FP-WS",
    "PERMISSION": "FP-PE",
    "RATE_LIMIT": "FP-RL",
    "NETWORK": "FP-NW",
    "TIMEOUT": "FP-TO",
    "VALIDATION": "FP-VA",
    "UNKNOWN": "FP-UN",
}

# Known command families and their typical failure signatures.
FAMILY_HINTS = {
    "gradle": ("permission denied", "not found", "timeout", "connection"),
    "git": ("not found", "authentication", "permission denied", "timeout"),
    "curl": ("429", "connection refused", "timeout", "rate limit"),
    "adb": ("not found", "device not found", "permission denied"),
    "pm": ("permission denied", "not installed"),
    "am": ("permission denied", "not found"),
    "su": ("permission denied", "not found"),
    "dumpsys": ("not found", "permission denied"),
}


class RetrievalGuard:
    """Guards execution by retrieving relevant history and knowledge."""

    def __init__(self, session_context: SessionContext, agent_root: str):
        self.session = session_context
        self.agent_root = agent_root
        self.memory_root = os.path.join(agent_root, "memory")
        self.logs_root = os.path.join(agent_root, "logs")
        self.failure_log = os.path.join(self.logs_root, "failures.jsonl")
        self.command_log = os.path.join(self.logs_root, "commands.jsonl")

    # ------------------------------------------------------------------ #
    # Read-only search helpers
    # ------------------------------------------------------------------ #
    def _read_jsonl(self, path: str) -> list[dict[str, Any]]:
        records: list[dict[str, Any]] = []
        if not os.path.isfile(path):
            return records
        try:
            with open(path, "r", encoding="utf-8", errors="replace") as fh:
                for line in fh:
                    line = line.strip()
                    if not line:
                        continue
                    try:
                        records.append(json.loads(line))
                    except json.JSONDecodeError:
                        continue
        except Exception:
            pass
        return records

    def _append_jsonl(self, path: str, record: dict[str, Any]) -> None:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "a", encoding="utf-8") as fh:
            fh.write(json.dumps(record) + "\n")

    def _classify_error(self, error_text: str, exit_code: int) -> tuple[str, str]:
        """Classify an error string into (failure_type, classification_code)."""
        text = (error_text or "").lower()
        if any(k in text for k in ("permission denied", "not permitted", "access denied")):
            return "PERMISSION", CLASSIFICATIONS["PERMISSION"]
        if any(k in text for k in ("command not found", "not found", "no such file", "no such directory")):
            return "MISSING_DEPENDENCY", CLASSIFICATIONS["MISSING_DEPENDENCY"]
        if any(k in text for k in ("429", "rate limit", "too many requests")):
            return "RATE_LIMIT", CLASSIFICATIONS["RATE_LIMIT"]
        if any(k in text for k in ("connection refused", "connection reset", "timeout", "timed out", "network", "dns", "resolve")):
            if "timeout" in text or "timed out" in text:
                return "TIMEOUT", CLASSIFICATIONS["TIMEOUT"]
            return "NETWORK", CLASSIFICATIONS["NETWORK"]
        if any(k in text for k in ("syntax error", "invalid option", "unrecognized argument")):
            return "WRONG_SYNTAX", CLASSIFICATIONS["WRONG_SYNTAX"]
        if any(k in text for k in ("wrong path", "invalid path", "path does not exist")):
            return "WRONG_PATH", CLASSIFICATIONS["WRONG_PATH"]
        if any(k in text for k in ("configuration", "config", "misconfig", "invalid input", "malformed")):
            return "CONFIGURATION", CLASSIFICATIONS["CONFIGURATION"]
        if exit_code in (124, 137):
            return "TIMEOUT", CLASSIFICATIONS["TIMEOUT"]
        return "UNKNOWN", CLASSIFICATIONS["UNKNOWN"]

    def _generate_hypotheses(self, failure_type: str, command: CommandSpec) -> list[str]:
        """Generate at least two hypotheses where appropriate."""
        hyps: list[str] = []
        base = command.command_string or " ".join(command.argv)
        if failure_type == "PERMISSION":
            hyps.append(f"The command '{base}' requires root or elevated privileges that are not currently held.")
            hyps.append(f"The target file or directory lacks the required read/write/execute permissions.")
            hyps.append("SELinux or filesystem mount options (e.g. noexec) may be blocking execution.")
        elif failure_type == "MISSING_DEPENDENCY":
            hyps.append(f"The tool '{command.argv[0] if command.argv else base}' is not installed on this device.")
            hyps.append(f"The tool is installed but not on the current PATH.")
            hyps.append("The binary exists but lacks the execute bit or has a bad interpreter/shebang.")
        elif failure_type == "WRONG_PATH":
            hyps.append("The command uses a relative path that does not resolve from the current working directory.")
            hyps.append("An absolute path was supplied but the target does not exist at that location.")
            hyps.append("A symlink is broken or points to a nonexistent target.")
        elif failure_type == "RATE_LIMIT":
            hyps.append("The remote endpoint returned HTTP 429 (Too Many Requests).")
            hyps.append("A local rate-limit budget for this endpoint has been exhausted.")
        elif failure_type == "TIMEOUT":
            hyps.append("The command exceeded its configured timeout and was terminated.")
            hyps.append("The remote endpoint or device is slow/unresponsive, causing a deadline exceedance.")
        elif failure_type == "NETWORK":
            hyps.append("DNS resolution or connectivity to the remote endpoint failed.")
            hyps.append("A proxy or firewall is blocking the outbound connection.")
        else:
            hyps.append(f"The command '{base}' failed for an unclassified reason.")
            hyps.append("Insufficient information to determine root cause; gather more output.")
        # Always ensure at least two hypotheses.
        if len(hyps) < 2:
            hyps.append("No clear root cause identified from the available error text.")
        return hyps[:4]

    def _find_repair_match(self, failure_type: str, command: CommandSpec) -> Optional[dict[str, Any]]:
        """Search repair knowledge (read-only) for a matching fix."""
        text = (self.session.repair_knowledge.get("text") or "") + "\n" + (
            self.session.failure_patterns.get("text") or ""
        )
        text_l = text.lower()
        ft = failure_type.lower()
        # Simple keyword match against FIX entries.
        for fix_id in ("FIX-001", "FIX-002", "FIX-003", "FIX-004", "FIX-005", "FIX-006", "FIX-007"):
            if fix_id in text:
                # Check whether this fix is relevant to the failure type.
                # Without parsing markdown structure, return a generic match.
                return {
                    "fix_id": fix_id,
                    "source": self.session.repair_knowledge.get("source", "command-repair-playbook.md"),
                    "relevance": "keyword_match",
                    "note": f"Found {fix_id} in repair knowledge; verify applicability to {failure_type}",
                }
        # Also match failure pattern codes.
        for code in ("FP-PE", "FP-MD", "FP-WP", "FP-WS", "FP-RL", "FP-TO", "FP-NW", "FP-CF", "FP-VA"):
            if code in text and code == {"PERMISSION": "FP-PE", "MISSING_DEPENDENCY": "FP-MD", "WRONG_PATH": "FP-WP", "WRONG_SYNTAX": "FP-WS", "RATE_LIMIT": "FP-RL", "TIMEOUT": "FP-TO", "NETWORK": "FP-NW", "CONFIGURATION": "FP-CF", "VALIDATION": "FP-VA"}.get(failure_type, ""):
                return {
                    "fix_id": None,
                    "source": self.session.failure_patterns.get("source", "failure-patterns.md"),
                    "relevance": "pattern_code_match",
                    "note": f"Matched pattern code {code} for {failure_type}",
                }
        return None

    # ------------------------------------------------------------------ #
    # Public API
    # ------------------------------------------------------------------ #
    def guard(
        self, command: CommandSpec, anticipated_error: str = "", exit_code: int = 1
    ) -> ModuleResult:
        """Run all pre-execution checks and return recommendations.

        Does NOT apply any changes. The returned data contains:
          - classification, hypotheses, repair_match
          - budget status (signature/session/family/endpoint)
          - command history matches
          - recommendations (list of preventive actions)
        """
        cmd_str = command.command_string or " ".join(command.argv)
        family = command.argv[0] if command.argv else ""

        # 1. Search previous failures (read-only)
        previous_failures = self._read_jsonl(self.failure_log)
        similar_failures = [
            f for f in previous_failures
            if (f.get("command_string") == cmd_str or f.get("family") == family)
        ][:5]

        # 2. Search matching repair patterns (read-only)
        failure_type, classification_code = self._classify_error(anticipated_error or "", exit_code)
        hypotheses = self._generate_hypotheses(failure_type, command)
        repair_match = self._find_repair_match(failure_type, command)

        # 3. Check command history
        command_history = self._read_jsonl(self.command_log)
        recent_command = [
            c for c in command_history if c.get("command_string") == cmd_str
        ][:5]

        # 4. Check retry budgets
        sig_key = self.session.retry_budget.signature_key(cmd_str, tuple(command.argv))
        fam_key = self.session.retry_budget.family_key(family)
        sig_ok = self.session.retry_budget.can_retry_signature(sig_key)
        sess_ok = self.session.retry_budget.can_retry_session()
        fam_ok = self.session.retry_budget.can_retry_family(fam_key)

        # 5. Check endpoint rate-limit history (if command is a network call)
        endpoint_history: list[dict[str, Any]] = []
        endpoint_ok = True
        if family in ("curl", "wget") or any("http" in a for a in command.argv):
            url = next((a for a in command.argv if a.startswith("http")), "")
            ep_key = self.session.retry_budget.endpoint_key(url) if url else ""
            now = time.time()
            window = self.session.retry_budget.endpoint_window_seconds
            recent = [
                t for t in self.session.retry_budget.endpoint_attempts.get(ep_key, [])
                if now - t < window
            ]
            endpoint_ok = len(recent) < self.session.retry_budget.max_endpoint_attempts
            endpoint_history = recent

        # 6. Recommend preventive fixes (recommendations only — never apply)
        recommendations: list[str] = []
        if not sig_ok:
            recommendations.append(f"Signature budget exhausted for '{cmd_str}' ({self.session.retry_budget.max_signature_attempts} attempts). Do not retry; escalate.")
        if not sess_ok:
            recommendations.append(f"Session retry budget exhausted ({self.session.retry_budget.max_session_retries}). Pause and require manual intervention.")
        if not fam_ok:
            recommendations.append(f"Family budget exhausted for '{family}'. Switch strategy before retrying.")
        if not endpoint_ok:
            recommendations.append("Endpoint rate-limit budget near/exhausted; delay or batch requests.")
        if failure_type == "PERMISSION":
            recommendations.append("Confirm root authorization before executing; do not silently elevate.")
        if failure_type == "MISSING_DEPENDENCY":
            recommendations.append("Install the missing dependency first, then retry; do not retry the same command unchanged.")
        if failure_type == "WRONG_SYNTAX":
            recommendations.append("Correct command syntax before retrying; do not blindly repeat.")
        if failure_type == "RATE_LIMIT":
            recommendations.append("Respect Retry-After header; wait before retrying.")
        if similar_failures:
            recommendations.append(f"Found {len(similar_failures)} similar previous failure(s); prefer the recorded repair over blind retry.")
        if not recommendations:
            recommendations.append("No budget or pattern issues detected; proceed to Command Guard.")

        result_data = {
            "command": cmd_str,
            "family": family,
            "classification": {
                "failure_type": failure_type,
                "code": classification_code,
            },
            "hypotheses": hypotheses,
            "repair_match": repair_match,
            "previous_similar_failures": similar_failures,
            "recent_command_history": recent_command,
            "budgets": {
                "signature": {
                    "key": sig_key,
                    "can_retry": sig_ok,
                    "used": self.session.retry_budget.signature_attempts.get(sig_key, 0),
                    "limit": self.session.retry_budget.max_signature_attempts,
                },
                "session": {
                    "can_retry": sess_ok,
                    "used": self.session.retry_budget.session_retries,
                    "limit": self.session.retry_budget.max_session_retries,
                },
                "family": {
                    "key": fam_key,
                    "can_retry": fam_ok,
                    "used": self.session.retry_budget.family_attempts.get(fam_key, 0),
                    "limit": self.session.retry_budget.max_family_attempts,
                },
                "endpoint": {
                    "can_retry": endpoint_ok,
                    "used": len(endpoint_history),
                    "limit": self.session.retry_budget.max_endpoint_attempts,
                },
            },
            "recommendations": recommendations,
            "safe_to_proceed": sig_ok and sess_ok and fam_ok and endpoint_ok,
        }

        # Log this retrieval for the session (read of history + this guard result).
        self._append_jsonl(
            self.command_log,
            {
                "session_id": self.session.session_id,
                "timestamp": time.time(),
                "command": cmd_str,
                "family": family,
                "event": "retrieval_guard",
                "classification": failure_type,
                "safe_to_proceed": result_data["safe_to_proceed"],
            },
        )

        return ModuleResult(
            ok=True,
            status=Status.PASS if result_data["safe_to_proceed"] else Status.WARN,
            data=result_data,
            metadata={
                "classification": failure_type,
                "safe_to_proceed": result_data["safe_to_proceed"],
                "repair_found": repair_match is not None,
            },
        )

    def status_report(self) -> ModuleResult:
        details = [
            f"failure_log={self.failure_log} (exists={os.path.isfile(self.failure_log)})",
            f"command_log={self.command_log} (exists={os.path.isfile(self.command_log)})",
            f"classifications={len(CLASSIFICATIONS)}",
            f"repair_knowledge_loaded={bool(self.session.repair_knowledge)}",
        ]
        return ModuleResult(
            ok=True,
            status=Status.PASS,
            metadata={"detail": "; ".join(details)},
        )
