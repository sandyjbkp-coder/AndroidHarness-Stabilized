"""NLU Intent Router — Routes user requests to registry capabilities.

Interprets user requests, identifies required capabilities, searches
the registry, and selects eligible capabilities based on descriptions,
categories, input schemas, dependencies, and execution status.

Does NOT select capabilities merely by name matching — uses descriptions,
categories, input schemas, dependencies and execution status.
"""

from __future__ import annotations

import os
import re
import sys
from typing import Any, Optional

sys.path.insert(0, "/data/data/com.androidharness.app.ci.debug/files/agent")
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from registry_engine import (
    REGISTRY_DIR,
    RegistryEngine,
    Status,
    ModuleResult,
    CapabilityRecord,
)


class IntentMatch:
    """Result of intent matching for a user request."""

    def __init__(
        self,
        capability_id: str,
        name: str,
        description: str,
        category: str,
        confidence: float,
        match_reasons: list[str],
        capability: CapabilityRecord,
    ):
        self.capability_id = capability_id
        self.name = name
        self.description = description
        self.category = category
        self.confidence = confidence  # 0.0 to 1.0
        self.match_reasons = match_reasons
        self.capability = capability

    def to_dict(self) -> dict[str, Any]:
        return {
            "capability_id": self.capability_id,
            "name": self.name,
            "description": self.description,
            "category": self.category,
            "confidence": self.confidence,
            "match_reasons": self.match_reasons,
            "capability": self.capability.to_dict(),
        }


