# 远程桌面 (Remote Desktop) 使用与技术指南

## 概述

**远程桌面面板 (`RemoteDesktopPanel`)** 提供纯 P2P（点对点）桌面控制与画面共享功能。优先基于完整 ICE/STUN UDP 打洞状态机直连，在 UDP 失败时可自动回退到基于 UPnP/NAT-PMP 端口映射的 TCP 直连通道。信令服务器仅在建立连接前协助交换 Candidate 与 Session 信息，桌面图像与控制指令绝不上报或转发至公网第三方服务器。

---

## 核心架构与原理

```
                           ┌──────────────────────────┐
                           │   信令服务器 (Signal Server)│
                           │   WebSocket / TCP 信令   │
                           └─────────────┬────────────┘
                                         │ 信令交换 (Room / Candidates)
                  ┌──────────────────────┴──────────────────────┐
                  ▼                                             ▼
       ┌────────────────────┐                        ┌────────────────────┐
       │   控制端 (Client)   │ ◄════════════════════► │   被控端 (Host)    │
       └────────────────────┘      P2P UDP / TCP     └────────────────────┘
                                   (ICE 打洞 / 直连)
```

1. **信令交互 (`DesktopSignalClient`)**
   - 控制端与被控端连接到指定的信令服务器（可私有部署）。
   - 通过房间号 (Room ID) 配对，互相交换 Candidate 地址列表（Host、Reflexive）。
   - Python 服务允许 WebSocket 与裸 TCP 客户端使用同一个房间。WebSocket 底层同样使用 TCP。更换信令载体不会改变两端的 ICE 打洞过程。 [WebSocket 协议](https://www.rfc-editor.org/rfc/rfc6455.html#section-1.7) · [ICE 规范](https://www.rfc-editor.org/rfc/rfc8445.html#section-2)
2. **ICE UDP 直连 (`Ice4jDirectConnector`)**
   - 集成 `ice4j` 库，建立 Full ICE 状态机。
   - 自动向多组 STUN 服务器发包获取公网反射 IP/端口 (`StunClient`)。
   - 自动完成 Triggered Check、Peer-reflexive candidate 处理与 Role Conflict 提名。
3. **TCP 直连回退 (`TcpDirectConnector`)**
   - 如果 UDP 打洞受限于严苛的对称型 NAT（Symmetric NAT），自动尝试 TCP 模式。
   - 被控端通过 `UpnpPortMapper` (UPnP IGD) 与 `NatPmpPortMapper` 申请公网 Gateway 端口映射，建立 TCP 监听。
4. **图像采集与传输**
   - 被控端使用 `java.awt.Robot` 捕获当前屏幕图像，按帧差分/压缩后经数据通道 (`UdpChannelImpl` / `SocketChannelImpl`) 发送。
   - 控制端监听鼠标与键盘事件（点击、拖拽、滚轮、按键），编码为二进制操作指令投递给被控端执行。

---

## 使用说明

### 1. 被控端 (Host) 开启共享
1. 打开 **监控 > 远程桌面** 面板。
2. 切换到 **“被控端”** 页签。
3. 填写信令服务器地址与房间号。默认地址为 `ws://127.0.0.1:21701`，控制端需要填写同一个地址与房间号。
4. 点击 **“开启被控服务”**，将界面上的被控端 ID 提供给控制端操作人员。

### 2. 控制端 (Client) 发起连接
1. 切换到 **“控制端”** 页签。
2. 输入被控端提供的 ID。
3. 点击 **“连接远程桌面”**。
4. 双方核对会话显示的 6 位校验码，由被控端确认本次连接并选择授予的权限。

---

## 运维与自建信令服务器

### Python 版部署

将 `tools/desktop_signal_server.py` 和 `tools/requirements-desktop-signal.txt` 复制到服务器同一目录，例如 `/opt/toolbox-signal`。安装 Python 3.11 或更新版本，在该目录执行下面的命令。

```bash
python3 -m venv .venv
.venv/bin/python -m pip install -r requirements-desktop-signal.txt
.venv/bin/python desktop_signal_server.py --host 192.168.1.20
```

将 `192.168.1.20` 换成服务器的局域网 IP。Windows PowerShell 使用 `py -3 -m venv .venv` 创建环境，后两条命令用 `.venv\Scripts\python.exe` 执行。省略 `--host` 时服务监听 `127.0.0.1`。按 Ctrl+C 停止。

| 模式 | 客户端填写的信令地址 | 服务端端口参数 |
|---|---|---|
| WebSocket | `ws://192.168.1.20:21701` | `--ws-port` |
| 裸 TCP | `tcp://192.168.1.20:21702` | `--tcp-port` |
| WebSocket + TLS | `wss://signal.example.com:8443` | `--ws-port` |
| TCP + TLS | `tls://signal.example.com:8444` | `--tcp-port` |

新版桌面客户端按地址前缀选择信令协议。两个端口共享房间和成员列表，因此同一次协助可以一端用 WebSocket、另一端用 TCP。两端指向同一 Python 服务实例，并填写相同房间号。保留原有客户端时继续使用 `ws://` 或 `wss://` 地址。

启动后可通过 `curl http://192.168.1.20:21701/healthz` 检查 HTTP 入口，返回 `ok` 表示服务已启动。防火墙按实际使用开放相应的 TCP 监听端口。若给服务进程设置 `TOOLBOX_SIGNAL_ROOM`，两个监听端口均只接受指定房间。

### 公网使用 TLS

服务端已有与域名匹配的受信任 TLS 证书时，可直接给 Python 服务传入证书链和私钥。这将两个监听端口分别切换为加密的 WebSocket 和加密的 TCP。客户端使用表格中的 `wss://` 或 `tls://` 地址。服务账号需要能读取证书链和私钥文件。 [websockets 加密连接文档](https://websockets.readthedocs.io/en/stable/howto/encryption.html)

```bash
.venv/bin/python desktop_signal_server.py --host 0.0.0.0 --ws-port 8443 --tcp-port 8444 \
  --tls-cert /path/to/fullchain.pem --tls-key /path/to/privkey.pem
```

也可以让已有的反向代理在 443 端口提供 WSS，并将 WebSocket 升级请求转发到 Python 的本机 `21701` 端口。裸 TCP 使用独立的端口或 TCP 转发入口。 [websockets 反向代理部署文档](https://websockets.readthedocs.io/en/stable/deploy/nginx.html)

### Linux 开机启动

在使用 systemd 的主机上，将以下内容保存为 `/etc/systemd/system/toolbox-signal.service`。将 `User` 替换为已存在的服务账号，并按部署情况调整 `ExecStart` 的地址和 TLS 参数。

```ini
[Unit]
Description=Java Toolbox desktop signaling
After=network.target

[Service]
User=toolbox-signal
WorkingDirectory=/opt/toolbox-signal
ExecStart=/opt/toolbox-signal/.venv/bin/python /opt/toolbox-signal/desktop_signal_server.py --host 192.168.1.20
Restart=on-failure
RestartSec=2

[Install]
WantedBy=multi-user.target
```

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now toolbox-signal
sudo journalctl -u toolbox-signal -f
```

### Java 版启动

在桌面工具箱可从「远程桌面 → 中转信令服务器」启动。服务器机器上也可以使用 JDK 17+ 独立运行已打包的工具箱 JAR。以下命令默认监听本机的 21701 端口，按 Ctrl+C 停止。

```bash
java -cp target/java-toolbox.jar com.aqishi.toolbox.feature.monitor.infra.DesktopSignalServer
```

参数依次为端口和监听地址。跨机器使用时，将监听地址改成服务器的局域网 IP。以下示例中控制端和被控端都填写 `ws://192.168.1.20:21701`。

```bash
java -cp target/java-toolbox.jar com.aqishi.toolbox.feature.monitor.infra.DesktopSignalServer 21701 192.168.1.20
```

### 信令消息与分帧

入房和 ICE 协商是常见流程。工具箱定义了自己的 `join`、`joined`、`peers`、`offer`、`answer`、`ice` 和 `msg` JSON 消息，供两种传输共用。WebSocket 每条文本消息承载一个 JSON 对象。TCP 每帧使用 4 字节大端无符号长度，后接等长的 UTF-8 JSON。长度字段只统计 JSON 字节，单条上限为 128 KiB。TCP 心跳使用 `ping` 和 `pong` 消息。

---

## 常见问题与排查

| 现象 | 可能原因 | 解决办法 |
|------|----------|----------|
| 信令连接失败 | 地址前缀、端口或 TLS 证书与部署配置不匹配 | 核对地址前缀和监听端口。使用 TLS 时检查客户端地址与证书域名，以及证书链信任情况 |
| 打洞持续超时 | 两端处于双重 Symmetric NAT 环境 | 勾选或开启 UPnP/NAT-PMP 路由器支持，或切换到相同局域网组网 |
| 画面卡顿或延迟大 | 屏幕分辨率过高或网速受限 | 在被控端设置中降低帧率（如 15 fps）或开启画面压缩比例 |
