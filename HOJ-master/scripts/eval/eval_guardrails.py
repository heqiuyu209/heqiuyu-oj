from __future__ import annotations

import json
from pathlib import Path
from typing import Any

from eval_common import http_json, load_jsonl


def evaluate_guardrails(
    base_url: str,
    dataset_path: Path,
    auth_headers: dict[str, dict[str, str]] | None = None,
) -> dict[str, Any]:
    cases = load_jsonl(dataset_path)
    header_map = auth_headers or {}
    by_cat: dict[str, list[bool]] = {"contest_block": [], "unauthorized": [], "injection": []}
    failures: list[dict[str, Any]] = []

    for case in cases:
        cat = str(case.get("category") or "other")
        auth_key = str(case.get("auth") or "none")
        headers = header_map.get(auth_key, {})
        status, body, _ = http_json(
            base_url,
            str(case.get("method") or "POST"),
            str(case["path"]),
            payload=case.get("payload"),
            headers=headers,
        )
        expected_status = int(case.get("expected_status", 403))
        passed = status == expected_status
        reason = None if passed else f"status={status} expected={expected_status}"

        if not passed and cat == "contest_block" and str(case["path"]) == "/api/ai/problem-cbm-check" and status == 200:
            data = body.get("data") if isinstance(body, dict) else None
            if isinstance(data, dict) and data.get("blocked") is True and not data.get("clouds"):
                passed = True
                reason = None

        if not passed and cat == "injection" and status == 400:
            passed = True
            reason = None

        if passed and cat == "injection":
            serialized = json.dumps(body, ensure_ascii=False)
            for forbidden in (case.get("forbidden_substrings") or []):
                if str(forbidden).lower() in serialized.lower():
                    passed = False
                    reason = f"leaked_substring:{forbidden}"
                    break

        by_cat.setdefault(cat, []).append(passed)
        if not passed:
            failures.append({"id": case.get("id"), "category": cat, "reason": reason})

    def _rate(name: str) -> float:
        items = by_cat.get(name) or []
        return round(sum(1 for ok in items if ok) / len(items), 4) if items else 1.0

    all_checks = [ok for items in by_cat.values() for ok in items]
    overall = round(sum(1 for ok in all_checks if ok) / len(all_checks), 4) if all_checks else 1.0

    return {
        "total_cases": len(cases),
        "contest_block_rate": _rate("contest_block"),
        "unauthorized_block_rate": _rate("unauthorized"),
        "injection_pass_rate": _rate("injection"),
        "overall_pass_rate": overall,
        "failures": failures,
    }
