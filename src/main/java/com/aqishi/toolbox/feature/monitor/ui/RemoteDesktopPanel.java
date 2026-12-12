package com.aqishi.toolbox.feature.monitor.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.UIUtils;

import com.aqishi.toolbox.util.Json;

import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.kit.ActionBar;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.KitBorders;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.I18n;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.swing.*;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Base64;
import java.util.concurrent.*;
import java.util.function.Consumer;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import com.aqishi.toolbox.feature.monitor.domain.DesktopChannel;
import com.aqishi.toolbox.feature.monitor.domain.DesktopMessage;
import com.aqishi.toolbox.feature.monitor.domain.HandshakeException;
import com.aqishi.toolbox.feature.monitor.domain.HostConsent;
import com.aqishi.toolbox.feature.monitor.domain.HostSessionAccess;
import com.aqishi.toolbox.feature.monitor.domain.RemotePermissions;
import com.aqishi.toolbox.feature.monitor.domain.RemoteSessionIds;
import com.aqishi.toolbox.feature.monitor.domain.SecureChannelHandshake;
import com.aqishi.toolbox.feature.monitor.domain.SecureSessionConfig;
import com.aqishi.toolbox.feature.monitor.domain.SessionControlMessages;
import com.aqishi.toolbox.feature.monitor.infra.DesktopSignalClient;
import com.aqishi.toolbox.feature.monitor.infra.DesktopSignalServer;
import com.aqishi.toolbox.feature.monitor.infra.HandshakeRateLimiter;
import com.aqishi.toolbox.feature.monitor.infra.Ice4jDirectConnector;
import com.aqishi.toolbox.feature.monitor.infra.P2PConnector;
import com.aqishi.toolbox.feature.monitor.infra.SecureDesktopChannel;
import com.aqishi.toolbox.feature.monitor.infra.TcpDirectConnector;

/**
 * P2P 远程桌面工具面板 (完全支持 WebRTC ICE, Offer, Answer 信令协商)。
 *
 * <h2>Message flow before the security hardening (protocol /6)</h2>
 * <ol>
 *   <li>Both ends join a signaling group with a random ID; the controller sends an ICE
 *   offer to the host ID, the host answers (or answers the bare version marker when its
 *   ICE setup failed, meaning "go straight to TCP").</li>
 *   <li>ICE UDP succeeds, or after 25 s both ends run bidirectional TCP: each listens
 *   (optionally exposed through UPnP/NAT-PMP) and connects to the other's candidates;
 *   the first socket wins.</li>
 *   <li>The host immediately pushes plaintext JPEG frames and executes every inbound
 *   CONTROL_EVENT, DRAWING, CMD_REQUEST and FILE_TRANSFER message from whoever reached
 *   the socket first. A new offer silently replaced the running session.</li>
 * </ol>
 *
 * <h2>Current flow (protocol /7)</h2>
 * <ol>
 *   <li>Signaling as above, plus: an offer/answer from another protocol version is
 *   reported as incompatible (no fallback), and a host with a live session answers
 *   {@link #BUSY_ANSWER} instead of dropping it.</li>
 *   <li>Every transport (ICE, TCP in both directions) is wrapped in a
 *   {@link SecureDesktopChannel}: X25519 + HKDF + AES-256-GCM, session IDs and the
 *   optional access password bound into the key schedule. TCP sockets are only
 *   reported after that handshake passed; failures are rate-limited per address.</li>
 *   <li>Both ends display the SAS. The host shows {@link RemoteConsentDialog}
 *   (default deny, auto-deny after {@value #CONSENT_TIMEOUT_SECONDS} s); until then and
 *   afterwards {@link HostSessionAccess} filters every inbound message by the granted
 *   permissions. Screen frames start only after a grant, which the host sends (and
 *   repeats, for UDP) as an encrypted session-control message.</li>
 * </ol>
 */
public class RemoteDesktopPanel extends ToolPanel implements ManagedResourceOwner {

    private static final String NEGOTIATION_VERSION = Ice4jDirectConnector.PROTOCOL;
    /** Answer sent instead of an ICE description while a session is active. */
    static final String BUSY_ANSWER = "java-toolbox-busy";
    static final int CONSENT_TIMEOUT_SECONDS = 60;
    private static final long GRANT_REPEAT_MS = 2_000L;
    /** The controller sends a heartbeat every 5 s; silence this long ends the session. */
    private static final long PEER_SILENCE_TIMEOUT_MS = 30_000L;

    private final ObjectMapper mapper = Json.mapper();

    // UI 组件
    private JTabbedPane mainTabs;

    // 顶部公共配置
    private JTextField serverUrlField;
    private JTextField groupField;
    private JTextField nameField;
    private JButton connectServerBtn;
    private JLabel clientStatusLabel;

    // 1. 控制端组件
    private JComboBox<String> peerSelectBox;
    private JTextField targetIdField;
    private JButton startControlBtn;
    private JTextArea controlLogArea;
    private JPasswordField controlPasswordField;

    // 2. 被控端组件
    private JToggleButton allowBeControlledBtn;
    private JLabel hostStatusLabel;
    private JTextArea hostLogArea;
    private JPasswordField hostPasswordField;
    private JComboBox<String> hostDisplayBox;
    private JComboBox<String> hostQualityBox;
    private GraphicsDevice[] hostScreenDevices = new GraphicsDevice[0];
    private volatile Rectangle activeHostCaptureBounds;
    private volatile float activeJpegQuality = 0.60f;
    private volatile long lastSampleHash = 0L;
    private static final int MAX_LOG_CHARS = 65536;
    private static final int TRIM_LOG_CHARS = 16384;

    // 3. 信令服务组件
    private JTextField localPortField;
    private JButton startServerBtn;
    private JTextArea serverLogArea;

    // 状态管理
    private DesktopSignalClient signalClient; // 控制端信令客户端
    private DesktopSignalClient hostSignalClient; // 被控端信令客户端
    private DesktopSignalServer localSignalServer; // 本地中转信令服务器

    private Ice4jDirectConnector controlIceConnector;
    private Ice4jDirectConnector hostIceConnector;
    private TcpDirectConnector controlTcpConnector; // 控制端主动连接器
    private TcpDirectConnector controlTcpListenerConnector;
    private TcpDirectConnector hostTcpConnector; // 被控端监听器
    private TcpDirectConnector hostTcpOutboundConnector;

    // 控制端连接缓存
    private DesktopChannel activeControlChannel;
    private RemoteControlWindow activeControlWindow;
    private volatile String pendingControlTargetId;
    private volatile String activeControllerId;
    private Timer joinTimer;
    private Timer hostJoinTimer;
    private static final int MAX_JOIN_RETRIES = 20;

    // 被控端连接缓存
    private volatile SecureDesktopChannel activeHostChannel;
    private volatile HostSessionAccess hostAccess;
    private volatile SecureSessionConfig hostSessionConfig;
    private volatile SecureSessionConfig controlSessionConfig;
    private final Object hostSessionLock = new Object();
    private final HandshakeRateLimiter hostHandshakeLimiter = new HandshakeRateLimiter();
    private final Map<String, String> hostPeerNames = new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicBoolean controlFailureShown =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    /** Host consent prompt; replaceable so the flow can run without Swing dialogs. */
    private HostConsent.Strategy consentStrategy;
    private volatile ScheduledExecutorService screenPushScheduler;
    private Robot robot;
    private Dimension hostScreenSize;

    // 被控端命令行进程缓存
    private static class ProcessInfo {
        Process process;
        BufferedWriter writer;
        ProcessInfo(Process process, BufferedWriter writer) {
            this.process = process;
            this.writer = writer;
        }
    }
    private final Map<String, ProcessInfo> hostTerminalProcesses = new ConcurrentHashMap<>();

    // 被控端文件接收缓存
    private final Map<String, FileTransferDialog.FileReceiver> hostFileReceivers = new ConcurrentHashMap<>();

    // 被控端标注画板缓存
    private TransparentOverlayWindow overlayWindow;

    public RemoteDesktopPanel() {
        super(ToolCatalog.REMOTE_DESKTOP);
    }

