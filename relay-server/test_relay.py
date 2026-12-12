import asyncio
import json
import tempfile
import time
from pathlib import Path
from unittest import TestCase
from aiohttp import web, WSServerHandshakeError
from aiohttp.test_utils import AioHTTPTestCase, TestServer
from protocol import validate
from relay import Relay, TTL

A = {"kind": "inspect", "app": "com.hpbr.bosszhipin"}
B = {"kind": "cart", "app": "com.taobao.taobao", "product": "牛奶", "max_fen": 1200}
C = {"kind": "draft", "app": "com.xingin.xhs", "field": "正文", "text": "今天的草稿"}


class Rules(TestCase):
    def test_fields(self):
        for ok in (A, B, C):
            self.assertTrue(validate(ok))
        for bad in (None, {}, A | {"tap": [1, 2]}, A | {"app": "com.tencent.mm"},
                    B | {"max_fen": True}, B | {"max_fen": -1}, C | {"text": "验证码"},
                    C | {"text": "1 2 3 4"}, C | {"text": "密码"}, C | {"field": "人脸"}):
            self.assertFalse(validate(bad))


class Integration(AioHTTPTestCase):
    async def get_application(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.relay = Relay(Path(self.tmp.name))
        self.relay.vision_url = ""
        self.auth = {"Authorization": "Bearer " + self.relay.key}
        return self.relay.app()

    async def pair(self):
        code = await (await self.client.post("/api/pair-code", headers=self.auth)).json()
        j = {"code": code["code"]}
        token = await (await self.client.post("/phone/pair", json=j)).json()
        self.assertEqual((await self.client.post("/phone/pair", json=j)).status, 403)
        self.phone = {"Authorization": "Bearer " + token["token"]}
        return await self.client.ws_connect("/phone/ws", headers=self.phone)

    async def offer(self, ws, job):
        res = await self.client.post("/api/tasks", json=job, headers=self.auth)
        self.assertEqual(res.status, 202)
        msg = await ws.receive_json(timeout=2)
        self.assertEqual(msg["task"], job)
        self.assertEqual(msg["id"], (await res.json())["id"])
        return msg["id"]

    async def get(self, tid, finished=True):
        for _ in range(60):
            data = await (await self.client.get("/api/tasks/" + tid, headers=self.auth)).json()
            if not finished or data["status"] in ("done", "handoff"):
                return data
            await asyncio.sleep(.02)
        self.fail("task stalled")

    async def test_auth(self):
        self.assertEqual((await self.client.get("/api/status")).status, 401)
        with self.assertRaises(WSServerHandshakeError):
            await self.client.ws_connect("/phone/ws", headers=self.auth)
        ws = await self.pair()
        self.assertEqual((await self.client.get("/api/status", headers=self.phone)).status, 401)
        self.assertEqual((await self.client.post("/api/tasks", headers=self.auth, json=A | {"action": "tap"})).status, 400)
        await self.client.post("/api/revoke", headers=self.auth)
        self.assertTrue((await ws.receive(timeout=2)).type.name in ("CLOSE", "CLOSED"))
        with self.assertRaises(WSServerHandshakeError):
            await self.client.ws_connect("/phone/ws", headers=self.phone)

    async def test_three_tasks_ten_rounds(self):
        ws = await self.pair()
        for _ in range(10):
            for job, reason in [(A, "inspected"), (B, "cart_verified"), (C, "draft_verified")]:
                tid = await self.offer(ws, job)
                await ws.send_json(dict(type="accept", id=tid))
                actions = ["open_app"]
                if job != A:
                    actions.append("input_text")
                if job == B:
                    actions += ["tap", "tap"]
                for n, action in enumerate(actions, 1):
                    await ws.send_json(dict(type="step", id=tid, step=n, action=action))
                lines = ["HR 面试邀约"] if job == A else []
                await ws.send_json(dict(type="finish", id=tid, reason=reason, snippets=lines))
                j = await self.get(tid)
                self.assertEqual(j["status"], "done")
                self.assertEqual(j["snippets"], lines)
                self.assertNotIn("payload", j)
        audit = self.relay.audit_path.read_text()
        self.assertNotIn("HR", audit)
        self.assertNotIn(json.dumps(C["text"]), audit)
        keys = {"id", "kind", "app", "steps", "status", "ts", "event", "elapsed_ms", "vlm_calls", "tokens"}
        for line in audit.splitlines():
            self.assertEqual(set(json.loads(line)), keys)
        await ws.close()

    async def test_cancel_and_queue(self):
        ws = await self.pair()
        tid = await self.offer(ws, A)
        await self.client.post("/api/tasks", json=B, headers=self.auth)
        await self.client.delete("/api/tasks/" + tid, headers=self.auth)
        self.assertEqual((await ws.receive_json(timeout=2))["type"], "stop")
        self.assertEqual((await self.get(tid))["reason"], "cancelled")
        msg = await ws.receive_json(timeout=3)
        self.assertEqual(msg["task"], B)
        await ws.close()
        self.assertEqual((await self.get(msg["id"]))["reason"], "disconnected")

    async def test_sequence_violation(self):
        ws = await self.pair()
        tid = await self.offer(ws, A)
        await ws.send_json(dict(type="accept", id=tid))
        await ws.send_json(dict(type="step", id=tid, step=3, action="tap"))
        await ws.receive(timeout=2)
        self.assertEqual((await self.get(tid))["reason"], "disconnected")

    async def test_passive_screen(self):
        ws = await self.pair()
        tid = await self.offer(ws, {"kind": "peek", "app": "com.shixiseng.activity"})
        await ws.send_json(dict(type="accept", id=tid))
        await ws.send_json(dict(type="step", id=tid, step=1, action="open_app"))
        ref = "sha256:" + "a" * 64
        await ws.send_json(dict(type="finish", id=tid, reason="observed",
                                snippets=["未读面试邀约"], screenshot_ref=ref))
        data = await self.get(tid)
        self.assertEqual((data["status"], data["screenshot_ref"]), ("done", ref))
        self.assertNotIn(ref, self.relay.audit_path.read_text())
        await ws.close()

    async def test_passive_no_tap_or_image(self):
        for event in (dict(type="step", step=2, action="tap"),
                      dict(type="finish", reason="not_found", jpeg="/9j/"),
                      dict(type="finish", reason="not_found", screenshot_ref="bad")):
            ws = await self.pair()
            tid = await self.offer(ws, {"kind": "peek", "app": "com.taou.maimai"})
            await ws.send_json(dict(type="accept", id=tid))
            await ws.send_json(dict(type="step", id=tid, step=1, action="open_app"))
            await ws.send_json(dict(id=tid, **event))
            await ws.receive(timeout=3)
            self.assertEqual((await self.get(tid))["reason"], "disconnected")
            await self.client.post("/api/revoke", headers=self.auth)

    async def test_expire(self):
        ws = await self.pair()
        tid = await self.offer(ws, A)
        self.relay.jobs[tid]["start"] = time.monotonic() - TTL - 1
        self.assertEqual((await ws.receive_json(timeout=3))["type"], "stop")
        self.assertEqual((await self.get(tid))["reason"], "timeout")
        await ws.close()

    async def test_vision_is_advisory(self):
        async def answer(req):
            self.assertIn("data:image/jpeg", str(await req.json()))
            return web.json_response({"choices": [{"message": {"content": "右上方搜索框"}}],
                                      "usage": {"total_tokens": 31}})
        mock = web.Application()
        mock.router.add_post("/vision", answer)
        async with TestServer(mock) as server:
            self.relay.vision_url = str(server.make_url("/vision"))
            ws = await self.pair()
            tid = await self.offer(ws, B)
            await ws.send_json(dict(type="accept", id=tid))
            await ws.send_json(dict(type="finish", id=tid, reason="not_found", jpeg="/9j/"))
            j = await self.get(tid)
            self.assertEqual(j["status"], "handoff")
            self.assertEqual(j["vision_hint"], "右上方搜索框")
            self.assertEqual(j["tokens"], 31)
            self.assertNotIn("jpeg", j)
            await ws.close()
