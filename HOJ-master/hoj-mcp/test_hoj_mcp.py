from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import sys
import threading
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import hoj_mcp_server as mcp


class HojMcpServerTest(unittest.TestCase):
    def setUp(self):
        self.contest_blocked = False
        parent = self

        class MockHoj(BaseHTTPRequestHandler):
            def log_message(self, format, *args):
                return

            def _reply(self, code, payload):
                data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
                self.send_response(code)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def do_GET(self):
                if parent.contest_blocked:
                    self._reply(200, {"status": 403, "msg": "比赛期间主动提示已自动停用", "data": None})
                    return
                if self.path == "/api/mcp-bridge/whoami":
                    self._reply(200, {"status": 200, "msg": "success", "data": {"uid": "alice", "scope": "STUDENT"}})
                    return
                self._reply(404, {"status": 404, "msg": "not found"})

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), MockHoj)
        self.port = self.server.server_address[1]
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.client = mcp.HojClient(f"http://127.0.0.1:{self.port}", "hoj_pat_test")

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()

    def test_initialize_and_list_tools(self):
        self.assertEqual(mcp.HojClient("http://example.test", "tok").timeout, 30)
        init_resp = mcp.handle_rpc(self.client, {"jsonrpc": "2.0", "id": 1, "method": "initialize"})
        self.assertEqual(init_resp["result"]["protocolVersion"], "2024-11-05")
        list_resp = mcp.handle_rpc(self.client, {"jsonrpc": "2.0", "id": 2, "method": "tools/list"})
        names = [t["name"] for t in list_resp["result"]["tools"]]
        self.assertEqual(len(names), 10)
        self.assertIn("hoj_get_skill_tree", names)
        self.assertIn("hoj_admin_cohort_weakness", names)

    def test_tool_call_success_and_contest_403_fuse(self):
        ok_resp = mcp.handle_rpc(self.client, {
            "jsonrpc": "2.0",
            "id": 3,
            "method": "tools/call",
            "params": {"name": "hoj_whoami", "arguments": {}},
        })
        self.assertFalse(ok_resp["result"]["isError"])
        data = json.loads(ok_resp["result"]["content"][0]["text"])
        self.assertEqual(data["uid"], "alice")

        self.contest_blocked = True
        blocked_resp = mcp.handle_rpc(self.client, {
            "jsonrpc": "2.0",
            "id": 4,
            "method": "tools/call",
            "params": {"name": "hoj_whoami", "arguments": {}},
        })
        self.assertTrue(blocked_resp["result"]["isError"])
        self.assertIn("403", blocked_resp["result"]["content"][0]["text"])


if __name__ == "__main__":
    unittest.main()