    private synchronized void ensureConnectors() {
        if (this.controlIceConnector != null) return;
        this.controlIceConnector = new Ice4jDirectConnector();
        this.hostIceConnector = new Ice4jDirectConnector();
        this.controlTcpConnector = new TcpDirectConnector();
        this.controlTcpListenerConnector = new TcpDirectConnector();
        this.hostTcpConnector = new TcpDirectConnector();
        this.hostTcpOutboundConnector = new TcpDirectConnector();
        this.hostTcpConnector.setRateLimiter(hostHandshakeLimiter);
        this.hostTcpOutboundConnector.setRateLimiter(hostHandshakeLimiter);
    }

    private Dimension hostScreenSize() {
        if (hostScreenSize == null) hostScreenSize = Toolkit.getDefaultToolkit().getScreenSize();
        return hostScreenSize;
    }

    private Rectangle hostCaptureBounds() {
        Rectangle bounds = activeHostCaptureBounds;
        return bounds != null ? bounds : new Rectangle(hostScreenSize());
    }

    private void updateCaptureSettings() {
        if (hostScreenDevices != null && hostScreenDevices.length > 0 && hostDisplayBox != null) {
            int idx = Math.max(0, Math.min(hostScreenDevices.length - 1, hostDisplayBox.getSelectedIndex()));
            activeHostCaptureBounds = hostScreenDevices[idx].getDefaultConfiguration().getBounds();
        }
        if (hostQualityBox != null) {
            int qIdx = hostQualityBox.getSelectedIndex();
            activeJpegQuality = qIdx == 1 ? 0.80f : (qIdx == 2 ? 0.35f : 0.60f);
        }
    }

    private synchronized Robot ensureRobot() {
        if (this.robot == null) {
            try {
                if (hostScreenDevices != null && hostScreenDevices.length > 0 && hostDisplayBox != null) {
                    int idx = Math.max(0, Math.min(hostScreenDevices.length - 1, hostDisplayBox.getSelectedIndex()));
                    this.robot = new Robot(hostScreenDevices[idx]);
                } else {
                    this.robot = new Robot();
                }
            } catch (Exception e) {
                Errors.log("初始化 Robot 失败，本机将无法被远程控制", e);
            }
        }
        return this.robot;
    }

    private void stopJoinTimer() {
        if (joinTimer != null) {
            joinTimer.stop();
            joinTimer = null;
        }
    }

    private void stopHostJoinTimer() {
        if (hostJoinTimer != null) {
            hostJoinTimer.stop();
            hostJoinTimer = null;
        }
    }

    @Override
    protected JComponent build() {
        ensureConnectors();
        JPanel root = Layouts.page();

        // 中转地址 / 组名 / 昵称是三个页签共同的前置条件，压在页首一张卡片里；
        // 连接状态放卡片底部状态条：文字本身写明状态，颜色只是辅助标记
        root.add(buildSignalConfigCard(), BorderLayout.NORTH);

        mainTabs = new JTabbedPane();
        mainTabs.setBorder(null);
        mainTabs.addTab(I18n.get("remote_desktop.control_tab"), buildControlTab());
        mainTabs.addTab(I18n.get("remote_desktop.be_controlled_tab"), buildBeControlledTab());
        mainTabs.addTab(I18n.get("remote_desktop.server_tab"), buildServerTab());

        root.add(mainTabs, BorderLayout.CENTER);
        consentStrategy = new RemoteConsentDialog(root, CONSENT_TIMEOUT_SECONDS);

        setupConnectionListeners();

        return root;
    }

    /**
     * 顶部公共配置卡片。
     *
     * <p>中转地址常常是一整条 ws:// URL，独占一行；组名与昵称都是短取值，并排成一行，
     * 卡片高度因此只有两行。连接动作是这张卡片唯一的主操作，放标题右侧。</p>
     */
    private Card buildSignalConfigCard() {
        serverUrlField = Fields.text("ws://127.0.0.1:21701");
        serverUrlField.setToolTipText(I18n.get("remote_desktop.signal_url_hint"));
        groupField = Fields.text("room-" + java.util.UUID.randomUUID().toString().substring(0, 8));
        nameField = Fields.text(System.getProperty("user.name"));

        connectServerBtn = Buttons.primary(I18n.get("remote_desktop.connect_btn_connect"));

        clientStatusLabel = new JLabel(I18n.get("remote_desktop.status_unconnected"));
        clientStatusLabel.setFont(Tokens.fontBodyStrong());
        clientStatusLabel.setForeground(Tokens.mutedForeground());

        FormGrid room = new FormGrid(Tokens.SPACE_MD, Tokens.SPACE_XS);
        room.row(I18n.get("remote_desktop.group_room"), groupField);

        FormGrid identity = new FormGrid(Tokens.SPACE_MD, Tokens.SPACE_XS);
        identity.row(I18n.get("remote_desktop.my_name"), nameField);

        FormGrid form = new FormGrid(Tokens.SPACE_MD, Tokens.SPACE_SM);
        form.row(I18n.get("remote_desktop.server_url"), serverUrlField);
        form.fullRow(Layouts.columns(Tokens.SPACE_XL, room, identity));

        Card card = Card.titled(I18n.get("remote_desktop.config_border")).setCollapsible(true);
        card.setContent(form);
        card.addHeaderAction(connectServerBtn);
        card.setFooter(clientStatusLabel);
        return card;
    }

    /**
     * 页签内容的统一容器。
     *
     * <p>左右不再加内边距——外层 {@code Layouts.page()} 已经给过，再加一层会让页签里的卡片
     * 比上方配置卡片窄一圈；只在页签条下方留一段间距。</p>
     */
    private static JPanel tabPage() {
        JPanel panel = Layouts.box(Tokens.SPACE_LG, Tokens.SPACE_LG);
        panel.setBorder(KitBorders.padding(Tokens.SPACE_MD, 0, 0, 0));
        return panel;
    }

    /** 日志文本域：等宽字体、按词换行，交给铺满型卡片显示 */
    private static JTextArea logArea() {
        JTextArea area = new JTextArea();
        area.setEditable(false);
        area.setFont(Tokens.fontMono());
        // 日志里全是 ICE candidate、异常堆栈这类长行，换行才不用横向拖滚动条
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setBorder(KitBorders.padding(
                Tokens.SPACE_SM, Tokens.SPACE_SM, Tokens.SPACE_SM, Tokens.SPACE_SM));
        return area;
    }

