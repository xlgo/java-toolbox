# Java 工具箱

> 桌面端多功能工具箱，基于 Java Swing + FlatLaf 外观包，运行要求 JDK 17+。Windows 双击 `run.bat`，macOS / Linux 执行 `./run.sh`，或直接 `java -jar target/java-toolbox.jar` 启动。

架构重写说明见 [全量架构重写设计](docs/superpowers/specs/2026-08-16-full-architecture-rewrite-design.md)，新增能力规划见 [功能路线图](docs/feature-roadmap.md)。

<p align="center">
  <img src="screenshots/overview.png" alt="Java 工具箱概览" width="750"/>
</p>

## 功能一览

| 分组 | 工具 | 说明 |
|------|------|------|
| 加密 | 摘要与编解码 | MD5 / SHA-1 / SHA-256 / SM3 摘要与 Base64 编解码 |
| 加密 | 对称加密 | AES / DES / 3DES / SM4（推荐 AES-GCM；支持 CBC，ECB 仅用于历史兼容，含 PKCS5 填充与文本密钥生成） |
| 加密 | 非对称加密 | RSA / SM2（支持密钥对生成、公钥加密/私钥解密、私钥签名/公钥验签） |
| 加密 | 文件批量摘要与签名 | 最多 4 文件受限并发的流式摘要、校验清单核对，以及文件数字签名与验签 |
| 加密 | CSR / PKCS#12 / 证书链检查 | 解析 CSR 并自验签、检查 PKCS#12 密钥库、诊断多级 X.509 证书链；支持国密 SM2 / SM3withSM2 证书，能识别上游 OpenSSL 默认的空 SM2 用户 ID 签名并提示不符合国标 |
| 加密 | Webhook 签名验证 | 内置 GitHub / GitLab / Stripe / Slack / 钉钉 / 飞书 / 企业微信 / 微信支付 v3 预设，摊开「待签串 + 算法 + 编码」逐字比对，恒定时间校验并提示重放窗口 |
| 加密 | JWK / JWKS 工具 | 解析 JWK / JWKS（RSA / EC / Ed25519 / oct），计算 RFC 7638 指纹并提示私钥泄露；JWK 与 PEM 互转；支持 OIDC Discovery 在线拉取 JWKS；用公钥验证 RS / PS / ES / EdDSA / HS 签名的 JWT，校验 exp / nbf / iat / iss / aud，拒绝 `none`、`crit` 与算法混淆 |
| 转换 | 进制与编码 | 二/八/十/十六进制互转（二进制 4 位自动分组美化），UTF-8/GBK/URL 编码 |
| 转换 | 时间戳转换 | 秒/毫秒、自定义格式、时区；严格校验日期、支持纯日期零点与负时间戳，提示夏令时不存在或歧义时间 |
| 转换 | Base64 图片转换 | 图片文件与 Base64 字符串互转，支持比例自适应预览与本地保存 |
| 转换 | URL 编解码与参数解析 | 支持 URL 编解码，结构化拆解 Scheme/Host/Port/Path 及 Query 参数 Key-Value 表格解析与重组 |
| 转换 | 格式转换 | JSON / XML / YAML / TOML / INI / CSV / Properties 之间双向转换，支持嵌套结构与语法诊断 |
| 转换 | JSONPath 查询 | 基于 JSONPath 的字段提取、切片/过滤查询、路径列表模式与错误定位 |
| 转换 | XPath / XSLT | XPath 表达式求值（节点集/字符串/数值/布尔与命名空间自动映射）与 XSLT 样式表转换，解析关闭外部实体 |
| 转换 | 转义与命名风格 | Java / JSON / JavaScript / Unicode / HTML / XML / CSV / SQL / 正则 / Properties 十种格式的转义与反转义，出错时定位到具体字符，可选宽松模式；camelCase / snake_case / kebab-case 等 14 种命名风格互转，正确处理缩写与数字 |
| 转换 | 文件编码转换 | 自动识别 UTF-8 / GBK / GB18030 / UTF-16 / Big5 / Shift_JIS 等编码并给出置信度；按目录批量转换（先扫描预览、低置信度需人工确认、可备份、原子写入），统一 BOM 与换行符；另有乱码修复，还原 `ä¸­æ–‡` 这类二次解码乱码，并识别无法恢复的「锟斤拷」 |
| 转换 | PDF 页面整理与合并 | 批量导入、行内拖拽调序、拖入到指定位置；双击文件进入页面缩略图视图删除任意页、恢复、按奇偶删或用页码范围（如 `1-3, 5`）精确指定；支持带打开口令的源文件（输出恒不加密）、按源文件重建书签、失败不破坏已有输出文件 |
| 转换 | Protobuf 原始解码 | 离线解析 Protobuf 二进制（支持 Hex 与 Base64 格式），无需 .proto 定义文件；自动识别字段编号、WireType（Varint/ZigZag、Fixed32/64）、启发式递归识别嵌套 Message、UTF-8 字符串与原始字节流 |
| 算法 | 排序可视化 | 冒泡/选择/插入/快排/归并，逐帧动画 + 统计 |
| 算法 | 查找算法 | 二分查找（区间收缩过程）+ 线性查找 |
| 算法 | 汉诺塔 | 汉诺塔交互演示，支持手动拖盘与自动动画播放 |
| 算法 | 见缝插针 | AA 见缝插针游戏，支持多难度选择、关卡平滑正弦变速与自动通关解锁 |
| 计算 | 科学计算器 | 表达式求值（Nashorn 优先，回退自实现双栈求值器） |
| 计算 | 统计计算 | 均值/中位数/方差/标准差/极差 |
| 计算 | Linux 权限计算器 | 提供图形化 r/w/x 与 Special 位矩阵勾选，实时双向计算八进制/符号表示与 chmod 命令 |
| 格式化 | JSON 格式化 | JSON 美化 / 压缩 / 树形折叠预览，支持彩虹括号语法高亮 |
| 格式化 | XML 格式化 | XML 美化 / 压缩 / 树形折叠预览，支持标签属性语法着色与语法错误校验 |
| 格式化 | SQL 格式化 | 对常见 SQL 关键字大写美化、换行与缩进优化 |
| 开发工具 | 正则测试 | 后台实时匹配高亮、分组捕获、匹配计数；输入防抖、500 ms 匹配预算及最多 2000 条结果 |
| 开发工具 | JWT 编解码 | 支持 Header/Payload 实时解析与过期状态提示，支持 HS256 签名生成与 Token 构造 |
| 开发工具 | Cron 表达式解析 | 数字 Unix 语义的 5 字段或增加秒的 6 字段表达式，计算未来 15 次执行时间；周日为 0/7，不按 Quartz 解释，不支持 L/W/# 或年份字段 |
| 开发工具 | Cron 冲突检测 | 批量导入定时任务清单与 Cron 表达式，预测未来时间窗（24h/7d/30d）内各任务全部触发时刻，自动识别同时并发触发的时间碰撞点、频次统计与时间线明细 |
| 开发工具 | 文本对比 | 使用线性内存算法后台计算行差异，以彩色高亮显示新增与删除；支持取消，每份文本最多 2,097,152 字符、20,000 行 |
| 开发工具 | Docker 转换 | 将 `docker run` 运行命令解析并一键转换为 `docker-compose` YAML 声明配置 |
| 云原生与运维 | Docker 管理 | 本机、SSH 远程命令或公共 SSH TCP 隧道：支持目标主机/端口设置、容器/镜像/网络/数据卷浏览、详情、容器启停、日志与用量、镜像拉取、资源创建删除、超时与取消，见 [使用指南](docs/docker_manager_guide.md) 和 [公共 SSH 组件](docs/ssh_shared_component_guide.md) |
| 开发工具 | 子网计算器 | 输入 IP/CIDR（如 `192.168.1.1/24`）计算网络地址、广播地址、掩码并展示二进制 |
| 开发工具 | HTTP 接口测试 | GET / POST / PUT / PATCH / DELETE / HEAD / OPTIONS、RAW / URL 编码表单 / multipart 多文件上传、取消和字节进度；请求集合、收藏、最近 50 条历史及多环境变量（`{{baseUrl}}`），完整模板与变量加密存入保险库，发送预览隐藏敏感变量 |
| 开发工具 | DNS / TLS / HTTP 诊断 | 指定 DNS 服务器查 A/AAAA/CNAME/MX/TXT/NS/SOA/SRV/CAA 与反向 PTR、TLS 握手与证书链体检（协议/套件/SAN/指纹/剩余有效期，校验失败仍可取链查看）、HTTP 分段耗时（解析 / 连接 / 握手 / 首字节 / 传输）与重定向链 |
| 开发工具 | HTTP 压测 | 类似 ab / wrk 的压测：并发数、总请求数或持续时间、目标 QPS（按计划发送时间计延迟，避免协同遗漏）、预热、超时与响应断言；实时显示 QPS 与 P50 / P99 曲线，结束后给出分位数、状态码与错误分类；支持导入 cURL，压测公网地址前需要确认 |
| 开发工具 | OpenAPI 工作台 | 导入 OpenAPI 3 / Swagger 2.0 规范，浏览端点、编辑参数、在线调试（含 PATCH、取消请求）与导出 cURL；生成嵌套 JSON 示例、解析本地引用并限制循环引用；响应读取最多 15 秒、8 MiB，按响应字符集解码，重定向直接展示 |
| 转换 | JSON / YAML 结构化对比 | 忽略对象键顺序、指定精确忽略路径、对象数组按 ID 对齐；按字段路径展示新增/删除/修改，区分缺失与 null |
| 生成 | JSON 转 Java DTO | 从对象或对象数组生成嵌套 JavaBean / Lombok / Record；合并数组样本推断类型，支持重命名和 Jackson 注解，生成代码可复制保存 |
| 数据 | 表格转 SQL | 导入 UTF-8 CSV / XLS / XLSX 或粘贴 CSV，选择工作表、映射列名和类型、区分 NULL/空串；保留文本前导零，生成多方言 INSERT 文件 |
| 数据 | MyBatis SQL 日志还原 | 解析同一组 Preparing/Parameters，按类型转义替换占位符；保留引用/注释中的问号，数量不符或不支持的参数报错，只生成诊断 SQL |
| 运维 | Maven 依赖来源分析 | 离线导入 dependency:tree 的文本/JSON 输出，查看引入路径、scope、被省略版本和多版本提示，可复制排除片段 |
| 网络 | SSE 流式调试 | GET/POST 流式事件接收，自定义请求头和 POST Body；显示事件类型、ID、时间和数据，GET 可用 Last-Event-ID 重连，支持停止和清空 |
| 网络 | GraphQL 客户端 | 原生 GraphQL 查询语句与 JSON 变量分离编辑，支持自定义 Headers 与 GET/POST 请求；提供一键 Schema 内省（Introspection），自动解析 Query/Mutation 操作清单与类型定义；支持响应格式化与耗时统计 |
| 网络 | gRPC 客户端 | 离线解析 .proto 文件（支持导入或在线编辑），自动识别 Package、Service、RPC 方法定义及入参/出参 Message；一键生成请求 JSON 样例，支持一元调用 (Unary) 与服务端流式 (Server Streaming)、自定义 Metadata 请求头注入、实时流帧展示与响应 Trailers 耗时诊断 |
| 网络 | 端口扫描与网络诊断 | IPv4/IPv6 范围和 CIDR、多目标与末尾通配符；组合预设与自定义端口、目标文件导入、命名方案、超时/并发/速率和预算、主机汇总、分页、CSV/JSON 导出及所选端点 DNS/TLS/HTTP 诊断，详见 [扫描指南](docs/port_scanner_guide.md) |
| 开发工具 | 回调 Mock | 启动临时 HTTP 服务器接收回调请求，自定义响应状态码与内容，实时回显请求详情 |
| 开发工具 | 颜色转换 | HEX / RGB / HSL 互转，集成 **JColorChooser 调色板** 与 **一键复制** |
| 开发工具 | 证书管理 | X.509 证书管理：支持根证书创建、子证书签发、证书解析（RSA / EC / **国密 SM2**，SM2 使用 SM3withSM2 签名与 GM/T 0009 默认用户 ID，可一次签发 TLCP 所需的 SM2 签名 + 加密双证书），以及 **ACME v2 免费证书自动申请**（支持 Let's Encrypt / ZeroSSL，集成 Cloudflare API 自动挂载/清理 TXT 记录、DNS-01/HTTP-01 验证、倒计时保护及一键打包 Zip 导出） |
| 开发工具 | K8s 部署生成 | Kubernetes 资源 YAML 生成器，支持 Deployment / Service / Ingress（含 TLS）/ ConfigMap 实时预览与导出 |
| 开发工具 | K8s 清单差异对比 | 针对多文档 YAML 与 JSON 清单，按 kind/namespace/name 对齐资源与容器/环境变量对象；智能过滤 status、managedFields 等运行时元数据噪声，精准展示资源级增删与字段级变更 |
| 开发工具 | Redis 管理 | Redis 连接管理与键浏览器（列表/树形双视图），使用 SCAN 分批加载并去重，默认每次最多加载 1000 条，可配置为 1–10,000 条并记住设置；点击加载更多继续追加，支持值编辑与命令控制台操作 |
| 开发工具 | 流程图与时序图设计 | 现代化流程图与时序图设计器，支持流程节点、生命线、激活条。支持多选拖动、节点修改文字、双击编辑、高阶撤销/重做（Ctrl+Z / Ctrl+Y）、中键/空白处拖拽画布滚动与 Ctrl+滚轮丝滑缩放，以及鼠标悬停节点控制点直接拖拽出连线吸附的极速连线交互，支持 PNG 导出 |
| 开发工具 | BPMN 流程图设计器 | 专业 BPMN 2.0 流程图绘制，支持事件/任务/网关节点、智能吸附连线、框选批量移动与一键自动拓扑排版 |
| 开发工具 | Mermaid 绘图 | Mermaid 语法实时预览与高清 PNG 渲染，支持拖拽平移、丰富图表模板与本地导出 |
| 开发工具 | 字符串工具 | 字符串实时长度与编码字节统计、字符/子串/正则替换与删除、一键大小写与命名驼峰转换 |
| 生成 | UUID 生成 | 批量生成、去横线、大写、一键复制 |
| 生成 | 密码生成器 | 基于 SecureRandom 的离线强密码生成与实时强度评估 |
| 生成 | 二维码工具 | 支持文本/URL 生成二维码（自定义颜色/尺寸/导出）、图片识别解码 |
| 生成 | 账号密码管理 | 与 TOTP 共用安全保险库和主密码，支持检索、增删改、隐藏与安全复制；数据库（含 JDBC URL 中内嵌的密码）、Redis、Kafka、K8s、SSH 的连接密码及二维码工具的 AI 接口 Token 同样存入保险库，不再明文写入本地配置，旧版明文密码在首次解锁后自动迁移 |
| 生成 | 动态验证码 (TOTP) | 与密码管理共用锁定会话，支持密钥/链接导入、自适应账号展示与安全复制 |
| 生成 | 随机测试数据生成 | 批量生成模拟测试数据，包含百家姓姓名、手机号、电子邮箱、地址、身份证号与银行卡号 |
| 生成 | DDL 转 Java 实体 | 解析 MySQL / PostgreSQL / Oracle / SQL Server 建表语句（含 COMMENT、COMMENT ON、复合主键），生成 Lombok / 普通 JavaBean / Record 实体，可选 JPA（jakarta / javax）或 MyBatis-Plus 注解与 MyBatis resultMap，支持批量保存为文件 |
| 生成 | 分布式 ID 工具 | 粘贴任意 ID 自动识别并解析时间戳：雪花 ID（Twitter / MyBatis-Plus / Hutool / 百度 UidGenerator / Sonyflake / Discord 预设及自定义位布局）、UUID v1/v3/v4/v5/v6/v7、ULID、MongoDB ObjectId、KSUID；支持批量生成，可视化雪花位布局与容量 |
| 运维 | SSH 客户端 | 服务器连接管理与分组树展示，支持多会话交互终端与 SFTP 文件传输 |
| 运维 | 数据库管理 | 多数据库管理客户端（支持 MySQL / PostgreSQL / Oracle / SQLite / H2 等），数据库树形浏览、SQL 执行与取消，最多展示 5000 行；驱动支持时应用 30 秒查询超时；当前查询快照可导出 CSV / Excel / JSON / SQL INSERT，保留 NULL、数值、日期和二进制，支持 SQL 方言与 CSV 防公式选项 |
| 运维 | Hosts 环境管理 | 系统 Hosts 文件管理，支持多套 Dev/QA/Staging 环境规则定义、一键开关应用与 DNS 缓存刷新 |
| 运维 | WebSocket 测试 | WebSocket / 长连接测试客户端，支持 ws/wss 握手请求头配置、消息收发与定时心跳包保活 |
| 运维 | ZooKeeper 管理 | ZooKeeper 节点树浏览与数据编辑，支持创建 / 删除节点，可选经由 SSH 本地端口转发连接内网集群 |
| 数据 | etcd 管理 | 支持 v2 REST 与 v3 HTTP/JSON 网关；目录/前缀浏览、分页、UTF-8/Base64 键值编辑、版本检查、TTL、账号认证、HTTPS/mTLS 与 SSH 隧道，详见 [etcd 使用指南](docs/etcd_tools_guide.md) |
| 运维 | Kafka 管理 | 管理 Kafka 集群，浏览主题与消费组，查看 Lag 详情，消息拉取/发布，以及**实时查看主题的订阅消费组与活跃成员分区分配** |
| 运维 | MQTT 客户端 | MQTT v3.1 / v3.1.1 客户端测试，broker 连接、主题订阅 / 发布与实时消息收发 |
| 运维 | TCP/UDP 调试 | 网络调试助手：TCP 客户端（可选 TLS、自动重连，首次连接失败也会重试，可随时取消）、TCP 服务端（客户端列表、单发 / 群发 / 断开、回显）、UDP（回复最后发送方、广播、组播），多会话标签页；文本 / HEX 收发、字符集、转义与换行符、自动附加 SUM8 / XOR8 / CRC-8 / CRC-16（Modbus、CCITT）/ CRC-32 校验，定时循环发送、常用消息列表、发送历史与发送文件；接收按分隔符 / 定长 / 空闲超时 / 长度字段分帧（1/2/4 字节、大小端、头部配置和帧长上限），可保存日志 |
| 运维 | K8s 集群管理 | 多集群管理，Kubeconfig 导入与 Namespace 切换，资源浏览、日志追踪、Exec 终端与容器文件传输；支持共享 SSH 隧道、原始 TLS 主机名校验及客户端证书认证；本机 kubectl 的 Pod / Service / Deployment 端口转发也可通过 SSH 访问集群，见 [指南](docs/k8s_manager_guide.md) |
| 运维 | 线程转储分析 | 解析 jstack / jcmd / kill -3 输出（含 JDK 21 JSON 格式与多份转储），按状态统计、死锁检测（监视器与 ReentrantLock）、锁竞争排行、相同栈分组、线程池聚合、热点方法，以及多份转储间的卡死线程对比 |
| 运维 | GC 日志分析 | 解析 JDK 9+ 统一日志与 JDK 8 格式（G1 / Parallel / Serial / CMS / ZGC 含分代 / Shenandoah / safepoint），统计停顿分位数、吞吐率、分配速率与 Full GC 原因，堆与停顿图表可拖拽缩放，识别堆底持续上涨（疑似泄漏）并给出调优建议 |
| 运维 | 端口与进程 | 查看端口占用及对应进程（Windows netstat / tasklist，macOS lsof，Linux ss），按端口、范围或进程过滤，查看命令行，确认后结束进程或进程树；检查端口是否空闲，权限不足时给出提示 |
| 运维 | 日志查看器 | 面向几百 MB 追加型日志：窗口式分页读取（不全文件载入）、实时跟随（tail）、正则过滤与命中高亮；逐行 UTF-8 解码避免中文乱码，文件截断 / 轮转自动重读，关闭即停跟随 |
| 运维 | JAR / Class 分析 | 解析 class 文件（编译版本、预览特性、字段与方法签名），分析 JAR / WAR / Spring Boot fat jar 的 MANIFEST、Maven 坐标、最低 Java 版本与内嵌依赖；在目录中搜索类所在的 jar，检测重复类并区分内容是否一致 |
| 运维 | 类冲突与 Classpath 诊断 | 模拟 ClassLoader 类加载优先顺序，提取 public/protected 方法与字段签名做 ABI 深度比对，精准定位 NoSuchMethodError、NoSuchFieldError 破坏性冲突与已知依赖冲突库 |
| 运维 | 异常堆栈分析 | 离线解析 Java 异常堆栈（支持纯文本与多行日志），自动提取 Caused by / Suppressed 链与根因，定位首个业务调用帧，折叠框架帧，相同堆栈自动去重，内置 50+ 常见异常排查提示 |
| 运维 | JVM 参数分析 | 离线解析单行 shell 命令、环境变量（JAVA_OPTS/CATALINA_OPTS）与多行参数；提取堆与 GC 分布，识别 GC 冲突、堆配置异常、参数覆盖及针对 JDK 8/11/17/21 版本的废弃/已移除项，提供生产优化建议与 60+ 核心参数解释 |
| 监控 | 视频监控 | 视频源与分屏布局管理，支持格子合并拆分和设备树；当前画面为预览占位，未内置 RTSP/视频解码器 |
| 监控 | 远程桌面 | 纯 P2P 远程控制桌面，优先采用 ice4j 完整 ICE 状态机进行 UDP 双向打洞（多 STUN、triggered check、peer-reflexive candidate、角色冲突处理与候选对提名），失败后尝试带 UPnP/NAT-PMP 的 TCP 直连；不配置 TURN，信令服务器不转发桌面数据。所有数据通道经 X25519 密钥交换与 AES-256-GCM 加密；被控端须确认授权并核对两端一致的 6 位校验码，查看、控制、文件传输、终端分项授予，可设访问密码 |
| 其它 | 微信群发与通讯录 | Windows 微信 4.x 通讯录一键只读获取，无需切页或 OCR；文本群发自动定位联系人、读回内容并核对新发送记录，无需持续保持微信前台，定位时短暂显示；支持 Excel、头像下载，图片保留在前台兼容模式 |
| 其它 | 微信导出工具脚本 | `tools/wechat_export.py` 与 `tools/wechat_contacts.py`：以只读方式获取已登录账号的 SQLCipher 通讯录快照，验证数据库页、合并已提交 WAL；密钥不落盘，不读取聊天记录；需 64 位 Python 3.11+，本机验证版本为微信 4.1.13.65 |

