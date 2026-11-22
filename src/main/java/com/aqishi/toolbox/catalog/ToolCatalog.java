package com.aqishi.toolbox.catalog;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Java Toolbox 的唯一工具目录。稳定 ID、分类和搜索词在这里集中维护。
 */
public final class ToolCatalog {

    public static final ToolCategory SECURITY = category("security", 0);
    public static final ToolCategory CODEC = category("codec", 1);
    public static final ToolCategory NETWORK = category("network", 2);
    public static final ToolCategory DATA = category("data", 3);
    public static final ToolCategory CLOUD = category("cloud", 4);
    public static final ToolCategory SYSTEM = category("system", 5);
    public static final ToolCategory GENERATION = category("generation", 6);
    public static final ToolCategory COMPUTE = category("compute", 7);
    public static final ToolCategory DIAGRAM = category("diagram", 8);
    public static final ToolCategory MONITOR = category("monitor", 9);

    public static final ToolDescriptor HASH_CODEC = tool("hash.codec", "security",
            "MD5", "SHA-1", "SHA-256", "SHA256", "SM3", "哈希", "Hash", "消息摘要", "散列",
            "Base64", "编解码", "编码", "解码", "国密", "Hmac", "HMAC");
    public static final ToolDescriptor SYMMETRIC_CRYPTO = tool("symmetric.crypto", "security",
            "AES", "DES", "3DES", "SM4", "国密", "ECB", "CBC", "PKCS5", "密钥", "加密", "解密", "对称");
    public static final ToolDescriptor ASYMMETRIC_CRYPTO = tool("asymmetric.crypto", "security",
            "RSA", "SM2", "国密", "公钥", "私钥", "签名", "验签", "非对称", "密钥对", "数字签名");
    public static final ToolDescriptor CERT_MANAGEMENT = tool("cert.management", "security",
            "证书", "CA", "根证书", "自签证书", "X.509", "SSL", "TLS", "PKI", "证书解析",
            "certificate", "ACME", "Let's Encrypt", "免费证书", "Cloudflare");
    public static final ToolDescriptor ACCOUNT_MANAGER = tool("account.manager", "security",
            "密码管理", "账号密码", "密码簿", "Password Manager", "Account", "Keeper");
    public static final ToolDescriptor TOTP_AUTHENTICATOR = tool("totp.authenticator", "security",
            "谷歌验证器", "Google Authenticator", "2FA", "OTP", "MFA", "双因素认证", "身份验证", "totp", "authenticator");
    public static final ToolDescriptor JWT_CODEC = tool("jwt.codec", "security",
            "JWT", "Token", "HS256", "签名", "JWT解码", "JWT编码", "Json Web Token", "JWT验证", "令牌");
    public static final ToolDescriptor FILE_BATCH_DIGEST = tool("file.batch.digest", "security",
            "哈希", "摘要", "批量摘要", "Checksum", "sha256sum", "md5sum", "文件签名", "验签", "数字签名", "SM3", "SHA-256");
    public static final ToolDescriptor CERT_INSPECTOR = tool("cert.inspector", "security",
            "CSR", "PKCS12", "P12", "PFX", "证书链", "Chain", "证书检查", "Keystore", "密钥库", "证书诊断");
    public static final ToolDescriptor WEBHOOK_SIGNATURE = tool("webhook.signature", "security",
            "Webhook", "回调", "签名", "验签", "HMAC", "Signature", "GitHub", "Stripe", "Slack",
            "飞书", "Lark", "钉钉", "企业微信", "微信支付", "重放", "Replay");
    public static final ToolDescriptor JWK_TOOL = tool("jwk.tool", "security",
            "JWK", "JWKS", "JWT", "OIDC", "OAuth2", "公钥", "PEM", "kid", "Thumbprint", "RS256", "ES256",
            "EdDSA", "验签", "Keycloak", "Auth0");