    private void setupConnectionListeners() {
        connectServerBtn.addActionListener(e -> {
            if (signalClient != null && signalClient.isOpen()) {
                stopJoinTimer();
                signalClient.close();
                signalClient = null;
                connectServerBtn.setText(I18n.get("remote_desktop.connect_btn_connect"));
                startControlBtn.setEnabled(false);
                clientStatusLabel.setText(I18n.get("remote_desktop.status_unconnected"));
                clientStatusLabel.setForeground(Tokens.mutedForeground());
                peerSelectBox.removeAllItems();
            } else {
                try {
                    URI uri = new URI(serverUrlField.getText().trim());
                    signalClient = new DesktopSignalClient(uri);
                    signalClient.setLogListener(msg -> appendLog(controlLogArea, "[Client] " + msg));

                    signalClient.setListener(new DesktopSignalClient.DesktopSignalListener() {
                        @Override
                        public void onUserListReceived(List<Map<String, String>> users) {
                            SwingUtilities.invokeLater(() -> {
                                peerSelectBox.removeAllItems();
                                peerSelectBox.addItem(I18n.get("remote_desktop.select_peer_placeholder"));
                                for (Map<String, String> u : users) {
                                    String id = u.get("id");
                                    String name = u.get("name");
                                    if (id != null && !id.equals(signalClient.getClientId())) {
                                        peerSelectBox.addItem(name + " (" + id + ")");
                                    }
                                }
                            });
                        }

                        @Override
                        public void onPeerMessage(String fromId, byte[] rawData) {
                            // 信令服务器只负责协商，不承载桌面数据中转
                        }

                        @Override
                        public void onAnswerReceived(String fromId, String sdp) {
                            if (fromId == null || !fromId.equals(pendingControlTargetId)) {
                                return;
                            }
                            appendLog(controlLogArea, I18n.get("remote_desktop.control_log_negotiating"));
                            if (BUSY_ANSWER.equals(sdp)) {
                                controlIceConnector.stop();
                                showControlError(I18n.get("tool.remotedesktop.control_host_busy"));
                                return;
                            }
                            if (!Ice4jDirectConnector.isDescription(sdp)) {
                                if (NEGOTIATION_VERSION.equals(sdp)) {
                                    // Same version, but the host could not set up ICE: go TCP.
                                    controlIceConnector.failSession("host sent no ICE description");
                                    return;
                                }
                                controlIceConnector.stop();
                                showControlError(I18n.get("tool.remotedesktop.incompatible_version",
                                        describePeerVersion(sdp), NEGOTIATION_VERSION));
                                return;
                            }
                            new Thread(() -> {
                                try {
                                    controlIceConnector.setRemoteDescription(sdp);
                                    controlIceConnector.startConnectivityChecks();
                                } catch (Exception ex) {
                                    controlIceConnector.failSession(
                                            "安装被控端 ICE 描述失败: "
                                                    + ex.getClass().getSimpleName()
                                                    + ": " + ex.getMessage());
                                }
                            }, "Control-IceAnswer").start();
                        }

                        @Override
                        public void onIceCandidateReceived(String fromId, String candidate) {
                            if (isTcpCandidate(candidate)) {
                                if (fromId != null && fromId.equals(pendingControlTargetId)) {
                                    controlTcpConnector.addCandidate(candidate);
                                }
                            }
                        }

                        @Override
                        public void onPeerDisconnected(String peerId) {
                            if (activeControlWindow != null) {
                                activeControlWindow.dispose();
                            }
                            appendLog(controlLogArea, I18n.get("remote_desktop.control_log_peer_disconnected"));
                        }
                    });

                    signalClient.connect();
                    clientStatusLabel.setText(I18n.get("remote_desktop.status_connecting"));
                    clientStatusLabel.setForeground(Tokens.warning());

                    stopJoinTimer();
                    final int[] joinAttempts = {0};
                    joinTimer = new Timer(500, null);
                    joinTimer.addActionListener(evt -> {
                        if (signalClient == null || ++joinAttempts[0] > MAX_JOIN_RETRIES) {
                            stopJoinTimer();
                            return;
                        }
                        if (signalClient.isOpen()) {
                            String myId = RemoteSessionIds.generate();
                            String group = groupField.getText().trim();
                            String name = nameField.getText().trim();
                            signalClient.join(myId, group, name);

                            clientStatusLabel.setText(I18n.get("remote_desktop.status_connected", group, myId));
                            clientStatusLabel.setForeground(Tokens.success());
                            connectServerBtn.setText(I18n.get("remote_desktop.connect_btn_disconnect"));
                            startControlBtn.setEnabled(true);
                            stopJoinTimer();
                        }
                    });
                    joinTimer.start();

                } catch (Exception ex) {
                    appendLog(controlLogArea,
                            I18n.get("remote_desktop.control_log_connection_failed", ex.getMessage()));
                }
            }
        });
    }

    // ==================== 选项卡1：控制端 ====================
    private JComponent buildControlTab() {
        JPanel panel = tabPage();

        peerSelectBox = Fields.combo(new String[0]);
        peerSelectBox.addItem(I18n.get("remote_desktop.no_peers_placeholder"));

        targetIdField = Fields.text("");
        targetIdField.putClientProperty("JTextField.placeholderText", I18n.get("remote_desktop.target_id_placeholder"));
        controlPasswordField = new JPasswordField();
        controlPasswordField.putClientProperty("JTextField.placeholderText",
                I18n.get("tool.remotedesktop.access_password_optional"));

        startControlBtn = Buttons.primary(I18n.get("remote_desktop.start_control_btn"));
        startControlBtn.setEnabled(false);

        // 选设备与手填 ID 是同一件事的两种入口，共用一个标签列；
        // 发起控制跟在设备 ID 行尾——ID 就是操作对象，动作紧随其后最直观。
        // 卡片不再加标题：唯一能写的标题就是页签名本身，重复一遍只是噪音。
        FormGrid form = new FormGrid(Tokens.SPACE_MD, Tokens.SPACE_SM);
        form.row(I18n.get("remote_desktop.online_peers"), peerSelectBox);
        form.row(I18n.get("remote_desktop.target_id"), targetIdField, startControlBtn);
        form.row(I18n.get("tool.remotedesktop.access_password"), controlPasswordField);

        Card config = Card.plain();
        config.setContent(form);
        panel.add(config, BorderLayout.NORTH);

        peerSelectBox.addActionListener(e -> {
            Object sel = peerSelectBox.getSelectedItem();
            if (sel != null) {
                String str = sel.toString();
                if (str.contains("(") && str.endsWith(")")) {
                    String id = str.substring(str.lastIndexOf("(") + 1, str.length() - 1);
                    targetIdField.setText(id);
                }
            }
        });

        controlLogArea = logArea();
        Card log = Card.flush(I18n.get("remote_desktop.control_log_border"));
        log.setContent(Fields.scroll(controlLogArea));
        panel.add(log, BorderLayout.CENTER);

        startControlBtn.addActionListener(e -> {
            String targetId = targetIdField.getText().trim();
            if (targetId.isEmpty()) {
                UIUtils.warn(panel,
                        I18n.get("remote_desktop.target_id_required"),
                        I18n.get("remote_desktop.prompt_title"));
                return;
            }
            pendingControlTargetId = targetId;
            controlTcpConnector.reset();
            controlTcpListenerConnector.reset();
            appendLog(controlLogArea, I18n.get("remote_desktop.control_log_connecting", targetId));
            SecureSessionConfig previous = controlSessionConfig;
            if (previous != null) previous.destroy();
            char[] password = controlPasswordField.getPassword();
            SecureSessionConfig sessionConfig = new SecureSessionConfig(SecureChannelHandshake.Role.CONTROLLER,
                    signalClient.getClientId(), targetId, password);
            java.util.Arrays.fill(password, '\0');
            controlSessionConfig = sessionConfig;
            controlFailureShown.set(false);
            TcpDirectConnector.ChannelGate controlGate = secureGate(sessionConfig, this::onControlHandshakeFailure);
            controlTcpConnector.setChannelGate(controlGate);
            controlTcpListenerConnector.setChannelGate(controlGate);

            new Thread(() -> {
                try {
                    // 完整 ICE 描述把凭据和全部 UDP 候选随 Offer 一次发送，
                    // 避免 trickle candidate 先于凭据到达造成检查表提前失败。
                    String offer = controlIceConnector.prepare(
                        true,
                        udpChannel -> {
                            controlTcpConnector.stop();
                            controlTcpListenerConnector.stop();
                            appendLog(controlLogArea, I18n.get("remote_desktop.control_log_p2p_success"));
                            secureAsync(udpChannel, sessionConfig,
                                    secure -> startControlWindow(secure, targetId),
                                    error -> {
                                        onControlHandshakeFailure(error);
                                        if (!error.getReason().isUserActionable()) {
                                            startControlTcpFallback(targetId, panel);
                                        }
                                    });
                        },
                        () -> {
                            appendLog(controlLogArea,
                                    "UDP ICE 直连失败，开始尝试 TCP 直连；不会使用中转数据通道。");
                            startControlTcpFallback(targetId, panel);
                        },
                        msg -> appendLog(controlLogArea, "[ICE-Control] " + msg)
                    );
                    signalClient.sendOffer(targetId, offer);
                    appendLog(controlLogArea,
                            "已发送完整 ICE Offer，等待被控端 Answer 后开始候选对检查。");
                } catch (Exception ex) {
                    appendLog(controlLogArea, "初始化完整 ICE 失败: "
                            + ex.getClass().getSimpleName() + ": " + ex.getMessage());
                    controlIceConnector.failSession("本地 ICE 初始化失败");
                }
            }, "Control-ConnectorInitiator").start();
        });

        return panel;
    }

