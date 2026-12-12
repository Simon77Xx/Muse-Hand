#!/usr/bin/env python3
"""Zero-dependency relay for the phone-agent skeleton.

Brain (Muse / mock client) -> relay -> Android executor (emulator first).
HTTP polling instead of WebSocket for v0: easier to debug in an emulator,
no pip installs on Windows or on Muse's Linux. Swap transport later
without changing the task/step JSON shapes.

Security defaults:
- This demo binds 127.0.0.1 only.
- If RELAY_TOKEN is set, every request except /health needs
  header  X-Relay-Token: <token>
- Actions are whitelisted; confirm_before actions are never auto-approved
  by the relay, it only records that confirmation is required.
"""
import argparse, json, os, re, secrets, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

ALLOWED_ACTIONS = {"open_app", "tap", "swipe", "input_text", "back", "wait"}
CONFIRM_ACTIONS = {"send", "publish", "pay", "delete"}
tasks = {}
lock = threading.Lock()
TOKEN = os.environ.get("RELAY_TOKEN", "")

def now(): return int(time.time())

class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):  # keep logs short, no bodies
        print(f"{self.address_string()} {fmt % args}", flush=True)

    def _send(self, code, obj):
        body = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _body(self):
        n = int(self.headers.get("Content-Length") or 0)
        if not 0 <= n <= 2_000_000:
            raise ValueError("body too large (screenshots: send a reference/hash in v0, not base64 blobs)")
        data = json.loads(self.rfile.read(n) or b"{}")
        if not isinstance(data, dict):
            raise ValueError("object required")
        return data

    def _authed(self):
        return (not TOKEN) or secrets.compare_digest(self.headers.get("X-Relay-Token", "").encode(), TOKEN.encode())

    def do_GET(self):
        u = urlparse(self.path)
        if u.path == "/health":
            return self._send(200, {"ok": True, "service": "phone-agent-relay", "ts": now()})
        if not self._authed():
            return self._send(401, {"error": "bad or missing X-Relay-Token"})
        if u.path == "/tasks/next":
            executor = (parse_qs(u.query).get("executor_id") or ["unknown"])[0]
            with lock:
                for t in tasks.values():
                    if t["status"] == "queued":
                        t["status"] = "running"; t["executor_id"] = executor; t["claimed_at"] = now()
                        return self._send(200, {"task": t})
            return self._send(200, {"task": None})
        if u.path.startswith("/tasks/"):
            tid = u.path.split("/")[2]
            with lock:
                t = tasks.get(tid)
            return self._send(200 if t else 404, {"task": t} if t else {"error": "task not found"})
        return self._send(404, {"error": "not found"})

    def do_POST(self):
        if not self._authed():
            return self._send(401, {"error": "bad or missing X-Relay-Token"})
        u = urlparse(self.path)
        try:
            data = self._body()
        except Exception as e:
            return self._send(400, {"error": str(e)})
        if u.path == "/tasks":
            actions = data.get("actions") or []
            if (not isinstance(actions, list) or not all(isinstance(a, str) for a in actions)
                    or len(actions) > 15 or not isinstance(data.get("goal"), str)
                    or not all(isinstance(data.get(k, []), list) and all(isinstance(a, str) for a in data.get(k, []))
                               for k in ("constraints", "confirm_before"))):
                return self._send(400, {"error": "invalid task"})
            bad = [a for a in actions if a not in ALLOWED_ACTIONS]
            if bad:
                return self._send(400, {"error": f"actions not allowed: {bad}", "allowed": sorted(ALLOWED_ACTIONS)})
            if not data.get("goal"):
                return self._send(400, {"error": "goal is required"})
            tid = data.get("task_id") or f"t_{now()}_{secrets.token_hex(3)}"
            if not isinstance(tid, str) or not re.fullmatch("[a-zA-Z0-9_-]{1,64}",tid):
                return self._send(400, {"error":"invalid id"})
            task = {
                "task_id": tid, "app": data.get("app", ""), "goal": data["goal"],
                "constraints": data.get("constraints") or ["只读，不发送"],
                "confirm_before": sorted(set(data.get("confirm_before") or []) | CONFIRM_ACTIONS),
                "actions": actions, "status": "queued", "steps": [],
                "created_at": now(), "executor_id": None, "result": None,
            }
            with lock:
                if tid in tasks:
                    return self._send(409, {"error": "task_id already exists"})
                tasks[tid] = task
            return self._send(201, {"task": task})
        parts = u.path.strip("/").split("/")
        if len(parts) == 3 and parts[0] == "tasks" and parts[2] in ("steps", "complete"):
            tid = parts[1]
            with lock:
                t = tasks.get(tid)
                if not t:
                    return self._send(404, {"error": "task not found"})
                if t["status"] != "running":
                    return self._send(409, {"error": "task not running"})
                if parts[2] == "steps":
                    if (data.get("last_action") not in t["actions"] or data.get("step") != len(t["steps"]) + 1
                            or len(t["steps"]) >= 15 or not isinstance(data.get("screenshot_ref",""), str)
                            or not re.fullmatch("(sha256:[0-9a-f]{64})?", data.get("screenshot_ref",""))):
                        return self._send(400, {"error": "invalid step"})
                    step = {"step": data.get("step"), "status": data.get("status", "running"),
                            "last_action": data.get("last_action", ""), "note": data.get("note", ""),
                            "screenshot_ref": data.get("screenshot_ref", ""), "ts": now()}
                    t["steps"].append(step)
                    return self._send(200, {"ok": True, "steps": len(t["steps"])})
                if data.get("status") not in ("done", "failed"):
                    return self._send(400, {"error": "invalid completion"})
                t["status"] = data["status"]
                t["result"] = {"summary": data.get("summary", ""), "ts": now()}
                return self._send(200, {"task": t})
        return self._send(404, {"error": "not found"})

if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--host", choices=["127.0.0.1"], default="127.0.0.1")
    ap.add_argument("--port", type=int, default=8765)
    a = ap.parse_args()
    print(f"phone-agent relay on http://{a.host}:{a.port}  token={'set' if TOKEN else 'not set (loopback only)'}", flush=True)
    ThreadingHTTPServer((a.host, a.port), Handler).serve_forever()
