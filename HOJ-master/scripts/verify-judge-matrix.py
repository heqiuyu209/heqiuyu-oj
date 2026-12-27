#!/usr/bin/env python3
"""Multi-language judge regression matrix for a running HOJ instance.

Uses Python standard library only and creates no temporary user accounts.
"""
from __future__ import annotations

import argparse
import http.cookiejar
import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from typing import Any


STATUS_LABELS = {
    -2: "CE",
    -1: "WA",
    0: "AC",
    1: "TLE",
    2: "MLE",
    3: "RE",
    4: "SE",
}

MATRIX_CASES: list[tuple[str, str, int, str]] = [
    (
        "C++ 17 With O2",
        "AC",
        0,
        "#include <iostream>\n"
        "int main() {\n"
        "    int T;\n"
        "    if (!(std::cin >> T)) return 0;\n"
        "    while (T--) {\n"
        "        long long a, b;\n"
        "        std::cin >> a >> b;\n"
        "        std::cout << (a + b) << '\\n';\n"
        "    }\n"
        "    return 0;\n"
        "}\n",
    ),
    (
        "C++ 17 With O2",
        "WA",
        -1,
        "#include <iostream>\n"
        "int main() {\n"
        "    int T;\n"
        "    if (!(std::cin >> T)) return 0;\n"
        "    while (T--) {\n"
        "        long long a, b;\n"
        "        std::cin >> a >> b;\n"
        "        std::cout << (a - b) << '\\n';\n"
        "    }\n"
        "    return 0;\n"
        "}\n",
    ),
    (
        "C++ 17 With O2",
        "TLE",
        1,
        "#include <iostream>\n"
        "int main() {\n"
        "    volatile long long s = 0;\n"
        "    while (true) s++;\n"
        "    std::cout << s;\n"
        "    return 0;\n"
        "}\n",
    ),
    (
        "C++ 17 With O2",
        "CE",
        -2,
        "#include <iostream>\n"
        "int main() { this_is_a_syntax_error }\n",
    ),
    (
        "Python3",
        "AC",
        0,
        "import sys\n"
        "data = sys.stdin.read().split()\n"
        "if data:\n"
        "    t = int(data[0])\n"
        "    out = []\n"
        "    idx = 1\n"
        "    for _ in range(t):\n"
        "        out.append(str(int(data[idx]) + int(data[idx + 1])))\n"
        "        idx += 2\n"
        "    sys.stdout.write('\\n'.join(out) + '\\n')\n",
    ),
    (
        "Python3",
        "WA",
        -1,
        "import sys\n"
        "data = sys.stdin.read().split()\n"
        "if data:\n"
        "    t = int(data[0])\n"
        "    out = []\n"
        "    idx = 1\n"
        "    for _ in range(t):\n"
        "        out.append(str(int(data[idx]) - int(data[idx + 1])))\n"
        "        idx += 2\n"
        "    sys.stdout.write('\\n'.join(out) + '\\n')\n",
    ),
    (
        "Python3",
        "TLE",
        1,
        "s = 0\n"
        "while True:\n"
        "    s += 1\n",
    ),
    (
        "Python3",
        "CE",
        -2,
        "def broken(:\n"
        "    pass\n",
    ),
    (
        "Java",
        "AC",
        0,
        "import java.io.*;\n"
        "import java.util.*;\n"
        "public class Main {\n"
        "    public static void main(String[] args) throws Exception {\n"
        "        BufferedReader br = new BufferedReader(new InputStreamReader(System.in));\n"
        "        StringBuilder sb = new StringBuilder();\n"
        "        String first = br.readLine();\n"
        "        if (first == null) return;\n"
        "        int t = Integer.parseInt(first.trim());\n"
        "        for (int i = 0; i < t; i++) {\n"
        "            String line = br.readLine();\n"
        "            while (line != null && line.trim().isEmpty()) line = br.readLine();\n"
        "            if (line == null) break;\n"
        "            StringTokenizer st = new StringTokenizer(line);\n"
        "            long a = Long.parseLong(st.nextToken());\n"
        "            long b = Long.parseLong(st.nextToken());\n"
        "            sb.append(a + b).append('\\n');\n"
        "        }\n"
        "        System.out.print(sb.toString());\n"
        "    }\n"
        "}\n",
    ),
    (
        "Java",
        "WA",
        -1,
        "import java.io.*;\n"
        "import java.util.*;\n"
        "public class Main {\n"
        "    public static void main(String[] args) throws Exception {\n"
        "        BufferedReader br = new BufferedReader(new InputStreamReader(System.in));\n"
        "        StringBuilder sb = new StringBuilder();\n"
        "        String first = br.readLine();\n"
        "        if (first == null) return;\n"
        "        int t = Integer.parseInt(first.trim());\n"
        "        for (int i = 0; i < t; i++) {\n"
        "            String line = br.readLine();\n"
        "            while (line != null && line.trim().isEmpty()) line = br.readLine();\n"
        "            if (line == null) break;\n"
        "            StringTokenizer st = new StringTokenizer(line);\n"
        "            long a = Long.parseLong(st.nextToken());\n"
        "            long b = Long.parseLong(st.nextToken());\n"
        "            sb.append(a - b).append('\\n');\n"
        "        }\n"
        "        System.out.print(sb.toString());\n"
        "    }\n"
        "}\n",
    ),
    (
        "Java",
        "TLE",
        1,
        "public class Main {\n"
        "    public static void main(String[] args) {\n"
        "        long s = 0;\n"
        "        while (true) s++;\n"
        "    }\n"
        "}\n",
    ),
    (
        "Java",
        "CE",
        -2,
        "public class Main { public static void main(String[] args) { bad syntax } }\n",
    ),
]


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
        timeout: int = 30,
    ) -> tuple[int, Any, dict[str, str]]:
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
        try:
            with self.opener.open(req, timeout=timeout) as resp:
                raw = resp.read().decode("utf-8", errors="replace")
                parsed = json.loads(raw) if raw.strip().startswith(("{", "[")) else raw
                return resp.status, parsed, {k.lower(): v for k, v in resp.headers.items()}
        except urllib.error.HTTPError as exc:
            raw = exc.read().decode("utf-8", errors="replace")
            parsed = json.loads(raw) if raw.strip().startswith(("{", "[")) else raw
            return exc.code, parsed, {k.lower(): v for k, v in exc.headers.items()}

    def login(self, username: str, password: str) -> None:
        http_code, body, hdrs = self.call("POST", "/api/login", body={"username": username, "password": password})
        token = hdrs.get("authorization")
        if http_code != 200 or not token or (isinstance(body, dict) and body.get("status") != 200):
            raise RuntimeError(f"Login failed: http={http_code} body={body}")
        self.token = token