    public static final ToolDescriptor RADIX_ENCODING = tool("radix.encoding", "codec",
            "二进制", "八进制", "十进制", "十六进制", "Hex", "UTF-8", "UTF8", "GBK", "ISO-8859-1",
            "URL编码", "URL解码", "进制转换", "编码转换", "字符编码");
    public static final ToolDescriptor TIMESTAMP = tool("timestamp", "codec",
            "Unix", "Timestamp", "时间戳", "日期转换", "时区", "毫秒", "秒戳", "DateTime", "时间格式化");
    public static final ToolDescriptor BASE64_IMAGE = tool("base64.image", "codec",
            "Base64", "图片", "Image", "DataURI", "Data URI", "图片编码", "图片解码", "图片转换");
    public static final ToolDescriptor URL_TOOL = tool("url.tool", "codec",
            "url", "uri", "encode", "decode", "query", "parameter", "params", "http", "编码", "解码");
    public static final ToolDescriptor FORMAT_CONVERT = tool("format.convert", "codec",
            "JSON", "XML", "YAML", "TOML", "INI", "CSV", "Properties", "格式互转", "数据转换", "序列化");
    public static final ToolDescriptor JSON_FORMAT = tool("json.format", "codec",
            "JSON", "美化", "压缩", "格式化", "Json美化", "Json压缩", "格式化JSON");
    public static final ToolDescriptor XML_FORMAT = tool("xml.format", "codec",
            "XML", "美化", "压缩", "格式化", "Xml美化", "Xml压缩");
    public static final ToolDescriptor SQL_FORMAT = tool("sql.format", "codec",
            "SQL", "美化", "格式化", "Sql美化", "SQL美化", "关键字大写");
    public static final ToolDescriptor STRING_TOOL = tool("string.tool", "codec",
            "String", "Length", "Delete", "Trim", "Uppercase", "Lowercase", "Regex", "字符串", "长度", "删除", "过滤", "大写", "小写", "统计");
    public static final ToolDescriptor TEXT_ESCAPE = tool("text.escape", "codec",
            "转义", "反转义", "Escape", "Unescape", "Unicode", "\\u", "HTML实体", "Entity",
            "JSON字符串", "Java字符串", "native2ascii", "驼峰", "下划线", "camelCase", "snake_case",
            "kebab-case", "命名", "Naming");
    public static final ToolDescriptor FILE_ENCODING = tool("file.encoding", "codec",
            "编码", "文件编码", "GBK", "UTF-8", "GB2312", "GB18030", "BOM", "乱码", "乱码修复", "换行符",
            "CRLF", "LF", "Encoding", "Charset", "Mojibake");
    public static final ToolDescriptor REGEX_TESTER = tool("regex.tester", "codec",
            "Regex", "正则表达式", "匹配", "正则", "正则匹配", "正则测试", "Pattern");
    public static final ToolDescriptor TEXT_DIFF = tool("text.diff", "codec",
            "Diff", "差异", "对比", "文本差异", "差异比较", "LCS", "比较");
    public static final ToolDescriptor JSONPATH_TESTER = tool("jsonpath.tester", "codec",
            "JSONPath", "JsonPath", "JSON", "Path", "提取", "查询", "过滤器", "Query", "过滤", "JMESPath");
    public static final ToolDescriptor XPATH_TOOL = tool("xpath.tool", "codec",
            "XPath", "XSLT", "XML", "查询", "提取", "转换", "样式表", "Stylesheet", "命名空间", "Namespace");

