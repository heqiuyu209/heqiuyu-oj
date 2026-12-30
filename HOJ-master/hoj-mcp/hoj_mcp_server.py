"""Zero-dependency HOJ MCP Server (stdio and Streamable HTTP transports)."""

import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request


PROTOCOL_VERSION = "2024-11-05"
SERVER_INFO = {"name": "hoj-mcp", "version": "1.0.0"}

TOOLS = [
    {
        "name": "hoj_whoami",
        "description": "Verify the current HOJ PAT identity, scope, and contest status.",
        "inputSchema": {"type": "object", "properties": {}, "additionalProperties": False},
    },
    {
        "name": "hoj_get_problem",
        "description": "Read a public HOJ programming problem statement, limits, samples, rating, and tags.",
        "inputSchema": {
            "type": "object",
            "properties": {"problemId": {"type": "string", "description": "Display problem ID, e.g. P1000"}},
            "required": ["problemId"],
        },
    },
    {
        "name": "hoj_list_my_submissions",
        "description": "List the authenticated user's recent public practice submissions (non-contest).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "problemId": {"type": "string", "description": "Optional problem ID filter"},
                "limit": {"type": "integer", "minimum": 1, "maximum": 30, "default": 10},
            },
        },
    },
    {
        "name": "hoj_get_skill_tree",
        "description": "Fetch the extensible DAG algorithm skill tree with per-node 0-100 mastery and statuses.",
        "inputSchema": {"type": "object", "properties": {}, "additionalProperties": False},
    },
    {
        "name": "hoj_search_knowledge",
        "description": "Search published public HOJ knowledge base lectures and PDF materials.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "query": {"type": "string"},
                "topK": {"type": "integer", "minimum": 1, "maximum": 10, "default": 5},
            },
            "required": ["query"],
        },
    },
    {
        "name": "hoj_list_review_notes",
        "description": "List cloud timeline review notes with hashtags and @problem/@doc/@vp/@topic links.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "keyword": {"type": "string"},
                "tag": {"type": "string"},
                "linkType": {"type": "string", "enum": ["problem", "doc", "vp", "topic"]},
                "limit": {"type": "integer", "minimum": 1, "maximum": 50, "default": 20},
            },
        },
    },
    {
        "name": "hoj_create_review_note",
        "description": "Save a Markdown review note into the user's HOJ cloud timeline.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "title": {"type": "string"},
                "contentMd": {"type": "string"},
                "tags": {"type": "array", "items": {"type": "string"}},
                "sourceRef": {"type": "string"},
            },
            "required": ["title", "contentMd"],
        },
    },
    {
        "name": "hoj_list_trd",
        "description": "List personal PRIVATE and shared TEAM algorithm TRD code templates.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "scope": {"type": "string", "enum": ["ALL", "MINE", "TEAM"], "default": "ALL"},
                "domainCode": {"type": "string"},
                "language": {"type": "string", "enum": ["cpp", "c", "python", "java", "text"]},
                "keyword": {"type": "string"},
            },
        },
    },
    {
        "name": "hoj_create_trd",
        "description": "Save a new algorithm template snippet into the user's TRD library.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "title": {"type": "string"},
                "domainCode": {"type": "string", "default": "basics"},
                "language": {"type": "string", "enum": ["cpp", "c", "python", "java", "text"], "default": "cpp"},
                "visibility": {"type": "string", "enum": ["PRIVATE", "TEAM"], "default": "PRIVATE"},
                "code": {"type": "string"},
                "complexity": {"type": "string"},
                "notesMd": {"type": "string"},
            },
            "required": ["title", "code"],
        },
    },
    {
        "name": "hoj_admin_cohort_weakness",
        "description": "Admin-only cohort analytics snapshot from HOJ DataScreen (requires ADMIN scope PAT).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "days": {"type": "integer", "enum": [7, 30, 90]},
                "grade": {"type": "integer"},
            },
        },
    },
    {
        "name": "hoj_search_remote_contests",
        "description": "Admin-only search across XCPCIO, AtCoder, Codeforces, or QOJ contests (requires ADMIN scope PAT).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "source": {"type": "string", "enum": ["XCPCIO", "ATCODER", "CODEFORCES", "QOJ"]},
                "keyword": {"type": "string", "default": ""},
            },
            "required": ["source"],
        },
    },
    {
        "name": "hoj_preview_remote_contest",
        "description": "Admin-only preview of a remote contest before importing into HOJ (requires ADMIN scope PAT).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "source": {"type": "string", "enum": ["XCPCIO", "ATCODER", "CODEFORCES", "QOJ"]},
                "contestKey": {"type": "string"},
                "qojProblems": {"type": "array", "items": {"type": "string"}},
            },
            "required": ["source", "contestKey"],
        },
    },
    {
        "name": "hoj_import_remote_contest",
        "description": "Admin-only import of a remote contest into HOJ as a CONTEST or TRAINING with optional XCPCIO ghost board (requires ADMIN scope PAT).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "source": {"type": "string", "enum": ["XCPCIO", "ATCODER", "CODEFORCES", "QOJ"]},
                "contestKey": {"type": "string"},
                "targetType": {"type": "string", "enum": ["CONTEST", "TRAINING"], "default": "CONTEST"},
                "title": {"type": "string"},
                "startTime": {"type": "string"},
                "endTime": {"type": "string"},
                "includeGhostBoard": {"type": "boolean", "default": True},
                "qojProblems": {"type": "array", "items": {"type": "string"}},
            },
            "required": ["source", "contestKey"],
        },
    },
]