## PDF 页面整理与合并

在「转换 → PDF 页面整理与合并」中，**所有删除操作只影响合并结果，不会修改或删除磁盘上的原文件**。

- **顺序**：多选文件按系统返回的顺序导入，程序不自动排序；只有点击「名称升序 / 降序」才会重排。表格行可直接拖拽调序，外部文件拖到哪一行就插到哪一行；文件夹递归导入并自动去重。
- **删页**：双击任意行打开页面缩略图视图，点击缩略图标记删除、再点取消；也可全选标记、反选、按奇偶页标记、恢复全部，或用页码范围文本框精确指定（重复页允许，如 `1, 1, 3`）。每个文件至少保留一页；不需要整个文件请取消勾选或移除。缩略图异步生成，最多预览前 300 页，其余页默认保留并可用页码范围管理。
- **口令**：加密 PDF 显示为「需要打开口令」，选中后点「设置打开口令」即可解锁。口令只保存在内存，不写入配置、清单或日志；**无论源文件是否加密，输出始终是不加密的 PDF**。
- **输出安全**：默认输出名为 `合并.pdf`，已存在时自动递增为 `合并_1.pdf`；先写同目录临时文件再原子替换，取消或失败只清理临时文件，绝不删除目标路径上原有的文件；输出路径与任一输入文件相同会被拒绝。进度和取消都按页计。
- **书签**：按源文件分组重建顶级书签。逐页导入不迁移源文档内部的书签、链接注解与表单域，页面可视内容完整保留。
- **跨平台**：核心能力基于纯 Java 的 PDFBox，在 Windows / macOS / Linux 一致可用。系统「打开结果文件 / 所在文件夹」依赖桌面环境，Linux 无 `xdg-open` 或 headless 会话下会自动降级为复制路径；Linux 纯 Wayland 会话下外部文件拖入可能不可用，请改用「添加 PDF 文件」按钮；缺字体的环境下个别缩略图可能渲染失败并显示占位图，不影响合并。

