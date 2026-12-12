#!/usr/bin/env python3
"""Stand-in for the Android executor: polls the relay, 'runs' a task, reports steps.
Replace the simulate() body with AccessibilityService calls in the real app;
the HTTP shapes stay the same. In an Android emulator, host = 10.0.2.2
(Android Studio AVD) or 10.0.3.2 (Genymotion) to reach the Windows host.
"""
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
    ap.add_argument("--once", action="store_true"); a = ap.parse_args()
    while True:
        task = call(a.base, "GET", "/tasks/next?executor_id=mock-emulator")["task"]
        if not task:
            if a.once: print("no queued task"); break
            time.sleep(2); continue
        print("claimed", task["task_id"], task["goal"])
        for i, act in enumerate(task["actions"], 1):
            call(a.base, "POST", f"/tasks/{task['task_id']}/steps",
                 {"step": i, "status": "running", "last_action": act, "note": "mock step"})
            print(" step", i, act)
        done = call(a.base, "POST", f"/tasks/{task['task_id']}/complete",
                    {"status": "done", "summary": "mock executor finished (no real App touched)"})
        print("completed", done["task"]["status"])
        if a.once: break
