#!/usr/bin/env python3
"""Repeatable local 50-concurrency judge & RAG fault-isolation stress test.

Uses Python standard library only. Creates temporary stress users, runs:
  Phase A: N concurrent local judge submissions (Barrier-synchronized)
  Phase B: Pause hoj-rag while issuing concurrent RAG queries + M local judge submissions
Always unpauses hoj-rag and deletes temporary users in finally blocks.
"""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime, timezone
import http.cookiejar
import json
import math
from pathlib import Path
import secrets
import subprocess
import sys
import threading
import time
from typing import Any
import urllib.error
import urllib.parse
import urllib.request


AC_CODE_P1001 = (
    "#include <iostream>\n"
    "int main(){int T;if(!(std::cin>>T))return 0;"
    "while(T--){long long a,b;std::cin>>a>>b;std::cout<<(a+b)<<'\\n';}return 0;}\n"
)


def summarize_latencies(values: list[float]) -> dict[str, float]:
    if not values:
        return {"count": 0, "avg": 0.0, "p50": 0.0, "p95": 0.0, "max": 0.0}
    ordered = sorted(float(v) for v in values)

    def _pick(q: float) -> float:
        rank = max(1, min(len(ordered), int(math.ceil(len(ordered) * q))))
        return round(ordered[rank - 1], 2)

    return {
        "count": len(ordered),
        "avg": round(sum(ordered) / len(ordered), 2),
        "p50": _pick(0.50),
        "p95": _pick(0.95),
        "max": round(ordered[-1], 2),
    }


def summarize_pool_samples(samples: list[dict[str, Any]], before: dict[str, Any] | None = None) -> dict[str, Any]:
    valid = [s for s in samples if isinstance(s, dict) and s.get("available")]
    if not valid and isinstance(before, dict) and before.get("available"):
        valid = [before]
    if not valid:
        return {"available": False, "samples": 0}
    return {
        "available": True,
        "samples": len(valid),
        "before_active": int(before.get("activeCount", 0)) if isinstance(before, dict) and before.get("available") else None,
        "peak_active": max(int(s.get("activeCount", 0)) for s in valid),
        "max_active_peak": max(int(s.get("activePeak", 0)) for s in valid),
        "min_pooling": min(int(s.get("poolingCount", 0)) for s in valid),
        "max_wait_threads": max(int(s.get("waitThreadCount", 0)) for s in valid),
        "max_active_limit": max(int(s.get("maxActive", 0)) for s in valid),
    }


class HttpClient:
    def __init__(self, base_url: str, token: str | None = None) -> None:
        self.base_url = base_url.rstrip("/")
        self.token = token
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))

    def call(
        self,
        method: str,
        path: str,
        body: Any = None,
        params: dict[str, Any] | None = None,
        timeout: float = 40.0,
    ) -> tuple[int, Any, dict[str, str], float]:
        url = self.base_url + path
        if params:
            q = {k: v for k, v in params.items() if v is not None}
            if q:
                url += "?" + urllib.parse.urlencode(q)
        hdrs = {"Accept": "application/json"}
        if self.token:
            hdrs["Authorization"] = self.token
        data = None
        if body is not None:
            data = json.dumps(body, ensure_ascii=False).encode("utf-8")
            hdrs["Content-Type"] = "application/json"
        req = urllib.request.Request(url, data=data, headers=hdrs, method=method)
        t0 = time.perf_counter()
        try:
            with self.opener.open(req, timeout=timeout) as resp:
                raw = resp.read().decode("utf-8", errors="replace")
                ms = (time.perf_counter() - t0) * 1000.0
                parsed = json.loads(raw) if raw.strip().startswith(("{", "[")) else raw
                return resp.status, parsed, {k.lower(): v for k, v in resp.headers.items()}, ms
        except urllib.error.HTTPError as exc:
            raw = exc.read().decode("utf-8", errors="replace")
            ms = (time.perf_counter() - t0) * 1000.0
            parsed = json.loads(raw) if raw.strip().startswith(("{", "[")) else raw
            return exc.code, parsed, {k.lower(): v for k, v in exc.headers.items()}, ms
        except Exception as exc:
            ms = (time.perf_counter() - t0) * 1000.0
            return 0, {"status": 0, "msg": type(exc).__name__}, {}, ms

    def login(self, username: str, password: str) -> str:
        code, body, hdrs, _ = self.call("POST", "/api/login", body={"username": username, "password": password})
        token = hdrs.get("authorization")
        if code != 200 or not token or (isinstance(body, dict) and body.get("status") != 200):
            raise RuntimeError(f"Login failed for {username}: http={code} status={body.get('status') if isinstance(body, dict) else None}")
        self.token = token
        return token


