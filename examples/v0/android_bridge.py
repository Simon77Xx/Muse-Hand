"""One-shot localhost v0 executor backed by a user-approved v1 Android peek."""
import json
import os
from pathlib import Path
import re
import sys
import time
from urllib.request import Request, build_opener, ProxyHandler

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "muse-skill"))
from phone import api, LocalOnly

SUPPORTED = {"com.shixiseng.activity", "com.taou.maimai", "com.hpbr.bosszhipin"}
GOAL = "查看消息列表，汇总未读 HR 消息（只读）"


def legacy(path, payload=None):
    req = Request("http://127.0.0.1:8766/tasks/" + path,
                  data=None if payload is None else json.dumps(payload).encode(),
                  headers={"X-Relay-Token": os.environ["RELAY_TOKEN"], "Content-Type": "application/json"})
    with build_opener(ProxyHandler({}), LocalOnly()).open(req, timeout=5) as response:
        return json.load(response)


def run():
    if not os.getenv("RELAY_TOKEN"):
        sys.exit("Set RELAY_TOKEN on both v0 processes. Never reuse the v1 token.")
    if not api("status")["online"]:
        sys.exit("Start the v1 relay and pair the Android executor first.")
    task = legacy("next?executor_id=muse-android")["task"]
    if not task:
        sys.exit("Queue a v0 task first.")
    tid = task["task_id"]
    if not re.fullmatch("[A-Za-z0-9_-]{1,64}", tid):
        sys.exit("Invalid v0 task id")

    def finish(status, reason):
        legacy(tid + "/complete", {"status": status, "summary": reason})
        print(status, reason)

    # Never translate free-form text or v0 actions into remote UI commands.
    if (task["app"] not in SUPPORTED or task["goal"] != GOAL or
            not {"open_app", "wait"} <= set(task["actions"]) <= {"open_app", "wait", "tap", "back"}
            or not {"pay", "send", "delete", "publish"} <= set(task["confirm_before"])):
        return finish("failed", "unsupported_task")
    sent = 0
    try:
        key = api("tasks", "POST", {"kind": "peek", "app": task["app"]})["id"]
        print("v1 task:", key, flush=True)
        deadline = time.monotonic() + 185
        while time.monotonic() < deadline:
            result = api("tasks/" + key)
            final = result["status"] in ("done", "handoff")
            actions = result["actions"]
            # Hold the last event until the phone can attach its optional hash.
            while sent < len(actions) - (0 if final else 1):
                event = {"step": sent + 1, "last_action": actions[sent]}
                if final and sent + 1 == len(actions) and "screenshot_ref" in result:
                    event["screenshot_ref"] = result["screenshot_ref"]
                legacy(tid + "/steps", event)
                sent += 1
            if final:
                return finish("done" if result["status"] == "done" else "failed", result["reason"])
            time.sleep(.6)
        finish("failed", "timeout")
    except (OSError, KeyError, ValueError):
        finish("failed", "bridge_error")
        raise


if __name__ == "__main__":
    run()