class HojClient:
    def __init__(self, base_url: str, token: str, timeout: int = 30):
        self.base_url = base_url.rstrip("/")
        self.token = token.strip()
        self.timeout = timeout

    def request(self, method: str, path: str, params=None, body=None, timeout=None):
        url = self.base_url + "/api/mcp-bridge" + path
        if params:
            clean = {k: v for k, v in params.items() if v is not None and str(v) != ""}
            if clean:
                url += "?" + urllib.parse.urlencode(clean)
        data = None
        headers = {
            "Accept": "application/json",
            "Authorization": f"Bearer {self.token}",
            "X-HOJ-MCP-Token": self.token,
        }
        if body is not None:
            data = json.dumps(body).encode("utf-8")
            headers["Content-Type"] = "application/json"
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=timeout or self.timeout) as resp:
                payload = json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as err:
            raw = err.read().decode("utf-8", errors="replace")
            try:
                parsed = json.loads(raw)
                return False, f"HTTP {err.code}: {parsed.get('msg') or raw}"
            except Exception:
                return False, f"HTTP {err.code}: {raw[:300]}"
        except Exception as err:
            return False, f"Network error: {err}"

        status = payload.get("status")
        if status != 200:
            return False, f"HOJ status {status}: {payload.get('msg') or 'request rejected'}"
        return True, payload.get("data")


def dispatch_tool(client: HojClient, name: str, arguments: dict):
    args = arguments or {}
    if name == "hoj_whoami":
        return client.request("GET", "/whoami")
    if name == "hoj_get_problem":
        pid = urllib.parse.quote(str(args.get("problemId", "")), safe="")
        return client.request("GET", f"/problems/{pid}")
    if name == "hoj_list_my_submissions":
        return client.request("GET", "/submissions", params={"problemId": args.get("problemId"), "limit": args.get("limit", 10)})
    if name == "hoj_get_skill_tree":
        return client.request("GET", "/skill-tree")
    if name == "hoj_search_knowledge":
        return client.request("POST", "/knowledge/search", body={"query": args.get("query", ""), "topK": args.get("topK", 5)})
    if name == "hoj_list_review_notes":
        return client.request("GET", "/review-notes", params={
            "keyword": args.get("keyword"),
            "tag": args.get("tag"),
            "linkType": args.get("linkType"),
            "limit": args.get("limit", 20),
        })
    if name == "hoj_create_review_note":
        return client.request("POST", "/review-notes", body=args)
    if name == "hoj_list_trd":
        return client.request("GET", "/trd", params={
            "scope": args.get("scope", "ALL"),
            "domainCode": args.get("domainCode"),
            "language": args.get("language"),
            "keyword": args.get("keyword"),
        })
    if name == "hoj_create_trd":
        return client.request("POST", "/trd", body=args)
    if name == "hoj_admin_cohort_weakness":
        return client.request("GET", "/admin/cohort-weakness", params={"days": args.get("days"), "grade": args.get("grade")})
    if name == "hoj_search_remote_contests":
        return client.request("GET", "/admin/remote-contests/search", params={"source": args.get("source"), "keyword": args.get("keyword", "")})
    if name == "hoj_preview_remote_contest":
        return client.request("POST", "/admin/remote-contests/preview", body=args)
    if name == "hoj_import_remote_contest":
        return client.request("POST", "/admin/remote-contests/import", body=args, timeout=120)
    return False, f"Unknown tool: {name}"