    // ==================== 选项卡2：被控端 ====================
    private JComponent buildBeControlledTab() {
        JPanel panel = tabPage();

        allowBeControlledBtn = Buttons.toggle(I18n.get("remote_desktop.host_btn_off"), false);

        hostStatusLabel = new JLabel(I18n.get("remote_desktop.host_status_offline"));
        hostStatusLabel.setFont(Tokens.fontBodyStrong());
        hostStatusLabel.setForeground(Tokens.mutedForeground());

        // 开关和状态是一句话的两半，紧挨着排；ActionBar 保证窄窗口下状态文字先被压缩而不是换行
        ActionBar bar = new ActionBar();
        bar.left(allowBeControlledBtn);
        bar.left(hostStatusLabel);

        hostPasswordField = new JPasswordField();
        hostPasswordField.putClientProperty("JTextField.placeholderText",
                I18n.get("tool.remotedesktop.access_password_optional"));
        GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
        hostScreenDevices = ge.getScreenDevices();
        String[] displayLabels = new String[Math.max(1, hostScreenDevices.length)];
        for (int i = 0; i < hostScreenDevices.length; i++) {
            Rectangle b = hostScreenDevices[i].getDefaultConfiguration().getBounds();
            displayLabels[i] = "#" + (i + 1) + " (" + b.width + "x" + b.height + ")";
        }
        if (hostScreenDevices.length == 0) displayLabels[0] = "Default";
        hostDisplayBox = Fields.combo(displayLabels, 180);
        hostDisplayBox.addActionListener(e -> updateCaptureSettings());
        hostQualityBox = Fields.combo(new String[]{
                I18n.get("monitor.kit.rdp.qBalanced"),
                I18n.get("monitor.kit.rdp.qHigh"),
                I18n.get("monitor.kit.rdp.qLow")
        }, 160);
        hostQualityBox.addActionListener(e -> updateCaptureSettings());
        updateCaptureSettings();

        FormGrid passwordForm = new FormGrid(Tokens.SPACE_MD, Tokens.SPACE_XS);
        passwordForm.row(I18n.get("tool.remotedesktop.access_password"), hostPasswordField);
        passwordForm.row(I18n.get("monitor.kit.rdp.display"), Layouts.wrapRow(
                hostDisplayBox, Fields.label(I18n.get("monitor.kit.rdp.quality")), hostQualityBox));
        JLabel passwordHint = new JLabel(I18n.get("tool.remotedesktop.access_password_hint"));
        passwordHint.setForeground(Tokens.mutedForeground());
        passwordForm.fullRow(passwordHint);
        JPanel switchContent = new JPanel(new BorderLayout(0, Tokens.SPACE_SM));
        switchContent.setOpaque(false);
        switchContent.add(bar, BorderLayout.NORTH);
        switchContent.add(passwordForm, BorderLayout.CENTER);

        Card switchCard = Card.titled(I18n.get("remote_desktop.host_switch_border"));
        switchCard.setContent(switchContent);
        panel.add(switchCard, BorderLayout.NORTH);

        hostLogArea = logArea();
        Card log = Card.flush(I18n.get("remote_desktop.host_log_border"));
        log.setContent(Fields.scroll(hostLogArea));
        panel.add(log, BorderLayout.CENTER);

        allowBeControlledBtn.addActionListener(e -> {
            boolean active = allowBeControlledBtn.isSelected();
            if (active) {
                allowBeControlledBtn.setText(I18n.get("remote_desktop.host_btn_on"));
                startHostService();
            } else {
                allowBeControlledBtn.setText(I18n.get("remote_desktop.host_btn_off"));
                stopHostService();
            }
        });

        return panel;
    }

    private void startHostService() {
        appendLog(hostLogArea, I18n.get("remote_desktop.host_log_starting"));
        hostStatusLabel.setText(I18n.get("remote_desktop.host_status_starting"));
        hostStatusLabel.setForeground(Tokens.warning());

        try {
            URI uri = new URI(serverUrlField.getText().trim());
            hostSignalClient = new DesktopSignalClient(uri);
            hostSignalClient.setLogListener(msg -> appendLog(hostLogArea, "[Signal] " + msg));

            hostSignalClient.setListener(new DesktopSignalClient.DesktopSignalListener() {
                @Override
                public void onUserListReceived(List<Map<String, String>> users) {
                    // Names are signaling claims; shown in the consent dialog as unverified.
                    hostPeerNames.clear();
                    for (Map<String, String> user : users) {
                        String id = user.get("id");
                        if (id != null) hostPeerNames.put(id, String.valueOf(user.get("name")));
                    }
                }

                @Override
                public void onPeerMessage(String fromId, byte[] rawData) {
                    // 信令服务器只负责协商，不承载桌面数据中转
                }

                @Override
                public void onOfferReceived(String fromId, String sdp) {
                    appendLog(hostLogArea, I18n.get("remote_desktop.host_log_connect_req", fromId));
                    if (fromId == null) {
                        return;
                    }
                    if (activeHostChannel != null || hostSessionConfig != null
                            || (activeControllerId != null && !activeControllerId.equals(fromId))) {
                        // A second controller must not replace (or tear down) a live session.
                        appendLog(hostLogArea, I18n.get("tool.remotedesktop.host_log_busy", fromId));
                        hostSignalClient.sendAnswer(fromId, BUSY_ANSWER);
                        return;
                    }
                    stopHostSession();
                    activeControllerId = fromId;
                    hostTcpConnector.reset();
                    hostTcpOutboundConnector.reset();
                    if (!Ice4jDirectConnector.isDescription(sdp)) {
                        appendLog(hostLogArea, I18n.get("tool.remotedesktop.incompatible_version",
                                describePeerVersion(sdp), NEGOTIATION_VERSION));
                        // Our marker makes an older controller log its own version mismatch.
                        // No TCP fallback: an old peer would talk plaintext.
                        activeControllerId = null;
                        hostSignalClient.sendAnswer(fromId, NEGOTIATION_VERSION);
                        return;
                    }
                    char[] password = hostPasswordField == null ? new char[0] : hostPasswordField.getPassword();
                    SecureSessionConfig config = new SecureSessionConfig(SecureChannelHandshake.Role.HOST,
                            fromId, hostSignalClient.getClientId(), password);
                    java.util.Arrays.fill(password, '\0');
                    hostSessionConfig = config;
                    TcpDirectConnector.ChannelGate hostGate = secureGate(config,
                            error -> appendLog(hostLogArea, describeHandshakeFailure(error)));
                    hostTcpConnector.setChannelGate(hostGate);
                    hostTcpOutboundConnector.setChannelGate(hostGate);

                    new Thread(() -> {
                        try {
                            String answer = hostIceConnector.prepare(
                                false,
                                udpChannel -> {
                                    hostTcpConnector.stop();
                                    hostTcpOutboundConnector.stop();
                                    appendLog(hostLogArea,
                                            I18n.get("remote_desktop.host_log_p2p_connected"));
                                    secureAsync(udpChannel, config,
                                            secure -> onHostSecureChannel(secure, fromId),
                                            error -> {
                                                appendLog(hostLogArea, describeHandshakeFailure(error));
                                                if (!error.getReason().isUserActionable()
                                                        && activeHostChannel == null) {
                                                    startHostTcpFallback(fromId);
                                                } else if (activeHostChannel == null) {
                                                    stopHostSession();
                                                }
                                            });
                                },
                                () -> {
                                    appendLog(hostLogArea,
                                            "UDP ICE 直连失败，开始监听 TCP 直连；"
                                                    + "不会使用中转数据通道。");
                                    startHostTcpFallback(fromId);
                                },
                                msg -> appendLog(hostLogArea, "[ICE-Host] " + msg)
                            );
                            hostIceConnector.setRemoteDescription(sdp);
                            // 先发 Answer，再开始本端 checks；对端收到凭据后会立即并行检查。
                            hostSignalClient.sendAnswer(fromId, answer);
                            hostIceConnector.startConnectivityChecks();
                        } catch (Exception ex) {
                            appendLog(hostLogArea, "初始化完整 ICE 失败: "
                                    + ex.getClass().getSimpleName() + ": " + ex.getMessage());
                            hostSignalClient.sendAnswer(fromId, NEGOTIATION_VERSION);
                            hostIceConnector.failSession("本地 ICE 初始化失败");
                        }
                    }, "Host-IceOffer").start();
                }

                @Override
                public void onIceCandidateReceived(String fromId, String candidate) {
                    if (isTcpCandidate(candidate)) {
                        if (fromId != null && fromId.equals(activeControllerId)) {
                            hostTcpOutboundConnector.addCandidate(candidate);
                        }
                    }
                }

                @Override
                public void onPeerDisconnected(String peerId) {
                    if (peerId != null && !peerId.equals(activeControllerId)) {
                        return;
                    }
                    appendLog(hostLogArea, I18n.get("remote_desktop.host_log_peer_disconnected"));
                    stopHostSession();
                }
            });

            hostSignalClient.connect();

            stopHostJoinTimer();
            final int[] hostJoinAttempts = {0};
            hostJoinTimer = new Timer(500, null);
            hostJoinTimer.addActionListener(evt -> {
                if (hostSignalClient == null || ++hostJoinAttempts[0] > MAX_JOIN_RETRIES) {
                    stopHostJoinTimer();
                    return;
                }
                if (hostSignalClient.isOpen()) {
                    String myHostId = RemoteSessionIds.generate();
                    String group = groupField.getText().trim();
                    String name = nameField.getText().trim()
                            + I18n.get("remote_desktop.host_name_suffix");

                    hostSignalClient.join(myHostId, group, name);
                    hostStatusLabel.setText(I18n.get("remote_desktop.host_status_waiting", group, myHostId));
                    hostStatusLabel.setForeground(Tokens.success());
                    appendLog(hostLogArea, I18n.get("remote_desktop.host_log_join_success", group, myHostId));
                    stopHostJoinTimer();
                }
            });
            hostJoinTimer.start();

        } catch (Exception ex) {
            appendLog(hostLogArea,
                    I18n.get("remote_desktop.host_log_connection_failed", ex.getMessage()));
            stopHostService();
        }
    }

