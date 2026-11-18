package com.aqishi.toolbox.feature.network.ssh.ui;

import com.aqishi.toolbox.feature.network.ssh.domain.SshConnectionConfig;
import com.aqishi.toolbox.feature.network.ssh.domain.SshSecurityUtils;
import com.aqishi.toolbox.feature.network.ssh.infra.SshConfigStore;
import com.aqishi.toolbox.feature.network.ssh.infra.SshSessionInstance;
import com.aqishi.toolbox.infra.secrets.SecretPrompter;
import com.aqishi.toolbox.infra.secrets.SecretStore;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.ui.secrets.SwingSecretPrompter;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;

/**
 * SSH 服务器连接配置编辑对话框：按私钥来源动态显隐输入区，并以可取消的后台任务执行连接测试。
 */
public class SshConfigDialog extends JDialog {

    private final SshConnectionConfig config;
    private boolean saved = false;

    private final JTextField nameField;
    private final JTextField groupField;
    private final JTextField hostField;
    private final JSpinner portSpinner;
    private final JTextField usernameField;

    private final JComboBox<SshConnectionConfig.AuthType> authTypeCombo;
    private final JPasswordField passwordField;

    private final JPanel keyPanel;
    private final JComboBox<SshConnectionConfig.KeySource> keySourceCombo;
    private final JTextField keyPathField;
    private final JTextArea keyContentArea;
    private final JPasswordField passphraseField;

    private final JSpinner timeoutSpinner;
    private final JSpinner keepAliveSpinner;
    private final JCheckBox autoReconnectCheck;
    private final JTextArea remarksArea;

    private final JButton testBtn;
    private final StatusStrip statusStrip;
    private volatile SwingWorker<Boolean, Void> testWorker;
    private volatile SshSessionInstance activeTestSession;

