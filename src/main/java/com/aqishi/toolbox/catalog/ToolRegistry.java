package com.aqishi.toolbox.catalog;

import com.aqishi.toolbox.feature.compute.ui.HanoiPanel;
import com.aqishi.toolbox.feature.compute.ui.PinGamePanel;
import com.aqishi.toolbox.feature.compute.ui.SearchPanel;
import com.aqishi.toolbox.feature.compute.ui.SortPanel;
import com.aqishi.toolbox.feature.compute.ui.CalculatorPanel;
import com.aqishi.toolbox.feature.system.ui.ChmodPanel;
import com.aqishi.toolbox.feature.compute.ui.StatisticsPanel;
import com.aqishi.toolbox.feature.codec.ui.Base64ImagePanel;
import com.aqishi.toolbox.feature.codec.ui.ConvertPanel;
import com.aqishi.toolbox.feature.codec.ui.FormatConvertPanel;
import com.aqishi.toolbox.feature.codec.ui.TimePanel;
import com.aqishi.toolbox.feature.codec.ui.UrlToolPanel;
import com.aqishi.toolbox.feature.security.ui.AsymmetricPanel;
import com.aqishi.toolbox.feature.security.ui.CryptoPanel;
import com.aqishi.toolbox.feature.security.ui.SymmetricPanel;
import com.aqishi.toolbox.feature.security.ui.AccountManagerPanel;
import com.aqishi.toolbox.feature.diagram.ui.BpmnPanel;
import com.aqishi.toolbox.feature.network.ui.CallbackTestPanel;
import com.aqishi.toolbox.feature.network.ui.OpenApiPanel;
import com.aqishi.toolbox.feature.security.ui.BatchDigestPanel;
import com.aqishi.toolbox.feature.security.ui.CertInspectorPanel;
import com.aqishi.toolbox.feature.security.ui.CertPanel;
import com.aqishi.toolbox.feature.generation.ui.ColorPanel;
import com.aqishi.toolbox.feature.system.ui.CronPanel;
import com.aqishi.toolbox.feature.data.ui.DatabasePanel;
import com.aqishi.toolbox.feature.cloud.ui.DockerComposePanel;
import com.aqishi.toolbox.feature.diagram.ui.FlowchartPanel;
import com.aqishi.toolbox.feature.system.ui.HostsManagerPanel;
import com.aqishi.toolbox.feature.system.ui.LogViewerPanel;
import com.aqishi.toolbox.feature.network.ui.HttpTestPanel;
import com.aqishi.toolbox.feature.codec.ui.JsonPanel;
import com.aqishi.toolbox.feature.codec.ui.JsonPathPanel;
import com.aqishi.toolbox.feature.codec.ui.XPathPanel;
import com.aqishi.toolbox.feature.network.ui.NetDiagnosticsPanel;
import com.aqishi.toolbox.feature.network.ui.HttpBenchPanel;
import com.aqishi.toolbox.feature.security.ui.WebhookSignaturePanel;
import com.aqishi.toolbox.feature.security.ui.JwkPanel;
import com.aqishi.toolbox.feature.codec.ui.TextEscapePanel;
import com.aqishi.toolbox.feature.system.ui.ThreadDumpPanel;
import com.aqishi.toolbox.feature.generation.ui.DdlEntityPanel;
import com.aqishi.toolbox.feature.codec.ui.FileEncodingPanel;
import com.aqishi.toolbox.feature.system.ui.PortProcessPanel;
import com.aqishi.toolbox.feature.system.ui.GcLogPanel;
import com.aqishi.toolbox.feature.system.ui.JarInspectorPanel;
import com.aqishi.toolbox.feature.generation.ui.IdToolkitPanel;
import com.aqishi.toolbox.feature.security.ui.JwtPanel;
import com.aqishi.toolbox.feature.cloud.ui.K8sManagerPanel;
import com.aqishi.toolbox.feature.cloud.ui.K8sPanel;
import com.aqishi.toolbox.feature.data.ui.KafkaPanel;
import com.aqishi.toolbox.feature.diagram.ui.MermaidPanel;
import com.aqishi.toolbox.feature.generation.ui.DataGeneratorPanel;
import com.aqishi.toolbox.feature.network.ui.MqttClientPanel;
import com.aqishi.toolbox.feature.network.ui.SocketDebugPanel;
import com.aqishi.toolbox.feature.network.ui.PortScannerPanel;
import com.aqishi.toolbox.feature.generation.ui.QrCodePanel;
import com.aqishi.toolbox.feature.data.ui.RedisPanel;
import com.aqishi.toolbox.feature.codec.ui.RegexPanel;
import com.aqishi.toolbox.feature.codec.ui.SqlPanel;
import com.aqishi.toolbox.feature.network.ui.VaultAwareSshClientPanel;
import com.aqishi.toolbox.feature.codec.ui.StringToolPanel;
import com.aqishi.toolbox.feature.network.ui.SubnetPanel;
import com.aqishi.toolbox.feature.codec.ui.TextDiffPanel;
import com.aqishi.toolbox.feature.security.ui.TotpPanel;
import com.aqishi.toolbox.feature.system.ui.WeChatPanel;
import com.aqishi.toolbox.feature.network.ui.WebSocketClientPanel;
import com.aqishi.toolbox.feature.codec.ui.XmlPanel;
import com.aqishi.toolbox.feature.data.ui.ZooKeeperPanel;
import com.aqishi.toolbox.feature.monitor.ui.RemoteDesktopPanel;
import com.aqishi.toolbox.feature.monitor.ui.VideoMonitorPanel;
import com.aqishi.toolbox.infra.secrets.VaultSecretStore;
import com.aqishi.toolbox.ui.ToolPanel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * 集中创建和索引所有工具。注册表是 MainFrame 与具体面板之间唯一的装配边界。
 */
