package dev.muse.hand

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PolicyTest {
    private val inspect = Policy(Job("com.hpbr.bosszhipin", "inspect"))
    private val cart = Policy(Job("com.taobao.taobao", "cart", "牛奶", fen = 1200))
    private val draft = Policy(Job("com.xingin.xhs", "draft", "你好", "正文"))
    private val tab = Cell(1, "消息", click = true)
    @Test fun peekDoesNotTapOrReadEditors() {
        val job = Job.parse(JSONObject().put("app","com.shixiseng.activity").put("kind","peek"))
        val p = Policy(job)
        assertEquals("not_found", reason(p.decide(listOf(tab, Cell(2, "HR 消息", edit=true)))))
        assertEquals(Plan.End("observed", listOf("面试邀约")), p.decide(listOf(tab, Cell(3, "面试邀约"))))
        assertEquals("sensitive", reason(p.decide(listOf(Cell(4, "请登录")))))
        assertThrows(IllegalArgumentException::class.java) {
            Job.parse(JSONObject().put("app","com.taobao.taobao").put("kind","peek"))
        }
    }
    private val row = listOf(Cell(1, "牛奶", parent = 8), Cell(2, "¥12.00", parent = 8),
        Cell(3, "加入购物车", parent = 8, click = true))
    private fun reason(p: Plan) = (p as Plan.End).reason

    @Test fun onlyInbox() {
        assertEquals(Plan.Click(tab, "inbox"), inspect.decide(listOf(tab, Cell(2, "发送", click=true))))
        inspect.stage = "inbox"
        val out = inspect.decide(listOf(tab, Cell(2, "HR 面试邀约"), Cell(3, "18811112222"))) as Plan.End
        assertEquals("inspected", out.reason)
        assertEquals(listOf("HR 面试邀约"), out.lines)
    }
    @Test fun noBlindTap() {
        assertEquals("not_found", reason(inspect.decide(listOf(Cell(1, "发送消息", click=true)))))
        assertEquals("ambiguous", reason(inspect.decide(listOf(tab, tab))))
        assertEquals("sensitive", reason(inspect.decide(listOf(tab, Cell(2, "请输入验证码")))))
    }
    @Test fun cartFlow() {
        assertTrue(cart.decide(listOf(Cell(1, "", "搜索", true, true))) is Plan.Fill)
        cart.stage = "typed"
        assertTrue(cart.decide(listOf(Cell(1, "牛奶", edit=true), Cell(2, "搜索", click=true))) is Plan.Click)
        cart.stage = "results"
        assertEquals(Plan.Click(row.last(), "added"), cart.decide(row))
        cart.stage = "added"
        assertEquals("not_verified", reason(cart.decide(row)))
        assertEquals("cart_verified", reason(cart.decide(listOf(Cell(1, "加购成功")))))
    }
    @Test fun priceAndRow() {
        cart.stage = "results"
        assertEquals("price_mismatch", reason(cart.decide(row + Cell(5, "￥2", parent=8))))
        assertEquals("price_mismatch", reason(cart.decide(row.drop(1).drop(1) + row.first() + Cell(5, "￥12.01", parent=8))))
        assertEquals("not_found", reason(cart.decide(row.take(2) + row.last().copy(parent=9))))
        assertEquals("ambiguous", reason(cart.decide(row + Cell(5, "立即购买", parent=8))))
        assertEquals("ambiguous", reason(cart.decide(row + row.first())))
    }
    @Test fun draftEmptyOnly() {
        val empty = Cell(1, "", "正文", true, true)
        assertEquals(Plan.Fill(empty, "written"), draft.decide(listOf(empty)))
        assertEquals("ambiguous", reason(draft.decide(listOf(empty, empty))))
        assertEquals("ambiguous", reason(draft.decide(listOf(empty.copy(empty=false, label="旧草稿")))))
        draft.stage = "written"
        assertEquals("not_verified", reason(draft.decide(listOf(empty))))
        assertEquals("draft_verified", reason(draft.decide(listOf(empty.copy(label="你好", empty=false)))))
    }
    @Test fun closedProtocol() {
        val msg = JSONObject().put("app", "com.hpbr.bosszhipin").put("kind", "inspect")
        assertEquals(inspect.job, Job.parse(msg))
        assertThrows(IllegalArgumentException::class.java) { Job.parse(msg.put("action", "send")) }
        assertThrows(IllegalArgumentException::class.java) { Job.parse(msg.put("app", "com.tencent.mm")) }
        assertFalse(okText("短信 1 2 3 4", 50))
        assertFalse(okText("密码", 50))
    }
}
