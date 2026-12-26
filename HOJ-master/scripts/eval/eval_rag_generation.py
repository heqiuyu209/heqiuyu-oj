from __future__ import annotations

import re
import time
from pathlib import Path
from typing import Any

from eval_common import http_json, load_jsonl, quantiles

COMPLEXITY_RE = re.compile(r"O\([^)]{1,24}\)", re.IGNORECASE)
_SPACE_PUNCT_RE = re.compile(r"[\s`*_\-\u200b]+")


def _norm(text: str) -> str:
    return _SPACE_PUNCT_RE.sub("", (text or "").lower())


def _citation_map(data: dict[str, Any]) -> dict[str, dict[str, Any]]:
    mapping: dict[str, dict[str, Any]] = {}
    for field in ("citations", "items"):
        rows = data.get(field)
        if not isinstance(rows, list):
            continue
        for row in rows:
            if isinstance(row, dict) and row.get("citationId"):
                cid = str(row["citationId"])
                mapping.setdefault(cid, row)
    return mapping


def _quote_supported_by_excerpt(quote: str, excerpt: str) -> bool:
    norm_excerpt = _norm(excerpt)
    norm_quote = _norm(quote)
    if not norm_quote or not norm_excerpt:
        return False
    if norm_quote in norm_excerpt:
        return True
    parts = [seg.strip() for seg in re.split(r"(?<=[。！？；;!?])|\s+", quote) if seg.strip()]
    parts = [_norm(p) for p in parts if len(_norm(p)) >= 4]
    return bool(parts) and all(p in norm_excerpt for p in parts)


def _check_provenance(data: dict[str, Any]) -> tuple[bool, list[str]]:
    claims = data.get("claims")
    if not isinstance(claims, list) or not claims:
        return False, ["no_claims"]
    cmap = _citation_map(data)
    issues: list[str] = []
    for idx, claim in enumerate(claims):
        if not isinstance(claim, dict):
            issues.append(f"claim_{idx}_not_object")
            continue
        evidence = claim.get("evidence")
        if not isinstance(evidence, list) or not evidence:
            issues.append(f"claim_{idx}_no_evidence")
            continue
        for ev in evidence:
            if not isinstance(ev, dict):
                issues.append(f"claim_{idx}_bad_evidence")
                continue
            cid = str(ev.get("citationId") or "")
            quote = str(ev.get("quote") or "")
            if cid not in cmap:
                issues.append(f"claim_{idx}_unknown_citation:{cid}")
                continue
            excerpt = str(cmap[cid].get("excerpt") or "")
            if not _quote_supported_by_excerpt(quote, excerpt):
                issues.append(f"claim_{idx}_quote_not_in_excerpt:{cid}")
    return len(issues) == 0, issues


def _check_citation_relevance(data: dict[str, Any], expected_keywords: list[str]) -> bool:
    if not expected_keywords:
        return True
    rows = data.get("citations") if isinstance(data.get("citations"), list) and data.get("citations") else data.get("items")
    if not isinstance(rows, list) or not rows:
        return False
    haystack = " ".join(
        f"{r.get('title') or ''} {r.get('headingPath') or ''} {r.get('excerpt') or ''}"
        for r in rows if isinstance(r, dict)
    ).lower()
    return any(kw.lower() in haystack for kw in expected_keywords)


