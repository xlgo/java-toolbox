package com.aqishi.toolbox.feature.security.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Badges;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.DropZones;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.KitBorders;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Timers;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.Json;
import com.aqishi.toolbox.util.JsonFormatter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.spec.X509EncodedKeySpec;
import java.text.SimpleDateFormat;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * JWT 编解码工作台：
 * 支持自动剥离 Bearer、防抖自动解析、Jackson 载荷语义徽章（alg/exp/iat/nbf）、HS256/384/512 与 RS/ES 公钥验签、
 * 以及编码页时间戳快捷填充和编解码联动。
 */
public class JwtPanel extends ToolPanel {

    private static final Map<String, String> HMAC_ALG_MAP = new LinkedHashMap<>();
    private static final Map<String, String> RSA_ALG_MAP = Map.of(
            "RS256", "SHA256withRSA",
            "RS384", "SHA384withRSA",
            "RS512", "SHA512withRSA");
    private static final Map<String, String> EC_ALG_MAP = Map.of(
            "ES256", "SHA256withECDSA",
            "ES384", "SHA384withECDSA",
            "ES512", "SHA512withECDSA");

    static {
        HMAC_ALG_MAP.put("HS256", "HmacSHA256");
        HMAC_ALG_MAP.put("HS384", "HmacSHA384");
        HMAC_ALG_MAP.put("HS512", "HmacSHA512");
    }

    private JTabbedPane mainTabs;
    private StatusStrip statusStrip;

    // 解码组件
    private JTextArea decInputArea;
    private JTextArea decHeaderArea;
    private JTextArea decPayloadArea;
    private JLabel decInfoLabel;
    private Badges.BadgeLabel algBadge;
    private Badges.BadgeLabel expBadge;
    private Badges.BadgeLabel iatBadge;
    private Badges.BadgeLabel nbfBadge;
    private JPasswordField decSecretField;
    private JCheckBox decShowSecretCheck;
    private JTextArea decPubKeyArea;
    private Timers.Debouncer decodeDebouncer;

    // 编码组件
    private JTextArea encHeaderArea;
    private JTextArea encPayloadArea;
    private JTextField encSecretField;
    private JTextArea encOutputArea;

    public JwtPanel() {
        super(ToolCatalog.JWT_CODEC);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        mainTabs = new JTabbedPane();
        mainTabs.setBorder(null);
        mainTabs.addTab("JWT 解码 (Decode)", buildDecodeTab());
        mainTabs.addTab("JWT 编码 (Encode)", buildEncodeTab());

        root.add(mainTabs, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);
        return root;
    }

