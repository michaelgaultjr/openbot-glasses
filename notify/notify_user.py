#!/usr/bin/env python3
"""Single-tool stdio MCP server. Python 3.9+, Linux. No inbound socket."""
import argparse
import fcntl
import getpass
import hashlib
import http.client
import ipaddress
import json
import os
from pathlib import Path
import sys
import tempfile
import time
from urllib.parse import urlsplit

ROOT = Path.home() / ".config" / "openbot-notify"
CONFIG = ROOT / "visor.json"
ALERT = "Echo needs your attention. Please check OpenBot."
TOOL = {
    "name": "notify_user",
    "description": "Speak a brief update or question through the user's glasses now. "
    "Use alert for private matters. Only notify for authorized, useful updates. "
    "Does not open the microphone or wait for a response. Never repeat an uncertain delivery.",
    "inputSchema": {"type": "object", "additionalProperties": False, "required": ["mode"],
                    "properties": {
                        "mode": {"type": "string", "enum": ["speak", "alert"],
                                 "description": "speak needs a message. alert plays a fixed private prompt."},
                        "message": {"type": "string", "minLength": 1, "maxLength": 240,
                                    "description": "One or two short spoken sentences. Omit for alert."}}}
}


class Problem(Exception):
    pass


def endpoint(url):
    try:
        u = urlsplit(url)
        if u.scheme not in ("http", "https") or u.username is not None or u.password is not None or u.query or u.fragment or u.path not in ("", "/", "/mcp"):
            raise ValueError()
        host = u.hostname
        if not host or not (u.port is None or u.port > 0):
            raise ValueError()
        if u.scheme == "http":
            addr = ipaddress.ip_address(host)
            if not any(addr in ipaddress.ip_network(net) for net in
                       ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "100.64.0.0/10", "127.0.0.0/8", "::1/128", "fc00::/7")):
                raise ValueError()
        return u
    except ValueError:
        raise Problem("Use Visor's private network URL, e.g. http://192.168.1.20:7333/mcp, or HTTPS.") from None


def spoken(args):
    if not isinstance(args, dict) or set(args) - {"mode", "message"}:
        raise Problem("Expected mode and optional message.")
    if args.get("mode") == "alert":
        return ALERT
    msg = args.get("message")
    if args.get("mode") != "speak" or not isinstance(msg, str) or not msg.strip() or len(msg) > 240:
        raise Problem("Use speak with 1–240 characters, or alert without a message.")
    return " ".join(msg.split())


def config():
    if not CONFIG.is_file() or CONFIG.stat().st_mode & 0o077:
        raise Problem("Run notify_user.py --setup as the OpenBot host user.")
    return json.loads(CONFIG.read_text())


class Visor:
    def __init__(self, settings):
        self.url = endpoint(settings["url"])
        self.token = settings["token"]
        self.seq = 0

    def rpc(self, method, params, notification=False):
        self.seq += 1
        payload = dict(jsonrpc="2.0", method=method, params=params)
        if not notification:
            payload["id"] = self.seq
        connection = http.client.HTTPSConnection if self.url.scheme == "https" else http.client.HTTPConnection
        c = connection(self.url.hostname, self.url.port, timeout=12)
        try:
            c.request("POST", "/mcp", json.dumps(payload).encode(), {
                "Authorization": "Bearer " + self.token, "Content-Type": "application/json",
                "Accept": "application/json, text/event-stream", "MCP-Protocol-Version": "2025-06-18"})
            r = c.getresponse()
            if r.status in (401, 403):
                raise Problem("Visor rejected its network client token. Check access in Visor.")
            if not 200 <= r.status < 300:
                raise Problem("Visor HTTP " + str(r.status) + ". Delivery unconfirmed.")
            if notification:
                return
            data = json.loads(r.read(1048576))
            if data.get("id") != self.seq or "result" not in data:
                raise Problem("Unexpected Visor reply. Delivery unconfirmed.")
            return data["result"]
        finally:
            c.close()

    def check(self):
        self.rpc("initialize", dict(protocolVersion="2025-06-18", capabilities={},
                                    clientInfo=dict(name="echo-notify", version="1.0")))
        self.rpc("notifications/initialized", {}, True)
        names = {t["name"] for t in self.rpc("tools/list", {})["tools"]}
        if not {"voice_speak", "glasses_status"} <= names:
            raise Problem("Grant this Visor network client Voice and Glasses status access.")

    def call(self, name, args):
        value = self.rpc("tools/call", dict(name=name, arguments=args))
        if value.get("isError"):
            raise Problem("Visor declined " + name + ". Check glasses connection and permissions.")
        return value

    def notify(self, text):
        self.check()
        status = json.loads(self.call("glasses_status", {})["content"][0]["text"])
        if status.get("link") != "connected" or status.get("worn") is False or status.get("folded") is True:
            raise Problem("Glasses disconnected, folded or not worn. No audio sent.")
        # Visor may start the speech daemon on first use. Never auto-retry an ambiguous timeout.
        self.call("voice_speak", {"text": text})