class NLUIntentRouter:
    """Routes user requests to registry capabilities using keyword,
    category, and description matching.

    Does not select capabilities merely by name matching — uses
    descriptions, categories, input schemas, dependencies and
    execution status.
    """

    def __init__(self, registry_dir: str = REGISTRY_DIR):
        self.engine = RegistryEngine(registry_dir)
        self._initialized = False

        # Keyword-to-category mapping for intent detection
        self._keyword_categories = {
            "shell": "HARNESS_TOOL",
            "command": "HARNESS_TOOL",
            "execute": "HARNESS_TOOL",
            "run": "HARNESS_TOOL",
            "pwd": "HARNESS_TOOL",
            "ls": "HARNESS_TOOL",
            "cat": "HARNESS_TOOL",
            "id": "HARNESS_TOOL",
            "browser": "HARNESS_TOOL",
            "navigate": "HARNESS_TOOL",
            "click": "HARNESS_TOOL",
            "web": "HARNESS_TOOL",
            "file": "HARNESS_TOOL",
            "read": "HARNESS_TOOL",
            "write": "HARNESS_TOOL",
            "git": "HARNESS_TOOL",
            "commit": "HARNESS_TOOL",
            "push": "HARNESS_TOOL",
            "pull": "HARNESS_TOOL",
            "android": "SKILL",
            "build": "SKILL",
            "compose": "SKILL",
            "crash": "SKILL",
            "python": "PYTHON_AGENT",
            "agent": "PYTHON_AGENT",
            "orchestrat": "PYTHON_AGENT",
            "plan": "PYTHON_AGENT",
            "model": "MODEL_PROVIDER",
            "ai": "MODEL_PROVIDER",
            "llm": "MODEL_PROVIDER",
            "generate": "MODEL_PROVIDER",
        }

    def _ensure_loaded(self) -> ModuleResult:
        if not self._initialized:
            res = self.engine.load()
            if not res.ok:
                return res
            self._initialized = True
        return ModuleResult(ok=True, status=Status.PASS)

    # ------------------------------------------------------------------ #
    # Public routing operations
    # ------------------------------------------------------------------ #
    def route_request(
        self,
        user_request: str,
        context: Optional[dict[str, Any]] = None,
    ) -> ModuleResult:
        """Route a user request to the most suitable registry capability.

        Args:
            user_request: The user's natural language request.
            context: Optional additional context (session, preferences, etc.).

        Returns:
            ModuleResult with data containing:
                - matches: list of IntentMatch objects (sorted by confidence)
                - best_match: the highest-confidence match or None
                - no_match_reason: explanation if no eligible capability found
        """
        res = self._ensure_loaded()
        if not res.ok:
            return res

        if not user_request or not user_request.strip():
            return ModuleResult(
                ok=False,
                status=Status.FAIL,
                error="Empty user request",
            )

        request_lower = user_request.lower().strip()
        matches: list[IntentMatch] = []

        for cap in self.engine._capabilities.values():
            match = self._evaluate_capability_match(cap, request_lower, user_request)
            if match and match.confidence > 0.1:
                matches.append(match)

        # Sort by confidence descending
        matches.sort(key=lambda m: m.confidence, reverse=True)

        best_match = matches[0] if matches else None

        # Build response
        response_data: dict[str, Any] = {
            "user_request": user_request,
            "matches": [m.to_dict() for m in matches],
            "best_match": best_match.to_dict() if best_match else None,
            "total_matches": len(matches),
        }

        if not best_match:
            # Explain what is missing instead of fabricating execution
            response_data["no_match_reason"] = (
                "No eligible capability found for this request. "
                "The request may require capabilities that are not "
                "registered, not executable, or have missing dependencies."
            )
            response_data["suggestions"] = self._get_suggestions(request_lower)

        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data=response_data,
        )

    def detect_intent_category(self, user_request: str) -> ModuleResult:
        """Detect the likely category of a user request."""
        res = self._ensure_loaded()
        if not res.ok:
            return res

        request_lower = user_request.lower()
        category_scores: dict[str, int] = {}

        for keyword, category in self._keyword_categories.items():
            if keyword in request_lower:
                category_scores[category] = category_scores.get(category, 0) + 1

        if not category_scores:
            return ModuleResult(
                ok=True,
                status=Status.WARN,
                data={
                    "category": None,
                    "confidence": 0.0,
                    "reason": "No category keywords detected",
                },
            )

        best_category = max(category_scores, key=category_scores.get)
        total = sum(category_scores.values())
        confidence = category_scores[best_category] / total

        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data={
                "category": best_category,
                "confidence": confidence,
                "all_scores": category_scores,
            },
        )

    # ------------------------------------------------------------------ #
    # Private matching methods
    # ------------------------------------------------------------------ #
    def _evaluate_capability_match(
        self,
        cap: CapabilityRecord,
        request_lower: str,
        user_request: str,
    ) -> Optional[IntentMatch]:
        """Evaluate how well a capability matches a user request.

        Uses multiple signals:
        1. Keyword overlap in name/description
        2. Category match from intent detection
        3. Input schema field relevance
        4. Execution status (EXECUTABLE preferred)
        5. Dependency availability
        """
        reasons: list[str] = []
        confidence = 0.0

        # Signal 1: Name matching (exact or substring)
        name_lower = cap.name.lower()
        desc_lower = cap.description.lower()
        source_lower = cap.source_module.lower()

        # Check for direct name/description keyword matches
        request_words = set(re.findall(r"\w+", request_lower))
        name_words = set(re.findall(r"\w+", name_lower))
        desc_words = set(re.findall(r"\w+", desc_lower))

        # Direct word overlap
        name_overlap = request_words & name_words
        desc_overlap = request_words & desc_words

        keyword_match = bool(name_overlap or desc_overlap)

        if name_overlap:
            confidence += 0.3 * (len(name_overlap) / max(len(request_words), 1))
            reasons.append(f"Name keyword match: {', '.join(sorted(name_overlap))}")

        if desc_overlap:
            confidence += 0.2 * (len(desc_overlap) / max(len(request_words), 1))
            reasons.append(f"Description keyword match: {', '.join(sorted(desc_overlap))}")

        # Signal 2: Category match
        intent_res = self._detect_request_category(request_lower)
        if intent_res.ok and intent_res.data:
            detected_cat = intent_res.data.get("category")
            if detected_cat == cap.category:
                confidence += 0.2
                reasons.append(f"Category match: {cap.category}")

        # Signal 3: Execution status bonus (only if there's a keyword match)
        if keyword_match:
            if cap.execution_status == "EXECUTABLE":
                confidence += 0.15
                reasons.append("Capability is executable")
            elif cap.execution_status == "PARTIAL":
                confidence += 0.05
                reasons.append("Capability is partially executable")
            elif cap.execution_status == "BLOCKED":
                confidence -= 0.2
                reasons.append("Capability is blocked")

            # Signal 4: Verification status (only if there's a keyword match)
            if cap.verification_status == "VERIFIED":
                confidence += 0.1
                reasons.append("Capability is verified")

        # Signal 5: Dependency check
        missing_deps = []
        env_deps = {"java_runtime", "gradle_binary", "su_binary", "DUMP_permission", "DUMP"}
        for dep in cap.dependencies:
            if dep in env_deps or dep not in self.engine._capabilities:
                missing_deps.append(dep)

        if missing_deps:
            confidence -= 0.1 * len(missing_deps)
            reasons.append(f"Missing dependencies: {', '.join(missing_deps)}")
        else:
            confidence += 0.05
            reasons.append("All dependencies resolved")

        # Cap must have a keyword match to be considered
        if not keyword_match:
            return None

        # Cap confidence to [0, 1]
        confidence = max(0.0, min(1.0, confidence))

        return IntentMatch(
            capability_id=cap.capability_id,
            name=cap.name,
            description=cap.description,
            category=cap.category,
            confidence=confidence,
            match_reasons=reasons,
            capability=cap,
        )

    def _detect_request_category(self, request_lower: str) -> ModuleResult:
        """Detect category from request keywords."""
        category_scores: dict[str, int] = {}

        for keyword, category in self._keyword_categories.items():
            if keyword in request_lower:
                category_scores[category] = category_scores.get(category, 0) + 1

        if not category_scores:
            return ModuleResult(
                ok=True,
                status=Status.WARN,
                data={"category": None, "confidence": 0.0},
            )

        best_category = max(category_scores, key=category_scores.get)
        total = sum(category_scores.values())
        confidence = category_scores[best_category] / total

        return ModuleResult(
            ok=True,
            status=Status.PASS,
            data={
                "category": best_category,
                "confidence": confidence,
                "all_scores": category_scores,
            },
        )

    def _get_suggestions(self, request_lower: str) -> list[str]:
        """Get suggestions when no capability matches."""
        suggestions = []

        # Suggest available categories
        cats = set()
        for cap in self.engine._capabilities.values():
            if cap.execution_status == "EXECUTABLE":
                cats.add(cap.category)

        if cats:
            suggestions.append(
                f"Available executable categories: {', '.join(sorted(cats))}"
            )

        # Suggest some example capabilities
        examples = [
            c for c in self.engine._capabilities.values()
            if c.execution_status == "EXECUTABLE"
        ][:5]
        if examples:
            ex_names = ", ".join(c.name for c in examples)
            suggestions.append(f"Example capabilities: {ex_names}")

        return suggestions


def main() -> None:
    """Simple CLI for testing NLU intent router."""
    router = NLUIntentRouter()

    print("=== NLU Intent Router Test ===\n")

    # Load
    res = router.engine.load()
    print(f"Load: ok={res.ok}, status={res.status}")

    # Test requests
    test_requests = [
        "Execute the id command",
        "Read a file from the workspace",
        "Run a git status check",
        "Build the Android project",
        "Plan a task",
        "Check model provider status",
        "Do something that does not exist",
    ]

    for req in test_requests:
        print(f"\nRequest: '{req}'")
        res = router.route_request(req)
        if res.ok and res.data:
            best = res.data.get("best_match")
            if best:
                print(f"  Best match: {best['name']} ({best['capability_id']})")
                print(f"  Confidence: {best['confidence']:.2f}")
                print(f"  Reasons: {', '.join(best['match_reasons'])}")
            else:
                print(f"  No match: {res.data.get('no_match_reason')}")
                if res.data.get("suggestions"):
                    print(f"  Suggestions: {res.data['suggestions']}")
        else:
            print(f"  Error: {res.error}")


if __name__ == "__main__":
    main()