    /**
     * Takes over an authenticated channel and asks the host user for consent.
     * Nothing reaches the input/file/terminal handlers until
     * {@link HostSessionAccess} has a grant, and only what the grant allows.
     */
    private void onHostSecureChannel(DesktopChannel channel, String controllerId) {
        if (!(channel instanceof SecureDesktopChannel)) {
            channel.close();
            return;
        }
        SecureDesktopChannel secure = (SecureDesktopChannel) channel;
        HostSessionAccess access = new HostSessionAccess(this::handleHostReceivedMessage);
        synchronized (hostSessionLock) {
            if (activeHostChannel != null) {
                appendLog(hostLogArea, I18n.get("tool.remotedesktop.host_log_busy", controllerId));
                secure.close();
                return;
            }
            activeHostChannel = secure;
            hostAccess = access;
        }
        SecureSessionConfig config = hostSessionConfig;
        if (config != null) config.destroy(); // the password is not needed once authenticated
        secure.setMessageListener(access);
        secure.setCloseListener(() -> {
            appendLog(hostLogArea, I18n.get("remote_desktop.host_log_channel_closed"));
            if (activeHostChannel == secure) stopHostSession();
        });
        if (secure.isClosed()) {
            stopHostSession();
            return;
        }
        java.net.InetSocketAddress remote = secure.remoteAddress();
        appendLog(hostLogArea, I18n.get("tool.remotedesktop.host_log_secure_ready",
                secure.getStatusDescription(), secure.getSas()));
        String name = hostPeerNames.getOrDefault(controllerId, "?");
        HostConsent.Request request = new HostConsent.Request(name, controllerId,
                remote == null ? "-" : remote.getAddress().getHostAddress() + ":" + remote.getPort(),
                secure.getSas(), secure.getStatusDescription(), secure.isPasswordUsed());
        access.requestConsent(consentStrategy, request, CONSENT_TIMEOUT_SECONDS * 1000L)
                .thenAcceptAsync(outcome -> onHostConsentDecided(secure, access, outcome, remote));
    }

    private void onHostConsentDecided(SecureDesktopChannel secure, HostSessionAccess access,
                                      HostSessionAccess.Outcome outcome,
                                      java.net.InetSocketAddress remote) {
        if (activeHostChannel != secure || hostAccess != access) return;
        if (outcome == HostSessionAccess.Outcome.GRANTED) {
            RemotePermissions granted = access.granted();
            if (remote != null) hostHandshakeLimiter.recordSuccess(remote.getAddress());
            appendLog(hostLogArea, I18n.get("tool.remotedesktop.host_log_granted", granted.toString()));
            secure.send(SessionControlMessages.grant(granted));
            startHostStreaming(secure, access);
            return;
        }
        if (outcome == HostSessionAccess.Outcome.CLOSED) return;
        String reason = outcome == HostSessionAccess.Outcome.TIMED_OUT
                ? SessionControlMessages.REASON_TIMEOUT : SessionControlMessages.REASON_DENIED;
        appendLog(hostLogArea, I18n.get("tool.remotedesktop.host_log_denied", reason));
        // UDP may drop a single record; the duplicates are harmless.
        int copies = secure.isReliable() ? 1 : 3;
        for (int i = 0; i < copies; i++) secure.send(SessionControlMessages.deny(reason));
        stopHostSession();
    }

    private void startHostStreaming(SecureDesktopChannel secure, HostSessionAccess access) {
        ScheduledExecutorService pusher = Executors.newSingleThreadScheduledExecutor(
                com.aqishi.toolbox.infra.concurrency.DaemonThreads.factory("remote-desktop-push"));
        screenPushScheduler = pusher;
        pusher.scheduleAtFixedRate(this::pushScreenFrame, 0, 75, TimeUnit.MILLISECONDS);
        // Repeat the grant so a controller on lossy UDP still learns it.
        pusher.scheduleAtFixedRate(() -> {
            if (hostAccess != access) return;
            if (secure.millisSinceLastReceive() > PEER_SILENCE_TIMEOUT_MS) {
                appendLog(hostLogArea, "No authenticated data from the controller for "
                        + PEER_SILENCE_TIMEOUT_MS / 1000 + " s; ending the session");
                stopHostSession();
                return;
            }
            secure.send(SessionControlMessages.grant(access.granted()));
        }, GRANT_REPEAT_MS, GRANT_REPEAT_MS, TimeUnit.MILLISECONDS);
        if (access.granted().has(RemotePermissions.Permission.CONTROL)) {
            SwingUtilities.invokeLater(() -> {
                if (hostAccess == access && overlayWindow == null) overlayWindow = new TransparentOverlayWindow();
            });
        }
        appendLog(hostLogArea, I18n.get("remote_desktop.host_log_channel_ready", secure.getStatusDescription()));
    }

    private void startControlTcpFallback(String targetId, Component parent) {
        java.util.concurrent.atomic.AtomicBoolean selected =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicInteger failedPaths =
                new java.util.concurrent.atomic.AtomicInteger(0);
        Consumer<DesktopChannel> connected = tcpChannel -> {
            if (!selected.compareAndSet(false, true)) {
                tcpChannel.close();
                return;
            }
            controlTcpConnector.stop();
            controlTcpListenerConnector.stop();
            controlIceConnector.stop();
            appendLog(controlLogArea, "TCP 直连成功，已切换到 P2P TCP 数据通道。");
            startControlWindow(tcpChannel, targetId);
        };
        Runnable failed = () -> {
            if (failedPaths.incrementAndGet() < 2 || selected.get()) return;
            appendLog(controlLogArea, "UDP 与双向 TCP 直连均失败，连接终止；未尝试中转数据通道。");
            SwingUtilities.invokeLater(() -> UIUtils.error(parent, "UDP 打洞和双向 TCP 直连均失败。\n"
                            + "双方都没有收到可用的公网入站路径。请查看 UPnP/NAT-PMP、"
                            + "globalIPv6 和 STUN 明细日志。", "直连失败"));
        };

        int listenPort = controlTcpListenerConnector.startListener(
                connected,
                failed,
                msg -> appendLog(controlLogArea, "[TCP-Listen] " + msg),
                controlIceConnector.getPublicAddresses());
        if (listenPort < 1) {
            failed.run();
        } else if (!selected.get()) {
            for (String ip : P2PConnector.getLocalIPv4Addresses()) {
                signalClient.sendIceCandidate(targetId,
                        "candidate:tcp-control-host 1 tcp 1518280447 "
                                + ip + " " + listenPort + " typ host");
            }
            java.net.InetSocketAddress mapped =
                    controlTcpListenerConnector.getMappedPublicAddress();
            if (mapped != null) {
                signalClient.sendIceCandidate(targetId,
                        "candidate:tcp-control-public 1 tcp 1518280446 "
                                + mapped.getHostString() + " " + mapped.getPort() + " typ srflx");
                appendLog(controlLogArea, "发布控制端已校验的 TCP 公网映射候选: "
                        + mapped.getHostString() + ":" + mapped.getPort());
            } else {
                appendLog(controlLogArea, "控制端未获得已校验的 TCP 公网映射，"
                        + "仍会主动连接被控端候选。");
            }
        }

        if (!selected.get()) {
            controlTcpConnector.startConnector(
                connected,
                failed,
                msg -> appendLog(controlLogArea, "[TCP-Connect] " + msg)
            );
        } else {
            controlTcpConnector.stop();
        }
    }

