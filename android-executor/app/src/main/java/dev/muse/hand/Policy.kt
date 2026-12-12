package dev.muse.hand

import org.json.JSONObject

data class Target(val label: String, val kind: String)
val targets = linkedMapOf(
    "com.hpbr.bosszhipin" to Target("BOSS 直聘", "inspect"),
    "com.shixiseng.activity" to Target("实习僧", "inspect"),
    "com.taou.maimai" to Target("脉脉", "inspect"),
    "com.taobao.taobao" to Target("淘宝", "cart"),
    "com.sankuai.meituan" to Target("美团", "cart"),
    "com.xingin.xhs" to Target("小红书", "draft"),
    "com.google.android.keep" to Target("Keep 笔记", "draft"),
    "com.miui.notes" to Target("小米笔记", "draft")
).apply {
    if (BuildConfig.DEBUG) put("dev.muse.practice", Target("本地练习场（模拟数据）", "lab"))
}

private val secrets = Regex(
    """密码|口令|验证码|校验码|动态码|人脸|身份证|银行卡|安全码|pass(word|code)|\botp\b|(?:\p{Nd}[\s-]*){4,}|[\x00-\x09\x0b-\x1f\u202a-\u202e\u2066-\u2069]""",
    RegexOption.IGNORE_CASE
)
val blockedPage = Regex("密码|验证码|登录|登陆|人脸|安全验证|身份验证|滑块|异常操作|风险提示|账号异常|付款|确认支付|提交订单|收银台|身份证|银行卡|指纹验证|安全码|授权登录|captcha|sign in|password", RegexOption.IGNORE_CASE)
val unsafe = Regex("发送|发布|删除|关注|回复|结算|购买|支付|下单|转账|分享|提交|评论|点赞|转发|开通|报名|同意|投递|联系|沟通|呼叫|领券|立即买|订阅")
fun okText(s: String, limit: Int) = s.isNotBlank() && s == s.trim() && s.length <= limit && !secrets.containsMatchIn(s)

data class Job(val app: String, val kind: String, val value: String = "", val field: String = "", val fen: Int = 0) {
    val title get() = targets.getValue(app).label + " · " + when (kind) {
        "peek" -> "只读当前屏"
        "inspect" -> "查看消息列表"
        "cart" -> "搜索并加购一件"
        else -> "填写空白草稿"
    }
    val summary get() = when (kind) {
        "peek" -> "请先停在消息列表。仅打开应用并读取当前屏的招聘线索，不点击、不滚动。打开页面可能触发已读。"
        "inspect" -> "只打开消息列表，不进会话。列表可能触发已读。预览后回传可见摘要。"
        "cart" -> "商品须完全匹配：$value\n单价上限：" + (fen / 100.0) + " 元。只加购一次，不结算。"
        else -> "请先在目标 App 留好空白编辑页。仅匹配「$field」：\n\n$value\n\n不发布、不发送。"
    }

    companion object {
        fun parse(obj: JSONObject): Job {
            val app = obj.getString("app")
            val kind = obj.getString("kind")
            require(kind in setOf("peek", "inspect", "cart", "draft"))
            require(targets[app]?.kind in setOf(if (kind == "peek") "inspect" else kind, "lab"))
            val fields = when (kind) {
                "cart" -> setOf("product", "max_fen")
                "draft" -> setOf("text", "field")
                else -> emptySet()
            }
            require(obj.keys().asSequence().toSet() == fields + setOf("app", "kind"))
            return when (kind) {
                "cart" -> Job(app, kind, obj.getString("product"), fen = obj.get("max_fen") as Int)
                    .also { require(okText(it.value, 60) && it.fen in 1..1000000) }
                "draft" -> Job(app, kind, obj.getString("text"), obj.getString("field"))
                    .also { require(okText(it.value, 500) && okText(it.field, 40)) }
                else -> Job(app, kind)
            }
        }
    }
}

// IDs index a single local snapshot. No remote coordinates or executable labels.
data class Cell(
    val id: Int, val label: String, val hint: String = "", val edit: Boolean = false,
    val empty: Boolean = false, val click: Boolean = false, val selected: Boolean = false,
    val parent: Int = -1, val top: Int = 0, val left: Int = 0
)
sealed interface Plan {
    data class Click(val cell: Cell, val next: String) : Plan
    data class Fill(val cell: Cell, val next: String) : Plan
    data class End(val reason: String, val lines: List<String> = emptyList()) : Plan
}

