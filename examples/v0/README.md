# Muse HTTP v0 兼容示例

基于收到的 phone-agent-relay.zip，保留零依赖三进程演示。默认目标改为实习僧；模拟操作不接触真实 App。示例只允许回环地址，校验步骤顺序、动作、任务状态和哈希格式。它只适合虚构数据；实际设备的配对、授权和敏感信息过滤由 v1 负责。

## 一条命令复现

在仓库根目录运行 `python examples/v0/check.py`。脚本在 8766 起临时服务，检查 4 条 steps 及确认项，随后关闭。也可以在 examples/v0 里依次开三个终端，各执行一行（此时 8765 不可另开 v1）：

```sh
python relay.py
python mock_executor.py
python brain_client.py
```

## 替换模拟执行器

`python examples/v0/check.py --bridge` 用模拟手机测试两套协议的衔接，需要 v1 的 aiohttp 依赖，8765、8766 都要空闲。用真实 Android 执行器时按以下顺序：

1. 先按主 README 配对并启动 WebSocket v1（8765）。在助手中仅允许目标招聘应用，手动停留在消息列表。不要运行 mock_executor.py。
2. 以下三条命令在 examples/v0 内分三个终端按顺序执行。把相同的、独立随机的 RELAY_TOKEN 设到三个终端的环境中，不要使用 v1 的任何令牌。Windows 本地脚本启动的 v1 使用项目根目录下的 .build/windows-state，因此桥进程也需指定该目录。

```powershell
# 终端 1
python relay.py --port 8766
# 终端 2
python brain_client.py --base http://127.0.0.1:8766
# 终端 3
$env:MUSE_HAND_STATE = (Resolve-Path ../../.build/windows-state).Path
python android_bridge.py
```

3. 桥只领取一单，校验平台、默认只读意图和确认项，再将其映射为固定的 v1 peek，不接受任意操作指令。手机用户需批准读取，检查并批准回传。桥仅回传执行状态、实际动作及可选的 SHA-256，不把招聘文本或原图传给 v0。v1 摘要用 CLI 的 get 和桥输出的 v1 ID 查询。
4. 此模式只可能有 open_app、wait，不保证四步。若需中止请使用手机上的停止入口。桥退出不表示手机已停止。协议说明见 [v1](../../docs/protocol.md)。