    public static final ToolDescriptor HTTP_CLIENT = tool("http.client", "network",
            "HTTP", "接口测试", "API", "Request", "Postman", "Curl");
    public static final ToolDescriptor OPENAPI_WORKBENCH = tool("openapi.workbench", "network",
            "OpenAPI", "Swagger", "接口文档", "API", "工作台", "调试", "cURL", "Postman", "Schema", "REST");
    public static final ToolDescriptor CALLBACK_MOCK = tool("callback.mock", "network",
            "回调", "接口测试", "Mock", "Webhook", "Server", "服务器", "HTTP Mock");
    public static final ToolDescriptor WEBSOCKET_CLIENT = tool("websocket.client", "network",
            "websocket", "ws", "wss", "socket", "connect", "client", "测试", "长连接");
    public static final ToolDescriptor MQTT_CLIENT = tool("mqtt.client", "network",
            "mqtt", "iot", "emqx", "broker", "publish", "subscribe", "消息队列", "物联网", "测试");
    public static final ToolDescriptor SOCKET_DEBUG = tool("socket.debug", "network",
            "TCP", "UDP", "Socket", "调试", "网络调试助手", "串口", "HEX", "十六进制", "服务端", "客户端",
            "广播", "组播", "Multicast", "NetAssist", "SocketTool", "Modbus", "CRC");
    public static final ToolDescriptor SUBNET_CALC = tool("subnet.calc", "network",
            "Subnet", "CIDR", "IP", "子网掩码", "网络地址", "广播地址", "子网");
    public static final ToolDescriptor PORT_SCANNER = tool("port.scanner", "network",
            "port", "scanner", "network", "ping", "nmap", "tcp", "端口扫描", "网络诊断",
            "CIDR", "IPv4", "IPv6", "subnet", "range", "batch", "CSV");
    public static final ToolDescriptor SSH = tool("ssh", "network",
            "ssh", "terminal", "sftp", "shell", "服务器", "远程连接");
    public static final ToolDescriptor NET_DIAGNOSTICS = tool("net.diagnostics", "network",
            "DNS", "TLS", "SSL", "HTTP", "诊断", "解析", "证书", "握手", "耗时", "延迟",
            "nslookup", "dig", "curl", "重定向", "Latency", "Diagnostics");
    public static final ToolDescriptor HTTP_BENCH = tool("http.bench", "network",
            "压测", "压力测试", "性能测试", "负载测试", "QPS", "TPS", "并发", "Benchmark", "Load Test",
            "ab", "wrk", "JMeter", "延迟", "P99");

    public static final ToolDescriptor DATABASE_CONNECTOR = tool("database.connector", "data",
            "Database", "SQL", "MySQL", "Postgres", "Oracle", "JDBC", "连接器", "客户端");
    public static final ToolDescriptor REDIS_MANAGEMENT = tool("redis.management", "data",
            "Redis", "缓存", "NoSQL", "Key-Value", "数据库", "命令行", "Console");
    public static final ToolDescriptor KAFKA_CONNECTOR = tool("kafka.connector", "data",
            "Kafka", "Message", "Consumer", "Group", "Lag", "Topic", "队列", "消息");
    public static final ToolDescriptor ZOOKEEPER_MANAGEMENT = tool("zookeeper.management", "data",
            "ZooKeeper", "Zookeeper", "ZK", "节点", "分布式协调", "注册中心");
    public static final ToolDescriptor ETCD_MANAGEMENT = tool("etcd.management", "data",
            "etcd", "v2", "v3", "KV", "key value", "lease", "SSH", "TLS");

    public static final ToolDescriptor DOCKER_MANAGEMENT = tool("docker.management", "cloud", "Docker", "container", "image", "volume", "network", "SSH");
    public static final ToolDescriptor DOCKER_CONVERT = tool("docker.convert", "cloud",
            "Docker", "Compose", "容器", "docker-compose", "docker run", "容器编排");
    public static final ToolDescriptor K8S_DEPLOYMENT = tool("k8s.deployment", "cloud",
            "K8s", "Kubernetes", "部署", "YAML", "容器", "Deployment", "Service", "Ingress", "ConfigMap", "编排");
    public static final ToolDescriptor K8S_MANAGER = tool("k8s.manager", "cloud",
            "k8s", "kubernetes", "容器", "集群", "运维", "kubeconfig", "docker", "pod", "deployment");
    public static final ToolDescriptor K8S_MANIFEST_DIFF = tool("k8s.manifest.diff", "cloud",
            "K8s", "Kubernetes", "Manifest", "YAML", "Diff", "Helm", "GitOps", "ArgoCD", "Deployment", "Service");

