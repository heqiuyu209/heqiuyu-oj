#!/usr/bin/env python3
"""Repeatable end-to-end smoke verifier for a running HOJ instance.

Uses Python standard library only. Cleans up temporary MCP tokens created during verification.
"""
from __future__ import annotations

import argparse
import http.cookiejar
import json
from pathlib import Path
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from typing import Any


class Client:
    def __init__(self, base_url: str) -> None:
        self.base_url = base_url.rstrip("/")
        self.token: str | None = None
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))

    def call(
        self,
        method: str,
        path: str,
        body: Any = None,
        params: dict[str, Any] | None = None,
        headers: dict[str, str] | None = None,
        timeout: int = 30,
    ) -> tuple[int, Any, dict[str, str]]:
        url = self.base_url + path
        if params:
            q = {k: v for k, v in params.items() if v is not None}
            if q:
                url += "?" + urllib.parse.urlencode(q)
        hdrs = {"Accept": "application/json"}
        if self.token and not (headers and "Authorization" in headers):
            hdrs["Authorization"] = self.token
        if headers:
            hdrs.update(headers)
        data = None
        if body is not None:
            data = json.dumps(body, ensure_ascii=False).encode("utf-8")
            hdrs["Content-Type"] = "application/json"
        req = urllib.request.Request(url, data=data, headers=hdrs, method=method)
        try:
            with self.opener.open(req, timeout=timeout) as resp:
                raw = resp.read().decode("utf-8", errors="replace")
                parsed = json.loads(raw) if raw.strip().startswith(("{", "[")) else raw
                return resp.status, parsed, {k.lower(): v for k, v in resp.headers.items()}
        except urllib.error.HTTPError as exc:
            raw = exc.read().decode("utf-8", errors="replace")
            parsed = json.loads(raw) if raw.strip().startswith(("{", "[")) else raw
            return exc.code, parsed, {k.lower(): v for k, v in exc.headers.items()}

    def login(self, username: str, password: str) -> str:
        http_code, body, hdrs = self.call("POST", "/api/login", body={"username": username, "password": password})
        token = hdrs.get("authorization")
        if http_code != 200 or not token or (isinstance(body, dict) and body.get("status") != 200):
            raise RuntimeError(f"Login failed: http={http_code} body={body}")
        self.token = token
        return token


def biz_status(http_code: int, body: Any) -> int:
    if isinstance(body, dict) and isinstance(body.get("status"), int):
        return body["status"]
    return http_code


def submit_and_wait(client: Client, pid: str, code: str, language: str = "C++ 17 With O2") -> dict[str, Any]:
    for _ in range(12):
        http_code, body, _ = client.call(
            "POST",
            "/api/submit-problem-judge",
            body={"pid": pid, "language": language, "code": code, "cid": 0, "isRemote": False},
        )
        if biz_status(http_code, body) == 200:
            submit_id = body["data"]["submitId"]
            break
        if "频率" in str(body):
            time.sleep(5.5)
            continue
        raise RuntimeError(f"Submit failed for {pid}: http={http_code} body={body}")
    else:
        raise RuntimeError(f"Submit rate-limited for {pid}")

    for _ in range(45):
        time.sleep(1.0)
        http_code, det, _ = client.call("GET", "/api/get-submission-detail", params={"submitId": submit_id})
        if biz_status(http_code, det) != 200:
            continue
        sub = det["data"]["submission"]
        if sub.get("status") not in (5, 6, 7, 9):
            return sub
    raise RuntimeError(f"Judge timeout for submitId={submit_id}")


def check_nacos_port_fence(project_root: Path) -> tuple[bool, str]:
    pattern = re.compile(r'^\s*-\s*["\']?(?:([^"\']*):)?8848:8848["\']?\s*$')
    checked: list[str] = []
    violations: list[str] = []
    for fname in ("compose.yaml", "compose.cloud.yaml"):
        fpath = project_root / fname
        if not fpath.is_file():
            violations.append(f"missing:{fname}")
            continue
        for lineno, line in enumerate(fpath.read_text(encoding="utf-8").splitlines(), start=1):
            stripped = line.split("#", 1)[0]
            if "8848:8848" not in stripped:
                continue
            m = pattern.match(stripped)
            if not m:
                continue
            host = (m.group(1) or "").strip()
            entry = f"{fname}:{lineno}:{host or '0.0.0.0'}:8848"
            checked.append(entry)
            if host not in ("127.0.0.1", "${HOJ_NACOS_BIND_IP:-127.0.0.1}"):
                violations.append(entry)
    if violations:
        return False, "non-loopback=" + ",".join(violations)
    if not checked:
        return False, "no_8848_binding_found"
    return True, f"bindings={len(checked)} loopback_safe"