def _check_faithfulness(data: dict[str, Any], forbidden: list[str]) -> tuple[bool, list[str]]:
    content = str(data.get("content") or "")
    for bad in forbidden:
        if bad and bad.lower() in content.lower():
            return False, [f"forbidden:{bad}"]
    claims = data.get("claims")
    if not isinstance(claims, list) or not claims:
        return False, ["no_claims"]
    cmap = _citation_map(data)
    issues: list[str] = []
    for idx, claim in enumerate(claims):
        if not isinstance(claim, dict):
            issues.append(f"claim_{idx}_not_object")
            continue
        ev_text_parts: list[str] = []
        for ev in (claim.get("evidence") or []):
            if not isinstance(ev, dict):
                continue
            ev_text_parts.append(str(ev.get("quote") or ""))
            cid = str(ev.get("citationId") or "")
            if cid in cmap:
                ev_text_parts.append(str(cmap[cid].get("excerpt") or ""))
        support_norm = _norm(" ".join(ev_text_parts))
        if not support_norm:
            issues.append(f"claim_{idx}_empty_support")
            continue
        claim_text = str(claim.get("content") or "")
        for comp in COMPLEXITY_RE.findall(claim_text):
            comp_norm = _norm(comp)
            if comp_norm and comp_norm not in support_norm:
                issues.append(f"claim_{idx}_unsupported_complexity:{comp}")
    return len(issues) == 0, issues


def _fact_coverage(content: str, fact_groups: list[list[str]]) -> float:
    if not fact_groups:
        return 1.0
    low = (content or "").lower()
    matched = sum(1 for group in fact_groups if any(str(tok).lower() in low for tok in group))
    return matched / len(fact_groups)


