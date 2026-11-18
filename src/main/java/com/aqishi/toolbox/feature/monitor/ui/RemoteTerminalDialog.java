package com.aqishi.toolbox.feature.monitor.ui;

import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.KitBorders;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.Json;
import com.aqishi.toolbox.util.I18n;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.swing.*;
import javax.swing.text.DefaultCaret;
import java.awt.*;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.aqishi.toolbox.feature.monitor.domain.DesktopChannel;
import com.aqishi.toolbox.feature.monitor.domain.DesktopMessage;

/**
 * 控制端的远程命令行交互终端对话框。
 */
public class RemoteTerminalDialog extends JDialog {

    private static final int MAX_OUTPUT_CHARS = 65536;
    private static final int TRIM_OUTPUT_CHARS = 16384;

    private final DesktopChannel channel;
    private final String sessionId;
    private final ObjectMapper mapper = Json.mapper();
    private final List<String> commandHistory = new ArrayList<>();
    private int historyCursor = -1;

    private JTextArea terminalArea;
    private JTextField inputField;
    private JButton clearBtn;

    public RemoteTerminalDialog(Window parent, DesktopChannel channel) {
        super(parent, I18n.get("remote_desktop.term_title"), ModalityType.MODELESS);
        this.channel = channel;
        this.sessionId = UUID.randomUUID().toString();

        initComponents();
        setupListeners();

        setSize(700, 450);
        setLocationRelativeTo(parent);

        sendSystemCommand("");
    }

    private void initComponents() {
        setLayout(new BorderLayout(5, 5));

        terminalArea = new JTextArea();
        terminalArea.setEditable(false);
        terminalArea.setFont(Tokens.fontMono().deriveFont(Font.PLAIN, 14f));
        terminalArea.setBackground(new Color(30, 30, 30));
        terminalArea.setForeground(new Color(220, 220, 220));
        terminalArea.setLineWrap(true);
        terminalArea.setWrapStyleWord(true);
        terminalArea.setBorder(KitBorders.padding(8));

        DefaultCaret caret = (DefaultCaret) terminalArea.getCaret();
        caret.setUpdatePolicy(DefaultCaret.ALWAYS_UPDATE);

        JScrollPane scroll = new JScrollPane(terminalArea);
        scroll.setBorder(KitBorders.lineSubtle(1, 0, 1, 0));
        add(scroll, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(Tokens.SPACE_XS, Tokens.SPACE_XS));
        bottom.setBorder(KitBorders.padding(8, 10, 8, 10));

        JLabel promptLabel = Fields.label("CMD > ");
        promptLabel.setFont(Tokens.fontMono().deriveFont(Font.BOLD, 14f));
        bottom.add(promptLabel, BorderLayout.WEST);

        inputField = Fields.mono("");
        bottom.add(inputField, BorderLayout.CENTER);

        clearBtn = Buttons.secondary(I18n.get("remote_desktop.term_clear"));
        bottom.add(clearBtn, BorderLayout.EAST);

        add(bottom, BorderLayout.SOUTH);
    }

    private void setupListeners() {
        inputField.addActionListener(e -> {
            String cmd = inputField.getText().trim();
            if (!cmd.isEmpty()) {
                if (commandHistory.isEmpty() || !commandHistory.get(commandHistory.size() - 1).equals(cmd)) {
                    commandHistory.add(cmd);
                }
                historyCursor = commandHistory.size();
                appendOutput("> " + cmd + "\n");
                sendSystemCommand(cmd);
                inputField.setText("");
            }
        });

        inputField.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (commandHistory.isEmpty()) return;
                if (e.getKeyCode() == KeyEvent.VK_UP) {
                    if (historyCursor > 0) historyCursor--;
                    inputField.setText(commandHistory.get(historyCursor));
                    e.consume();
                } else if (e.getKeyCode() == KeyEvent.VK_DOWN) {
                    if (historyCursor < commandHistory.size() - 1) {
                        historyCursor++;
                        inputField.setText(commandHistory.get(historyCursor));
                    } else {
                        historyCursor = commandHistory.size();
                        inputField.setText("");
                    }
                    e.consume();
                }
            }
        });

        clearBtn.addActionListener(e -> terminalArea.setText(""));

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                sendCloseTerminalRequest();
            }
        });
    }

    public void handleCmdResponse(Map<String, Object> resp) {
        String output = (String) resp.get("output");
        if (output != null) {
            appendOutput(output);
        }
    }

    private void appendOutput(String text) {
        SwingUtilities.invokeLater(() -> {
            terminalArea.append(text);
            int len = terminalArea.getDocument().getLength();
            if (len > MAX_OUTPUT_CHARS) {
                try {
                    terminalArea.getDocument().remove(0, Math.min(len, TRIM_OUTPUT_CHARS));
                } catch (Exception ignored) {
                    // 截断日志失败不影响终端继续输出
                }
            }
            terminalArea.setCaretPosition(terminalArea.getDocument().getLength());
        });
    }

    private void sendSystemCommand(String cmd) {
        try {
            Map<String, Object> req = new HashMap<>();
            req.put("action", "exec");
            req.put("command", cmd);
            req.put("sessionId", sessionId);

            byte[] payload = mapper.writeValueAsString(req).getBytes(StandardCharsets.UTF_8);
            channel.send(new DesktopMessage(DesktopMessage.TYPE_CMD_REQUEST, payload));
        } catch (Exception e) {
            appendOutput(I18n.get("remote_desktop.term_send_fail", e.getMessage()) + "\n");
        }
    }

    private void sendCloseTerminalRequest() {
        try {
            Map<String, Object> req = new HashMap<>();
            req.put("action", "close");
            req.put("sessionId", sessionId);

            byte[] payload = mapper.writeValueAsString(req).getBytes(StandardCharsets.UTF_8);
            channel.send(new DesktopMessage(DesktopMessage.TYPE_CMD_REQUEST, payload));
        } catch (Exception ignored) {
            Errors.ignored("发送终端关闭指令失败，对端会因连接断开自行回收", ignored);
        }
    }
}