def biz_status(http_code: int, body: Any) -> int:
    if isinstance(body, dict) and isinstance(body.get("status"), int):
        return body["status"]
    return http_code


def submit_and_wait(client: Client, pid: str, language: str, code: str) -> dict[str, Any]:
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
        raise RuntimeError(f"Submit failed for {pid} ({language}): http={http_code} body={body}")
    else:
        raise RuntimeError(f"Submit rate-limited for {pid} ({language})")

    for _ in range(60):
        time.sleep(1.0)
        http_code, det, _ = client.call("GET", "/api/get-submission-detail", params={"submitId": submit_id})
        if biz_status(http_code, det) != 200:
            continue
        sub = det["data"]["submission"]
        if sub.get("status") not in (5, 6, 7, 9):
            return sub
    raise RuntimeError(f"Judge timeout for submitId={submit_id} ({language})")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--username", default="root")
    parser.add_argument("--password", default="hoj123456")
    parser.add_argument("--judge-pid", default="P1001")
    parser.add_argument("--interval", type=float, default=5.5)
    args = parser.parse_args()

    client = Client(args.base_url)
    client.login(args.username, args.password)

    passed = 0
    total = len(MATRIX_CASES)
    for idx, (lang, expect_label, expect_status, code) in enumerate(MATRIX_CASES):
        if idx > 0 and args.interval > 0:
            time.sleep(args.interval)
        sub = submit_and_wait(client, args.judge_pid, lang, code)
        actual = sub.get("status")
        actual_label = STATUS_LABELS.get(actual, str(actual))
        ok = actual == expect_status
        if ok:
            passed += 1
        print(
            f"[{'PASS' if ok else 'FAIL'}] {lang} / {expect_label}: "
            f"submitId={sub.get('submitId')} status={actual}({actual_label}) expected={expect_status}({expect_label}) "
            f"time={sub.get('time')}ms mem={sub.get('memory')}KB",
            flush=True,
        )

    print(f"JUDGE_MATRIX_SUMMARY: {passed}/{total} passed", flush=True)
    return 0 if passed == total else 1


if __name__ == "__main__":
    raise SystemExit(main())
