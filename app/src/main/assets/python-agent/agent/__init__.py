"""AndroidHarness memory-aware self-healing Agent.

Rebuilt as one coherent, modular, testable system. All modules exchange
structured results and are orchestrated through a single controlled
execution lifecycle:

    Session Init -> Task Planner -> Retrieval Guard -> Command Guard ->
    Approval Check -> Execution Engine -> Failure Guard -> Verification ->
    Memory Update -> Final Report

Existing files under .harness/ (agent.py, executor.py, nlu.py, metrics.py,
Markdown knowledge files, autostart docs) are preserved untouched; this
package builds *on top* of them rather than replacing them.
"""

from .types import (
    ModuleResult,
    Status,
    SessionContext,
    CommandSpec,
    ExecutionResult,
    FailureRecord,
    RetryBudget,
    StatusReport,
    ComponentStatus,
    secret_redact,
)

__all__ = [
    "ModuleResult",
    "Status",
    "SessionContext",
    "CommandSpec",
    "ExecutionResult",
    "FailureRecord",
    "RetryBudget",
    "StatusReport",
    "ComponentStatus",
    "secret_redact",
]
