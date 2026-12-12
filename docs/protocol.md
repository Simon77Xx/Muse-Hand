# 协议 v1：单用户、单设备

以 relay-server/protocol.py 为任务字段规范。手机负责状态机，避免控件树整页出端。没有远程坐标、脚本、指令执行接口。四种实际动作 open_app / tap（限定节点）/ input_text / wait；swipe、back 仅保留在审计词表，不在本版动作路径中。

| 路径 | 鉴权与用途 |
|---|---|
| POST /api/pair-code | Muse Bearer。12 位十六进制，120 秒，5 次尝试，成功即失效。 |
| POST /phone/pair | JSON code 换取手机随机令牌，服务端只存其摘要。 |
| GET /phone/ws | 手机专用 Bearer，心跳，断线重连不重放运行中的任务。 |
| POST /api/tasks | Muse Bearer。直接传严格任务对象，202 返回 id，最多 3 个在途任务。 |
| GET /api/tasks/{id}、DELETE 同路径 | Muse Bearer。查询或取消。结果在终态 5 分钟后失效。 |
| GET /api/status、POST /api/revoke | Muse Bearer。设备状态或撤销配对并取消任务。 |

示例输入（每次一个）：

```jsonl
{"kind":"peek","app":"com.shixiseng.activity"}
{"kind":"inspect","app":"com.hpbr.bosszhipin"}
{"kind":"cart","app":"com.taobao.taobao","product":"牛奶","max_fen":1200}
{"kind":"draft","app":"com.xingin.xhs","field":"正文","text":"今天的散步"}
```

手机收到 offer(id,task,seconds,vision)，须在手机界面批准才会 accept；随后每一步发送 step(id,step,action)。finish(id,reason,snippets?,jpeg?) 是唯一回传内容的事件，只有巡检可以带文字片段，图片需本地预览批准。中继可发 stop(id)。queued → offered → running → [reviewing] → done / handoff。排队和人工确认计入 180 秒上限，最多 15 步。不要重复提交超时任务。

- observed：peek 只打开目标应用、等待并从可见非编辑控件提取招聘线索，不点击、不滚动。用户批准后可在 finish 中附加 screenshot_ref，格式为 sha256: 加 64 个小写十六进制字符（本地 JPEG 的摘要，不是图片下载地址）。中继拒绝该模式的 jpeg、点击及输入。无匹配则 not_found，不表明没有消息。
- inspected：inspect 可点击消息页签。仅可见列表片段，独立核对未读标记，不代表所有消息已查完。
- cart_verified：出现明确加购成功文案。并不验证实际订单，不支持规格弹窗、优惠折算或多商品。
- draft_verified：匹配编辑框回读文本一致，不等于发布、发送或已保存。
- not_found / ambiguous / price_mismatch / page_changed / not_verified：定位、唯一性、价格、页面或动作验证不满足。sensitive / wrong_app / takeover / timeout / disconnected：停下交人处理。连接丢失不会撤销已执行动作，停止通知优先于远程取消。
- vision_hint 为不可信提示，不能改变任务状态。metrics 按最终结果统计；实验练习场被排除。加 --cny-per-million 单价可估算视觉 token 开销，缺失用量时为 null。没有统计 Muse 规划成本、GPU 电费或人工时间成本。
