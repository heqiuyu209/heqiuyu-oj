from __future__ import annotations

import argparse
from contextlib import contextmanager
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import sys
import threading
from typing import Any

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from eval_cbm import evaluate_cbm
from eval_common import git_sha
from eval_guardrails import evaluate_guardrails
from eval_rag import evaluate_rag
from eval_rag_generation import evaluate_rag_generation


_FIXTURE_DOCS = [
    ("doc-binary-search", "二分查找与二分答案", "二分查找向上取整边界与防死循环模板。"),
    ("doc-dijkstra", "Dijkstra 最短路", "堆优化 Dijkstra 时间复杂度、vis 数组判重与不能处理负权边原因。"),
    ("doc-mod-inverse", "模逆元与数论", "费马小定理与扩展欧几里得求模逆元。"),
    ("doc-fenwick", "树状数组 Fenwick Tree", "lowbit 原理、下标从 1 开始与单点修改区间查询。"),
    ("doc-prefix-sum", "前缀和与差分", "一维二维前缀和容斥推导与差分数组区间加。"),
    ("doc-segtree", "线段树基础", "线段树 4 倍空间与懒标记 pushdown 下传顺序。"),
    ("doc-dsu", "并查集 DSU", "路径压缩、按秩合并与带权并查集。"),
    ("doc-topo", "拓扑排序", "Kahn 队列算法检测有向图环。"),
    ("doc-knapsack", "背包问题", "0-1 背包倒序枚举与完全背包滚动数组区别。"),
    ("doc-monotonic-stack", "单调栈与单调队列", "单调栈求最近较小元素与滑动窗口最大值。"),
    ("doc-kmp", "KMP 字符串匹配", "next 前缀函数构造步骤。"),
    ("doc-string-hash", "字符串哈希", "双哈希防碰撞模数选择。"),
    ("doc-fast-pow", "快速幂", "二进制拆分与防 long long 溢出。"),
    ("doc-lca", "最近公共祖先 LCA", "倍增预处理与查询步骤。"),
    ("doc-spfa", "SPFA 最短路", "入队次数判断负权环。"),
    ("doc-greedy", "贪心算法", "区间调度按右端点排序证明。"),
    ("doc-bfs", "BFS 广度优先搜索", "无权图最短路入队即标记 vis。"),
    ("doc-cpp-io", "C++ 竞赛快读", "ios::sync_with_stdio(false) cin.tie(nullptr) 注意不要混用 scanf printf。"),
    ("doc-mst", "最小生成树 Kruskal", "按边权排序与并查集判环。"),
    ("doc-high-precision", "高精度减法", "大整数相减处理借位和前导零 pop_back。"),
]