**不在范围内**：PDF 内容编辑（改文字、查找替换、段落重排）——PDF 的内容流把文字拆成绘制指令与字体子集，PDFBox 官方已移除 `ReplaceText` 示例，通用替换不可靠；以及系统右键菜单 / 文件关联等平台专属集成。

证书签发前会检查 CA 有效期、签发权限和私钥配对；叶子证书的到期时间不会超过 CA 到期时间。更多检查结果与待补能力见 [功能检查记录](docs/reviews/2026-09-29-functional-audit.md)。

## 微信通讯录自动读取

在 Windows 微信 4.x 完成登录后，打开工具箱的 **微信群发与通讯录 → 通讯录管理**，点击 **自动读取通讯录**。程序自动定位本地数据目录并读取个人联系人和企业微信联系人，支持非默认存储位置、同名联系人，以及按昵称、备注、自定义微信号或原始 UserName 搜索。

- 需要 **64 位 Python 3.11+**，并具备 SQLite 内存反序列化支持。程序自动检测 `python`、`py -3`、`python3`；安装包目前不内置 Python。
- AES 解密使用 `cryptography`，缺少时自动通过当前 Python 的 pip 安装，首次安装需要联网。
- 以只读方式获取运行中的微信数据库密钥，用页认证校验匹配数据库，再合并已提交的 WAL 数据。密钥与解密数据库仅保留在内存，不写入配置或日志，不修改微信进程或原始文件；不使用 OCR 或模拟点击。
- 点击 **停止读取** 可取消。只有读取完整完成且数量验证通过后才替换表格；失败和停止会保留原列表。Excel 导出、导入支持昵称、微信号、备注、标签、性别、原始 UserName 和头像链接。