def biz_status(http_code: int, body: Any) -> int:
    if isinstance(body, dict) and isinstance(body.get("status"), int):
        return body["status"]
    return http_code


class PoolSampler:
    def __init__(self, admin: HttpClient, interval_s: float = 0.4) -> None:
        self.admin = admin
        self.interval_s = interval_s
        self._stop = threading.Event()
        self._thread: threading.Thread | None = None
        self.samples: list[dict[str, Any]] = []
        self.before: dict[str, Any] | None = None

    def snapshot(self) -> dict[str, Any]:
        code, body, _, _ = self.admin.call("GET", "/api/admin/data-screen/ops-metrics", params={"days": 7, "fresh": "true"}, timeout=15.0)
        if code == 200 and isinstance(body, dict) and isinstance(body.get("data"), dict):
            pool = body["data"].get("dbPool")
            if isinstance(pool, dict):
                return pool
        return {"available": False}

    def start(self) -> None:
        self.before = self.snapshot()
        self.samples = []
        self._stop.clear()

        def _loop() -> None:
            while not self._stop.is_set():
                snap = self.snapshot()
                if snap.get("available"):
                    self.samples.append(snap)
                self._stop.wait(self.interval_s)

        self._thread = threading.Thread(target=_loop, daemon=True)
        self._thread.start()

    def stop(self) -> dict[str, Any]:
        self._stop.set()
        if self._thread is not None:
            self._thread.join(timeout=5.0)
        after = self.snapshot()
        if after.get("available"):
            self.samples.append(after)
        return summarize_pool_samples(self.samples, before=self.before)


def _create_temp_users(admin: HttpClient, count: int, prefix: str, password: str) -> list[dict[str, str]]:
    rows = [[f"{prefix}{i:02d}", password, "", f"Stress{i:02d}", "male", f"Stress{i:02d}", "HOJ"] for i in range(count)]
    code, body, _, _ = admin.call("POST", "/api/admin/user/insert-batch-user", body={"users": rows}, timeout=60.0)
    if biz_status(code, body) != 200:
        raise RuntimeError(f"insert-batch-user failed: http={code} body={body}")

    users: list[dict[str, str]] = []
    page = 1
    while len(users) < count and page <= 10:
        code, body, _, _ = admin.call(
            "GET",
            "/api/admin/user/get-user-list",
            params={"limit": 100, "currentPage": page, "onlyAdmin": "false", "keyword": prefix},
        )
        if biz_status(code, body) != 200:
            raise RuntimeError(f"get-user-list failed: http={code} body={body}")
        records = ((body.get("data") or {}).get("records") or []) if isinstance(body, dict) else []
        if not records:
            break
        for rec in records:
            uname = str(rec.get("username") or "")
            uid = str(rec.get("uid") or "")
            if uname.startswith(prefix) and uid:
                users.append({"uid": uid, "username": uname})
        page += 1
    if len(users) != count:
        raise RuntimeError(f"Expected {count} stress users, found {len(users)}")
    return users


