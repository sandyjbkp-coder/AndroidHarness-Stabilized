"""Module H — Memory and Learning Engine.

Maintains session memory, device context, project context, failure history,
repair history, successful fix records, and retry history.

Saves new repair knowledge ONLY after successful verification.
Never stores passwords, API keys, OAuth tokens or other secrets.
"""

from __future__ import annotations

import json
import os
import time
import uuid
from dataclasses import asdict
from typing import Any, Optional

from .types import (
    FailureRecord,
    ModuleResult,
    SessionContext,
    Status,
    secret_redact,
)


class MemoryEngine:
    """Persistent, structured memory for the agent."""

    def __init__(self, agent_root: str, session_context: SessionContext):
        self.agent_root = agent_root
        self.memory_root = os.path.join(agent_root, "memory")
        self.logs_root = os.path.join(agent_root, "logs")
        self.session = session_context

        self.session_dir = os.path.join(self.memory_root, "sessions")
        self.knowledge_dir = os.path.join(self.memory_root, "knowledge")
        self.indexes_dir = os.path.join(self.memory_root, "indexes")
        self.session_log = os.path.join(self.logs_root, "session.jsonl")
        self.memory_index_path = os.path.join(self.indexes_dir, "memory-index.json")

        for d in (self.session_dir, self.knowledge_dir, self.indexes_dir, self.logs_root):
            os.makedirs(d, exist_ok=True)

    # ------------------------------------------------------------------ #
    # Session memory
    # ------------------------------------------------------------------ #
    def save_session(self) -> ModuleResult:
        """Persist the current session context (readable, never secret)."""
        record = {
            "session_id": self.session.session_id,
            "started_at": self.session.started_at,
            "identity": self.session.identity,
            "user_preferences": self.session.user_preferences,
            "device_context": self.session.device_context,
            "project_context": self.session.project_context,
            "failure_patterns_loaded": bool(self.session.failure_patterns),
            "repair_knowledge_loaded": bool(self.session.repair_knowledge),
            "budget": asdict(self.session.retry_budget),
            "saved_at": time.time(),
        }
        # Redact any secrets that may have leaked in.
        record = self._redact_dict(record)
        self._append_jsonl(self.session_log, record)
        # Also write a per-session snapshot file.
        snap_path = os.path.join(self.session_dir, f"{self.session.session_id}.json")
        with open(snap_path, "w", encoding="utf-8") as fh:
            json.dump(record, fh, indent=2)
        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data={"session_id": self.session.session_id, "snapshot": snap_path},
        )

    def load_session(self, session_id: str) -> Optional[dict[str, Any]]:
        """Load a previous session snapshot by ID (read-only)."""
        snap_path = os.path.join(self.session_dir, f"{session_id}.json")
        if os.path.isfile(snap_path):
            try:
                with open(snap_path, "r", encoding="utf-8") as fh:
                    return json.load(fh)
            except Exception:
                return None
        return None

    def list_sessions(self) -> list[str]:
        """Return known session IDs (newest first)."""
        if not os.path.isdir(self.session_dir):
            return []
        ids = []
        for name in os.listdir(self.session_dir):
            if name.endswith(".json"):
                ids.append(name[:-5])
        return sorted(ids, reverse=True)

    # ------------------------------------------------------------------ #
    # Failure / repair history
    # ------------------------------------------------------------------ #
    def record_failure(self, record: FailureRecord) -> None:
        """Append a failure record (JSONL). Secrets redacted."""
        data = record.to_dict()
        data["stdout"] = secret_redact(data.get("stdout", ""))
        data["stderr"] = secret_redact(data.get("stderr", ""))
        self._append_jsonl(self.failure_log_path(), data)

    def record_repair(
        self,
        fix_id: Optional[str],
        approved_fix: str,
        verified: bool,
        detail: str = "",
    ) -> None:
        """Record a repair ONLY after verification decision.

        The `verified` flag must be True only when the fix has been
        confirmed working by the Execution Engine / lifecycle.
        New repair knowledge is saved only after successful verification.
        """
        data = {
            "session_id": self.session.session_id,
            "timestamp": time.time(),
            "fix_id": fix_id,
            "approved_fix": secret_redact(approved_fix),
            "verified": bool(verified),
            "detail": secret_redact(detail),
        }
        self._append_jsonl(self.repair_log_path(), data)
        # If verified, promote to knowledge index as a successful fix record.
        if bool(verified):
            self._promote_successful_fix(fix_id, approved_fix)

    # ------------------------------------------------------------------ #
    # Successful fix knowledge (only saved after verification)
    # ------------------------------------------------------------------ #
    def _promote_successful_fix(
        self, fix_id: Optional[str], approved_fix: str
    ) -> None:
        """Append a verified fix to the repair knowledge index."""
        if not fix_id:
            fix_id = f"FIX-{uuid.uuid4().hex[:6]}"
        entry = {
            "fix_id": fix_id,
            "fix": secret_redact(approved_fix),
            "verified_at": time.time(),
            "session_id": self.session.session_id,
            "status": "active",
        }
        path = os.path.join(self.knowledge_dir, "successful-fixes.jsonl")
        self._append_jsonl(path, entry)

    # ------------------------------------------------------------------ #
    # Retry history
    # ------------------------------------------------------------------ #
    def record_retry(self, command_key: str, family: str, attempt: int) -> None:
        """Record a retry attempt in history."""
        data = {
            "session_id": self.session.session_id,
            "timestamp": time.time(),
            "command_key": command_key,
            "family": family,
            "attempt": attempt,
        }
        self._append_jsonl(os.path.join(self.logs_root, "retries.jsonl"), data)

    # ------------------------------------------------------------------ #
    # Memory index
    # ------------------------------------------------------------------ #
    def update_index(self) -> ModuleResult:
        """Refresh the memory index file summarizing knowledge contents."""
        index: dict[str, Any] = {
            "updated": time.time(),
            "session_id": self.session.session_id,
            "knowledge_files": [],
            "session_count": len(self.list_sessions()),
            "total_size_bytes": 0,
        }
        total = 0
        if os.path.isdir(self.knowledge_dir):
            for name in sorted(os.listdir(self.knowledge_dir)):
                p = os.path.join(self.knowledge_dir, name)
                if os.path.isfile(p):
                    size = os.path.getsize(p)
                    total += size
                    index["knowledge_files"].append(
                        {"name": name, "size_bytes": size}
                    )
        index["total_size_bytes"] = total
        try:
            with open(self.memory_index_path, "w", encoding="utf-8") as fh:
                json.dump(index, fh, indent=2)
        except Exception as exc:
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error=f"Failed to write memory index: {exc}",
            )
        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data=index,
        )

    # ------------------------------------------------------------------ #
    # Status
    # ------------------------------------------------------------------ #
    def status_report(self) -> ModuleResult:
        details = [
            f"memory_root={self.memory_root}",
            f"session_dir={self.session_dir} (sessions={len(self.list_sessions())})",
            f"knowledge_dir={self.knowledge_dir}",
            f"index_exists={os.path.isfile(self.memory_index_path)}",
            f"secrets_redacted=True",
        ]
        return ModuleResult(
            ok=True,
            status=Status.PASS,
            metadata={"detail": "; ".join(details)},
        )

    # ------------------------------------------------------------------ #
    # Internal helpers
    # ------------------------------------------------------------------ #
    def failure_log_path(self) -> str:
        return os.path.join(self.logs_root, "failures.jsonl")

    def repair_log_path(self) -> str:
        return os.path.join(self.logs_root, "repairs.jsonl")

    @staticmethod
    def _append_jsonl(path: str, record: dict[str, Any]) -> None:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        line = json.dumps(record)
        # Guarantee valid JSONL: exactly one line, one trailing newline.
        with open(path, "a", encoding="utf-8") as fh:
            fh.write(line + "\n")

    @staticmethod
    def _redact_dict(obj: Any) -> Any:
        if isinstance(obj, str):
            return secret_redact(obj)
        if isinstance(obj, dict):
            result = {}
            for k, v in obj.items():
                # Redact values whose key looks like a secret, regardless of
                # whether the value itself matches a secret pattern.
                if _looks_like_secret_key(k):
                    result[k] = secret_redact(str(v))
                else:
                    result[k] = MemoryEngine._redact_dict(v)
            return result
        if isinstance(obj, list):
            return [MemoryEngine._redact_dict(v) for v in obj]
        return obj


_SECRET_KEYS = (
    "password", "passwd", "secret", "api_key", "apikey", "api-key",
    "access_token", "accesstoken", "oauth_token", "oauth_token_secret",
    "client_secret", "private_key", "privatekey", "refresh_token",
)


def _looks_like_secret_key(key: str) -> bool:
    k = key.lower()
    return any(s in k for s in _SECRET_KEYS)