public final class ToolRegistry {

    private final List<ToolCategory> categories;
    private final List<ToolDescriptor> descriptors;
    private final Map<String, ToolDescriptor> descriptorsById;
    private final Map<String, Function<ToolboxContext, ToolPanel>> factoriesById;

    private ToolRegistry(List<ToolCategory> categories,
                         List<ToolDescriptor> descriptors,
                         Map<String, Function<ToolboxContext, ToolPanel>> factoriesById) {
        this.categories = Collections.unmodifiableList(new ArrayList<>(categories));
        this.descriptors = Collections.unmodifiableList(new ArrayList<>(descriptors));
        LinkedHashMap<String, ToolDescriptor> index = new LinkedHashMap<>();
        for (ToolDescriptor descriptor : descriptors) {
            if (index.put(descriptor.getId(), descriptor) != null) {
                throw new IllegalArgumentException("Duplicate tool id: " + descriptor.getId());
            }
        }
        this.descriptorsById = Collections.unmodifiableMap(index);
        this.factoriesById = Collections.unmodifiableMap(new LinkedHashMap<>(factoriesById));
        verifyPairing(index.keySet(), this.factoriesById.keySet());
    }

    /**
     * 目录与工厂必须一一对应。
     *
     * <p>少了工厂，工具照样出现在导航里，点下去才炸；多了工厂，则是目录里漏登记了一个工具，
     * 它永远不会出现。两种都留到运行时才暴露，所以在装配时就断掉。</p>
     */
    private static void verifyPairing(java.util.Set<String> descriptorIds,
                                      java.util.Set<String> factoryIds) {
        List<String> missingFactories = new ArrayList<>(descriptorIds);
        missingFactories.removeAll(factoryIds);
        List<String> orphanFactories = new ArrayList<>(factoryIds);
        orphanFactories.removeAll(descriptorIds);
        if (!missingFactories.isEmpty() || !orphanFactories.isEmpty()) {
            throw new IllegalStateException("Tool catalog and registry disagree"
                    + (missingFactories.isEmpty() ? "" : "; descriptors without a factory: " + missingFactories)
                    + (orphanFactories.isEmpty() ? "" : "; factories without a descriptor: " + orphanFactories));
        }
    }

