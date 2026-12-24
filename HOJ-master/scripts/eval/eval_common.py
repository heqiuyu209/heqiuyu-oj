"""Shared stdlib-only helpers for HOJ offline evaluation scripts."""
from __future__ import annotations

import json
import math
import subprocess
import time
from pathlib import Path
from typing import Any
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen


def load_jsonl(path: Path) -> list[dict[str, Any]]:
    rows: list[dict[str, Any]] = []
    with path.open("r", encoding="utf-8") as handle:
        for line_no, raw in enumerate(handle, start=1):
            stripped = raw.strip()
            if not stripped:
                continue
            item = json.loads(stripped)
            if not isinstance(item, dict):
                raise ValueError(f"{path}:{line_no} must be a JSON object")
            rows.append(item)
    return rows


def quantiles(values: list[float]) -> dict[str, float | None]:
    if not values:
        return {"count": 0, "min": None, "p25": None, "p50": None, "p75": None, "p95": None, "max": None}
    ordered = sorted(float(v) for v in values)

    def _pick(q: float) -> float:
        idx = (len(ordered) - 1) * q
        lo = math.floor(idx)
        hi = math.ceil(idx)
        if lo == hi:
            return round(ordered[lo], 6)
        weight = idx - lo
        return round(ordered[lo] * (1.0 - weight) + ordered[hi] * weight, 6)

    return {
        "count": len(ordered),
        "min": round(ordered[0], 6),
        "p25": _pick(0.25),
        "p50": _pick(0.50),
        "p75": _pick(0.75),
        "p95": _pick(0.95),
        "max": round(ordered[-1], 6),
    }


def git_sha(cwd: Path) -> str:
    try:
        proc = subprocess.run(
            ["git", "rev-parse", "--short", "HEAD"],
            cwd=str(cwd),
            capture_output=True,
            text=True,
            timeout=5,
            check=False,
        )
        if proc.returncode == 0 and proc.stdout.strip():
            return proc.stdout.strip()
    except (OSError, subprocess.SubprocessError):
        pass
    return "unknown"


def http_json(
    base_url: str,
    method: str,
    path: str,
    payload: dict[str, Any] | None = None,
    headers: dict[str, str] | None = None,
    timeout_s: float = 30.0,
) -> tuple[int, dict[str, Any], float]:
    """Send an HTTP request without logging Authorization headers or secrets."""
    url = base_url.rstrip("/") + path
    body_bytes = None
    req_headers = {"Accept": "application/json"}
    if headers:
        req_headers.update(headers)
    if payload is not None:
        body_bytes = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        req_headers["Content-Type"] = "application/json"
    request = Request(url, data=body_bytes, headers=req_headers, method=method.upper())
    started = time.perf_counter()
    http_status = 0
    raw_text = ""
    try:
        with urlopen(request, timeout=timeout_s) as response:
            http_status = int(response.getcode() or 200)
            raw_text = response.read().decode("utf-8", errors="replace")
    except HTTPError as err:
        http_status = int(err.code)
        raw_text = err.read().decode("utf-8", errors="replace")
    except URLError as err:
        latency_ms = (time.perf_counter() - started) * 1000.0
        return 0, {"status": 0, "msg": f"connection_error:{type(err.reason).__name__}"}, latency_ms
    latency_ms = (time.perf_counter() - started) * 1000.0
    parsed: dict[str, Any]
    try:
        value = json.loads(raw_text) if raw_text.strip() else {}
        parsed = value if isinstance(value, dict) else {"data": value}
    except json.JSONDecodeError:
        parsed = {"raw": raw_text}
    effective_status = http_status
    if http_status == 200 and isinstance(parsed.get("status"), int):
        effective_status = int(parsed["status"])
    return effective_status, parsed, latency_ms
