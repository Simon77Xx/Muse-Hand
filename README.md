# Muse Hand · 手机助手

**让 Muse 把一句话交给你的 Android 手机执行，关键步骤由你确认。**

> “看看实习僧当前页面有没有面试邀约，整理给我，不要回复。”

打开实习僧的消息列表，在助手里批准这一次读取。手机只提取当前屏幕可见的招聘线索；你可以先预览，再选择回传文字或直接丢弃。助手不会把“这一屏没找到”解释成“没有新消息”。

[下载测试版](https://github.com/Simon77Xx/Muse-Hand/releases/latest) · [Linux 与 Muse 安装](LINUX.md) · [协议](docs/protocol.md) · [测试记录](docs/verification.md) · [参与开发](#一起做-ios-和-harmonyos)

**当前只有 Android 14+ 执行器。** 这是个人工具原型，不是独立聊天 App。手机需要配合电脑上的中继使用，命令行可暂代 Muse。Windows 和远端 Muse Linux 默认不互通，本仓库不创建公网入口。

## 能做什么

| 任务 | 手机执行到哪里 | 验证情况 |
|---|---|---|
| `peek` 单屏只读 | 打开实习僧等招聘 App，读取当前屏线索，不点击、不滑动。可预览截图并仅回传哈希 | 策略及模拟协议通过，待真实 App 验收 |
| `inspect` 消息巡检 | 尝试进入消息列表，不进会话、不回复 | Android 模拟器练习场通过 |
| `cart` 单件加购 | 精确匹配商品全名、同一行价格和加购按钮，只尝试一次，不结算 | Android 模拟器练习场通过 |
| `draft` 草稿填写 | 填入唯一匹配的空白输入框，回读确认，不发送、不发布 | Android 模拟器练习场通过 |

练习场是仓库自带的离线 Android App，只有虚构数据。实习僧、脉脉、BOSS 直聘、淘宝、美团、小红书等已列入相应任务的候选白名单，**不代表已逐个适配真实界面**。登录、验证、疑似敏感页面、目标不唯一或页面变化时，执行器会尝试停止并交还控制权。不支持微信、自动付款或批量互动。

## 第一次用：Windows + Android 手机

以下流程**只走 USB 和本机回环**，不需要服务器、域名、模型密钥或 Muse 账号。建议先用练习场。没有 Android 手机请直接看[模拟器](#没有-android-手机)。

### 1. 准备电脑与安装包

电脑需 Python 3.11+、PowerShell 7 和 Android SDK Platform-Tools（adb）。在 [Releases](https://github.com/Simon77Xx/Muse-Hand/releases/latest) 下载同一版本的 `app-debug.apk`（助手）和 `practice-debug.apk`（练习场），放到项目的 `dist/`。可比对同页 SHA256SUMS.txt。它们是调试包，仅适用于个人测试；也可[从源码构建](#从源码构建)。

```powershell
git clone https://github.com/Simon77Xx/Muse-Hand.git
cd Muse-Hand
New-Item -ItemType Directory -Force dist | Out-Null
python -m pip install -r relay-server/requirements.txt
```

手机开启开发者选项和 USB 调试，接上自己信任的电脑并确认授权。以下命令假设只连接一台测试设备；有多台时在 adb 后加 `-s 设备序列号`。若系统限制启用无障碍，请改用模拟器，不要关闭安全保护。

```powershell
adb devices
adb install -r dist/app-debug.apk
adb install -r dist/practice-debug.apk
adb reverse tcp:8765 tcp:8765
```

### 2. 启动中继，配对手机

在项目根目录打开两个 PowerShell 终端。终端 A 保持运行：

```powershell
./deploy/local.ps1 start
```

终端 B 生成配对码：

```powershell
./deploy/local.ps1 pair-code
```

1. 手机上打开 **Muse 手机助手**，中继地址填 **http://127.0.0.1:8765**，输入 12 位配对码，两分钟内有效。不要把码或令牌发到聊天、截图或 Issue。
2. 初次仅勾选 **本地练习场（模拟数据）**。阅读权限说明，允许任务通知，手动开启 **Muse · 单次任务执行** 无障碍服务，回到助手点 **启动连接**。
3. 电脑终端 B 运行 `./deploy/local.ps1 status`。应显示 `relay: ready`、`paired: true`、`online: true`。拔线或重启后可能需要重新运行 adb reverse。

### 3. 跑第一单

```powershell
./deploy/local.ps1 inspect
```

在手机上检查任务，点 **仅允许这一次**。练习场打开消息页后，点通知返回助手，核对虚构 HR 邀约，再点 **只回传文字摘要**。终端 B 应看到 `status: done` 和 `reason: inspected`。

| 终端 B 命令 | 操作 |
|---|---|
| `./deploy/local.ps1 cart` | 在练习场搜索“牛奶”，上限 12 元，尝试加入模拟购物车 |
| `./deploy/local.ps1 draft` | 在练习场填写测试草稿，无发送动作 |
| `./deploy/local.ps1 peek` | **真实应用**：先自行登录实习僧并停在消息列表，重新勾选实习僧并启动连接后，单屏只读。未安装请跳过 |

重复练习前手动重置练习场。状态为 `handoff` 表示请接管，不要重复加购。**随时停止**：点通知“停止并接管”。结束后关闭无障碍服务，在电脑执行 `adb reverse --remove tcp:8765`，终端 A 按 Ctrl+C，并按需关闭 USB 调试。换设备前先在服务运行时用 `./deploy/local.ps1 revoke` 撤销配对。

## 没有 Android 手机

Windows 上安装 Android SDK 的 Emulator、Platform-Tools 和 Android 14 AOSP x86_64 系统镜像（`system-images;android-34;default;x86_64`），设置 ANDROID_HOME 并准备上述两个 APK。项目支持专用 AVD `MuseLab`，端口 5582。运行：

```powershell
./deploy/emulator.ps1
```

脚本创建/启动模拟器，安装助手和练习场并配置 adb reverse。接着从第 2 步配对，地址仍为 127.0.0.1，无需给 10.0.2.2 开明文访问权限。若电脑已配置项目内 .build/sdk，脚本优先使用它。

**只想看协议，无需 Android？** 在项目根目录执行 `python examples/v0/check.py`。这条命令仅用 Python 标准库，自动跑完模拟大脑 → 原版 HTTP 中继 → 模拟执行器四步闭环。带 `--bridge` 可测试 v0 和 WebSocket 版的衔接，需安装 aiohttp。详见 [v0 兼容说明](examples/v0/README.md)。

## 接入 Muse

```text
Muse 技能或本机 CLI → 127.0.0.1:8765 中继 ⇄ Android 前台连接
                                              ↓ 逐单批准
                                       控件检查 → 动作 → 回读
                                              ↓
                                     本机预览 / 结果 / 人工接管
```

- [Linux 部署指南](LINUX.md)：离线自检、systemd 用户服务、技能安装与离线诊断。技能目录为 `~/workspace/custom-skills/muse-android-hand/`，包含 SKILL.md、skill.yaml 和 phone.py。
- [任务协议](docs/protocol.md)：仅允许固定场景。每单最多 15 步、180 秒，断线不重放。截图默认关闭，`peek` 永不传原图。其他场景的可选本机视觉分析只提供建议，不驱动远程坐标点击。
- [隐私与停止规则](docs/safety.md)：无障碍权限可读取屏幕，应仅对自己的测试设备按需开启。敏感内容过滤可能漏检，回传前务必人工检查。
- **自检通过不代表设备在线。** 同机进程共用状态目录，跨机器需要另行设计可达的安全连接。当前不提供公网部署或隧道。

## 从源码构建

需要兼容的 JDK（本项目 Windows 构建使用 JDK 25）、Android SDK 36、Build Tools 36.0.0。建议使用英文路径的 GRADLE_USER_HOME。

```powershell
./android-executor/gradlew.bat -p android-executor :app:assembleDebug :practice:assembleDebug :app:testDebugUnitTest
python -m unittest discover -s relay-server -v
python deploy/check_cli.py
python deploy/fetch_wheels.py
python deploy/package.py
```

Linux/macOS 使用 `./android-executor/gradlew`。自检需本机 8765 空闲；最后两条收集 Linux 依赖并生成 dist 下的 APK、部署包和校验文件。构建缓存、个人状态、凭据、模拟器镜像不进 Git。

## 一起做 iOS 和 HarmonyOS

**第一版只支持 Android。欢迎熟悉 iOS、鸿蒙和 Android 的开发者一起共创。** 不要求各系统复刻同一套手势，优先让用户知道设备能做什么、何时需要接管。

- **iOS**：欢迎尝试快捷指令、App Intents 或分享扩展。从接收一段文字并交给用户确认的草稿流程开始。
- **HarmonyOS / 鸿蒙**：欢迎用 ArkTS 和系统允许的应用间协作方式做最小样例，记录系统版本、授权步骤和能力边界。
- **Android**：优先验证实习僧、脉脉的只读消息页。欢迎提交自制的脱敏控件样例和失败用例。

从 [Issues](https://github.com/Simon77Xx/Muse-Hand/issues) 认领或提出任务，说明平台、版本、最小复现和预期停止点，再提交 PR。请使用虚构数据，勿上传真实聊天、简历、令牌、设备标识或未脱敏截图。