    public SshConfigDialog(Window owner, SshConnectionConfig existingConfig) {
        super(owner, I18n.get(existingConfig == null ? "tool.ssh.dialog.addTitle" : "tool.ssh.dialog.editTitle"),
                ModalityType.APPLICATION_MODAL);
        this.config = existingConfig != null ? existingConfig.clone() : new SshConnectionConfig();

        setSize(560, 680);
        setLocationRelativeTo(owner);
        setLayout(new BorderLayout(Tokens.SPACE_SM, Tokens.SPACE_SM));

        JTabbedPane tabbedPane = new JTabbedPane();
        tabbedPane.setFont(Tokens.fontSectionTitle());

        // 1. 基本连接信息页
        JPanel basicPanel = new JPanel(new BorderLayout());
        basicPanel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));

        FormGrid form = new FormGrid();
        nameField = Fields.text(config.getName());
        groupField = Fields.text(config.getGroup());
        hostField = Fields.text(config.getHost());
        portSpinner = Fields.spinner(config.getPort(), 1, 65535, 1);
        usernameField = Fields.text(config.getUsername());

        form.row(I18n.get("tool.ssh.field.name"), nameField);
        form.row(I18n.get("tool.ssh.field.group"), groupField);
        form.row(I18n.get("tool.ssh.field.host"), hostField);
        form.rowCompact(I18n.get("tool.ssh.field.port"), portSpinner);
        form.row(I18n.get("tool.ssh.field.user"), usernameField);

        authTypeCombo = new JComboBox<>(SshConnectionConfig.AuthType.values());
        authTypeCombo.setSelectedItem(config.getAuthType());
        form.row(I18n.get("tool.ssh.field.auth"), authTypeCombo);

        JPanel passwordPanel = new JPanel(new BorderLayout(4, 4));
        passwordField = Fields.password();
        passwordField.setText(config.resolvedPassword());
        passwordPanel.add(passwordField, BorderLayout.NORTH);

        keyPanel = new JPanel();
        keyPanel.setLayout(new BoxLayout(keyPanel, BoxLayout.Y_AXIS));

        JPanel keySourceBox = new JPanel(new BorderLayout(Tokens.SPACE_XS, 0));
        keySourceCombo = new JComboBox<>(SshConnectionConfig.KeySource.values());
        keySourceCombo.setSelectedItem(config.getKeySource());
        keySourceBox.add(Fields.caption(I18n.get("tool.ssh.field.keySource")), BorderLayout.WEST);
        keySourceBox.add(keySourceCombo, BorderLayout.CENTER);

        JPanel keyPathBox = new JPanel(new BorderLayout(Tokens.SPACE_XS, 0));
        keyPathField = Fields.text(config.getKeyPath());
        JButton browseKeyBtn = Buttons.secondary(I18n.get("tool.ssh.btn.browse"));
        browseKeyBtn.addActionListener(e -> chooseKeyFile());
        keyPathBox.add(keyPathField, BorderLayout.CENTER);
        keyPathBox.add(browseKeyBtn, BorderLayout.EAST);

        keyContentArea = Fields.area(4, 30);
        keyContentArea.setFont(Tokens.fontMono());
        keyContentArea.setText(config.getKeyContent());
        JComponent keyScroll = CodeEditor.wrap(keyContentArea);

        JPanel passphraseBox = new JPanel(new BorderLayout(Tokens.SPACE_XS, 0));
        passphraseField = Fields.password();
        passphraseField.setText(config.resolvedPassphrase());
        passphraseBox.add(Fields.caption(I18n.get("tool.ssh.field.passphrase")), BorderLayout.WEST);
        passphraseBox.add(passphraseField, BorderLayout.CENTER);

        keyPanel.add(keySourceBox);
        keyPanel.add(Box.createVerticalStrut(6));
        keyPanel.add(keyPathBox);
        keyPanel.add(Box.createVerticalStrut(6));
        keyPanel.add(keyScroll);
        keyPanel.add(Box.createVerticalStrut(6));
        keyPanel.add(passphraseBox);

        Runnable syncKeySource = () -> {
            boolean useFile = keySourceCombo.getSelectedItem() != SshConnectionConfig.KeySource.TEXT_CONTENT;
            keyPathBox.setVisible(useFile);
            keyScroll.setVisible(!useFile);
            keyPanel.revalidate();
            keyPanel.repaint();
        };
        keySourceCombo.addActionListener(e -> syncKeySource.run());
        syncKeySource.run();

        JPanel authCard = new JPanel(new CardLayout());
        authCard.add(passwordPanel, "PASSWORD");
        authCard.add(keyPanel, "PRIVATE_KEY");
        CardLayout cardLayout = (CardLayout) authCard.getLayout();
        authTypeCombo.addActionListener(e -> {
            SshConnectionConfig.AuthType sel = (SshConnectionConfig.AuthType) authTypeCombo.getSelectedItem();
            cardLayout.show(authCard, sel == SshConnectionConfig.AuthType.PASSWORD ? "PASSWORD" : "PRIVATE_KEY");
        });
        cardLayout.show(authCard, config.getAuthType() == SshConnectionConfig.AuthType.PASSWORD ? "PASSWORD" : "PRIVATE_KEY");

        form.row(I18n.get("tool.ssh.field.credentials"), authCard);
        basicPanel.add(Fields.scrollVertical(form), BorderLayout.CENTER);
        tabbedPane.addTab(I18n.get("tool.ssh.tab.basic"), basicPanel);

        // 2. 高级参数配置页
        JPanel advPanel = new JPanel(new BorderLayout());
        advPanel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        FormGrid advForm = new FormGrid();
        timeoutSpinner = Fields.spinner(config.getConnectTimeoutMs() / 1000, 1, 120, 1);
        keepAliveSpinner = Fields.spinner(config.getKeepAliveSec(), 0, 300, 5);
        autoReconnectCheck = new JCheckBox(I18n.get("tool.ssh.field.autoReconnect"), config.isAutoReconnect());
        remarksArea = Fields.area(4, 30);
        remarksArea.setText(config.getRemarks());

        advForm.rowCompact(I18n.get("tool.ssh.field.timeoutSec"), timeoutSpinner);
        advForm.rowCompact(I18n.get("tool.ssh.field.keepAliveSec"), keepAliveSpinner);
        advForm.row(I18n.get("tool.ssh.field.reconnect"), autoReconnectCheck);
        advForm.row(I18n.get("tool.ssh.field.remarks"), Fields.scroll(remarksArea));

        advPanel.add(advForm, BorderLayout.CENTER);
        tabbedPane.addTab(I18n.get("tool.ssh.tab.advanced"), advPanel);

        add(tabbedPane, BorderLayout.CENTER);

        // 3. 底部状态条与操作栏
        statusStrip = new StatusStrip();
        testBtn = Buttons.secondary(I18n.get("tool.ssh.btn.testConn"));
        testBtn.addActionListener(e -> toggleTestConnection());
        JButton cancelBtn = Buttons.secondary(I18n.get("tool.ssh.btn.cancel"));
        cancelBtn.addActionListener(e -> cancelAndDispose());
        JButton saveBtn = Buttons.primary(I18n.get("tool.ssh.btn.save"));
        saveBtn.addActionListener(e -> saveConfig());

        JPanel actionRow = Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS, testBtn, cancelBtn, saveBtn);
        JPanel bottomWrap = Layouts.box(0, Tokens.SPACE_XS);
        bottomWrap.setBorder(BorderFactory.createEmptyBorder(0, Tokens.SPACE_MD, Tokens.SPACE_SM, Tokens.SPACE_MD));
        bottomWrap.add(statusStrip, BorderLayout.NORTH);
        bottomWrap.add(actionRow, BorderLayout.EAST);
        add(bottomWrap, BorderLayout.SOUTH);

        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                cancelTest();
            }
        });
    }

    private void chooseKeyFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(I18n.get("tool.ssh.chooseKey.title"));
        if (keyPathField.getText() != null && !keyPathField.getText().trim().isEmpty()) {
            chooser.setSelectedFile(new File(keyPathField.getText().trim()));
        }
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION && chooser.getSelectedFile() != null) {
            keyPathField.setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    private SshConnectionConfig buildFromForm() {
        SshConnectionConfig current = config.clone();
        applyFormTo(current);
        return current;
    }

    private void applyFormTo(SshConnectionConfig target) {
        target.setName(nameField.getText().trim());
        target.setGroup(groupField.getText().trim());
        target.setHost(hostField.getText().trim());
        target.setPort((Integer) portSpinner.getValue());
        target.setUsername(usernameField.getText().trim());

        SshConnectionConfig.AuthType authType = (SshConnectionConfig.AuthType) authTypeCombo.getSelectedItem();
        target.setAuthType(authType);
        if (authType == SshConnectionConfig.AuthType.PASSWORD) {
            target.setEncryptedPassword(SshSecurityUtils.encrypt(new String(passwordField.getPassword())));
        } else {
            target.setKeySource((SshConnectionConfig.KeySource) keySourceCombo.getSelectedItem());
            target.setKeyPath(keyPathField.getText().trim());
            target.setKeyContent(keyContentArea.getText().trim());
            target.setEncryptedPassphrase(SshSecurityUtils.encrypt(new String(passphraseField.getPassword())));
        }
        target.setConnectTimeoutMs(((Number) timeoutSpinner.getValue()).intValue() * 1000);
        target.setKeepAliveSec(((Number) keepAliveSpinner.getValue()).intValue());
        target.setAutoReconnect(autoReconnectCheck.isSelected());
        target.setRemarks(remarksArea.getText());
    }

    private void toggleTestConnection() {
        if (testWorker != null && !testWorker.isDone()) {
            cancelTest();
            statusStrip.warn(I18n.get("tool.ssh.testCancelled"));
            return;
        }
        SshConnectionConfig cfg = buildFromForm();
        if (cfg.getHost() == null || cfg.getHost().isEmpty()) {
            statusStrip.warn(I18n.get("tool.ssh.warn.hostRequired"));
            return;
        }
        testBtn.setText(I18n.get("network.kit.cancel"));
        statusStrip.info(I18n.get("tool.ssh.testing"));

        SwingWorker<Boolean, Void> worker = new SwingWorker<>() {
            private String errorMessage;

            @Override
            protected Boolean doInBackground() {
                SshSessionInstance session = SshSessionInstance.forConnectionTest(
                        cfg, SshHostKeyPrompts.dialogs(SshConfigDialog.this));
                activeTestSession = session;
                try {
                    boolean ok = session.connectSync();
                    errorMessage = session.getLastErrorMessage();
                    return ok;
                } finally {
                    session.close();
                    activeTestSession = null;
                }
            }

            @Override
            protected void done() {
                if (testWorker != this) {
                    return;
                }
                testWorker = null;
                testBtn.setText(I18n.get("tool.ssh.btn.testConn"));
                if (isCancelled()) {
                    return;
                }
                try {
                    if (Boolean.TRUE.equals(get())) {
                        statusStrip.success(I18n.get("tool.ssh.testSuccess"));
                    } else {
                        statusStrip.error(I18n.get("tool.ssh.testFailed", errorMessage));
                    }
                } catch (Exception ex) {
                    statusStrip.error(I18n.get("tool.ssh.testFailed", ex.getMessage()));
                }
            }
        };
        testWorker = worker;
        worker.execute();
    }

    private void cancelTest() {
        SwingWorker<Boolean, Void> worker = testWorker;
        testWorker = null;
        if (worker != null) {
            worker.cancel(true);
        }
        SshSessionInstance session = activeTestSession;
        activeTestSession = null;
        if (session != null) {
            session.close();
        }
        testBtn.setText(I18n.get("tool.ssh.btn.testConn"));
    }

    private void cancelAndDispose() {
        cancelTest();
        dispose();
    }

    private void saveConfig() {
        if (hostField.getText().trim().isEmpty()) {
            statusStrip.warn(I18n.get("tool.ssh.warn.hostRequired"));
            return;
        }
        if (usernameField.getText().trim().isEmpty()) {
            statusStrip.warn(I18n.get("tool.ssh.warn.userRequired"));
            return;
        }
        applyFormTo(this.config);
        if (!prepareCredentialStorage()) return;
        cancelTest();
        this.saved = true;
        dispose();
    }

    private boolean prepareCredentialStorage() {
        SecretStore store = SshConfigStore.getInstance().secretStore();
        SecretStore.Status status = store.status();
        if (status == SecretStore.Status.DISABLED) return true;
        if (!config.hasLocalSecrets()) {
            if (status == SecretStore.Status.UNLOCKED) config.setSecretStored(false);
            return true;
        }
        if (status == SecretStore.Status.UNLOCKED) return true;
        SecretPrompter.Answer answer = new SwingSecretPrompter(() -> this)
                .askBeforeSave(config.toString(), status);
        switch (answer.kind()) {
            case UNLOCK:
                setEnabled(false);
                store.unlock(answer.value()).whenComplete((ignored, error) ->
                        SwingUtilities.invokeLater(() -> {
                            setEnabled(true);
                            if (error != null) {
                                UIUtils.error(this, I18n.get("secrets.unlock.failed"));
                                return;
                            }
                            cancelTest();
                            this.saved = true;
                            dispose();
                        }));
                return false;
            case SKIP_SECRET:
                config.clearLocalSecrets();
                config.setSecretStored(false);
                config.applyVaultSecrets(null);
                return true;
            default:
                answer.wipe();
                return false;
        }
    }

    public boolean isSaved() {
        return saved;
    }

    public SshConnectionConfig getConfig() {
        return config;
    }
}