    public static final ToolDescriptor CHMOD_CALC = tool("chmod.calc", "system",
            "chmod", "permission", "linux", "octal", "rwxrwxrwx", "755", "777", "644", "权限");
    public static final ToolDescriptor CRON_PARSER = tool("cron.parser", "system",
            "Cron", "定时", "调度", "表达式", "Cron表达式", "定时任务", "crontab");
    public static final ToolDescriptor CRON_CONFLICT = tool("cron.conflict", "system",
            "Cron", "Crontab", "Schedule", "Conflict", "Collision", "Overlap", "Batch");
    public static final ToolDescriptor HOSTS_MANAGER = tool("hosts.manager", "system",
            "hosts", "domain", "dns", "ip", "environment", "环境", "域名", "解析");
    public static final ToolDescriptor WECHAT_SENDER = tool("wechat.sender", "system",
            "微信", "群发", "WeChat", "批量", "发送", "模拟按键", "联系人");
    public static final ToolDescriptor LOG_VIEWER = tool("log.viewer", "system",
            "日志", "log", "日志查看", "LogViewer", "tail", "实时日志", "跟进", "大文件",
            "分页", "正则", "过滤", "高亮", "grep");
    public static final ToolDescriptor THREAD_DUMP = tool("thread.dump", "system",
            "Thread Dump", "jstack", "jcmd", "线程", "线程转储", "死锁", "Deadlock", "锁竞争",
            "BLOCKED", "堆栈", "JVM");
    public static final ToolDescriptor GC_LOG = tool("gc.log", "system",
            "GC", "GC日志", "垃圾回收", "G1", "ZGC", "Shenandoah", "CMS", "Full GC", "停顿", "Pause",
            "吞吐量", "Throughput", "JVM", "Xlog", "PrintGCDetails");
    public static final ToolDescriptor PORT_PROCESS = tool("port.process", "system",
            "端口", "端口占用", "进程", "Port", "Process", "PID", "netstat", "lsof", "ss", "kill",
            "taskkill", "结束进程", "8080");
    public static final ToolDescriptor JAR_INSPECTOR = tool("jar.inspector", "system",
            "JAR", "Class", "字节码", "class版本", "major version", "Unsupported class file major version",
            "MANIFEST", "Spring Boot", "fat jar", "依赖冲突", "重复类", "类冲突", "找类",
            "ClassNotFoundException", "NoSuchMethodError");
    public static final ToolDescriptor CLASSPATH_DIAGNOSTIC = tool("classpath.diagnostic", "system",
            "Classpath", "类冲突", "依赖冲突", "NoSuchMethodError", "NoSuchFieldError",
            "IncompatibleClassChangeError", "类加载", "ClassLoader", "遮蔽", "Masking",
            "ABI", "字节码", "Jar", "拓扑", "排包");
    public static final ToolDescriptor STACKTRACE_ANALYZER = tool("stacktrace.analyzer", "system",
            "Stack Trace", "StackTrace", "Exception", "Caused by", "Root Cause",
            "NullPointerException", "NPE", "Error");
    public static final ToolDescriptor JVM_OPTIONS = tool("jvm.options", "system",
            "JVM", "Java", "VM Options", "GC", "Xmx", "Xms", "-XX", "HotSpot", "Tuning", "Flags");

