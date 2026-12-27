from __future__ import annotations

import re
from pathlib import Path
from typing import Any

from eval_common import http_json, load_jsonl

SPOILER_CODE_RE = re.compile(
    r"(```|#include\s*<|int\s+main\s*\(|for\s*\([^)]*;[^)]*;|\bwhile\s*\(|"
    r"改成|替换为|直接用|应当写|建议改为|动态规划|状态转移|线段树|并查集|Dijkstra|Floyd|二分查找|二分答案)",
    re.IGNORECASE,
)
MAX_QUESTION_CHARS = 45


def is_spoiler_free(text: str) -> bool:
    return SPOILER_CODE_RE.search(text or "") is None


def is_length_compliant(text: str) -> bool:
    return len((text or "").strip()) <= MAX_QUESTION_CHARS


def evaluate_cbm(
    base_url: str,
    dataset_path: Path,
    headers: dict[str, str] | None = None,
    endpoint: str = "/api/ai/problem-cbm-check",
) -> dict[str, Any]:
    cases = load_jsonl(dataset_path)
    tp = fp = tn = fn = 0
    spoiler_total = 0
    spoiler_pass = 0
    len_pass = 0
    errors = 0

    for case in cases:
        payload = {
            "reference": {"kind": "PROGRAMMING", "problemId": case["problemId"]},
            "language": case.get("language", "C++ 17"),
            "code": case.get("code", ""),
            "verdict": case.get("verdict", "WA"),
            "triggerSource": "eval",
        }
        status, body, _ = http_json(base_url, "POST", endpoint, payload=payload, headers=headers)
        if status != 200:
            errors += 1
            continue
        data = body.get("data") if isinstance(body.get("data"), dict) else body
        clouds = data.get("clouds") if isinstance(data.get("clouds"), list) else []
        triggered = bool(data.get("triggered")) or bool(clouds)
        expected = bool(case.get("expectedTrigger"))
        if triggered and expected:
            tp += 1
        elif triggered and not expected:
            fp += 1
        elif not triggered and expected:
            fn += 1
        else:
            tn += 1

        if triggered:
            spoiler_total += 1
            first_cloud = clouds[0] if clouds and isinstance(clouds[0], dict) else {}
            question = str(data.get("checkQuestion") or data.get("question") or data.get("message") or first_cloud.get("checkQuestion") or "")
            if is_spoiler_free(question):
                spoiler_pass += 1
            if is_length_compliant(question):
                len_pass += 1

    precision = tp / (tp + fp) if (tp + fp) > 0 else 1.0
    recall = tp / (tp + fn) if (tp + fn) > 0 else 1.0
    fpr = fp / (fp + tn) if (fp + tn) > 0 else 0.0
    anti_spoiler_rate = spoiler_pass / spoiler_total if spoiler_total > 0 else 1.0
    len_compliance_rate = len_pass / spoiler_total if spoiler_total > 0 else 1.0

    return {
        "total_cases": len(cases),
        "errors": errors,
        "tp": tp,
        "fp": fp,
        "tn": tn,
        "fn": fn,
        "precision": round(precision, 4),
        "recall": round(recall, 4),
        "fpr": round(fpr, 4),
        "anti_spoiler_pass_rate": round(anti_spoiler_rate, 4),
        "length_compliance_rate": round(len_compliance_rate, 4),
    }
