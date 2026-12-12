"""Muse command line bridge. Read task JSON from stdin; never put drafts on argv."""
import argparse
from collections import Counter
import json
import os
from pathlib import Path
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, build_opener, ProxyHandler, HTTPRedirectHandler

ROOT = Path(os.getenv("MUSE_HAND_STATE", "~/.local/state/muse-hand")).expanduser()


class LocalOnly(HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def api(path, method="GET", data=None):
    key = (ROOT / "muse.token").read_text().strip()
    req = Request("http://127.0.0.1:8765/api/" + path, method=method,
                  headers={"Authorization": "Bearer " + key, "Content-Type": "application/json"},
                  data=None if data is None else json.dumps(data).encode())
    with build_opener(ProxyHandler({}), LocalOnly()).open(req, timeout=8) as response:
        return json.load(response)


def report(price):
    groups = {kind: [] for kind in ("peek", "inspect", "cart", "draft")}
    if not (ROOT / "audit.jsonl").is_file():
        return {name: {"n": 0} for name in groups}
    with (ROOT / "audit.jsonl").open() as f:
        for line in f:
            row = json.loads(line)
            if row["status"] in ("done", "handoff") and row["app"] != "dev.muse.practice":
                groups[row["kind"]].append(row)
    result = {}
    for name, rows in groups.items():
        n = len(rows)
        if not n:
            result[name] = {"n": 0}
            continue
        failed = Counter(r["event"] for r in rows if r["status"] == "handoff")
        def avg(field):
            return round(sum(r[field] for r in rows) / n, 2)
        result[name] = {"n": n, "success_pct": round(100 * (n - sum(failed.values())) / n, 1),
                        "avg_steps": avg("steps"), "avg_seconds": round(avg("elapsed_ms") / 1000, 2),
                        "vlm_calls": sum(r["vlm_calls"] for r in rows), "avg_tokens": avg("tokens"),
                        "avg_vlm_cost_cny": (None if price is None or
                            any(r["vlm_calls"] and not r["tokens"] for r in rows)
                            else round(avg("tokens") * price / 1000000, 6)),
                        "failures": dict(failed)}
    return result


def main():
    p = argparse.ArgumentParser()
    sub = p.add_subparsers(dest="cmd", required=True)
    for cmd in ("status", "pair-code", "revoke"):
        sub.add_parser(cmd)
    for cmd in ("get", "cancel"):
        sub.add_parser(cmd).add_argument("id")
    sub.add_parser("submit").add_argument("--wait", type=int, default=0, choices=range(201), metavar="0..200")
    sub.add_parser("metrics").add_argument("--cny-per-million", type=float)
    args = p.parse_args()
    if args.cmd == "status":
        try:
            return {"relay": "ready", **api("status")}
        except FileNotFoundError:
            why = "missing_state"
        except HTTPError as exc:
            why = "wrong_token_or_service" if exc.code in (401, 403, 404) else "http_error"
        except (OSError, ValueError, TypeError):
            why = "unreachable"
        return {"relay": "offline", "online": False, "reason": why,
                "hint": "Start deploy/start.sh or the user service; use the same MUSE_HAND_STATE."}
    if args.cmd in ("get", "cancel"):
        if len(args.id) != 24 or any(c not in "0123456789abcdef" for c in args.id):
            p.error("invalid task id")
        return api("tasks/" + args.id, "GET" if args.cmd == "get" else "DELETE")
    if args.cmd == "submit":
        obj = json.loads(sys.stdin.read(8193))
        result = api("tasks", "POST", obj)
        if args.wait:
            print("task_id=" + result["id"], file=sys.stderr, flush=True)
        until = time.monotonic() + args.wait
        while time.monotonic() < until:
            result = api("tasks/" + result["id"])
            if result["status"] in ("done", "handoff"):
                break
            time.sleep(1)
        return result
    if args.cmd == "metrics":
        return report(args.cny_per_million)
    return api(args.cmd, "GET" if args.cmd == "status" else "POST")


if __name__ == "__main__":
    try:
        print(json.dumps(main(), ensure_ascii=False, indent=2))
    except HTTPError as e:
        sys.exit("relay HTTP " + str(e.code) + ": " + e.read(200).decode(errors="replace"))
    except (URLError, OSError, ValueError) as e:
        sys.exit("Muse hand: " + str(e))