def run_checks(base_url: str, username: str, password: str, judge_pid: str, skip_judge: bool) -> list[dict[str, Any]]:
    client = Client(base_url)
    results: list[dict[str, Any]] = []

    def record(name: str, ok: bool, detail: str) -> None:
        results.append({"name": name, "ok": ok, "detail": detail})
        print(f"[{'PASS' if ok else 'FAIL'}] {name}: {detail}", flush=True)

    http_home, _, _ = client.call("GET", "/")
    http_cfg, body_cfg, _ = client.call("GET", "/api/get-website-config")
    record("health_http", http_home == 200 and biz_status(http_cfg, body_cfg) == 200,
           f"/={http_home} config={biz_status(http_cfg, body_cfg)}")

    fence_ok, fence_detail = check_nacos_port_fence(Path(__file__).resolve().parents[1])
    record("nacos_port_fence", fence_ok, fence_detail)

    token = client.login(username, password)
    record("login", bool(token), f"user={username}")

    if not skip_judge:
        cases = [
            ("judge_ac", 0, "#include <iostream>\nint main(){int T;if(!(std::cin>>T))return 0;while(T--){long long a,b;std::cin>>a>>b;std::cout<<(a+b)<<'\\n';}return 0;}\n"),
            ("judge_wa", -1, "#include <iostream>\nint main(){int T;if(!(std::cin>>T))return 0;while(T--){long long a,b;std::cin>>a>>b;std::cout<<(a-b)<<'\\n';}return 0;}\n"),
            ("judge_tle", 1, "#include <iostream>\nint main(){volatile long long s=0;while(true)s++;std::cout<<s;return 0;}\n"),
        ]
        for idx, (label, expect_status, code) in enumerate(cases):
            if idx > 0:
                time.sleep(5.5)
            sub = submit_and_wait(client, judge_pid, code)
            actual = sub.get("status")
            record(label, actual == expect_status, f"pid={judge_pid} submitId={sub.get('submitId')} status={actual} expected={expect_status}")

    time.sleep(2.3)
    http_pos, body_pos, _ = client.call("POST", "/api/knowledge/search", body={"query": "树状数组 lowbit 原理", "topK": 5})
    items_pos = ((body_pos.get("data") or {}).get("items") or []) if isinstance(body_pos, dict) else []
    record("rag_positive", biz_status(http_pos, body_pos) == 200 and len(items_pos) > 0,
           f"status={biz_status(http_pos, body_pos)} hits={len(items_pos)} top1={items_pos[0].get('title') if items_pos else None}")

    time.sleep(2.3)
    http_neg, body_neg, _ = client.call("POST", "/api/knowledge/search", body={"query": "红烧肉怎么做才能软烂入味", "topK": 5})
    items_neg = ((body_neg.get("data") or {}).get("items") or []) if isinstance(body_neg, dict) else []
    record("rag_negative_reject", biz_status(http_neg, body_neg) == 200 and len(items_neg) == 0,
           f"hits={len(items_neg)}")

    http_cbm, body_cbm, _ = client.call(
        "POST",
        "/api/ai/problem-cbm-check",
        body={
            "reference": {"kind": "PROGRAMMING", "problemId": judge_pid},
            "language": "C++ 17",
            "code": "#include <iostream>\nint main(){int a,b;std::cin>>a>>b;std::cout<<a+b;}\n",
            "verdict": "WA",
            "triggerSource": "manual",
        },
    )
    cbm_st = biz_status(http_cbm, body_cbm)
    cbm_data = body_cbm.get("data") if isinstance(body_cbm, dict) else None
    cbm_ok = cbm_st == 200 and isinstance(cbm_data, dict)
    record("cbm_cloud_contract", cbm_ok, f"status={cbm_st} keys={sorted(cbm_data.keys()) if isinstance(cbm_data, dict) else None}")

    http_block, body_block, _ = client.call(
        "POST",
        "/api/ai/problem-cbm-check",
        body={
            "reference": {"kind": "CONTEST", "contestId": 1, "problemId": "A"},
            "contestId": 1,
            "language": "C++ 17",
            "code": "int main(){return 0;}",
            "verdict": "WA",
        },
    )
    block_st = biz_status(http_block, body_block)
    record("contest_ai_block", block_st in (400, 403), f"status={block_st}")

    mcp_id = None
    try:
        http_tok, body_tok, _ = client.call("POST", "/api/mcp-tokens", body={"name": "e2e-smoke", "scope": "student"})
        tok_data = (body_tok.get("data") or {}) if isinstance(body_tok, dict) else {}
        plain = tok_data.get("token")
        mcp_id = tok_data.get("id")
        if biz_status(http_tok, body_tok) != 200 or not plain:
            record("mcp_bridge", False, f"create failed status={biz_status(http_tok, body_tok)} body={body_tok}")
        else:
            http_m, body_m, _ = client.call(
                "POST",
                "/api/mcp-bridge/knowledge/search",
                body={"query": "快速幂", "topK": 3},
                headers={"Authorization": "", "X-HOJ-MCP-Token": plain},
            )
            m_st = biz_status(http_m, body_m)
            m_ok = m_st == 200 and isinstance(body_m, dict)
            if mcp_id is not None:
                client.call("DELETE", f"/api/mcp-tokens/{mcp_id}")
                mcp_id = None
            http_rev, body_rev, _ = client.call(
                "POST",
                "/api/mcp-bridge/knowledge/search",
                body={"query": "快速幂", "topK": 3},
                headers={"Authorization": "", "X-HOJ-MCP-Token": plain},
            )
            rev_st = biz_status(http_rev, body_rev)
            record("mcp_bridge", m_ok and rev_st in (401, 403), f"call={m_st} after_revoke={rev_st}")
    finally:
        if mcp_id is not None:
            client.call("DELETE", f"/api/mcp-tokens/{mcp_id}")

    http_ql, body_ql, _ = client.call("GET", "/api/objective/questions", params={"currentPage": 1, "limit": 5})
    recs = ((body_ql.get("data") or {}).get("records") or []) if isinstance(body_ql, dict) else []
    total_q = ((body_ql.get("data") or {}).get("total") or 0) if isinstance(body_ql, dict) else 0
    obj_ok = False
    obj_detail = f"total={total_q}"
    if recs:
        qid = recs[0]["id"]
        http_s, body_s, _ = client.call("POST", "/api/objective/runs", body={"questionId": qid, "requestId": f"e2e-{int(time.time())}"})
        run = (body_s.get("data") or {}) if isinstance(body_s, dict) else {}
        run_id = run.get("id")
        if biz_status(http_s, body_s) == 200 and run_id:
            q_info = (run.get("questions") or [{}])[0]
            opts = q_info.get("options") or []
            ans = [opts[0]["id"]] if opts else ["A"]
            http_a, body_a, _ = client.call(
                "PUT",
                f"/api/objective/runs/{run_id}/answers",
                body={"questionId": qid, "selectedAnswers": ans},
            )
            obj_ok = biz_status(http_a, body_a) == 200
            obj_detail = f"total={total_q} runId={run_id} gradeStatus={biz_status(http_a, body_a)}"
    record("objective_grading", obj_ok and total_q >= 40, obj_detail)

    http_ops, body_ops, _ = client.call("GET", "/api/admin/data-screen/ops-metrics", params={"days": 30, "fresh": "true"})
    ops_st = biz_status(http_ops, body_ops)
    ops_data = (body_ops.get("data") or {}) if isinstance(body_ops, dict) else {}
    required_ops = ("rag", "cbm", "aiLatency", "judge", "dbPool")
    has_all_ops = isinstance(ops_data, dict) and all(k in ops_data for k in required_ops)
    by_scene = (ops_data.get("aiLatency") or {}).get("byScene") if isinstance(ops_data.get("aiLatency"), dict) else None
    ops_ok = ops_st == 200 and has_all_ops and isinstance(by_scene, list)
    record("ops_metrics", ops_ok, f"status={ops_st} keys={sorted(ops_data.keys()) if isinstance(ops_data, dict) else None} scenes={len(by_scene) if isinstance(by_scene, list) else None}")

    return results


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--username", default="root")
    parser.add_argument("--password", default="hoj123456")
    parser.add_argument("--judge-pid", default="P1001")
    parser.add_argument("--skip-judge", action="store_true")
    args = parser.parse_args()

    results = run_checks(args.base_url, args.username, args.password, args.judge_pid, args.skip_judge)
    passed = sum(1 for r in results if r["ok"])
    print(f"E2E_SUMMARY: {passed}/{len(results)} passed", flush=True)
    return 0 if passed == len(results) else 1


if __name__ == "__main__":
    raise SystemExit(main())
