"""Exercise Muse's original 3-process demo and, optionally, a mock WebSocket phone."""
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile
import time

from brain_client import call

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
BASE = "http://127.0.0.1:8766"
os.environ["RELAY_TOKEN"] = secrets.token_hex(32)
os.environ.update(PYTHONUTF8="1", NO_PROXY="127.0.0.1", MUSE_VLM_URL="")


def launch(path, *args):
    return subprocess.Popen([sys.executable, str(path), *args], stdout=subprocess.PIPE,
                            text=True, encoding="utf-8")


def stop(p):
    if p.poll() is None:
        p.terminate()
    p.wait(timeout=6)


def ready(p, check):
    for _ in range(100):
        if p.poll() is not None:
            raise RuntimeError("Check for a port conflict")
        try:
            if check():
                return
        except OSError:
            pass
        time.sleep(.1)
    raise TimeoutError("server startup")


def roundtrip(mock=True):
    brain = launch(HERE / "brain_client.py", "--base", BASE)
    executor = None
    try:
        if mock:
            executor = launch(HERE / "mock_executor.py", "--base", BASE)
        else:
            import asyncio
            import aiohttp
            async def phone():
                async with aiohttp.ClientSession() as client:
                    base = "http://127.0.0.1:8765"
                    key = (Path(os.environ["MUSE_HAND_STATE"]) / "muse.token").read_text().strip()
                    headers = {"Authorization":"Bearer " + key}
                    code = await (await client.post(base + "/api/pair-code", headers=headers)).json()
                    token = await (await client.post(base + "/phone/pair", json={"code":code["code"]})).json()
                    async with client.ws_connect(base + "/phone/ws", headers={
                            "Authorization": "Bearer " + token["token"]}) as ws:
                        nonlocal executor
                        executor = launch(HERE / "android_bridge.py")
                        offer = await ws.receive_json(timeout=12)
                        assert offer["task"] == {"kind":"peek", "app":"com.shixiseng.activity"}
                        tid = offer["id"]
                        await ws.send_json(dict(type="accept", id=tid))
                        await ws.send_json(dict(type="step", id=tid, action="open_app", step=1))
                        await ws.send_json(dict(type="finish", id=tid, reason="observed",
                                                snippets=["HR 测试内容"], screenshot_ref="sha256:" + "a"*64))
                        assert await asyncio.to_thread(executor.wait, timeout=12) == 0
            asyncio.run(phone())
        text = brain.communicate(timeout=16)[0]
        task = json.loads(text[text.index("{"):])
        assert task["status"] == "done" and len(task["steps"]) == (4 if mock else 1)
        assert set(task["confirm_before"]) >= {"send","publish","pay","delete"}
        if not mock:
            assert task["steps"][0]["screenshot_ref"] == "sha256:" + "a"*64
            assert "测试内容" not in text
        print("PASS:", "v0 / 4 steps" if mock else "v0 -> v1 -> simulated peek / hash only")
    finally:
        stop(brain)
        if executor:
            stop(executor)


if __name__ == "__main__":
    v0 = launch(HERE / "relay.py", "--port", "8766")
    try:
        ready(v0, lambda: call(BASE, "GET", "/health")["ok"])
        roundtrip()
        if "--bridge" in sys.argv:
            with tempfile.TemporaryDirectory() as state:
                os.environ["MUSE_HAND_STATE"] = state
                v1 = launch(ROOT / "relay-server/relay.py")
                try:
                    ready(v1, lambda: (Path(state) / "muse.token").is_file())
                    time.sleep(.5)
                    roundtrip(False)
                finally:
                    stop(v1)
    finally:
        stop(v0)