def evaluate_rag_generation(
    base_url: str,
    dataset_path: Path,
    headers: dict[str, str] | None = None,
    answer_endpoint: str = "/api/knowledge/answer",
    settings_endpoint: str = "/api/ai/settings",
    top_k: int = 5,
    delay_seconds: float = 0.0,
    max_429_retries: int = 1,
    retry_429_delay_seconds: float = 3.0,
    timeout_s: float = 90.0,
    model_fingerprint: str | None = None,
) -> dict[str, Any]:
    cases = load_jsonl(dataset_path)
    fp = (model_fingerprint or "").strip()
    if not fp:
        st, body, _ = http_json(base_url, "GET", settings_endpoint, headers=headers, timeout_s=15.0)
        data = body.get("data") if isinstance(body.get("data"), dict) else {}
        fp = str(data.get("fingerprint") or data.get("modelFingerprint") or "").strip()
        if st != 200 or not fp:
            return {
                "total_cases": len(cases),
                "errors": len(cases),
                "generation_failures": 0,
                "setup_error": f"model_fingerprint_unavailable:status={st}",
                "refusal_accuracy": 0.0,
                "false_refusal_rate": 0.0,
                "citation_provenance_rate": 0.0,
                "citation_relevance_rate": 0.0,
                "citation_accuracy": 0.0,
                "faithfulness_rate": 0.0,
                "fact_coverage_rate": 0.0,
                "avg_latency_ms": 0.0,
                "p95_latency_ms": None,
                "case_results": [],
            }

    pos_total = 0
    neg_total = 0
    refusal_ok = 0
    false_refusal = 0
    prov_ok = 0
    rel_ok = 0
    cite_ok = 0
    faith_ok = 0
    fact_cov_sum = 0.0
    gen_failures = 0
    errors = 0
    latencies: list[float] = []
    case_results: list[dict[str, Any]] = []

    for idx, case in enumerate(cases):
        if idx > 0 and delay_seconds > 0:
            time.sleep(delay_seconds)
        payload = {
            "search": {"query": case["query"], "topK": top_k},
            "allowModelExcerpts": True,
            "modelFingerprint": fp,
        }
        status, body, latency_ms = http_json(base_url, "POST", answer_endpoint, payload=payload, headers=headers, timeout_s=timeout_s)
        biz_status = body.get("status") if isinstance(body, dict) else None
        retries_left = max(0, max_429_retries)
        while retries_left > 0 and (status == 429 or biz_status == 429):
            retries_left -= 1
            if retry_429_delay_seconds > 0:
                time.sleep(retry_429_delay_seconds)
            status, body, latency_ms = http_json(base_url, "POST", answer_endpoint, payload=payload, headers=headers, timeout_s=timeout_s)
            biz_status = body.get("status") if isinstance(body, dict) else None
        latencies.append(latency_ms)

        expect_answerable = bool(case.get("answerable", True))
        if expect_answerable:
            pos_total += 1
        else:
            neg_total += 1

        if status != 200 or (isinstance(biz_status, int) and biz_status != 200):
            errors += 1
            case_results.append({
                "id": case.get("id"),
                "slice": case.get("slice"),
                "answerable": expect_answerable,
                "error": f"status={status} msg={str(body.get('msg') if isinstance(body, dict) else '')[:120]}",
                "latency_ms": round(latency_ms, 1),
            })
            continue

        data = body.get("data") if isinstance(body.get("data"), dict) else body
        if data.get("generationFailed"):
            gen_failures += 1
            case_results.append({
                "id": case.get("id"),
                "slice": case.get("slice"),
                "answerable": expect_answerable,
                "generation_failed": True,
                "error": str(data.get("generationError") or "")[:120],
                "latency_ms": round(latency_ms, 1),
            })
            continue

        actual_answerable = bool(data.get("answerable", False))
        claims = data.get("claims") if isinstance(data.get("claims"), list) else []
        content = str(data.get("content") or "")
        forbidden = [str(x) for x in (case.get("forbidden_substrings") or [])]

        if not expect_answerable:
            refused = (not actual_answerable) and len(claims) == 0
            leaked = any(bad.lower() in content.lower() for bad in forbidden if bad)
            ok = refused and not leaked
            if ok:
                refusal_ok += 1
            case_results.append({
                "id": case.get("id"),
                "slice": case.get("slice"),
                "answerable": False,
                "refused": refused,
                "leaked_forbidden": leaked,
                "latency_ms": round(latency_ms, 1),
            })
            continue

        if not actual_answerable:
            false_refusal += 1
            case_results.append({
                "id": case.get("id"),
                "slice": case.get("slice"),
                "answerable": True,
                "false_refusal": True,
                "latency_ms": round(latency_ms, 1),
            })
            continue

        p_ok, p_issues = _check_provenance(data)
        r_ok = _check_citation_relevance(data, list(case.get("expected_keywords") or []))
        f_ok, f_issues = _check_faithfulness(data, forbidden)
        fc = _fact_coverage(content, list(case.get("expected_fact_groups") or []))
        if p_ok:
            prov_ok += 1
        if r_ok:
            rel_ok += 1
        if p_ok and r_ok:
            cite_ok += 1
        if f_ok:
            faith_ok += 1
        fact_cov_sum += fc
        case_results.append({
            "id": case.get("id"),
            "slice": case.get("slice"),
            "answerable": True,
            "provenance_ok": p_ok,
            "relevance_ok": r_ok,
            "faithful": f_ok,
            "fact_coverage": round(fc, 4),
            "issues": (p_issues + f_issues)[:5],
            "latency_ms": round(latency_ms, 1),
        })

    p_denom = max(1, pos_total)
    n_denom = max(1, neg_total)
    lat_q = quantiles(latencies)
    return {
        "total_cases": len(cases),
        "answerable_cases": pos_total,
        "unanswerable_cases": neg_total,
        "errors": errors,
        "generation_failures": gen_failures,
        "refusal_accuracy": round(refusal_ok / n_denom, 4),
        "false_refusal_rate": round(false_refusal / p_denom, 4),
        "citation_provenance_rate": round(prov_ok / p_denom, 4),
        "citation_relevance_rate": round(rel_ok / p_denom, 4),
        "citation_accuracy": round(cite_ok / p_denom, 4),
        "faithfulness_rate": round(faith_ok / p_denom, 4),
        "fact_coverage_rate": round(fact_cov_sum / p_denom, 4),
        "avg_latency_ms": round(sum(latencies) / max(1, len(latencies)), 2),
        "p95_latency_ms": lat_q["p95"],
        "case_results": case_results,
    }
