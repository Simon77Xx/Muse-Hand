#!/usr/bin/env python3
"""Stand-in for Muse dispatching one read-only task and waiting for the result."""
import argparse, json, os, time, urllib.request

def call(base, method, path, data=None):
    req = urllib.request.Request(base + path, method=method,
        data=json.dumps(data).encode() if data is not None else None,
        headers={"Content-Type": "application/json",
                 **({"X-Relay-Token": os.environ["RELAY_TOKEN"]} if os.environ.get("RELAY_TOKEN") else {})})
    with urllib.request.urlopen(req, timeout=10) as r:
        return json.loads(r.read())

if __name__ == "__main__":
    ap = argparse.ArgumentParser(); ap.add_argument("--base", default="http://127.0.0.1:8765")
    ap.add_argument("--goal", default="查看消息列表，汇总未读 HR 消息（只读）"); a = ap.parse_args()
    t = call(a.base, "POST", "/tasks", {"app": "com.shixiseng.activity", "goal": a.goal,
             "constraints": ["只读，不发送", "最多 15 步"],
             "actions": ["open_app", "wait", "tap", "back"]})["task"]
    print("queued", t["task_id"], "confirm_before =", t["confirm_before"])
    for _ in range(380):
        cur = call(a.base, "GET", f"/tasks/{t['task_id']}")["task"]
        if cur["status"] in ("done", "failed"):
            print(json.dumps(cur, ensure_ascii=False, indent=2)); break
        time.sleep(0.5)
    else:
        print("still", cur["status"], "- is mock_executor / the emulator app running?")