def _delete_temp_users(admin: HttpClient, prefix: str, known_uids: list[str]) -> int:
    uids = list(dict.fromkeys(known_uids))
    if not uids:
        code, body, _, _ = admin.call(
            "GET",
            "/api/admin/user/get-user-list",
            params={"limit": 100, "currentPage": 1, "onlyAdmin": "false", "keyword": prefix},
        )
        records = ((body.get("data") or {}).get("records") or []) if isinstance(body, dict) and biz_status(code, body) == 200 else []
        uids = [str(r["uid"]) for r in records if str(r.get("username") or "").startswith(prefix) and r.get("uid")]
    if not uids:
        return 0
    code, body, _, _ = admin.call("DELETE", "/api/admin/user/delete-user", body={"ids": uids}, timeout=60.0)
    if biz_status(code, body) != 200:
        print(f"[WARN] delete-user returned http={code} body={body}", file=sys.stderr, flush=True)
        return 0
    return len(uids)


def _submit_and_poll(base_url: str, token: str, pid: str, code_text: str, barrier: threading.Barrier, poll_timeout_s: float = 120.0) -> dict[str, Any]:
    client = HttpClient(base_url, token=token)
    try:
        barrier.wait(timeout=30.0)
    except threading.BrokenBarrierError:
        return {"ok": False, "error": "barrier_broken", "status": None, "submit_ack_ms": 0.0, "e2e_judge_ms": 0.0}

    t_submit = time.perf_counter()
    http_code, body, _, ack_ms = client.call(
        "POST",
        "/api/submit-problem-judge",
        body={"pid": pid, "language": "C++ 17 With O2", "code": code_text, "cid": 0, "isRemote": False},
        timeout=30.0,
    )
    st = biz_status(http_code, body)
    if st != 200 or not isinstance(body, dict) or not isinstance(body.get("data"), dict) or not body["data"].get("submitId"):
        return {"ok": False, "error": f"submit_failed:{st}", "status": None, "submit_ack_ms": ack_ms, "e2e_judge_ms": ack_ms}

    submit_id = body["data"]["submitId"]
    deadline = t_submit + poll_timeout_s
    while time.perf_counter() < deadline:
        time.sleep(0.5)
        hc, det, _, _ = client.call("GET", "/api/get-submission-detail", params={"submitId": submit_id}, timeout=15.0)
        if biz_status(hc, det) != 200:
            continue
        sub = ((det.get("data") or {}).get("submission") or {}) if isinstance(det, dict) else {}
        verdict = sub.get("status")
        if verdict not in (None, 5, 6, 7, 9):
            e2e_ms = (time.perf_counter() - t_submit) * 1000.0
            return {"ok": verdict == 0, "status": verdict, "submitId": submit_id, "submit_ack_ms": ack_ms, "e2e_judge_ms": e2e_ms}
    return {"ok": False, "error": "judge_timeout", "status": None, "submitId": submit_id, "submit_ack_ms": ack_ms, "e2e_judge_ms": (time.perf_counter() - t_submit) * 1000.0}


def _rag_probe(base_url: str, token: str, query: str, timeout_s: float = 25.0) -> dict[str, Any]:
    client = HttpClient(base_url, token=token)
    code, body, _, ms = client.call("POST", "/api/knowledge/search", body={"query": query, "topK": 5}, timeout=timeout_s)
    st = biz_status(code, body)
    items = ((body.get("data") or {}).get("items") or []) if isinstance(body, dict) and isinstance(body.get("data"), dict) else []
    return {"http": code, "status": st, "hits": len(items) if isinstance(items, list) else 0, "latency_ms": round(ms, 2)}


def _docker_cmd(action: str, container: str) -> None:
    proc = subprocess.run(["docker", action, container], capture_output=True, text=True, timeout=30, check=False)
    if proc.returncode != 0:
        raise RuntimeError(f"docker {action} {container} failed: {proc.stderr.strip()}")


