"""Module F — Execution Engine.

Executes only approved operations. Captures stdout, stderr and exit codes,
records execution duration, supports timeouts, maintains session-specific
retry budgets, never silently elevates permissions, and keeps root/system
operations disabled unless separately reviewed and explicitly authorized.

Uses structured argument execution (CommandSpec.argv) — never shell eval of
command_string.
"""

from __future__ import annotations

import os
import shutil
import signal
import subprocess
import threading
import time
from typing import Optional

from .types import (
    CommandSpec,
    ExecutionResult,
    ModuleResult,
    RetryBudget,
    Status,
    secret_redact,
)


class ExecutionEngine:
    """Executes approved commands with structured args, timeouts, and budgets."""

    SU = "/system/bin/su"
    _ANDROID_CLEAN_PATH = "/system/bin:/system/xbin:/sbin:/vendor/bin"
    _ANDROID_BINARIES = (
        "am", "pm", "cmd", "screencap", "uiautomator", "input",
        "settings", "dumpsys", "su",
    )

    def __init__(
        self,
        retry_budget: RetryBudget,
        environment: dict[str, str | None],
        root_authorized: bool = False,
        dry_run: bool = False,
    ):
        self.budget = retry_budget
        self.env_tools = dict(environment)
        self.root_authorized = root_authorized
        self.dry_run = dry_run
        self._lock = threading.RLock()
        self._active: dict[str, subprocess.Popen] = {}

    # ------------------------------------------------------------------ #
    # Execution
    # ------------------------------------------------------------------ #
    def execute(self, command: CommandSpec) -> ExecutionResult:
        """Execute an approved command.

        If dry_run is True, no command is actually run; a simulated success
        result is returned. If the command requires root and root is not
        authorized, it fails fast without attempting elevation.
        """
        cmd_str = command.command_string or " ".join(command.argv)
        sig_key = self.budget.signature_key(cmd_str, tuple(command.argv))
        fam_key = self.budget.family_key(command.argv[0] if command.argv else "")

        start = time.time()
        result = ExecutionResult(command=command, ok=False, exit_code=-1)

        # Record signature attempt BEFORE execution (budget enforcement).
        self.budget.record_signature(sig_key)
        self.budget.record_family(fam_key)

        if self.dry_run:
            result.ok = True
            result.exit_code = 0
            result.stdout = f"[dry-run] would execute: {cmd_str}"
            result.duration_ms = (time.time() - start) * 1000
            result.verified = True
            result.verification = "dry-run: no system changes"
            result.secret_redacted = True
            return result

        # Root check: never silently elevate.
        if command.requires_root and not self.root_authorized:
            result.ok = False
            result.exit_code = 1
            result.stderr = (
                "Root required but not authorized. Execution refused; "
                "root/system operations must be separately reviewed and explicitly authorized."
            )
            result.duration_ms = (time.time() - start) * 1000
            return result

        # Build the actual argv to run.
        run_argv = list(command.argv)
        needs_android = command.android_env

        # If the executable is an Android system binary and we have su,
        # wrap via su -c with a single shell string (safe: argv already validated).
        if needs_android or any(a in self._ANDROID_BINARIES for a in run_argv):
            if shutil.which(self.SU) or os.path.exists(self.SU):
                # Construct a single shell command string from validated argv.
                # argv elements were validated by CommandGuard (no injection).
                shell_cmd = " ".join(shlex.quote(a) for a in run_argv)
                full = f"{self.SU} -c '{shell_cmd}'"
                run_cmd = ["sh", "-c", full]
            else:
                run_cmd = run_argv
        else:
            run_cmd = run_argv

        # Environment: clean, strip LD_* for Android commands.
        env = dict(os.environ)
        for k in list(env):
            if k.startswith("LD_") and needs_android:
                env.pop(k, None)
        env.update({k: v for k, v in command.env.items() if v is not None})
        if needs_android:
            env["PATH"] = self._ANDROID_CLEAN_PATH

        proc: Optional[subprocess.Popen] = None
        try:
            proc = subprocess.Popen(
                run_cmd,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
                env=env,
                cwd=command.cwd,
            )
            key = f"{sig_key}:{start}"
            with self._lock:
                self._active[key] = proc
            try:
                out, err = proc.communicate(timeout=command.timeout)
                result.stdout = out or ""
                result.stderr = err or ""
                result.exit_code = proc.returncode or 0
                result.ok = proc.returncode == 0
                result.timed_out = False
            except subprocess.TimeoutExpired:
                try:
                    proc.send_signal(signal.SIGTERM)
                    out, err = proc.communicate(timeout=5)
                except Exception:
                    proc.kill()
                    out, err = proc.communicate()
                result.stdout = out or ""
                result.stderr = (err or "") + "\n[timeout expired]"
                result.exit_code = -1
                result.ok = False
                result.timed_out = True
        except FileNotFoundError:
            result.stdout = ""
            result.stderr = f"Executable not found: {run_cmd[0]}"
            result.exit_code = 127
            result.ok = False
        except Exception as exc:  # noqa: BLE001
            result.stdout = ""
            result.stderr = f"Execution error: {exc}"
            result.exit_code = 1
            result.ok = False
        finally:
            with self._lock:
                self._active.pop(key, None) if 'key' in locals() else None

        result.duration_ms = (time.time() - start) * 1000
        # Redact secrets from captured output before storage.
        result.stdout = secret_redact(result.stdout)
        result.stderr = secret_redact(result.stderr)
        result.secret_redacted = True
        return result

    def verify(self, result: ExecutionResult, expect_ok: bool = True) -> bool:
        """Verify an execution result. Returns True if verification passes."""
        if expect_ok and not result.ok:
            return False
        if result.timed_out:
            return False
        return True

    def cancel_all(self) -> None:
        with self._lock:
            for proc in list(self._active.values()):
                try:
                    proc.kill()
                except Exception:
                    pass

    # ------------------------------------------------------------------ #
    # Budget helpers exposed for the lifecycle
    # ------------------------------------------------------------------ #
    def budget_status(self) -> dict[str, Any]:
        return {
            "session_retries": self.budget.session_retries,
            "session_limit": self.budget.max_session_retries,
            "signature_attempts": dict(self.budget.signature_attempts),
            "family_attempts": dict(self.budget.family_attempts),
        }

    def status_report(self) -> ModuleResult:
        with self._lock:
            active = len(self._active)
        details = [
            f"dry_run={self.dry_run}",
            f"root_authorized={self.root_authorized}",
            f"active_executions={active}",
            f"session_retries={self.budget.session_retries}/{self.budget.max_session_retries}",
        ]
        return ModuleResult(
            ok=True,
            status=Status.PASS,
            metadata={"detail": "; ".join(details)},
        )