    private void startHostTcpFallback(String controllerId) {
        java.util.concurrent.atomic.AtomicBoolean selected =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicInteger failedPaths =
                new java.util.concurrent.atomic.AtomicInteger(0);
        Consumer<DesktopChannel> connected = tcpChannel -> {
            if (!selected.compareAndSet(false, true)) {
                tcpChannel.close();
                return;
            }
            hostTcpConnector.stop();
            hostTcpOutboundConnector.stop();
            hostIceConnector.stop();
            appendLog(hostLogArea, "TCP 直连成功，已切换到 P2P TCP 数据通道。");
            onHostSecureChannel(tcpChannel, controllerId);
        };
        Runnable failed = () -> {
            if (failedPaths.incrementAndGet() < 2 || selected.get()) return;
            appendLog(hostLogArea, "双向 TCP 直连等待超时；UDP 与 TCP 均失败，"
                    + "未使用中转数据通道。");
            if (activeHostChannel == null) {
                stopHostSession();
            }
        };

        int tcpPort = hostTcpConnector.startListener(
            connected,
            failed,
            msg -> appendLog(hostLogArea, "[TCP-Listen] " + msg),
            hostIceConnector.getPublicAddresses()
        );
        if (tcpPort < 1) {
            failed.run();
        } else if (!selected.get()) {
            for (String ip : P2PConnector.getLocalIPv4Addresses()) {
                hostSignalClient.sendIceCandidate(controllerId,
                        "candidate:tcp-host 1 tcp 1518280447 "
                                + ip + " " + tcpPort + " typ host");
            }
            java.net.InetSocketAddress publicAddress =
                    hostTcpConnector.getMappedPublicAddress();
            if (publicAddress != null) {
                hostSignalClient.sendIceCandidate(controllerId,
                        "candidate:tcp-public 1 tcp 1518280446 "
                                + publicAddress.getHostString()
                                + " " + publicAddress.getPort() + " typ srflx");
                appendLog(hostLogArea, "发布被控端已校验的 TCP 公网映射候选: "
                        + publicAddress.getHostString() + ":" + publicAddress.getPort());
            } else {
                appendLog(hostLogArea, "被控端未获得已校验的 TCP 公网端口映射，"
                        + "仍会主动连接控制端候选。");
            }
        }

        if (!selected.get()) {
            hostTcpOutboundConnector.startConnector(
                    connected,
                    failed,
                    msg -> appendLog(hostLogArea, "[TCP-Connect] " + msg));
        } else {
            hostTcpOutboundConnector.stop();
        }
    }

    private static boolean isTcpCandidate(String candidate) {
        if (candidate == null) return false;
        String[] parts = candidate.trim().split("\\s+");
        return parts.length > 2 && "tcp".equalsIgnoreCase(parts[2]);
    }

    private byte[] lastFrameBytes = null;

    private void pushScreenFrame() {
        HostSessionAccess access = hostAccess;
        DesktopChannel channel = activeHostChannel;
        Robot activeRobot = ensureRobot();
        if (channel == null || activeRobot == null || access == null
                || !access.granted().has(RemotePermissions.Permission.VIEW)) return;
        try {
            Rectangle bounds = hostCaptureBounds();
            BufferedImage screenImg = activeRobot.createScreenCapture(bounds);
            long sampleHash = computeSampleHash(screenImg);
            if (lastFrameBytes != null && sampleHash == lastSampleHash) return;
            BufferedImage pushImg = screenImg;
            if (bounds.width > 1920) {
                int targetW = 1920;
                int targetH = (int) (1920.0 / bounds.width * bounds.height);
                pushImg = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = pushImg.createGraphics();
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(screenImg, 0, 0, targetW, targetH, null);
                g.dispose();
            }
            byte[] imgBytes = compressImageToJpeg(pushImg, activeJpegQuality);
            lastSampleHash = sampleHash;
            if (lastFrameBytes != null && lastFrameBytes.length == imgBytes.length && java.util.Arrays.equals(lastFrameBytes, imgBytes)) {
                return;
            }

            lastFrameBytes = imgBytes;
            channel.send(new DesktopMessage(DesktopMessage.TYPE_SCREEN_FRAME, imgBytes));
        } catch (Exception ignored) {
        }
    }

    private static long computeSampleHash(BufferedImage img) {
        long h = 1125899906842597L;
        int w = img.getWidth(), ht = img.getHeight();
        for (int y = 0; y < ht; y += 32) {
            for (int x = 0; x < w; x += 32) h = h * 31L + img.getRGB(x, y);
        }
        return h ^ ((long) w << 16) ^ ht;
    }

    private void handleHostReceivedMessage(DesktopMessage msg) {
        switch (msg.getType()) {
            case DesktopMessage.TYPE_CONTROL_EVENT:
                try {
                    String jsonStr = new String(msg.getPayload(), StandardCharsets.UTF_8);
                    Map<String, Object> event = mapper.readValue(jsonStr, Map.class);
                    String type = (String) event.get("type");
                    if ("mouse".equals(type)) {
                        simulateMouse(event);
                    } else if ("key".equals(type)) {
                        simulateKeyboard(event);
                    }
                } catch (Exception e) {
                    Errors.log("模拟远程输入事件失败", e);
                }
                break;
            case DesktopMessage.TYPE_DRAWING:
                try {
                    String jsonStr = new String(msg.getPayload(), StandardCharsets.UTF_8);
                    Map<String, Object> stroke = mapper.readValue(jsonStr, Map.class);
                    String action = (String) stroke.get("action");

                    if (overlayWindow != null) {
                        if ("draw".equals(action)) {
                            double x1 = ((Number) stroke.get("x1")).doubleValue();
                            double y1 = ((Number) stroke.get("y1")).doubleValue();
                            double x2 = ((Number) stroke.get("x2")).doubleValue();
                            double y2 = ((Number) stroke.get("y2")).doubleValue();

                            int thickness = ((Number) stroke.get("thickness")).intValue();
                            Color col = Color.decode((String) stroke.get("color"));

                            SwingUtilities.invokeLater(() -> overlayWindow.addLine(x1, y1, x2, y2, col, thickness));
                        } else if ("clear".equals(action)) {
                            SwingUtilities.invokeLater(() -> overlayWindow.clearLines());
                        }
                    }
                } catch (Exception e) {
                    Errors.log("处理远程批注消息失败", e);
                }
                break;
            case DesktopMessage.TYPE_CMD_REQUEST:
                handleHostCmdRequest(msg.getPayload());
                break;
            case DesktopMessage.TYPE_FILE_TRANSFER:
                FileTransferDialog.handleFileTransferMessage(activeHostChannel, msg.getPayload(), hostFileReceivers,
                        (msgStr) -> appendLog(hostLogArea, "[FileRecv] " + msgStr));
                break;
        }
    }