    public static ToolRegistry createDefault() {
        LinkedHashMap<String, Function<ToolboxContext, ToolPanel>> factories = new LinkedHashMap<>();
        factories.put("structured.diff", context -> new com.aqishi.toolbox.feature.codec.ui.StructuredDiffPanel());
        factories.put("pdf.merge", context -> new com.aqishi.toolbox.feature.codec.ui.PdfMergePanel());
        factories.put("protobuf.decode", context -> new com.aqishi.toolbox.feature.codec.ui.ProtobufDecodePanel());
        factories.put("table.sql", context -> new com.aqishi.toolbox.feature.data.ui.TableSqlPanel());
        factories.put("json.dto", context -> new com.aqishi.toolbox.feature.generation.ui.JsonDtoPanel());
        factories.put("mybatis.sql", context -> new com.aqishi.toolbox.feature.data.ui.MyBatisLogPanel());
        factories.put("maven.tree", context -> new com.aqishi.toolbox.feature.system.ui.MavenDependencyPanel());
        factories.put("sse.client", context -> new com.aqishi.toolbox.feature.network.ui.SsePanel());
        factories.put("graphql.client", context -> new com.aqishi.toolbox.feature.network.ui.GraphQLPanel());
        factories.put("grpc.client", context -> new com.aqishi.toolbox.feature.network.ui.GrpcPanel());
        factories.put("stacktrace.analyzer", context -> new com.aqishi.toolbox.feature.system.ui.StackTracePanel());
        factories.put("jvm.options", context -> new com.aqishi.toolbox.feature.system.ui.JvmOptionsPanel());
        factories.put("cron.conflict", context -> new com.aqishi.toolbox.feature.system.ui.CronConflictPanel());
        factories.put("hash.codec", context -> new CryptoPanel());
        factories.put("symmetric.crypto", context -> new SymmetricPanel());
        factories.put("asymmetric.crypto", context -> new AsymmetricPanel());
        factories.put("cert.management", context -> new CertPanel());
        factories.put("account.manager", context -> new AccountManagerPanel(context.getVaultService(), context.getSecureClipboard()));
        factories.put("totp.authenticator", context -> new TotpPanel(context.getVaultService(), context.getSecureClipboard()));
        factories.put("jwt.codec", context -> new JwtPanel());
        factories.put("file.batch.digest", context -> new BatchDigestPanel());
        factories.put("cert.inspector", context -> new CertInspectorPanel());
        factories.put("webhook.signature", context -> new WebhookSignaturePanel());
        factories.put("jwk.tool", context -> new JwkPanel());
        factories.put("radix.encoding", context -> new ConvertPanel());
        factories.put("timestamp", context -> new TimePanel());
        factories.put("base64.image", context -> new Base64ImagePanel());
        factories.put("url.tool", context -> new UrlToolPanel());
        factories.put("format.convert", context -> new FormatConvertPanel());
        factories.put("json.format", context -> new JsonPanel());
        factories.put("xml.format", context -> new XmlPanel());
        factories.put("sql.format", context -> new SqlPanel());
        factories.put("string.tool", context -> new StringToolPanel());
        factories.put("text.escape", context -> new TextEscapePanel());
        factories.put("file.encoding", context -> new FileEncodingPanel());
        factories.put("regex.tester", context -> new RegexPanel());
        factories.put("text.diff", context -> new TextDiffPanel());
        factories.put("jsonpath.tester", context -> new JsonPathPanel());
        factories.put("xpath.tool", context -> new XPathPanel());
        factories.put("http.client", context -> new HttpTestPanel(VaultSecretStore.of(context.getVaultService())));
        factories.put("openapi.workbench", context -> new OpenApiPanel());
        factories.put("callback.mock", context -> new CallbackTestPanel());
        factories.put("websocket.client", context -> new WebSocketClientPanel());
        factories.put("mqtt.client", context -> new MqttClientPanel());
        factories.put("socket.debug", context -> new SocketDebugPanel());
        factories.put("subnet.calc", context -> new SubnetPanel());
        factories.put("port.scanner", context -> new PortScannerPanel());
        factories.put("net.diagnostics", context -> new NetDiagnosticsPanel());
        factories.put("http.bench", context -> new HttpBenchPanel());
        // SSH 凭据与其他连接工具一样进保险库；安装到共享的 SshConfigStore，隧道也能用。
        factories.put("ssh", context -> new VaultAwareSshClientPanel(
                VaultSecretStore.of(context.getVaultService())));
        factories.put("database.connector", context -> new DatabasePanel(
                VaultSecretStore.of(context.getVaultService())));
        factories.put("redis.management", context -> new RedisPanel(
                VaultSecretStore.of(context.getVaultService())));
        factories.put("kafka.connector", context -> new KafkaPanel(
                VaultSecretStore.of(context.getVaultService())));
        factories.put("zookeeper.management", context -> new ZooKeeperPanel());
        factories.put("etcd.management", context -> new com.aqishi.toolbox.feature.data.ui.EtcdPanel());
        factories.put("docker.management", context -> new com.aqishi.toolbox.feature.cloud.ui.DockerManagerPanel());
        factories.put("docker.convert", context -> new DockerComposePanel());
        factories.put("k8s.deployment", context -> new K8sPanel());
        factories.put("k8s.manager", context -> new K8sManagerPanel(
                context.getKubernetesServiceFactory(),
                VaultSecretStore.of(context.getVaultService())));
        factories.put("k8s.manifest.diff", context -> new com.aqishi.toolbox.feature.cloud.ui.K8sManifestDiffPanel());
        factories.put("chmod.calc", context -> new ChmodPanel());
        factories.put("cron.parser", context -> new CronPanel());
        factories.put("hosts.manager", context -> new HostsManagerPanel());
        factories.put("wechat.sender", context -> new WeChatPanel());
        factories.put("log.viewer", context -> new LogViewerPanel());
        factories.put("thread.dump", context -> new ThreadDumpPanel());
        factories.put("gc.log", context -> new GcLogPanel());
        factories.put("port.process", context -> new PortProcessPanel());
        factories.put("jar.inspector", context -> new JarInspectorPanel());
        factories.put("classpath.diagnostic", context -> new com.aqishi.toolbox.feature.system.ui.ClasspathDiagnosticPanel());
        factories.put("data.generator", context -> new DataGeneratorPanel());
        factories.put("qrcode", context -> new QrCodePanel(
                VaultSecretStore.of(context.getVaultService())));
        factories.put("color.convert", context -> new ColorPanel());
        factories.put("ddl.entity", context -> new DdlEntityPanel());
        factories.put("id.toolkit", context -> new IdToolkitPanel());
        factories.put("calculator", context -> new CalculatorPanel());
        factories.put("statistics", context -> new StatisticsPanel());
        factories.put("sort.visualizer", context -> new SortPanel());
        factories.put("search.algorithm", context -> new SearchPanel());
        factories.put("hanoi", context -> new HanoiPanel());
        factories.put("pingame", context -> new PinGamePanel());
        factories.put("bpmn.designer", context -> new BpmnPanel());
        factories.put("mermaid", context -> new MermaidPanel());
        factories.put("flowchart", context -> new FlowchartPanel());
        factories.put("video.monitor", context -> new VideoMonitorPanel(
                VaultSecretStore.of(context.getVaultService())));
        factories.put("remote_desktop", context -> new RemoteDesktopPanel());
        return new ToolRegistry(ToolCatalog.categories(), ToolCatalog.descriptors(), factories);
    }

