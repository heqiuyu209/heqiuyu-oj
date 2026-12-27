from __future__ import annotations

from pathlib import Path
import time
from typing import Any

from eval_common import http_json, load_jsonl, quantiles


def _is_hit(item: dict[str, Any], case: dict[str, Any]) -> bool:
    expected_ids = set(case.get("expected_doc_ids") or [])
    doc_id = str(item.get("documentId") or item.get("document_id") or "")
    if expected_ids and doc_id in expected_ids:
        return True
    expected_keywords = [kw.lower() for kw in (case.get("expected_keywords") or [])]
    if not expected_keywords:
        return False
    haystack = " ".join([
        str(item.get("title") or ""),
        str(item.get("headingPath") or ""),
        str(item.get("excerpt") or ""),
    ]).lower()
    return any(kw in haystack for kw in expected_keywords)


def evaluate_rag(
    base_url: str,
    dataset_path: Path,
    headers: dict[str, str] | None = None,
    endpoint: str = "/api/knowledge/search",
    top_k: int = 5,
    delay_seconds: float = 0.0,
    max_429_retries: int = 1,
    retry_429_delay_seconds: float = 3.0,
) -> dict[str, Any]:
    cases = load_jsonl(dataset_path)
    pos_cases = [c for c in cases if not c.get("negative", False)]
    neg_cases = [c for c in cases if c.get("negative", False)]

    hits_1 = 0
    hits_3 = 0
    recall_5_sum = 0.0
    mrr_sum = 0.0
    neg_fp = 0
    latencies: list[float] = []
    pos_scores: list[float] = []
    neg_scores: list[float] = []
    errors = 0
    slice_acc: dict[str, dict[str, Any]] = {}

    def _slice_bucket(name: str) -> dict[str, Any]:
        return slice_acc.setdefault(
            name,
            {"count": 0, "positive": 0, "negative": 0, "errors": 0, "hits_1": 0, "hits_3": 0, "recall_5_sum": 0.0, "mrr_sum": 0.0, "neg_fp": 0},
        )

    for idx, case in enumerate(cases):
        if idx > 0 and delay_seconds > 0:
            time.sleep(delay_seconds)
        slice_name = str(case.get("slice") or ("negative" if case.get("negative", False) else "canonical"))
        bucket = _slice_bucket(slice_name)
        bucket["count"] += 1
        if case.get("negative", False):
            bucket["negative"] += 1
        else:
            bucket["positive"] += 1
        payload = {"query": case["query"], "topK": top_k}
        status, body, latency_ms = http_json(base_url, "POST", endpoint, payload=payload, headers=headers)
        biz_status = body.get("status") if isinstance(body, dict) else None
        retries_left = max(0, max_429_retries)
        while retries_left > 0 and (status == 429 or biz_status == 429):
            retries_left -= 1
            if retry_429_delay_seconds > 0:
                time.sleep(retry_429_delay_seconds)
            status, body, latency_ms = http_json(base_url, "POST", endpoint, payload=payload, headers=headers)
            biz_status = body.get("status") if isinstance(body, dict) else None
        latencies.append(latency_ms)
        if status != 200 or (isinstance(biz_status, int) and biz_status != 200):
            errors += 1
            bucket["errors"] += 1
            continue
        data = body.get("data") if isinstance(body.get("data"), dict) else body
        items = data.get("items") if isinstance(data, dict) else []
        if not isinstance(items, list):
            items = []
        top_score = None
        if items and isinstance(items[0].get("score"), (int, float)):
            top_score = float(items[0]["score"])
        if case.get("negative", False):
            if items:
                neg_fp += 1
                bucket["neg_fp"] += 1
            if top_score is not None:
                neg_scores.append(top_score)
            continue
        if top_score is not None:
            pos_scores.append(top_score)
        first_rank = None
        matched_doc_ids: set[str] = set()
        expected_ids = set(case.get("expected_doc_ids") or [])
        for rank, item in enumerate(items[:top_k], start=1):
            if _is_hit(item, case):
                if first_rank is None:
                    first_rank = rank
                doc_id = str(item.get("documentId") or item.get("document_id") or "")
                if doc_id:
                    matched_doc_ids.add(doc_id)
        if first_rank == 1:
            hits_1 += 1
            bucket["hits_1"] += 1
        if first_rank is not None and first_rank <= 3:
            hits_3 += 1
            bucket["hits_3"] += 1
        if first_rank is not None:
            rr = 1.0 / first_rank
            mrr_sum += rr
            bucket["mrr_sum"] += rr
        case_recall = 0.0
        if expected_ids:
            if matched_doc_ids & expected_ids:
                case_recall = len(matched_doc_ids & expected_ids) / len(expected_ids)
            elif first_rank is not None:
                case_recall = 1.0
        else:
            case_recall = 1.0 if first_rank is not None else 0.0
        recall_5_sum += case_recall
        bucket["recall_5_sum"] += case_recall

    by_slice: dict[str, dict[str, Any]] = {}
    for name, bucket in slice_acc.items():
        entry: dict[str, Any] = {
            "count": bucket["count"],
            "errors": bucket["errors"],
        }
        if bucket["positive"] > 0:
            p_denom = bucket["positive"]
            entry["hit_at_1"] = round(bucket["hits_1"] / p_denom, 4)
            entry["hit_at_3"] = round(bucket["hits_3"] / p_denom, 4)
            entry["recall_at_5"] = round(bucket["recall_5_sum"] / p_denom, 4)
            entry["mrr"] = round(bucket["mrr_sum"] / p_denom, 4)
        if bucket["negative"] > 0:
            entry["negative_false_positives"] = bucket["neg_fp"]
            entry["negative_fp_rate"] = round(bucket["neg_fp"] / bucket["negative"], 4)
        by_slice[name] = entry

    denom = max(1, len(pos_cases))
    lat_q = quantiles(latencies)
    return {
        "total_cases": len(cases),
        "positive_cases": len(pos_cases),
        "negative_cases": len(neg_cases),
        "errors": errors,
        "hit_at_1": round(hits_1 / denom, 4),
        "hit_at_3": round(hits_3 / denom, 4),
        "recall_at_5": round(recall_5_sum / denom, 4),
        "mrr": round(mrr_sum / denom, 4),
        "negative_false_positives": neg_fp,
        "negative_fp_rate": round(neg_fp / max(1, len(neg_cases)), 4),
        "avg_latency_ms": round(sum(latencies) / max(1, len(latencies)), 2),
        "p95_latency_ms": lat_q["p95"],
        "positive_score_quantiles": quantiles(pos_scores),
        "negative_score_quantiles": quantiles(neg_scores),
        "by_slice": by_slice,
    }