def deliver(args):
    message = spoken(args)
    client = Visor(config())
    digest = hashlib.sha256(message.encode()).hexdigest()
    with (ROOT / "recent.json").open("a+") as f:
        fcntl.flock(f, fcntl.LOCK_EX)
        f.seek(0)
        recent = json.loads(f.read() or "{}")
        now = time.time()
        recent = {k: v for k, v in recent.items() if 0 <= now - v < 30}
        if digest in recent:
            return "Duplicate suppressed. No new speech."
        if len(recent) >= 4:
            raise Problem("Too many announcements. Leave this update in chat.")
        try:
            client.notify(message)
        except (TimeoutError, http.client.RemoteDisconnected):
            recent[digest] = now
            raise Problem("Delivery unknown. Do not retry automatically.") from None
        else:
            recent[digest] = time.time()
            return "Visor accepted the announcement. No response was recorded."
        finally:
            f.seek(0)
            f.truncate()
            json.dump(recent, f)


def handle(req):
    if "id" not in req:
        return None
    method = req.get("method")
    params = req.get("params") or {}
    response = {"jsonrpc": "2.0", "id": req["id"]}
    if method == "initialize":
        requested = params.get("protocolVersion")
        version = requested if requested in ("2024-11-05", "2025-03-26", "2025-06-18", "2025-11-25") else "2025-06-18"
        result = dict(protocolVersion=version, capabilities={"tools": {}},
                      serverInfo={"name": "echo-notify", "version": "1.0"})
    elif method == "ping":
        result = {}
    elif method == "tools/list":
        result = {"tools": [TOOL]}
    elif method == "tools/call" and params.get("name") == "notify_user":
        try:
            text, error = deliver(params.get("arguments")), False
        except Problem as exc:
            text, error = str(exc), True
        except Exception:
            text, error = "Visor unavailable or malformed reply. Delivery unconfirmed. Check the phone and network.", True
        result = {"content": [{"type": "text", "text": text}], "isError": error}
    else:
        return dict(response, error={"code": -32601, "message": "Unknown tool or method"})
    return dict(response, result=result)


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser()
    parser.add_argument("--setup", action="store_true")
    parser.add_argument("--test", action="store_true")
    args = parser.parse_args()
    if args.setup:
        url = input("Visor phone URL (http://PHONE_IP:7333/mcp) > ").strip()
        endpoint(url)
        token = getpass.getpass("Visor network client token (hidden) > ").strip()
        if not token or any(ch.isspace() for ch in token):
            raise Problem("Paste the raw Visor token without a Bearer prefix.")
        settings = dict(url=url, token=token)
        Visor(settings).check()
        ROOT.mkdir(parents=True, exist_ok=True, mode=0o700)
        with tempfile.NamedTemporaryFile("w", dir=ROOT, delete=False) as f:
            json.dump(settings, f)
        os.replace(f.name, CONFIG)
        print("Visor tools verified. Add this stdio MCP server to Echo only.")
        print(json.dumps({"mcpServers": {"echo-notify": {"command": sys.executable,
                          "args": [str(Path(__file__).resolve())]}}}, indent=2))
        if not args.test:
            return
    if args.test:
        print(deliver(dict(mode="speak", message="Echo can reach your glasses.")))
        return
    for line in sys.stdin:
        try:
            response = handle(json.loads(line))
        except Exception:
            response = {"jsonrpc": "2.0", "id": None, "error": {"code": -32600, "message": "Invalid request"}}
        if response is not None:
            print(json.dumps(response), flush=True)


if __name__ == "__main__":
    try:
        main()
    except Problem as exc:
        sys.exit(str(exc))
    except (OSError, ValueError, KeyError, http.client.HTTPException):
        sys.exit("Check the Visor network address, host connectivity and MCP access. No automatic retry.")