    public List<ToolCategory> getCategories() {
        return categories;
    }

    public List<ToolDescriptor> getDescriptors() {
        return descriptors;
    }

    public ToolDescriptor find(String id) {
        return id == null ? null : descriptorsById.get(id);
    }

    public ToolPanel create(String id, ToolboxContext context) {
        ToolDescriptor descriptor = find(id);
        if (descriptor == null) {
            throw new IllegalArgumentException("Unknown tool id: " + id);
        }
        Function<ToolboxContext, ToolPanel> factory = factoriesById.get(id);
        if (factory == null) {
            throw new IllegalStateException("Missing factory for tool id: " + id);
        }
        ToolPanel panel = Objects.requireNonNull(factory.apply(context), "factory result");
        // 面板自己声明目录描述符；这里只核对，防止工厂接错面板（导航显示 A、点开却是 B）。
        if (!descriptor.getId().equals(panel.getName())) {
            throw new IllegalStateException("Factory for tool id " + id
                    + " produced a panel declaring " + panel.getName());
        }
        return panel;
    }

    private static final Set<String> SSH_VAULT_TOOLS = Set.of(
            "ssh", "http.client", "database.connector", "redis.management",
            "kafka.connector", "docker.management", "k8s.manager");

    public List<ToolPanel> createAll(ToolboxContext context) {
        List<ToolPanel> panels = new ArrayList<>();
        for (ToolDescriptor descriptor : descriptors) {
            panels.add(create(descriptor.getId(), context));
        }
        return Collections.unmodifiableList(panels);
    }

    /**
     * 创建惰性工具列表：启动阶段仅包装元数据与工厂，首次打开工具时才实例化真实面板，
     * 显著降低启动耗时与冷启动内存占用。
     */
    public List<ToolPanel> createLazyAll(ToolboxContext context) {
        AtomicBoolean sshVaultInstalled = new AtomicBoolean(false);
        List<ToolPanel> panels = new ArrayList<>(descriptors.size());
        for (ToolDescriptor descriptor : descriptors) {
            String id = descriptor.getId();
            Function<ToolboxContext, ToolPanel> factory = factoriesById.get(id);
            panels.add(new LazyToolPanel(descriptor, () -> {
                if (SSH_VAULT_TOOLS.contains(id) && sshVaultInstalled.compareAndSet(false, true)) {
                    VaultAwareSshClientPanel.install(VaultSecretStore.of(context.getVaultService()));
                }
                return factory.apply(context);
            }));
        }
        return Collections.unmodifiableList(panels);
    }
}