    private void simulateMouse(Map<String, Object> event) {
        if (ensureRobot() == null) return;
        if (robot == null) return;
        String action = (String) event.get("action");
        Number buttonNum = (Number) event.get("button");
        int button = buttonNum != null ? buttonNum.intValue() : 0;

        double rx = ((Number) event.get("x")).doubleValue();
        double ry = ((Number) event.get("y")).doubleValue();

        Rectangle bounds = hostCaptureBounds();
        int sx = bounds.x + (int) (rx * bounds.width);
        int sy = bounds.y + (int) (ry * bounds.height);

        robot.mouseMove(sx, sy);

        int mask = 0;
        if (button == MouseEvent.BUTTON1) mask = InputEvent.BUTTON1_DOWN_MASK;
        else if (button == MouseEvent.BUTTON2) mask = InputEvent.BUTTON2_DOWN_MASK;
        else if (button == MouseEvent.BUTTON3) mask = InputEvent.BUTTON3_DOWN_MASK;

        try {
            if ("press".equals(action)) {
                if (mask != 0) robot.mousePress(mask);
            } else if ("release".equals(action)) {
                if (mask != 0) robot.mouseRelease(mask);
            } else if ("wheel".equals(action)) {
                robot.mouseWheel(button);
            }
        } catch (Exception e) {
            Errors.log("模拟远程鼠标操作失败", e);
        }
    }

    private void simulateKeyboard(Map<String, Object> event) {
        if (ensureRobot() == null) return;
        if (robot == null) return;
        String action = (String) event.get("action");
        int keyCode = ((Number) event.get("keyCode")).intValue();

        if (keyCode == KeyEvent.VK_UNDEFINED) return;

        try {
            if ("press".equals(action)) {
                robot.keyPress(keyCode);
            } else if ("release".equals(action)) {
                robot.keyRelease(keyCode);
            }
        } catch (Exception ignored) {
            Errors.ignored("模拟远程键盘事件失败，跳过该次按键", ignored);
        }
    }

    private void handleHostCmdRequest(byte[] payload) {
        try {
            Map<String, Object> req = mapper.readValue(new String(payload, StandardCharsets.UTF_8), Map.class);
            String action = (String) req.get("action");
            String sessionId = (String) req.get("sessionId");

            if ("exec".equals(action)) {
                String cmd = (String) req.get("command");
                executeHostCommand(sessionId, cmd);
            } else if ("close".equals(action)) {
                closeHostTerminalSession(sessionId);
            }
        } catch (Exception e) {
            Errors.log("处理远程终端会话指令失败", e);
        }
    }

    private void executeHostCommand(String sessionId, String command) {
        ProcessInfo pi = hostTerminalProcesses.get(sessionId);
        if (pi == null) {
            try {
                ProcessBuilder pb;
                boolean isWindows = System.getProperty("os.name").toLowerCase().contains("win");
                if (isWindows) {
                    pb = new ProcessBuilder("cmd.exe");
                } else {
                    pb = new ProcessBuilder("/bin/sh");
                }
                pb.redirectErrorStream(true);
                Process p = pb.start();

                String encoding = isWindows ? "GBK" : "UTF-8";
                BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(p.getOutputStream(), encoding));
                pi = new ProcessInfo(p, writer);
                hostTerminalProcesses.put(sessionId, pi);

                final ProcessInfo finalPi = pi;
                new Thread(() -> {
                    try (InputStream is = finalPi.process.getInputStream();
                         BufferedReader reader = new BufferedReader(new InputStreamReader(is, encoding))) {

                        char[] buf = new char[1024];
                        int len;
                        while ((len = reader.read(buf)) != -1) {
                            String output = new String(buf, 0, len);
                            sendCmdResponse(sessionId, output);
                        }
                    } catch (Exception ignored) {
                    } finally {
                        closeHostTerminalSession(sessionId);
                    }
                }, "Terminal-Reader-" + sessionId).start();

            } catch (Exception e) {
                sendCmdResponse(sessionId, I18n.get("remote_desktop.term_fail_start", e.getMessage()) + "\n");
                return;
            }
        }