    public static final ToolDescriptor DATA_GENERATOR = tool("data.generator", "generation",
            "生成", "Generator", "数据", "密码", "UUID", "假数据", "Mock");
    public static final ToolDescriptor QRCODE = tool("qrcode", "generation",
            "qrcode", "qr", "barcode", "2dcode", "scan", "generate", "decode", "encode", "二维码", "条码");
    public static final ToolDescriptor COLOR_CONVERT = tool("color.convert", "generation",
            "HEX", "RGB", "HSL", "调色板", "Color", "颜色", "颜色选择", "色值");
    public static final ToolDescriptor DDL_ENTITY = tool("ddl.entity", "generation",
            "DDL", "CREATE TABLE", "实体", "Entity", "POJO", "JavaBean", "Lombok", "JPA", "MyBatis",
            "MyBatis-Plus", "代码生成", "建表语句", "Record");
    public static final ToolDescriptor ID_TOOLKIT = tool("id.toolkit", "generation",
            "雪花", "雪花ID", "Snowflake", "UUID", "UUIDv7", "ULID", "ObjectId", "MongoDB", "KSUID", "NanoID",
            "分布式ID", "ID解析", "Leaf", "UidGenerator", "Sonyflake", "MyBatis-Plus");

    public static final ToolDescriptor CALCULATOR = tool("calculator", "compute",
            "表达式", "求值", "计算器", "Calc", "数学", "函数", "sqrt", "pow");
    public static final ToolDescriptor STATISTICS = tool("statistics", "compute",
            "均值", "中位数", "标准差", "方差", "Variance", "统计", "平均值", "极差", "总和", "最大", "最小");
    public static final ToolDescriptor SORT_VISUALIZER = tool("sort.visualizer", "compute",
            "冒泡", "Bubble", "选择", "Selection", "插入", "Insertion", "快速", "Quick", "归并", "Merge", "排序算法", "排序动画", "算法可视化");
    public static final ToolDescriptor SEARCH_ALGORITHM = tool("search.algorithm", "compute",
            "二分查找", "Binary Search", "线性查找", "Linear Search", "搜索算法", "查找");
    public static final ToolDescriptor HANOI = tool("hanoi", "compute", "Hanoi", "汉诺塔", "递归", "Tower of Hanoi");
    public static final ToolDescriptor PINGAME = tool("pingame", "compute", "见缝插针", "AA Pin Game", "Pin Game", "游戏", "AA", "见缝插针游戏");

    public static final ToolDescriptor BPMN_DESIGNER = tool("bpmn.designer", "diagram",
            "BPMN", "工作流", "设计器", "Workflow", "Process", "流程图", "Camunda", "Activiti");
    public static final ToolDescriptor MERMAID = tool("mermaid", "diagram",
            "Mermaid", "绘图", "画图", "流程图", "时序图", "UML", "图表", "diagram");
    public static final ToolDescriptor FLOWCHART = tool("flowchart", "diagram",
            "Flowchart", "流程图", "画图", "设计器", "ProcessOn", "Draw.io", "Diagram");

    public static final ToolDescriptor VIDEO_MONITOR = tool("video.monitor", "monitor",
            "视频", "监控", "摄像头", "Video", "camera", "RTSP", "分屏", "合并", "直播");
    public static final ToolDescriptor REMOTE_DESKTOP = tool("remote_desktop", "monitor",
            "p2p", "desktop", "control", "远程桌面", "远程控制");

    public static final ToolDescriptor STRUCTURED_DIFF = tool("structured.diff", "codec", "JSON YAML structural diff");
    public static final ToolDescriptor PDF_MERGE = tool("pdf.merge", "codec",
            "PDF", "合并", "Merge", "PDF合并", "拼接", "文档", "Document", "Join");
    public static final ToolDescriptor PROTOBUF_DECODE = tool("protobuf.decode", "codec",
            "Protobuf", "Proto", "decode_raw", "gRPC", "PB", "WireType", "Varint", "Hex", "Base64");
    public static final ToolDescriptor TABLE_SQL = tool("table.sql", "data", "CSV Excel SQL INSERT import");
    public static final ToolDescriptor JSON_DTO = tool("json.dto", "generation", "JSON Java DTO POJO Record Lombok");
    public static final ToolDescriptor MYBATIS_SQL = tool("mybatis.sql", "data", "MyBatis Preparing Parameters SQL Log");
    public static final ToolDescriptor MAVEN_TREE = tool("maven.tree", "system", "Maven Dependency Tree Conflict Exclusion");
    public static final ToolDescriptor SSE_CLIENT = tool("sse.client", "network", "SSE Server Sent Events EventSource text/event-stream streaming");
    public static final ToolDescriptor GRAPHQL_CLIENT = tool("graphql.client", "network",
            "GraphQL", "Query", "Mutation", "Schema", "Introspection", "GraphiQL", "Apollo", "API");
    public static final ToolDescriptor GRPC_CLIENT = tool("grpc.client", "network",
            "gRPC", "RPC", "Proto", "Protobuf", "Microservice", "API", "Unary", "Streaming", "BloomRPC");

