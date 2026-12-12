# 在 Muse Linux 安装和验证

把 [Release](https://github.com/Simon77Xx/Muse-Hand/releases/latest) 中的 muse-hand-linux.zip 上传至 Muse 工作区。下面的指令由 **Muse 所在 Linux 的同一普通用户** 执行。无须 SSH、手机、公网入站或隧道。压缩包不含令牌。不要把运行后的状态目录分享出去。

## 1. 先自检，再安装

```sh
python3 -V
# 在 ZIP 所在目录运行；若 ~/muse-hand 已存在请先检查旧版，不要覆盖
test ! -e "$HOME/muse-hand" && python3 -m zipfile -e muse-hand-linux.zip "$HOME"
cd "$HOME/muse-hand"
sh deploy/selfcheck.sh
```

要求 Python 3.11+ 和 venv 模块，8765 空闲。包内附 Linux x86_64 的 CPython 3.12、3.14 wheels 和 pip 引导文件。其他版本可能需要联网。要强制离线，改用 `PIP_NO_INDEX=1 sh deploy/selfcheck.sh`。从 Git 克隆的源码不含 wheels，需系统的 venv / ensurepip 和包下载能力。

期望输出 9 项测试 OK 以及 PASS。自检的中继使用临时状态，结束时进程退出，**不会保留配对或启动常驻服务**。如果端口已占用，不要关闭不明进程。状态检查不创建文件。

## 2. 让中继持续运行

有 systemd 用户会话时，使用项目提供的用户服务。下列服务模板要求项目位于 ~/muse-hand，先完成上面的自检。

```sh
mkdir -p "$HOME/.config/systemd/user"
cp -n deploy/muse-hand.service "$HOME/.config/systemd/user/"
systemctl --user daemon-reload
systemctl --user enable --now muse-hand.service
systemctl --user status muse-hand.service
```

宿主没有 systemd 时，在它的长运行进程管理器中设置工作目录为 ~/muse-hand，前台命令为 `sh deploy/start.sh`。仅需临时验证也可以直接运行这条命令并保持终端打开。两种方式选其一。服务停止命令：`systemctl --user disable --now muse-hand.service` 或前台 Ctrl+C。

## 3. 安装技能

```sh
cd "$HOME/muse-hand"
sh deploy/install-skill.sh
python3 "$HOME/workspace/custom-skills/muse-android-hand/phone.py" status
```

脚本复制 SKILL.md、skill.yaml 和 phone.py 到 ~/workspace/custom-skills/muse-android-hand，不覆盖现有同名目录。让 Muse 刷新技能列表并检查发现结果。宿主须能启动进程和提供 stdin；文件安装成功不代表宿主已识别技能，也不代表可写台账。

| status 返回 | 怎么处理 |
|---|---|
| relay=offline，missing_state | 中继尚未启动，或 CLI 的状态目录不对。 |
| relay=offline，unreachable | 令牌存在，但本机 8765 未连接到中继。 |
| relay=offline，wrong_token_or_service | 核对端口、运行账户和状态目录，不要复制其他实例的 token。 |
| relay=ready，paired=false | 本机服务正常，仍需设备配对。 |
| relay=ready，online=false | 设备未连接，此时不应下发。 |

默认状态为 ~/.local/state/muse-hand。若使用 MUSE_HAND_STATE，服务及技能的进程环境必须设为同一个绝对路径。systemd 用户服务可通过 ~/.config/muse-hand.env 指定，修改后重启服务。

## 4. 网络与视觉

当前 Linux 和 Windows 是独立实例。没有公网连接点，Linux 中继不能直接访问 Windows 模拟器。不要向公网开放 8765。deploy/Caddyfile 仅为未来具备入站条件时的设备端路由示例，不会建立隧道。管理 API 应仅在本机可达。

可选的本机视觉服务：MUSE_VLM_URL=http://127.0.0.1:8000/v1/chat/completions，MUSE_VLM_MODEL 设置为实际模型名。仅非 peek 的巡检或购物任务可能使用，需用户逐次预览批准。模型不会自动安装；先确认模型不留存图像。参见 [协议](docs/protocol.md) 和 [使用边界](docs/safety.md)。