        if (command != null && !command.isEmpty()) {
            try {
                pi.writer.write(command + "\n");
                pi.writer.flush();
            } catch (IOException e) {
                sendCmdResponse(sessionId,
                        I18n.get("remote_desktop.term_send_failed", e.getMessage()) + "\n");
            }
        }
    }

    private void sendCmdResponse(String sessionId, String output) {
        if (activeHostChannel == null) return;
        try {
            Map<String, Object> resp = new HashMap<>();
            resp.put("output", output);
            resp.put("sessionId", sessionId);

            byte[] jsonBytes = mapper.writeValueAsString(resp).getBytes(StandardCharsets.UTF_8);
            activeHostChannel.send(new DesktopMessage(DesktopMessage.TYPE_CMD_RESPONSE, jsonBytes));
        } catch (Exception e) {
            Errors.log("回送远程终端命令响应失败", e);
        }
    }

    private void closeHostTerminalSession(String sessionId) {
        ProcessInfo pi = hostTerminalProcesses.remove(sessionId);
        if (pi != null) {
            try {
                pi.writer.close();
            } catch (Exception ignored) {
                Errors.ignored("关闭远程终端会话输入流失败，会话已移除", ignored);
            }
            pi.process.destroyForcibly();
            appendLog(hostLogArea,
                    I18n.get("remote_desktop.term_session_terminated", sessionId));
        }
    }

    private void stopHostSession() {
        HostSessionAccess access = hostAccess;
        activeControllerId = null;
        hostAccess = null;
        if (access != null) {
            // Revoke first so nothing queued behind this call can still act.
            access.close();
        }
        SecureSessionConfig config = hostSessionConfig;
        hostSessionConfig = null;
        if (config != null) config.destroy();
        ScheduledExecutorService pusher = screenPushScheduler;
        screenPushScheduler = null;
        if (pusher != null) {
            pusher.shutdownNow();
        }

        if (overlayWindow != null) {
            final TransparentOverlayWindow toDestroy = overlayWindow;
            overlayWindow = null;
            SwingUtilities.invokeLater(() -> {
                toDestroy.destroy();
            });
        }

        for (String sessId : hostTerminalProcesses.keySet()) {
            closeHostTerminalSession(sessId);
        }

        for (FileTransferDialog.FileReceiver rec : hostFileReceivers.values()) {
            rec.close();
        }
        hostFileReceivers.clear();

        if (hostTcpConnector != null) hostTcpConnector.stop();
        if (hostTcpOutboundConnector != null) hostTcpOutboundConnector.stop();
        DesktopChannel channel;
        synchronized (hostSessionLock) { channel = activeHostChannel; activeHostChannel = null; }
        if (channel != null) channel.close();
        if (hostIceConnector != null) hostIceConnector.stop();
        lastFrameBytes = null;
        lastSampleHash = 0L;
    }

    private void stopHostService() {
        releaseHostService();
        hostStatusLabel.setText(I18n.get("remote_desktop.host_status_offline"));
        hostStatusLabel.setForeground(Tokens.mutedForeground());
        appendLog(hostLogArea, I18n.get("remote_desktop.host_log_stopped"));
    }

    /**
     * Releases host-side resources without touching a single component.
     *
     * <p>Shutdown must work even when the panel was created but never shown,
     * which is why the status label updates live in {@link #stopHostService()}
     * and not here.</p>
     */
    private void releaseHostService() {
        stopHostSession();
        stopHostJoinTimer();
        if (hostSignalClient != null) {
            hostSignalClient.close();
            hostSignalClient = null;
        }
    }

    // ==================== 选项卡3：本地信令服务 ====================
    private JComponent buildServerTab() {
        JPanel panel = tabPage();

        // 端口是四位数字，用 rowCompact 保持首选宽度，不拉满整行
        localPortField = Fields.text("21701");
        startServerBtn = Buttons.primary(I18n.get("remote_desktop.server_btn_start"));

        FormGrid form = new FormGrid(Tokens.SPACE_MD, Tokens.SPACE_SM);
        form.rowCompact(I18n.get("remote_desktop.server_port"), localPortField);

        Card config = Card.titled(I18n.get("remote_desktop.server_config_border"));
        config.setContent(form);
        config.addHeaderAction(startServerBtn);
        panel.add(config, BorderLayout.NORTH);

        serverLogArea = logArea();
        Card log = Card.flush(I18n.get("remote_desktop.server_log_border"));
        log.setContent(Fields.scroll(serverLogArea));
        panel.add(log, BorderLayout.CENTER);

        startServerBtn.addActionListener(e -> {
            if (localSignalServer != null) {
                stopLocalServer();
            } else {
                startLocalServer();
            }
        });

        return panel;
    }

    private void startLocalServer() {
        try {
            int port = Integer.parseInt(localPortField.getText().trim());
            localSignalServer = new DesktopSignalServer(port);
            localSignalServer.setLogListener(msg -> appendLog(serverLogArea, msg));
            localSignalServer.start();

            startServerBtn.setText(I18n.get("remote_desktop.server_btn_stop"));
            localPortField.setEnabled(false);
            appendLog(serverLogArea, I18n.get("remote_desktop.server_log_started", String.valueOf(port)));
        } catch (Exception ex) {
            appendLog(serverLogArea,
                    I18n.get("remote_desktop.server_start_failed", ex.getMessage()));
            localSignalServer = null;
        }
    }

    private void stopLocalServer() {
        releaseLocalServer();
        startServerBtn.setText(I18n.get("remote_desktop.server_btn_start"));
        localPortField.setEnabled(true);
    }

    /** Stops the relay server without touching a single component. */
    private void releaseLocalServer() {
        if (localSignalServer == null) {
            return;
        }
        try {
            localSignalServer.stop();
            appendLog(serverLogArea, I18n.get("remote_desktop.server_log_stopped"));
        } catch (Exception ex) {
            appendLog(serverLogArea,
                    I18n.get("remote_desktop.server_stop_failed", ex.getMessage()));
        }
        localSignalServer = null;
    }

    private void appendLog(JTextArea area, String msg) {
        if (area == null) {
            // The panel can be asked to log before its view exists; there is
            // simply nowhere to put the text yet.
            return;
        }
        SwingUtilities.invokeLater(() -> {
            area.append(msg + "\n");
            int len = area.getDocument().getLength();
            if (len > MAX_LOG_CHARS) {
                try { area.getDocument().remove(0, Math.min(len, TRIM_LOG_CHARS)); } catch (Exception ignored) {}
            }
            area.setCaretPosition(area.getDocument().getLength());
        });
    }

    private void startControlWindow(DesktopChannel channel, String peerId) {
        if (!(channel instanceof SecureDesktopChannel)) {
            // Never drive a session over an unauthenticated transport.
            if (channel != null) channel.close();
            return;
        }
        String sas = ((SecureDesktopChannel) channel).getSas();
        appendLog(controlLogArea, I18n.get("tool.remotedesktop.control_log_secure_ready", sas));
        SecureSessionConfig config = controlSessionConfig;
        if (config != null) config.destroy();
        SwingUtilities.invokeLater(() -> {
            activeControlChannel = channel;
            activeControlWindow = new RemoteControlWindow(channel, peerId, sas);
            activeControlWindow.setVisible(true);
        });
    }

    /** Wraps a raw transport and reports the outcome asynchronously (off the transport thread). */
    private void secureAsync(DesktopChannel raw, SecureSessionConfig config,
                             Consumer<SecureDesktopChannel> onReady,
                             Consumer<HandshakeException> onFailure) {
        java.net.InetSocketAddress remote = raw.remoteAddress();
        java.net.InetAddress address = remote == null ? null : remote.getAddress();
        boolean host = config.role() == SecureChannelHandshake.Role.HOST;
        if (host && !hostHandshakeLimiter.allow(address)) {
            appendLog(hostLogArea, "Refusing " + remote + ": too many failed handshakes");
            raw.close();
            return;
        }
        SecureDesktopChannel.start(raw, config).handshakeFuture().whenCompleteAsync((secure, error) -> {
            if (error == null) {
                onReady.accept(secure);
                return;
            }
            HandshakeException failure = unwrapHandshake(error);
            if (host && failure.getReason() != HandshakeException.Reason.CLOSED) {
                hostHandshakeLimiter.recordFailure(address);
            }
            onFailure.accept(failure);
        });
    }

    /** TCP gate: blocks the connector worker until the secure handshake passed. */
    private static TcpDirectConnector.ChannelGate secureGate(SecureSessionConfig config,
                                                             Consumer<HandshakeException> onFailure) {
        return raw -> {
            try {
                return SecureDesktopChannel.establish(raw, config);
            } catch (HandshakeException e) {
                onFailure.accept(e);
                throw e;
            }
        };
    }

    private static HandshakeException unwrapHandshake(Throwable error) {
        Throwable cause = error;
        while (cause instanceof java.util.concurrent.CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause instanceof HandshakeException
                ? (HandshakeException) cause
                : new HandshakeException(HandshakeException.Reason.PROTOCOL_ERROR, String.valueOf(cause));
    }

    private void onControlHandshakeFailure(HandshakeException error) {
        String message = describeHandshakeFailure(error);
        appendLog(controlLogArea, message);
        if (error.getReason().isUserActionable()) {
            // Retrying cannot fix a wrong password or a version mismatch.
            controlTcpConnector.stop();
            controlTcpListenerConnector.stop();
            controlIceConnector.stop();
            showControlError(message);
        }
    }

    private void showControlError(String message) {
        appendLog(controlLogArea, message);
        if (!controlFailureShown.compareAndSet(false, true)) return;
        SwingUtilities.invokeLater(() -> UIUtils.error(controlLogArea, message,
                I18n.get("remote_desktop.prompt_title")));
    }

    static String describeHandshakeFailure(HandshakeException error) {
        String reasonKey;
        switch (error.getReason()) {
            case INCOMPATIBLE_VERSION: reasonKey = "tool.remotedesktop.reason_version"; break;
            case AUTH_FAILED: reasonKey = "tool.remotedesktop.reason_auth"; break;
            case PASSWORD_REQUIRED: reasonKey = "tool.remotedesktop.reason_password_required"; break;
            case TIMEOUT: reasonKey = "tool.remotedesktop.reason_timeout"; break;
            case TOO_LARGE: reasonKey = "tool.remotedesktop.reason_too_large"; break;
            case CLOSED: reasonKey = "tool.remotedesktop.reason_closed"; break;
            default: reasonKey = "tool.remotedesktop.reason_protocol"; break;
        }
        return I18n.get("tool.remotedesktop.handshake_failed", I18n.get(reasonKey)) + " [" + error.getMessage() + "]";
    }

    /** Extracts the version marker from a foreign offer/answer for the error message. */
    static String describePeerVersion(String description) {
        if (description == null || description.isEmpty()) return "?";
        int colon = description.indexOf(':');
        String marker = colon > 0 ? description.substring(0, colon) : description;
        return marker.length() > 48 ? marker.substring(0, 48) : marker;
    }

    private static byte[] compressImageToJpeg(BufferedImage img, float quality) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpg");
        if (!writers.hasNext()) {
            throw new IllegalStateException(I18n.get("remote_desktop.error.no_jpeg_writer"));
        }
        ImageWriter writer = writers.next();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(baos)) {
            writer.setOutput(ios);
            ImageWriteParam param = writer.getDefaultWriteParam();
            if (param.canWriteCompressed()) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(quality);
            }
            writer.write(null, new IIOImage(img, null, null), param);
        } finally {
            writer.dispose();
        }
        return baos.toByteArray();
    }

    /**
     * Releases every socket, scheduler, and child process owned by this panel.
     *
     * <p>The shell only reaches panels through {@link ManagedResourceOwner}, so
     * wiring {@code cleanup()} to that contract is what stops the screen-push,
     * ICE, and relay threads from keeping the JVM alive after the window
     * closes. Safe to call repeatedly and from the shutdown path.</p>
     */
    @Override
    public void closeResources() {
        SecureSessionConfig controlConfig = controlSessionConfig;
        controlSessionConfig = null;
        if (controlConfig != null) controlConfig.destroy();
        DesktopChannel controlChannel = activeControlChannel;
        activeControlChannel = null;
        if (controlChannel != null) {
            try {
                controlChannel.close();
            } catch (Exception ignored) {
                // Shutdown must not fail because a peer already vanished.
            }
        }
        releaseHostService();
        stopJoinTimer();
        pendingControlTargetId = null;
        if (signalClient != null) {
            signalClient.close();
        }
        RemoteControlWindow window = activeControlWindow;
        activeControlWindow = null;
        if (window != null) {
            window.dispose();
        }
        if (controlIceConnector != null) controlIceConnector.stop();
        if (controlTcpConnector != null) controlTcpConnector.stop();
        if (controlTcpListenerConnector != null) controlTcpListenerConnector.stop();
        releaseLocalServer();
    }
}