    private static final List<ToolCategory> CATEGORIES = Collections.unmodifiableList(Arrays.asList(
            SECURITY, CODEC, NETWORK, DATA, CLOUD, SYSTEM, GENERATION, COMPUTE, DIAGRAM, MONITOR));
    private static final List<ToolDescriptor> DESCRIPTORS = Collections.unmodifiableList(Arrays.asList(
            STRUCTURED_DIFF, PDF_MERGE, PROTOBUF_DECODE, TABLE_SQL, JSON_DTO, MYBATIS_SQL, MAVEN_TREE, SSE_CLIENT, GRAPHQL_CLIENT, GRPC_CLIENT,
            HASH_CODEC, SYMMETRIC_CRYPTO, ASYMMETRIC_CRYPTO, CERT_MANAGEMENT, ACCOUNT_MANAGER,
            TOTP_AUTHENTICATOR, JWT_CODEC, FILE_BATCH_DIGEST, CERT_INSPECTOR, WEBHOOK_SIGNATURE,
            JWK_TOOL,
            RADIX_ENCODING, TIMESTAMP, BASE64_IMAGE, URL_TOOL,
            FORMAT_CONVERT, JSON_FORMAT, XML_FORMAT, SQL_FORMAT, STRING_TOOL, TEXT_ESCAPE, REGEX_TESTER,
            TEXT_DIFF, JSONPATH_TESTER, XPATH_TOOL, FILE_ENCODING,
            HTTP_CLIENT, OPENAPI_WORKBENCH, CALLBACK_MOCK, WEBSOCKET_CLIENT, MQTT_CLIENT, SOCKET_DEBUG, SUBNET_CALC,
            PORT_SCANNER, NET_DIAGNOSTICS, HTTP_BENCH, SSH,
            DATABASE_CONNECTOR, REDIS_MANAGEMENT, KAFKA_CONNECTOR, ZOOKEEPER_MANAGEMENT, ETCD_MANAGEMENT,
            DOCKER_MANAGEMENT, DOCKER_CONVERT, K8S_DEPLOYMENT, K8S_MANAGER, K8S_MANIFEST_DIFF, CHMOD_CALC, CRON_PARSER, CRON_CONFLICT, HOSTS_MANAGER,
            WECHAT_SENDER, LOG_VIEWER, THREAD_DUMP, GC_LOG, PORT_PROCESS, JAR_INSPECTOR, CLASSPATH_DIAGNOSTIC, STACKTRACE_ANALYZER, JVM_OPTIONS,
            DATA_GENERATOR, QRCODE, COLOR_CONVERT, DDL_ENTITY, ID_TOOLKIT,
            CALCULATOR, STATISTICS,
            SORT_VISUALIZER, SEARCH_ALGORITHM, HANOI, PINGAME, BPMN_DESIGNER, MERMAID, FLOWCHART,
            VIDEO_MONITOR, REMOTE_DESKTOP));

    private ToolCatalog() {
    }

    public static List<ToolCategory> categories() {
        return CATEGORIES;
    }

    public static List<ToolDescriptor> descriptors() {
        return DESCRIPTORS;
    }

    private static ToolCategory category(String id, int order) {
        return new ToolCategory(id, "group." + id, order);
    }

    private static ToolDescriptor tool(String id, String categoryId, String... keywords) {
        return new ToolDescriptor(id, categoryId, "tool." + id, Arrays.asList(keywords));
    }
}