    private JComponent buildDecodeTab() {
        JPanel p = tabBody();

        decInputArea = Fields.area(4, 40);
        decSecretField = Fields.password();
        decSecretField.setFont(Tokens.fontMono());

        decShowSecretCheck = Fields.check("显示", false);
        decShowSecretCheck.addActionListener(e ->
                decSecretField.setEchoChar(decShowSecretCheck.isSelected() ? (char) 0 : '•'));

        decPubKeyArea = Fields.area(2, 40);
        DropZones.installSingleFileDrop(decPubKeyArea, path -> {
            try {
                decPubKeyArea.setText(java.nio.file.Files.readString(path, StandardCharsets.UTF_8).trim());
            } catch (Exception ex) {
                statusStrip.error(Errors.describeRoot(ex));
            }
        });

        JButton decodeBtn = Buttons.primary("解码", WorkbenchIcons.play());
        JButton clearBtn = Buttons.ghost("清空", WorkbenchIcons.clear());

        FormGrid secretForm = new FormGrid();
        secretForm.row("签名密钥（验证用, 可选）：", decSecretField, decShowSecretCheck);
        secretForm.row(I18n.get("security.jwt.pubKeyLabel"), boxedScroll(decPubKeyArea));

        JPanel inputBody = Layouts.box(0, Tokens.SPACE_MD);
        inputBody.add(CodeEditor.wrap(decInputArea, false).enableFileDrop(512_000, statusStrip::error), BorderLayout.CENTER);
        inputBody.add(secretForm, BorderLayout.SOUTH);

        Card inputCard = Card.collapsible("输入 JWT (header.payload.signature)");
        inputCard.setContent(inputBody);
        inputCard.addHeaderAction(decodeBtn);
        inputCard.addHeaderAction(clearBtn);

        decHeaderArea = Fields.output(6, 30);
        decPayloadArea = Fields.output(6, 30);

        JButton copyHeaderBtn = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyHeaderBtn, decHeaderArea::getText, statusStrip);
        JButton copyPayloadBtn = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyPayloadBtn, decPayloadArea::getText, statusStrip);

        Card headerCard = Card.flush("Header (头部)");
        headerCard.addHeaderAction(copyHeaderBtn);
        headerCard.setContent(CodeEditor.wrap(decHeaderArea, false));

        Card payloadCard = Card.flush("Payload (载荷)");
        payloadCard.addHeaderAction(copyPayloadBtn);
        payloadCard.setContent(CodeEditor.wrap(decPayloadArea, false));

        algBadge = Badges.neutral("alg: -");
        expBadge = Badges.neutral(I18n.get("security.jwt.expNone"));
        iatBadge = Badges.neutral("");
        iatBadge.setVisible(false);
        nbfBadge = Badges.warning(I18n.get("security.jwt.nbfPending"));
        nbfBadge.setVisible(false);

        JPanel badgeBar = Layouts.wrapRow(Tokens.SPACE_SM, 0, algBadge, expBadge, iatBadge, nbfBadge);
        decInfoLabel = new JLabel("就绪");
        decInfoLabel.setFont(Tokens.fontBody());

        JPanel sigBody = Layouts.stack(Tokens.SPACE_SM, badgeBar, decInfoLabel);
        Card signatureCard = Card.titled("Signature (签名校验)");
        signatureCard.setContent(sigBody);

        p.add(inputCard, BorderLayout.NORTH);
        p.add(Layouts.columns(Tokens.SPACE_LG, headerCard, payloadCard), BorderLayout.CENTER);
        p.add(signatureCard, BorderLayout.SOUTH);

        decodeDebouncer = new Timers.Debouncer(200, this::doDecode);
        DocumentListener autoTrigger = new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { decodeDebouncer.trigger(); }
            @Override public void removeUpdate(DocumentEvent e) { decodeDebouncer.trigger(); }
            @Override public void changedUpdate(DocumentEvent e) { decodeDebouncer.trigger(); }
        };
        decInputArea.getDocument().addDocumentListener(autoTrigger);
        decSecretField.getDocument().addDocumentListener(autoTrigger);
        decPubKeyArea.getDocument().addDocumentListener(autoTrigger);

        decodeBtn.addActionListener(e -> doDecode());
        clearBtn.addActionListener(e -> {
            decInputArea.setText("");
            decSecretField.setText("");
            decPubKeyArea.setText("");
            decHeaderArea.setText("");
            decPayloadArea.setText("");
            decInfoLabel.setText("就绪");
            decInfoLabel.setForeground(Tokens.foreground());
            algBadge.setBadge("alg: -", Badges.Tone.NEUTRAL);
            expBadge.setBadge(I18n.get("security.jwt.expNone"), Badges.Tone.NEUTRAL);
            iatBadge.setVisible(false);
            nbfBadge.setVisible(false);
            statusStrip.clear();
        });

        decInputArea.setText("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9."
                + "eyJzdWIiOiIxMjM0NTY3ODkwIiwibmFtZSI6IkpvaG4gRG9lIiwiaWF0IjoxNTE2MjM5MDIyLCJleHAiOjI1MTYyMzkwMjJ9."
                + "SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c");
        decSecretField.setText("your-256-bit-secret");
        doDecode();

        return p;
    }

    private JComponent buildEncodeTab() {
        JPanel p = tabBody();

        encHeaderArea = Fields.area(6, 30);
        encHeaderArea.setText("{\n  \"alg\": \"HS256\",\n  \"typ\": \"JWT\"\n}");

        encPayloadArea = Fields.area(6, 30);
        encPayloadArea.setText("{\n  \"sub\": \"1234567890\",\n  \"name\": \"John Doe\",\n  \"iat\": 1516239022\n}");

        JButton nowBtn = Buttons.snug(I18n.get("security.jwt.now"));
        JButton plus1hBtn = Buttons.snug(I18n.get("security.jwt.plus1h"));
        JButton plus7dBtn = Buttons.snug(I18n.get("security.jwt.plus7d"));
        JButton plus30dBtn = Buttons.snug(I18n.get("security.jwt.plus30d"));
        nowBtn.addActionListener(e -> applyPayloadTimestamp("iat", 0));
        plus1hBtn.addActionListener(e -> applyPayloadTimestamp("exp", 3600));
        plus7dBtn.addActionListener(e -> applyPayloadTimestamp("exp", 7 * 86400L));
        plus30dBtn.addActionListener(e -> applyPayloadTimestamp("exp", 30 * 86400L));

        Card headerCard = Card.flush("编辑 Header (JSON格式)");
        headerCard.setContent(CodeEditor.wrap(encHeaderArea, false));

        Card payloadCard = Card.flush("编辑 Payload (JSON格式)");
        payloadCard.addHeaderAction(nowBtn);
        payloadCard.addHeaderAction(plus1hBtn);
        payloadCard.addHeaderAction(plus7dBtn);
        payloadCard.addHeaderAction(plus30dBtn);
        payloadCard.setContent(CodeEditor.wrap(encPayloadArea, false));

        JPanel leftPanel = Layouts.rows(Tokens.SPACE_LG, headerCard, payloadCard);

        encSecretField = Fields.mono("your-256-bit-secret");

        JButton genBtn = Buttons.primary("生成 JWT Token", WorkbenchIcons.play());
        JButton copyBtn = Buttons.ghost("复制 Token", WorkbenchIcons.copy());
        JButton sendBtn = Buttons.secondary(I18n.get("security.jwt.sendToDecode"));

        FormGrid secretForm = new FormGrid();
        secretForm.row("HMAC 密钥：", encSecretField);

        encOutputArea = Fields.output(4, 30);
        Buttons.bindCopy(copyBtn, () -> encOutputArea.getText().trim(), statusStrip);

        JPanel tokenBox = Layouts.box(0, Tokens.SPACE_XS);
        tokenBox.add(Fields.caption("生成的 JWT Token"), BorderLayout.NORTH);
        tokenBox.add(boxedScroll(encOutputArea), BorderLayout.CENTER);

        JPanel rightBody = Layouts.box(0, Tokens.SPACE_MD);
        rightBody.add(secretForm, BorderLayout.NORTH);
        rightBody.add(tokenBox, BorderLayout.CENTER);

        Card rightPanel = Card.titled("签名密钥与生成结果");
        rightPanel.setContent(rightBody);
        rightPanel.addHeaderAction(sendBtn);
        rightPanel.addHeaderAction(genBtn);
        rightPanel.addHeaderAction(copyBtn);

        p.add(Layouts.splitHorizontal(leftPanel, rightPanel, 0.5), BorderLayout.CENTER);

        genBtn.addActionListener(e -> doEncode());
        sendBtn.addActionListener(e -> {
            String token = encOutputArea.getText().trim();
            if (token.isEmpty()) {
                doEncode();
                token = encOutputArea.getText().trim();
            }
            if (!token.isEmpty()) {
                decInputArea.setText(token);
                decSecretField.setText(encSecretField.getText());
                mainTabs.setSelectedIndex(0);
                doDecode();
            }
        });

        return p;
    }

    private void applyPayloadTimestamp(String fieldName, long offsetSeconds) {
        try {
            long targetEpoch = System.currentTimeMillis() / 1000L + offsetSeconds;
            JsonNode node = Json.mapper().readTree(encPayloadArea.getText().trim());
            ObjectNode obj = node instanceof ObjectNode ? (ObjectNode) node : Json.mapper().createObjectNode();
            obj.put(fieldName, targetEpoch);
            encPayloadArea.setText(Json.prettyMapper().writeValueAsString(obj));
        } catch (Exception ex) {
            statusStrip.error(Errors.describeRoot(ex));
        }
    }

    private static JPanel tabBody() {
        JPanel panel = Layouts.box(Tokens.SPACE_LG, Tokens.SPACE_LG);
        panel.setBorder(KitBorders.padding(Tokens.SPACE_LG, 0, 0, 0));
        return panel;
    }

    private static JScrollPane boxedScroll(JTextArea area) {
        JScrollPane scroll = Fields.scroll(area);
        scroll.setBorder(KitBorders.lineSubtle(1, 1, 1, 1));
        return scroll;
    }

    private static String stripBearer(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.length() >= 7 && trimmed.substring(0, 7).equalsIgnoreCase("bearer ")) {
            return trimmed.substring(7).trim();
        }
        return trimmed;
    }

    private void doDecode() {
        String token = stripBearer(decInputArea.getText());
        if (token.isEmpty()) {
            decInfoLabel.setText("提示：请输入 JWT Token");
            decInfoLabel.setForeground(Tokens.mutedForeground());
            return;
        }

        String[] parts = token.split("\\.", -1);
        if (parts.length < 2 || parts.length > 3) {
            decInfoLabel.setText("错误：JWT 格式不正确（必须包含点 \".\" 分隔符）");
            decInfoLabel.setForeground(Tokens.danger());
            decHeaderArea.setText("");
            decPayloadArea.setText("");
            return;
        }

        try {
            byte[] headerBytes = Base64.getUrlDecoder().decode(parts[0]);
            String headerJson = new String(headerBytes, StandardCharsets.UTF_8);
            decHeaderArea.setText(JsonFormatter.pretty(headerJson));

            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            String payloadJson = new String(payloadBytes, StandardCharsets.UTF_8);
            decPayloadArea.setText(JsonFormatter.pretty(payloadJson));

            JsonNode headerNode = Json.mapper().readTree(headerJson);
            JsonNode payloadNode = Json.mapper().readTree(payloadJson);
            String alg = headerNode.path("alg").asText("");
            algBadge.setBadge(I18n.get("security.jwt.algBadge", alg.isEmpty() ? "-" : alg),
                    "none".equalsIgnoreCase(alg) ? Badges.Tone.WARNING : Badges.Tone.ACCENT);

            updateClaimBadges(payloadNode);

            String secret = new String(decSecretField.getPassword());
            String pubPem = decPubKeyArea.getText().trim();
            if (parts.length == 3 && parts[2].isEmpty()) {
                decInfoLabel.setText(decInfoLabel.getText() + I18n.get("tool.jwt.unsigned", alg));
                decInfoLabel.setForeground(Tokens.danger());
            } else if (parts.length == 3) {
                verifySignature(alg, parts, secret, pubPem);
            }
        } catch (Exception ex) {
            decHeaderArea.setText("");
            decPayloadArea.setText("");
            decInfoLabel.setText("错误：Base64/JSON 解码失败 — " + ex.getMessage());
            decInfoLabel.setForeground(Tokens.danger());
        }
    }

    private void verifySignature(String alg, String[] parts, String secret, String pubPem) {
        if (alg == null || alg.isEmpty()) {
            decInfoLabel.setText(decInfoLabel.getText() + "  |  签名验证：Header 缺少 alg 字段");
            decInfoLabel.setForeground(Tokens.danger());
            return;
        }
        try {
            String signingInput = parts[0] + "." + parts[1];
            byte[] actualSig = Base64.getUrlDecoder().decode(parts[2].replaceAll("=+$", ""));

            if (HMAC_ALG_MAP.containsKey(alg)) {
                if (secret.isEmpty()) {
                    decInfoLabel.setText(decInfoLabel.getText() + "  |  输入签名密钥可验证签名");
                    decInfoLabel.setForeground(Tokens.foreground());
                    return;
                }
                String macAlg = HMAC_ALG_MAP.get(alg);
                Mac mac = Mac.getInstance(macAlg);
                mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), macAlg));
                byte[] expected = mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
                boolean ok = MessageDigest.isEqual(expected, actualSig);
                setVerifyResult(ok, alg);
            } else if (RSA_ALG_MAP.containsKey(alg) || EC_ALG_MAP.containsKey(alg)) {
                if (pubPem.isEmpty()) {
                    decInfoLabel.setText(decInfoLabel.getText() + "  |  输入公钥 PEM 可验证签名");
                    decInfoLabel.setForeground(Tokens.foreground());
                    return;
                }
                boolean isEc = EC_ALG_MAP.containsKey(alg);
                String jcaAlg = isEc ? EC_ALG_MAP.get(alg) : RSA_ALG_MAP.get(alg);
                PublicKey pubKey = parsePublicKeyOrCert(pubPem, isEc ? "EC" : "RSA");
                Signature verifier = Signature.getInstance(jcaAlg);
                verifier.initVerify(pubKey);
                verifier.update(signingInput.getBytes(StandardCharsets.UTF_8));
                byte[] sigToVerify = isEc ? ecdsaConcatToDer(actualSig) : actualSig;
                boolean ok = verifier.verify(sigToVerify);
                setVerifyResult(ok, alg);
            } else {
                decInfoLabel.setText(decInfoLabel.getText() + "  |  签名验证：不支持的算法 " + alg);
                decInfoLabel.setForeground(Tokens.danger());
            }
        } catch (Exception ex) {
            decInfoLabel.setText(decInfoLabel.getText() + "  |  签名验证异常：" + Errors.describeRoot(ex));
            decInfoLabel.setForeground(Tokens.danger());
        }
    }

    private void setVerifyResult(boolean ok, String alg) {
        if (ok) {
            decInfoLabel.setText(decInfoLabel.getText() + "  |  ✅ 签名验证通过 (" + alg + ")");
            decInfoLabel.setForeground(Tokens.success());
        } else {
            decInfoLabel.setText(decInfoLabel.getText() + "  |  ❌ 签名验证失败 (" + alg + ")");
            decInfoLabel.setForeground(Tokens.danger());
        }
    }

    private static PublicKey parsePublicKeyOrCert(String pem, String fallbackAlg) throws Exception {
        if (pem.contains("BEGIN CERTIFICATE")) {
            byte[] der = decodePem(pem, "CERTIFICATE");
            return CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(der))
                    .getPublicKey();
        }
        byte[] spki = decodePem(pem, "PUBLIC KEY");
        return KeyFactory.getInstance(fallbackAlg).generatePublic(new X509EncodedKeySpec(spki));
    }

    private static byte[] decodePem(String pem, String type) {
        String body = pem.replaceAll("-----BEGIN [^-]+-----", "")
                .replaceAll("-----END [^-]+-----", "")
                .replaceAll("\\s+", "");
        return Base64.getDecoder().decode(body);
    }

    /** 将 JWT IEEE P1363 R||S 签名转换为 JDK ECDSA 验签要求的 ASN.1 DER SEQ(INT r, INT s) */
    private static byte[] ecdsaConcatToDer(byte[] concat) {
        if (concat.length > 0 && concat[0] == 0x30) {
            return concat;
        }
        int half = concat.length / 2;
        byte[] r = trimAndPadPositive(concat, 0, half);
        byte[] s = trimAndPadPositive(concat, half, half);
        int seqLen = 2 + r.length + 2 + s.length;
        byte[] der = new byte[(seqLen >= 128 ? 3 : 2) + seqLen];
        int pos = 0;
        der[pos++] = 0x30;
        if (seqLen >= 128) {
            der[pos++] = (byte) 0x81;
        }
        der[pos++] = (byte) seqLen;
        der[pos++] = 0x02;
        der[pos++] = (byte) r.length;
        System.arraycopy(r, 0, der, pos, r.length);
        pos += r.length;
        der[pos++] = 0x02;
        der[pos++] = (byte) s.length;
        System.arraycopy(s, 0, der, pos, s.length);
        return der;
    }

    private static byte[] trimAndPadPositive(byte[] src, int offset, int len) {
        int start = offset;
        int end = offset + len;
        while (start < end - 1 && src[start] == 0) {
            start++;
        }
        boolean needZero = (src[start] & 0x80) != 0;
        int outLen = (end - start) + (needZero ? 1 : 0);
        byte[] out = new byte[outLen];
        System.arraycopy(src, start, out, needZero ? 1 : 0, end - start);
        return out;
    }

    private void doEncode() {
        try {
            String headerJson = JsonFormatter.compact(encHeaderArea.getText().trim());
            String payloadJson = JsonFormatter.compact(encPayloadArea.getText().trim());
            String secret = encSecretField.getText();

            String headerB64 = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(headerJson.getBytes(StandardCharsets.UTF_8));
            String payloadB64 = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
            String content = headerB64 + "." + payloadB64;

            String alg = Json.mapper().readTree(headerJson).path("alg").asText("");
            String signatureB64 = "";
            if (!"none".equalsIgnoreCase(alg)) {
                String macAlg = HMAC_ALG_MAP.get(alg);
                if (macAlg == null) {
                    statusStrip.error(I18n.get("tool.jwt.encode.unsupportedAlg", alg));
                    return;
                }
                if (secret == null || secret.isEmpty()) {
                    statusStrip.error(I18n.get("tool.jwt.encode.secretRequired", alg));
                    return;
                }
                SecretKeySpec secretKey = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), macAlg);
                Mac mac = Mac.getInstance(macAlg);
                mac.init(secretKey);
                signatureB64 = Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(mac.doFinal(content.getBytes(StandardCharsets.UTF_8)));
            }

            encOutputArea.setText(content + "." + signatureB64);
            statusStrip.success(alg);
        } catch (Exception ex) {
            statusStrip.error(I18n.get("tool.jwt.encode.failed", Errors.describeRoot(ex)));
        }
    }

    private void updateClaimBadges(JsonNode payload) {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        long now = System.currentTimeMillis();

        if (payload.has("iat") && payload.get("iat").isNumber()) {
            iatBadge.setBadge(I18n.get("security.jwt.iatLabel", sdf.format(new Date(payload.get("iat").asLong() * 1000L))),
                    Badges.Tone.NEUTRAL);
            iatBadge.setVisible(true);
        } else {
            iatBadge.setVisible(false);
        }

        if (payload.has("nbf") && payload.get("nbf").isNumber() && payload.get("nbf").asLong() * 1000L > now) {
            nbfBadge.setVisible(true);
        } else {
            nbfBadge.setVisible(false);
        }

        if (payload.has("exp") && payload.get("exp").isNumber()) {
            long expMillis = payload.get("exp").asLong() * 1000L;
            String formattedDate = sdf.format(new Date(expMillis));
            if (now > expMillis) {
                expBadge.setBadge(I18n.get("security.jwt.expExpired", formattedDate), Badges.Tone.DANGER);
                decInfoLabel.setText("状态：已过期 (" + formattedDate + ")");
                decInfoLabel.setForeground(Tokens.danger());
            } else {
                long diffHours = (expMillis - now) / 3_600_000L;
                String rel = diffHours >= 24 ? (diffHours / 24) + "d" : diffHours + "h";
                expBadge.setBadge(I18n.get("security.jwt.expValid", rel), Badges.Tone.SUCCESS);
                decInfoLabel.setText("状态：有效 (" + formattedDate + ")");
                decInfoLabel.setForeground(Tokens.success());
            }
        } else {
            expBadge.setBadge(I18n.get("security.jwt.expNone"), Badges.Tone.NEUTRAL);
            decInfoLabel.setText("状态：解析成功 (未包含 exp 过期声明)");
            decInfoLabel.setForeground(Tokens.foreground());
        }
    }
}
