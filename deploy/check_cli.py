"""Isolated loopback test with a real CLI process and no Android connection."""
from pathlib import Path
import json
import os
import subprocess
import sys
import tempfile
import time

root = Path(__file__).resolve().parents[1]
with tempfile.TemporaryDirectory() as state:
    env = dict(os.environ, MUSE_HAND_STATE=state, PYTHONUTF8="1", MUSE_VLM_URL="")
    def cli(cmd):
        return json.loads(subprocess.check_output(
            [sys.executable, "muse-skill/phone.py", cmd], cwd=root, env=env, timeout=12))
    assert cli("status")["reason"] == "missing_state"
    assert cli("metrics")["peek"]["n"] == 0
    relay = subprocess.Popen([sys.executable, "relay-server/relay.py"], cwd=root, env=env)
    try:
        for _ in range(60):
            time.sleep(.15)
            if relay.poll() is not None:
                sys.exit("Self-check needs port 8765 free. Stop the existing relay first.")
            if (Path(state) / "muse.token").exists():
                break
        time.sleep(.4)
        if cli("status") != dict(relay="ready", paired=False, online=False, vision=False, active=0):
            sys.exit("unexpected state")
        if len(cli("pair-code")["code"]) != 12 or not cli("revoke")["revoked"]:
            sys.exit("pairing self-check failed")
        print("PASS: local relay + Muse CLI / no public endpoint / no phone")
    finally:
        relay.terminate()
        relay.wait(timeout=10)
    assert cli("status")["reason"] == "unreachable"