当前仅支持 Windows，已在 **微信 4.1.13.65** 实测。Mac 尚未实现；其他微信版本或进程读取权限限制可能影响兼容性。每次读取都重新识别密钥，换电脑或账号无需复用旧密钥；同时登录多个账号时，当前实现读取第一个验证通过的数据库，尚无账号选择器。

本机已按具体联系人验证并修正 `flag=1` 记录漏读，读取到 **665 个唯一联系人**。本地记录可能包含客户端当前列表未展示的联系人，昵称和备注也可能与手机端不同；总数一致不能证明名单完整，本地记录不能用于确认实时双向好友关系。更多细节见 [读取指南](docs/wechat_tools_guide.md)和 [漏读修正记录](docs/reviews/2026-10-13-wechat-missing-contacts.md)。

密钥定位的结构资料主要参考社区项目 [wechatauto-replica 的 db.py](https://github.com/fanyuantaier/wechatauto-replica/blob/main/wechatauto/db.py)，数据库页认证和 WAL 读取分别依据 [SQLCipher 设计](https://www.zetetic.net/sqlcipher/design/)与 [SQLite 文件格式](https://sqlite.org/fileformat2.html#walformat)。本项目的读取助手位于 `tools/wechat_contacts.py`。

## 微信文本群发与结果核验

群发页默认使用 **文本后台核验**。填写微信号或唯一的昵称/备注与文本，点击“开始群发”；程序自动切换到目标聊天，读取确认输入内容，然后在微信最小化或其他应用处于前台时投递发送事件，并只读核对该会话的新发送记录。定位时微信会短暂显示，不需要一直保持微信前台，不使用 OCR。

- 将微信设置为 **Enter 发送**。需要 Windows、64 位 Python 3.11+；缺少 `uiautomation` 或 `cryptography` 时会自动安装，首次准备需要联网。已在 **微信 4.1.13.65** 实测。
- 发送参数和全局图片集中在 **群发配置** 弹窗，待发列表占主页面大部分空间；支持 **删除选中**、Ctrl/Shift 多选和 Delete 键，发送期间禁用列表删除。
- **已确认发送记录** 表示找到了内容一致、当前账号在本机发出的新记录，且 `status=2`、服务器 ID 大于零；不能据此确认对方收到或已读。
- **待确认 / 未确认** 不会自动重发，切换兼容模式也会跳过这些行。联系人名称重复、搜索结果不唯一或输入框已有草稿时跳过；已有草稿保留。点击停止会等待当前助手退出后才允许开始下一批。
- **兼容发送（文本/图片）** 保留图片、全局附件和 `Ctrl+Enter`，仍依赖微信前台与快捷键，结果显示 **已触发（未核验）**。

发送控件定位使用 Windows UI Automation。微信未暴露控件树时，助手临时开启经过模块指令与唯一地址验证的 Qt 无障碍状态，正常结束和停止时恢复；此过程涉及进程内状态，通讯录读取仍保持只读。发送结果核验会在内存中读取消息数据库快照，不将密钥、聊天数据库或测试消息写入项目文件。当前要求仅有一个待发送账号的主窗口，无法唯一识别账号或客户端结构时会报错。

控件与 Qt 状态的结构资料参考 [wechatauto-replica 的 uia_driver.py](https://github.com/fanyuantaier/wechatauto-replica/blob/main/wechatauto/uia_driver.py)。具体用法、限制与实测记录见 [微信工具指南](docs/wechat_tools_guide.md)和 [群发优化验证记录](docs/reviews/2026-10-13-wechat-bulk-send.md)。

## 主题与体验优化

- **全局命令面板（Quick Open）**：支持按下 `Ctrl+K` 或 `Ctrl+P`（也可按 `Ctrl+Shift+P`、点击顶栏快捷搜索按钮）瞬时唤起全局居中命令面板，具备**汉字拼音首字母模糊匹配**（输入 `sjc` 命中「时间戳转换」、`zfc` 命中「字符串工具」、`jfcz` 命中「见缝插针」）、多关键词 AND 匹配与 ID 检索及关键词高亮提示。支持 `Ctrl+D`（或点击星标）管理**常用收藏（Favorites）**与**最近使用（Recents）**追踪，空输入时智能置顶；搜索框与结果列表均可使用方向键和回车，无结果时提供提示与一键清空。
- **自适应工作台外壳**：首次运行只展开当前工具分类；顶部搜索入口在宽窗口显示文字与快捷键、窄窗口收缩为图标。主题与语言改为单行紧凑控件，卡片采用更轻的描边和标题带，分隔条保留更易拖动的命中区域。
- **通用文本工作台**：窄窗口自动把输入/输出左右双栏改为上下双栏，空结果禁用复制和保存，复制、保存及运行状态提供即时文字反馈。
- **主题系统**：基于 FlatLaf 外观包动态发现并实时切换 IntelliJ 主题（主题数量随 FlatLaf 版本提供，带平滑过渡动画），如 Material、GitHub Dark、Solarized、One Dark 等。
- **排版与渲染**：正文字体由 `Tokens` 统一提供中文回退，代码、密钥和日志使用逻辑等宽字体；避免 FlatLaf 主题带入的物理字体在部分系统缺少中文字形时出现方框或问号。
- **主题高度自适应**：全局优化所有主题下的组件高度表现，按钮、输入框、下拉选择框等高度均自适应且全局最低保持 32 像素，防止元素在某些精简主题下显得局促或被裁剪。
- **流程图与时序图高阶画布交互**：
  - **撤销与重做**：配备完整历史快照栈，支持无限制的 `Ctrl+Z` 撤销与 `Ctrl+Y` 重做，保证编辑流程的安全。
  - **缩放与滚动**：支持 `Ctrl+鼠标滚轮` 的丝滑无缝画布缩放，支持鼠标中键按住或拖动空白处进行无限制的丝滑视口滚动，免除传统滚动条卡顿局限。
  - **极速连线**：无需切换连线工具，鼠标滑过任何图形时其四周将自动高亮 4/8 个连接锚点（Port），用户在小圆圈上直接按住并拖拽便能一气呵成地拖出新连线并实现智能吸附。
  - **几何边缘吸附**：针对椭圆、菱形、平行四边形、六边形等异形图形，引入了外轮廓边界射线投影算法。不管是从中点还是从顶角引出/指向的连线，端点都会自动贴合在其物理图形的真实几何边缘上，彻底杜绝了连线在空中悬空不挨着图形的视觉硬伤。
  - **文字即时编辑**：支持选中节点直接在属性面板进行文字修改，或双击节点直接触发编辑。

## 界面布局

```
┌──────────────侧边导航──────────────┬──────────────当前工具栏──────────────┐
│ Java 工具箱        [收起导航]       │ 分类 / 当前工具  [搜索 Ctrl P/K][主题][语言] │
│                                     ├─────────────────────────────────────┤
│ ▼ 加密安全                         │                                     │
│   摘要与编解码                     │                                     │
│   对称加密                         │           当前工具内容区             │
│   非对称加密                       │          惰性 CardLayout             │
│ ▶ 转换编码                         │                                     │
│ ▶ 开发调试                         │                                     │
├────────────────────────────────────┴─────────────────────────────────────┤
│ 就绪 | JDK | CPU | 内存                                                  │
└──────────────────────────────────────────────────────────────────────────┘
```

侧边导航支持拖动调宽、完全收起、分组展开状态记忆，首次启动仅展开当前分类。搜索只有顶栏一个入口：`Ctrl+K` 与 `Ctrl+P` 都会打开同一个全局命令面板，支持拼音首字母和多关键词检索。工具视图首次打开时构建，之后切换会保留输入内容和页面状态。

## 安全保险库

账号密码管理和 TOTP 使用同一个主密码、同一个加密保险库和同一个锁定状态。保险库采用 PBKDF2-HMAC-SHA256（600,000 次、随机盐）派生密钥，并以 AES-GCM 认证加密；保存时使用新 nonce、写后解密校验、加密备份和原子替换。

- 默认空闲 5 分钟自动锁定，可在保险库设置中选择 1、5、10 或 30 分钟，不能永久关闭。
- 复制密码或动态验证码后 30 秒自动清理剪贴板；如果期间复制了其它内容，不会清除新内容。
- Windows 数据位于 `%APPDATA%\JavaToolbox`；macOS 位于 `~/Library/Application Support/JavaToolbox`；Linux 分别遵循 `XDG_DATA_HOME` 和 `XDG_CONFIG_HOME`。
- 启动时会识别工作目录中的旧 `toolbox-passwords.enc` 和 `toolbox-config.properties`，先创建强加密备份并验证新保险库，再移除旧文件和明文 `totp.accounts`。
- 主密码无法恢复。忘记密码时只能从已知主密码的加密备份恢复，或移走保险库后创建新的空保险库。
- 主密码正确但无法打开时，先保留 `toolbox-vault.json.enc` 和 `backups` 目录，再检查目录权限、磁盘空间和是否有另一个应用实例占用锁。不要删除旧文件或备份来重试迁移。

恢复前请复制整个应用数据目录。另一个实例正在运行时，本实例只读，关闭其它实例后重新启动即可恢复写入。

## 运行

```bash
# Windows：双击或直接执行
run.bat

# macOS / Linux：同样的 JVM 参数由 run.sh 提供
chmod +x run.sh && ./run.sh

# 任意平台：命令行启动（显式指定最大堆内存和文件编码）
java -Xmx512m -Dfile.encoding=UTF-8 -jar target/java-toolbox.jar
```

## 编译

```bash
mvn clean package "-Dmaven.test.skip=true"
# 产物：target/java-toolbox.jar
```

## 开发

```bash
# 推送代码（本地已缓存 GitHub 凭据）
git push
```

基于 GitHub MCP 进行开发，提交后直接 `git push` 即可推送代码到远程。

## 技术栈

- Java Swing（GUI）
- FlatLaf 3.5.4（外观包 + IntelliJ 主题包）
- BouncyCastle 1.86（jdk18on，国密 SM2/SM3/SM4 算法支持，提供与经典加解密的统一调用）
- Jackson 2.15.2 + Tomlj 1.0.0（JSON/XML/YAML/TOML 数据模型与语法解析）
- ice4j 3.2（远程桌面完整 ICE/STUN UDP 直连；未启用 TURN）
- Maven Shade（打 fat jar）
- 本地实现与库协作：JSON 树视图/格式化、中缀表达式求值，以及标准 AES/DES/3DES/RSA 加解密

## 项目结构

```
src/main/java/com/aqishi/toolbox/
├── Main.java                         # 启动入口
├── catalog/                          # 稳定工具 ID、分类、描述与工厂注册表
│   ├── ToolCatalog.java
│   ├── ToolCategory.java
│   ├── ToolDescriptor.java
│   ├── ToolRegistry.java
│   └── ToolboxContext.java
├── ui/                               # Swing 壳层、导航和共享组件
│   ├── MainFrame.java
│   ├── ToolPanel.java
│   ├── ThemeManager.java             # FlatLaf 主题与全局外观默认值
│   ├── ToolNavigationModel.java
│   ├── ToolNavigationState.java
│   ├── ToolSidebar.java
│   ├── ToolContentHost.java
│   ├── VaultAccessPanel.java         # 保险库解锁与设置入口
│   ├── VaultSettingsDialog.java
│   └── kit/                          # 共享装配组件（Tokens、Layouts、Card 等）
├── feature/                          # 按功能领域组织的 UI、应用服务和领域模型
│   ├── security/                     # 加密、证书、账号密码和 TOTP
│   ├── codec/                        # 编码、格式、文本和时间转换
│   ├── network/                      # HTTP、MQTT、WebSocket、SSH 和网络诊断
│   ├── data/                         # 数据库、Redis、Kafka、ZooKeeper、etcd
│   ├── cloud/                        # Docker/Kubernetes 工具与应用服务
│   ├── system/                       # Hosts、权限、Cron 和微信工具
│   ├── generation/                   # 数据、二维码和颜色生成/转换
│   ├── compute/                      # 计算器、统计、算法和游戏
│   ├── diagram/                      # BPMN、Mermaid、流程图与 DTO
│   └── monitor/                      # 视频监控、远程桌面与传输实现
├── domain/                            # 跨 feature/infra 共享的无依赖模型
├── infra/                            # 外部连接、配置持久化和生命周期适配器
│   ├── ManagedResource*.java         # 统一资源生命周期接口（含 InfrastructureException）
│   ├── concurrency/                  # 具名守护线程池工具
│   ├── config/                       # JSON 偏好设置与配置存储
│   ├── database/                     # JDBC 连接与数据库配置存储
│   ├── kubernetes/                   # Kubernetes REST 与 kubeconfig
│   ├── kafka/                        # Kafka 管理客户端工厂
│   ├── redis/                        # Jedis 与 Redis 配置存储
│   ├── etcd/                         # v2/v3 HTTP、TLS 与 SSH 转发适配器
│   ├── messaging/                    # Kafka/MQTT 资源生命周期
│   ├── network/                      # HTTP/WebSocket 资源生命周期
│   └── ssh/                          # JSch 会话生命周期
├── vault/                            # 加密保险库、迁移和剪贴板策略
└── util/                             # 国际化、日志、JSON、格式化与 UI 辅助

tools/wechat_export.py                # 微信通讯录只读助手入口
tools/wechat_contacts.py              # 账号识别、联系人快照与字段读取
tools/wechat_send.py                  # 文本群发计划、停止与核验事件
tools/wechat_send_ui.py               # Windows 控件定位、输入读回与定向发送
tools/wechat_send_store.py            # 联系人解析和新发送记录核验
```
## Roadmap

`v1.9.1` 已交付 YAML/TOML/INI 格式转换、大文件日志查看器（Log Viewer）、DNS/TLS/HTTP 诊断与 K8s 管理面板重构解耦，并升级跨平台原生安装包构建流水线（支持 Windows .msi / Linux .deb, .rpm / macOS .dmg）。下一阶段优先补齐工作区导入导出；完整范围、依赖和分类见 [功能路线图](docs/feature-roadmap.md)。

## 详细功能文档
针对网络打洞、容器交互及本地通讯录读取等工具，提供了专门的技术与使用指南文档：

- [文档索引](docs/INDEX.md)：路线图、优化清单、专题指南和设计/实施记录的入口。

- 📡 [远程桌面 (Remote Desktop) 技术与使用指南](docs/remote_desktop_guide.md) 包含 ICE/STUN 打洞、TCP 直连回退、Python 双协议及 Java 信令服务器部署。
- ☸️ [K8s 集群管理 (K8s Manager) 指南](docs/k8s_manager_guide.md)：涵盖多集群配置导入、Web Terminal、日志流追踪与容器文件传输说明。
- [常用工作流指南](docs/common-workflows-guide.md)：HTTP 请求集合与环境变量、查询结果导出、TCP 长度分帧和 K8s 端口转发。
- [开发工具使用指南](docs/developer-utilities-guide.md)：结构化对比、表格转 SQL、JSON 转 DTO、HTTP 上传、MyBatis 日志、Maven 依赖和 SSE 调试。
- 💬 [微信工具指南](docs/wechat_tools_guide.md)：通讯录一键只读获取，文本群发自动定位与发送记录核验，图片兼容模式及运行要求。

## 自动构建与发布

项目配置了 GitHub Actions 跨平台原生构建工作流（`.github/workflows/release.yml`）。

推送版本标签（例如 `v1.9.1`）或手动触发时，会在 **Windows**、**Linux**、**macOS（Apple Silicon）** 上并行构建，
使用 JDK 17 + `jpackage` 裁剪各平台专属的精简运行时（JRE），产出**原生安装包**与**免安装绿色包**，
并自动发布到 GitHub Releases：

| 平台 | 原生安装包 | 免安装绿色包 |
|---|---|---|
| 🪟 Windows (x64) | `java-toolbox-<版本>.msi` | `java-toolbox-<版本>-windows-x64.zip` |
| 🐧 Linux (x64) | `java-toolbox_<版本>-1_amd64.deb` / `.rpm` | `java-toolbox-<版本>-linux-x64.tar.gz` |
| 🍏 macOS (arm64) | `java-toolbox-<版本>.dmg` | `java-toolbox-<版本>-macos-arm64.tar.gz` |

此外每个平台都会附带一个跨平台 fat jar：`java-toolbox-<版本>.jar`（`java -jar` 直接运行）。

安装包与绿色包均**自带精简 JRE**，终端用户无需预装 Java。

开发者触发自动构建发布的命令：
```bash
git tag vX.Y.Z
git push origin vX.Y.Z
```

此外，也可以在 GitHub 仓库的 **Actions** 标签页下手动选择 `Release` 工作流点击 **Run workflow** 触发跨平台构建。

> 说明：Windows `.msi` 依赖 WiX Toolset、Linux `.deb`/`.rpm` 依赖 `fakeroot`/`rpm`，工作流会在对应
> runner 上自动准备；若某平台打包工具缺失，安装包步骤会被跳过，仍会正常发布绿色包与 fat jar，不会阻断整体发布。

## License

MIT