class Policy(val job: Job) {
    var stage = "start"
    private val message = Regex("""^(消息|消息中心|私信)(\s*[\(（]?\d{1,3}\+?[\)）]?)?$""")
    private val marker = Regex("未读|邀约|面试|投递|简历|招聘|HR|沟通|新消息|暂无消息|暂无聊天|职聊|通知|联系人|消息助手|招呼", RegexOption.IGNORE_CASE)
    private val money = Regex("""^[¥￥]\s*([0-9]{1,5})(?:\.([0-9]{1,2}))?$""")
    private val added = setOf("已加入购物车", "加入购物车成功", "添加购物车成功", "加购成功")
    private val searches = setOf("搜索", "搜索商品", "搜一搜", "搜索宝贝", "搜索商家或商品")

    fun decide(cells: List<Cell>): Plan {
        if (cells.any { blockedPage.containsMatchIn(it.label + it.hint) }) return Plan.End("sensitive")
        val buttons = cells.filter { it.click && !it.edit && !unsafe.containsMatchIn(it.label) }
        return when (job.kind) {
            "peek" -> {
                val signals = cells.asSequence().filter { !it.edit }
                    .map { it.label }.filter { okText(it, 120) && marker.containsMatchIn(it) }
                    .distinct().take(25).toList()
                if (signals.isEmpty()) Plan.End("not_found") else Plan.End("observed", signals)
            }
            "inspect" -> {
                val tabs = cells.filter { message.matches(it.label) }
                val visible = cells.sortedWith(compareBy({it.top}, {it.left})).map { it.label }
                    .filter { okText(it, 120) && !message.matches(it) }.distinct()
                val signals = visible.filter { marker.containsMatchIn(it) }
                if ((tabs.any { it.selected } || stage == "inbox" && tabs.isNotEmpty()) &&
                    signals.isNotEmpty() && cells.none { it.edit && it.hint.contains("消息") }) {
                    val lines = visible.filterIndexed { i, _ ->
                        (maxOf(0, i-1)..minOf(visible.lastIndex, i+1)).any { visible[it] in signals }
                    }.take(25)
                    Plan.End("inspected", lines)
                } else if (stage == "start") {
                    choose(buttons.filter { message.matches(it.label) && !it.selected }, "inbox")
                } else Plan.End("not_verified")
            }
            "draft" -> {
                val fields = cells.filter { it.edit && it.hint == job.field }
                val field = fields.singleOrNull() ?: return missing(fields)
                when {
                    stage == "written" -> Plan.End(if (field.label == job.value) "draft_verified" else "not_verified")
                    !field.empty -> Plan.End("ambiguous")
                    else -> Plan.Fill(field, "written")
                }
            }
            "cart" -> when (stage) {
                "start", "search" -> {
                    val fields = cells.filter { it.edit && (it.hint in searches || it.label in searches) }
                    when {
                        fields.isEmpty() && stage == "start" -> choose(buttons.filter { it.label in searches }, "search")
                        fields.size != 1 -> missing(fields)
                        !fields.first().empty -> Plan.End("ambiguous")
                        else -> Plan.Fill(fields.first(), "typed")
                    }
                }
                "typed" -> if (cells.count { it.edit && it.label == job.value } == 1)
                    choose(buttons.filter { it.label == "搜索" }, "results") else Plan.End("not_verified")
                "results" -> {
                    val items = cells.filter { !it.edit && it.label == job.value }
                    val item = items.singleOrNull() ?: return missing(items)
                    if (item.parent < 0 || cells.any { it.label in added }) return Plan.End("ambiguous")
                    val row = cells.filter { it.parent == item.parent }
                    val price = row.mapNotNull { money.matchEntire(it.label) }.singleOrNull()
                        ?: return Plan.End("price_mismatch")
                    val fen = price.groupValues[1].toInt() * 100 + price.groupValues[2].padEnd(2, '0').toInt()
                    if (fen !in 1..job.fen) return Plan.End("price_mismatch")
                    if (row.any { unsafe.containsMatchIn(it.label) || it.label.contains("规格") })
                        return Plan.End("ambiguous")
                    choose(row.filter { it in buttons && it.label in setOf("加入购物车", "加购") }, "added")
                }
                else -> Plan.End(if (cells.any { it.label in added }) "cart_verified" else "not_verified")
            }
            else -> Plan.End("not_allowed")
        }
    }

    private fun missing(list: List<Cell>) = Plan.End(if (list.size > 1) "ambiguous" else "not_found")
    private fun choose(list: List<Cell>, next: String): Plan =
        list.singleOrNull()?.let { Plan.Click(it, next) } ?: missing(list)
}