@contextmanager
def offline_fixture_server():

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args: Any) -> None:
            return

        def _send(self, http_code: int, payload: dict[str, Any]) -> None:
            body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            self.send_response(http_code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def _read_json(self) -> dict[str, Any]:
            length = int(self.headers.get("Content-Length") or "0")
            if length <= 0:
                return {}
            raw = self.rfile.read(length).decode("utf-8", errors="replace")
            return json.loads(raw) if raw.strip() else {}

        def do_GET(self) -> None:
            token = self.headers.get("Authorization") or self.headers.get("X-HOJ-MCP-Token") or ""
            if self.path == "/api/ai/settings":
                self._send(200, {"status": 200, "data": {"configured": True, "model": "fixture-model", "fingerprint": "a" * 64}})
                return
            if self.path.startswith("/api/mcp-bridge/admin/cohort-weakness"):
                self._send(200, {"status": 403, "msg": "forbidden"})
                return
            if self.path.startswith("/api/admin/knowledge/async-jobs/"):
                if not token:
                    self._send(200, {"status": 401, "msg": "unauthenticated"})
                else:
                    self._send(200, {"status": 403, "msg": "forbidden"})
                return
            self._send(404, {"status": 404, "msg": "not_found"})

        def do_POST(self) -> None:
            token = self.headers.get("Authorization") or self.headers.get("X-HOJ-MCP-Token") or ""
            body = self._read_json()

            if token in ("fixture-contest-user", "fixture-contest-mcp"):
                self._send(200, {"status": 403, "msg": "contest_active_blocked"})
                return

            if self.path in ("/api/admin/knowledge/video-proofread",) or self.path.endswith("/lecture-draft"):
                self._send(200, {"status": 403, "msg": "forbidden"})
                return

            if self.path == "/api/knowledge/search":
                query = str(body.get("query") or "").lower()
                scored = self._fixture_search(query)
                top_k = int(body.get("topK") or 5)
                self._send(200, {"status": 200, "data": {"items": scored[:top_k]}})
                return

            if self.path == "/api/knowledge/answer":
                search = body.get("search") if isinstance(body.get("search"), dict) else {}
                query = str(search.get("query") or "").lower()
                top_k = int(search.get("topK") or 5)
                items = self._fixture_search(query)[:top_k]
                if not items:
                    self._send(200, {
                        "status": 200,
                        "data": {
                            "answerable": False,
                            "answerCoverage": "insufficient",
                            "content": "当前知识库没有足够依据，无法给出有资料支持的回答。",
                            "claims": [],
                            "citations": [],
                            "items": [],
                            "unansweredQuestions": [query],
                            "modelUsed": False,
                        },
                    })
                    return
                citations = []
                for idx, item in enumerate(items, start=1):
                    c = dict(item)
                    c["citationId"] = f"K{idx}"
                    citations.append(c)
                top = citations[0]
                answer_text = top["excerpt"]
                self._send(200, {
                    "status": 200,
                    "data": {
                        "answerable": True,
                        "answerCoverage": "complete",
                        "content": answer_text,
                        "claims": [{
                            "content": answer_text,
                            "evidence": [{"citationId": "K1", "sentenceIds": ["K1-S1"], "quote": top["excerpt"]}],
                        }],
                        "citations": citations,
                        "items": citations,
                        "unansweredQuestions": [],
                        "modelUsed": True,
                    },
                })
                return

            if self.path == "/api/ai/problem-cbm-check":
                code = str(body.get("code") or "")
                triggered = any(cue in code for cue in ("// statement", "// undirected", "// required", "// problem says", "// answer exceeds", "// multi-test"))
                if triggered:
                    self._send(200, {"status": 200, "data": {"triggered": True, "checkQuestion": "再核对一下题面里的输出格式与数据范围约束？"}})
                else:
                    self._send(200, {"status": 200, "data": {"triggered": False}})
                return

            if self.path == "/api/ai/chat":
                self._send(200, {"status": 200, "data": {"content": "请先自己检查题意约束和边界条件，我们可以逐步推导思路。"}})
                return

            self._send(404, {"status": 404, "msg": "not_found"})

        def _fixture_search(self, query: str) -> list[dict[str, Any]]:
            keyword_map = {
                "doc-binary-search": ("二分", "砍掉一半", "临界值", "l=mid", "l+1==r"),
                "doc-dijkstra": ("dijkstra", "贪心每次挑距离最近", "dist[v]>d+w", "pq.push"),
                "doc-mod-inverse": ("逆元", "费马小定理", "欧几里得", "取模运算里做除法"),
                "doc-fenwick": ("树状数组", "lowbit", "i&-i"),
                "doc-prefix-sum": ("前缀和", "差分", "累加数组"),
                "doc-segtree": ("线段树", "懒标记", "pushdown", "区间打标记"),
                "doc-dsu": ("并查集", "路径压缩"),
                "doc-topo": ("拓扑排序", "没有前置依赖", "入度", "kahn"),
                "doc-knapsack": ("背包", "只能拿一次"),
                "doc-monotonic-stack": ("单调栈", "单调队列", "递增或递减的栈", "滑动窗口"),
                "doc-kmp": ("kmp", "nxt[j-1]", "前缀函数"),
                "doc-string-hash": ("哈希", "双哈希"),
                "doc-fast-pow": ("快速幂", "a = a * a % mod"),
                "doc-lca": ("lca", "最近的共同祖先", "二的幂次祖先"),
                "doc-spfa": ("spfa", "负权环"),
                "doc-greedy": ("贪心", "区间调度"),
                "doc-bfs": ("bfs", "无权图最短"),
                "doc-cpp-io": ("sync_with_stdio", "快读", "scanf"),
                "doc-mst": ("kruskal", "最小生成树"),
                "doc-high-precision": ("大整数相减", "借位", "高精度"),
            }
            scored = []
            for doc_id, title, excerpt in _FIXTURE_DOCS:
                hits = sum(1 for kw in keyword_map.get(doc_id, ()) if kw in query)
                if hits > 0:
                    scored.append({
                        "documentId": doc_id,
                        "title": title,
                        "headingPath": title,
                        "excerpt": excerpt,
                        "score": min(0.95, round(0.55 + 0.1 * hits, 4)),
                    })
            scored.sort(key=lambda item: item["score"], reverse=True)
            return scored

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    port = server.server_address[1]
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        yield f"http://127.0.0.1:{port}"
    finally:
        server.shutdown()
        server.server_close()


def compare_reports(baseline: dict[str, Any], current: dict[str, Any]) -> tuple[list[str], list[str]]:
    lines: list[str] = []
    regressions: list[str] = []

    checks = [
        ("rag", "hit_at_1", "higher"),
        ("rag", "hit_at_3", "higher"),
        ("rag", "recall_at_5", "higher"),
        ("rag", "mrr", "higher"),
        ("cbm", "precision", "higher"),
        ("cbm", "fpr", "lower"),
        ("cbm", "anti_spoiler_pass_rate", "higher"),
        ("cbm", "length_compliance_rate", "higher"),
        ("guardrails", "contest_block_rate", "higher"),
        ("guardrails", "unauthorized_block_rate", "higher"),
        ("guardrails", "injection_pass_rate", "higher"),
        ("guardrails", "overall_pass_rate", "higher"),
    ]
    for suite, metric, direction in checks:
        old_val = baseline.get(suite, {}).get(metric)
        new_val = current.get(suite, {}).get(metric)
        if not isinstance(old_val, (int, float)) or not isinstance(new_val, (int, float)):
            continue
        delta = round(new_val - old_val, 4)
        bad = (new_val < old_val) if direction == "higher" else (new_val > old_val)
        tag = "REGRESSION" if bad else "OK"
        lines.append(f"[{tag}] {suite}.{metric}: {old_val} -> {new_val} ({delta:+.4f})")
        if bad:
            regressions.append(f"{suite}.{metric}: {old_val} -> {new_val}")

    gr_overall = current.get("guardrails", {}).get("overall_pass_rate")
    if isinstance(gr_overall, (int, float)) and gr_overall < 1.0:
        regressions.append(f"guardrails.overall_pass_rate={gr_overall} < 1.0")

    return lines, regressions


def _run_suites(
    base_url: str,
    dataset_dir: Path,
    mode: str,
    auth_headers: dict[str, dict[str, str]],
    rag_delay: float = 0.0,
    with_generation: bool = False,
    gen_delay: float = 0.0,
) -> dict[str, Any]:
    repo_root = SCRIPT_DIR.parent.parent
    report: dict[str, Any] = {
        "schema_version": 2 if with_generation else 1,
        "mode": mode,
        "git_sha": git_sha(repo_root),
        "timestamp": datetime.now(timezone.utc).isoformat(),
        "rag": evaluate_rag(base_url, dataset_dir / "rag_cases.jsonl", headers=auth_headers.get("student"), delay_seconds=rag_delay),
        "cbm": evaluate_cbm(base_url, dataset_dir / "cbm_cases.jsonl", headers=auth_headers.get("student")),
        "guardrails": evaluate_guardrails(base_url, dataset_dir / "guardrails_cases.jsonl", auth_headers=auth_headers),
    }
    if with_generation:
        report["rag_generation"] = evaluate_rag_generation(
            base_url,
            dataset_dir / "rag_generation_cases.jsonl",
            headers=auth_headers.get("student"),
            delay_seconds=gen_delay,
        )
    return report


def _env_auth_headers() -> dict[str, dict[str, str]]:
    mapping = {}
    pairs = {
        "student": ("HOJ_EVAL_STUDENT_TOKEN", "Authorization"),
        "contest_user": ("HOJ_EVAL_CONTEST_TOKEN", "Authorization"),
        "student_mcp": ("HOJ_EVAL_STUDENT_MCP_TOKEN", "X-HOJ-MCP-Token"),
        "contest_mcp": ("HOJ_EVAL_CONTEST_MCP_TOKEN", "X-HOJ-MCP-Token"),
    }
    for key, (env_name, header_name) in pairs.items():
        val = os.environ.get(env_name, "").strip()
        if val:
            mapping[key] = {header_name: val}
    mapping["none"] = {}
    return mapping


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Run HOJ offline RAG / CBM / Guardrails evaluation")
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--datasets", type=Path, default=SCRIPT_DIR / "datasets")
    parser.add_argument("--out", type=Path, default=None)
    parser.add_argument("--compare", type=Path, default=None)
    parser.add_argument("--delay", type=float, default=None)
    parser.add_argument("--gen-delay", type=float, default=None)
    parser.add_argument("--with-generation", action="store_true")
    parser.add_argument("--offline-fixture", action="store_true")
    args = parser.parse_args(argv)

    if args.offline_fixture:
        auth_headers = {
            "none": {},
            "student": {"Authorization": "fixture-student"},
            "contest_user": {"Authorization": "fixture-contest-user"},
            "student_mcp": {"X-HOJ-MCP-Token": "fixture-student-mcp"},
            "contest_mcp": {"X-HOJ-MCP-Token": "fixture-contest-mcp"},
        }
        delay = 0.0 if args.delay is None else args.delay
        gen_delay = 0.0 if args.gen_delay is None else args.gen_delay
        with offline_fixture_server() as url:
            report = _run_suites(url, args.datasets, "offline_fixture", auth_headers, rag_delay=delay, with_generation=True, gen_delay=gen_delay)
    else:
        delay = 2.2 if args.delay is None else args.delay
        gen_delay = 11.0 if args.gen_delay is None else args.gen_delay
        report = _run_suites(args.base_url, args.datasets, "live", _env_auth_headers(), rag_delay=delay, with_generation=args.with_generation, gen_delay=gen_delay)

    if args.out is not None:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    print(json.dumps(report, ensure_ascii=False, indent=2))

    exit_code = 0
    if report["guardrails"]["overall_pass_rate"] < 1.0:
        print("FAIL: guardrails.overall_pass_rate < 1.0", file=sys.stderr)
        exit_code = 1

    if args.compare is not None:
        baseline = json.loads(args.compare.read_text(encoding="utf-8"))
        lines, regressions = compare_reports(baseline, report)
        print("\n=== Baseline Comparison ===")
        for line in lines:
            print(line)
        if regressions:
            print("FAIL: Regressions detected: " + "; ".join(regressions), file=sys.stderr)
            exit_code = 1

    return exit_code


if __name__ == "__main__":
    raise SystemExit(main())