def handle_rpc(client: HojClient, msg: dict):
    if not isinstance(msg, dict):
        return {"jsonrpc": "2.0", "id": None, "error": {"code": -32600, "message": "Invalid Request"}}
    method = msg.get("method")
    req_id = msg.get("id")
    params = msg.get("params") or {}

    if method == "notifications/initialized":
        return None
    if method == "initialize":
        return {
            "jsonrpc": "2.0",
            "id": req_id,
            "result": {
                "protocolVersion": PROTOCOL_VERSION,
                "capabilities": {"tools": {"listChanged": False}},
                "serverInfo": SERVER_INFO,
            },
        }
    if method == "ping":
        return {"jsonrpc": "2.0", "id": req_id, "result": {}}
    if method == "tools/list":
        return {"jsonrpc": "2.0", "id": req_id, "result": {"tools": TOOLS}}
    if method == "tools/call":
        name = params.get("name", "")
        arguments = params.get("arguments") or {}
        ok, payload = dispatch_tool(client, name, arguments)
        text = json.dumps(payload, ensure_ascii=False, indent=2) if ok else str(payload)
        return {
            "jsonrpc": "2.0",
            "id": req_id,
            "result": {
                "content": [{"type": "text", "text": text}],
                "isError": not ok,
            },
        }
    return {"jsonrpc": "2.0", "id": req_id, "error": {"code": -32601, "message": f"Method not found: {method}"}}


def serve_stdio(client: HojClient):
    for line in sys.stdin:
        raw = line.strip()
        if not raw:
            continue
        try:
            msg = json.loads(raw)
        except json.JSONDecodeError as err:
            resp = {"jsonrpc": "2.0", "id": None, "error": {"code": -32700, "message": f"Parse error: {err}"}}
            sys.stdout.write(json.dumps(resp, ensure_ascii=False) + "\n")
            sys.stdout.flush()
            continue
        resp = handle_rpc(client, msg)
        if resp is not None:
            sys.stdout.write(json.dumps(resp, ensure_ascii=False) + "\n")
            sys.stdout.flush()


def serve_http(client: HojClient, host: str, port: int):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, format, *args):
            return

        def _send_json(self, code: int, body: dict):
            data = json.dumps(body, ensure_ascii=False).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def do_GET(self):
            if self.path == "/health":
                self._send_json(200, {"ok": True, "server": SERVER_INFO["name"]})
                return
            self._send_json(404, {"error": "Not found"})

        def do_POST(self):
            if self.path != "/mcp":
                self._send_json(404, {"error": "Not found"})
                return
            length = int(self.headers.get("Content-Length", "0"))
            raw = self.rfile.read(length) if length > 0 else b"{}"
            try:
                msg = json.loads(raw.decode("utf-8"))
            except Exception as err:
                self._send_json(400, {"jsonrpc": "2.0", "id": None, "error": {"code": -32700, "message": str(err)}})
                return
            resp = handle_rpc(client, msg)
            if resp is None:
                self.send_response(202)
                self.end_headers()
                return
            self._send_json(200, resp)

    server = ThreadingHTTPServer((host, port), Handler)
    server.serve_forever()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--transport", choices=["stdio", "http"], default="stdio")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--base-url", default=os.environ.get("HOJ_BASE_URL", "http://127.0.0.1:8080"))
    parser.add_argument("--token", default=os.environ.get("HOJ_MCP_TOKEN", ""))
    args = parser.parse_args()

    client = HojClient(args.base_url, args.token)
    if args.transport == "stdio":
        serve_stdio(client)
    else:
        serve_http(client, args.host, args.port)


if __name__ == "__main__":
    main()