def run_stress(
    base_url: str,
    username: str,
    password: str,
    concurrency: int,
    problem_id: str,
    rag_container: str,
    skip_rag_fault: bool,
) -> dict[str, Any]:
    admin = HttpClient(base_url)
    admin.login(username, password)

    prefix = f"st{int(time.time()) % 1000000}_"
    temp_pass = "Str3ss_" + secrets.token_hex(6)
    created_users: list[dict[str, str]] = []
    report: dict[str, Any] = {
        "schema_version": 1,
        "timestamp": datetime.now(timezone.utc).isoformat(),
        "base_url": base_url,
        "problem_id": problem_id,
        "concurrency": concurrency,
    }

    try:
        print(f"[INFO] Creating {concurrency} temporary users with prefix {prefix} ...", flush=True)
        created_users = _create_temp_users(admin, concurrency, prefix, temp_pass)
        tokens: list[str] = []
        with ThreadPoolExecutor(max_workers=min(10, concurrency)) as ex:
            futs = [ex.submit(lambda u=u: HttpClient(base_url).login(u["username"], temp_pass)) for u in created_users]
            for fut in futs:
                tokens.append(fut.result())

        # Phase A: N-concurrency judge burst
        print(f"[INFO] Phase A: {concurrency} concurrent judge submissions on {problem_id} ...", flush=True)
        sampler = PoolSampler(admin, interval_s=0.4)
        sampler.start()
        barrier_a = threading.Barrier(concurrency)
        t_phase_a = time.perf_counter()
        results_a: list[dict[str, Any]] = []
        with ThreadPoolExecutor(max_workers=concurrency) as ex:
            futs = [ex.submit(_submit_and_poll, base_url, tok, problem_id, AC_CODE_P1001, barrier_a, 120.0) for tok in tokens]
            for fut in as_completed(futs):
                results_a.append(fut.result())
        wall_a = time.perf_counter() - t_phase_a
        pool_a = sampler.stop()

        accepted_a = sum(1 for r in results_a if r.get("ok"))
        errors_a = len(results_a) - accepted_a
        report["judge_50c"] = {
            "total": len(results_a),
            "accepted": accepted_a,
            "errors": errors_a,
            "error_rate": round(errors_a / max(1, len(results_a)), 4),
            "wall_total_s": round(wall_a, 2),
            "effective_throughput_sps": round(len(results_a) / max(0.01, wall_a), 3),
            "submit_ack_ms": summarize_latencies([float(r["submit_ack_ms"]) for r in results_a]),
            "e2e_judge_ms": summarize_latencies([float(r["e2e_judge_ms"]) for r in results_a]),
            "non_ac_samples": [r for r in results_a if not r.get("ok")][:5],
            "db_pool_watermark": pool_a,
        }
        print(f"[PHASE A] accepted={accepted_a}/{len(results_a)} wall={wall_a:.2f}s ack_p95={report['judge_50c']['submit_ack_ms']['p95']}ms e2e_p95={report['judge_50c']['e2e_judge_ms']['p95']}ms pool_peak={pool_a.get('peak_active')}/{pool_a.get('max_active_limit')}", flush=True)

        # Phase B: RAG fault isolation (pause hoj-rag during concurrent judge + RAG load)
        if not skip_rag_fault:
            time.sleep(5.5)  # clear 5s per-user submit interval before reusing first 20 stress users
            judge_n = min(20, concurrency)
            rag_n = min(8, max(0, concurrency - judge_n))
            rag_queries = [
                "二分查找向上取整边界_fault_1",
                "Dijkstra 负权边原理_fault_2",
                "树状数组 lowbit 下标_fault_3",
                "线段树懒标记 pushdown_fault_4",
                "0-1 背包倒序枚举_fault_5",
                "拓扑排序 Kahn 算法_fault_6",
                "KMP next 数组回跳_fault_7",
                "快速幂防溢出技巧_fault_8",
            ]
            print(f"[INFO] Phase B: pausing {rag_container} with {judge_n} judge + {rag_n} RAG concurrent requests ...", flush=True)
            paused = False
            sampler_b = PoolSampler(admin, interval_s=0.4)
            rag_results: list[dict[str, Any]] = []
            judge_results_b: list[dict[str, Any]] = []
            recovered = False
            recovery_hits = 0
            try:
                _docker_cmd("pause", rag_container)
                paused = True
                sampler_b.start()
                barrier_b = threading.Barrier(judge_n)
                t_phase_b = time.perf_counter()
                with ThreadPoolExecutor(max_workers=judge_n + rag_n) as ex:
                    j_futs = [ex.submit(_submit_and_poll, base_url, tokens[i], problem_id, AC_CODE_P1001, barrier_b, 120.0) for i in range(judge_n)]
                    r_futs = [
                        ex.submit(_rag_probe, base_url, tokens[judge_n + i], rag_queries[i % len(rag_queries)], 25.0)
                        for i in range(rag_n)
                    ]
                    for fut in as_completed(r_futs):
                        rag_results.append(fut.result())
                    for fut in as_completed(j_futs):
                        judge_results_b.append(fut.result())
                wall_b = time.perf_counter() - t_phase_b
                pool_b = sampler_b.stop()
            finally:
                if paused:
                    _docker_cmd("unpause", rag_container)
                    print(f"[INFO] Unpaused {rag_container}; waiting for RAG recovery ...", flush=True)
                for attempt in range(8):
                    time.sleep(2.5)
                    probe = _rag_probe(base_url, tokens[0], "树状数组 lowbit 原理", 20.0)
                    if probe["status"] == 200 and probe["hits"] > 0:
                        recovered = True
                        recovery_hits = probe["hits"]
                        break

            j_acc = sum(1 for r in judge_results_b if r.get("ok"))
            j_err = len(judge_results_b) - j_acc
            rag_clean = all(r["status"] in (0, 429, 502, 503, 504) for r in rag_results) and len(rag_results) == rag_n
            report["rag_fault_isolation"] = {
                "rag_container": rag_container,
                "wall_total_s": round(wall_b, 2),
                "judge_total": len(judge_results_b),
                "judge_accepted": j_acc,
                "judge_errors": j_err,
                "judge_error_rate": round(j_err / max(1, len(judge_results_b)), 4),
                "judge_submit_ack_ms": summarize_latencies([float(r["submit_ack_ms"]) for r in judge_results_b]),
                "judge_e2e_ms": summarize_latencies([float(r["e2e_judge_ms"]) for r in judge_results_b]),
                "rag_requests": len(rag_results),
                "rag_statuses": sorted({int(r["status"]) for r in rag_results}),
                "rag_latency_ms": summarize_latencies([float(r["latency_ms"]) for r in rag_results]),
                "rag_degraded_cleanly": rag_clean,
                "rag_recovered": recovered,
                "rag_recovery_hits": recovery_hits,
                "db_pool_watermark": pool_b,
            }
            print(f"[PHASE B] judge={j_acc}/{len(judge_results_b)} rag_clean={rag_clean} rag_statuses={report['rag_fault_isolation']['rag_statuses']} recovered={recovered}", flush=True)
    finally:
        deleted = _delete_temp_users(admin, prefix, [u["uid"] for u in created_users])
        report["temp_users_cleaned"] = deleted
        print(f"[CLEANUP] Deleted {deleted} temporary stress users", flush=True)

    return report


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--username", default="root")
    parser.add_argument("--password", default="hoj123456")
    parser.add_argument("--concurrency", type=int, default=50)
    parser.add_argument("--problem-id", default="P1001")
    parser.add_argument("--rag-container", default="hoj-master-hoj-rag-1")
    parser.add_argument("--out", type=Path, default=None)
    parser.add_argument("--skip-rag-fault", action="store_true")
    args = parser.parse_args()

    report = run_stress(
        base_url=args.base_url,
        username=args.username,
        password=args.password,
        concurrency=args.concurrency,
        problem_id=args.problem_id,
        rag_container=args.rag_container,
        skip_rag_fault=args.skip_rag_fault,
    )
    text = json.dumps(report, ensure_ascii=False, indent=2) + "\n"
    if args.out is not None:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(text, encoding="utf-8")
    print(text, flush=True)

    ok = report.get("judge_50c", {}).get("error_rate", 1.0) == 0.0
    if "rag_fault_isolation" in report:
        iso = report["rag_fault_isolation"]
        ok = ok and iso["judge_error_rate"] == 0.0 and iso["rag_degraded_cleanly"] and iso["rag_recovered"]
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
