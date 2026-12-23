import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import threading
import unittest
from http.server import HTTPServer, BaseHTTPRequestHandler

import notify_user as tool


class Mock(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        server = self.server
        if self.path != "/mcp" or self.headers.get("Authorization") != "Bearer test-secret":
            self.send_error(401)
            return
        req = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        params = req["params"]
        if "id" not in req:
            self.send_response(202)
            self.end_headers()
            return
        if req["method"] == "initialize":
            result = {"protocolVersion": "2025-06-18", "capabilities": {"tools": {}}}
        elif req["method"] == "tools/list":
            result = {"tools": [{"name": n} for n in server.tools]}
        else:
            if params["name"] == "voice_speak":
                server.said.append(params["arguments"]["text"])
                obj = {}
            else:
                obj = server.status
            result = {"content": [{"type": "text", "text": json.dumps(obj)}], "isError": server.reject}
        data = json.dumps({"jsonrpc": "2.0", "id": req["id"], "result": result}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


class NotifyTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.http = HTTPServer(("127.0.0.1", 0), Mock)
        threading.Thread(target=cls.http.serve_forever, daemon=True).start()

    @classmethod
    def tearDownClass(cls):
        cls.http.shutdown()
        cls.http.server_close()

    def setUp(self):
        h = self.http
        h.tools = ["glasses_status", "voice_speak"]
        h.said = []
        h.status = {"link": "connected", "worn": True, "folded": False}
        h.reject = False
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.home = Path(d.name)
        root = self.home / ".config" / "openbot-notify"
        root.mkdir(parents=True)
        self.settings = root / "visor.json"
        self.settings.write_text(json.dumps(dict(url="http://127.0.0.1:%d/mcp" % h.server_port, token="test-secret")))
        self.settings.chmod(0o600)

    def run_tool(self, args, name="notify_user"):
        calls = [("initialize", {"protocolVersion": "2025-06-18"}), ("notifications/initialized", {}),
                 ("tools/list", {}), ("tools/call", {"name": name, "arguments": args})]
        lines = []
        for i, (method, params) in enumerate(calls):
            req = dict(jsonrpc="2.0", method=method, params=params)
            if i != 1:
                req["id"] = i
            lines.append(json.dumps(req))
        p = subprocess.run([sys.executable, tool.__file__], input="\n".join(lines)+"\n",
                           text=True, capture_output=True, timeout=10, check=True, env={**os.environ, "HOME": str(self.home)})
        self.assertNotIn("test-secret", p.stdout+p.stderr)
        hello, listing, out = map(json.loads, p.stdout.splitlines())
        self.assertEqual(hello["id"], 0)
        self.assertEqual([x["name"] for x in listing["result"]["tools"]], ["notify_user"])
        return out.get("result", out)

    def test_speak_and_duplicate(self):
        for _ in range(2):
            self.assertFalse(self.run_tool(dict(mode="speak", message="Done."))["isError"])
        self.assertEqual(self.http.said, ["Done."])

    def test_private(self):
        self.run_tool(dict(mode="alert", message="confidential data"))
        self.assertEqual(self.http.said, [tool.ALERT])

    def test_permissions(self):
        self.http.tools.remove("voice_speak")
        self.assertTrue(self.run_tool(dict(mode="alert"))["isError"])
        self.assertFalse(self.http.said)

    def test_unavailable(self):
        for status in ({"link": "disconnected"}, {"link": "connected", "worn": False}, {"link": "connected", "folded": True}):
            self.http.status = status
            self.assertTrue(self.run_tool(dict(mode="alert"))["isError"])
        self.assertFalse(self.http.said)

    def test_bad_token(self):
        self.settings.write_text(self.settings.read_text().replace("test-secret", "other"))
        self.assertTrue(self.run_tool(dict(mode="alert"))["isError"])

    def test_refusal(self):
        self.http.reject = True
        self.assertTrue(self.run_tool(dict(mode="alert"))["isError"])
        self.assertFalse(self.http.said)

    def test_limits(self):
        for args in ({}, {"mode":"speak","message":" "*10}, {"mode":"speak","message":"x"*241}, {"mode":"alert","url":"x"}):
            self.assertTrue(self.run_tool(args)["isError"])
        self.assertIn("error",self.run_tool({},"voice_speak"))
        self.assertFalse(self.http.said)

    def test_no_cleartext_public_destination(self):
        for url in ("http://8.8.8.8:7333/mcp", "http://user@127.0.0.1:7333/mcp", "https://example.org/mcp?token=x"):
            self.assertRaises(tool.Problem,tool.endpoint,url)


if __name__ == "__main__":
    unittest.main()
