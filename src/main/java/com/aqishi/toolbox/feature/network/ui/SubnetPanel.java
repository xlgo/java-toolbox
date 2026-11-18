package com.aqishi.toolbox.feature.network.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * IPv4 子网计算器面板。
 *
 * <p>支持 CIDR（如 {@code 192.168.1.100/24}）与点分十进制掩码（如 {@code 192.168.1.100/255.255.255.0}）
 * 输入，支持回车与防抖实时计算，提供结构化结果表与一键复制。</p>
 */
public class SubnetPanel extends ToolPanel implements ManagedResourceOwner {

    private Timers.Debouncer debouncer;

    public SubnetPanel() {
        super(ToolCatalog.SUBNET_CALC);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        StatusStrip statusStrip = new StatusStrip();

        JTextField input = Fields.mono("192.168.1.100/24");
        input.putClientProperty("JTextField.placeholderText", "192.168.1.100/24  |  10.0.0.1/255.255.0.0");

        JButton calcBtn = Buttons.primary(I18n.get("devtools.run"), WorkbenchIcons.play());

        FormGrid form = new FormGrid();
        form.row("IP / CIDR / Mask", input);

        Card config = Card.collapsible(I18n.get("tool.subnet.calc"));
        config.addHeaderAction(calcBtn);
        config.setContent(form);

        DefaultTableModel model = new DefaultTableModel(new Object[]{
                I18n.get("network.kit.subnet.field"),
                I18n.get("network.kit.subnet.value"),
                "Binary"
        }, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable table = new JTable(model);
        Tables.style(table);
        table.setFont(Tokens.fontMono());
        table.getColumnModel().getColumn(0).setPreferredWidth(180);
        table.getColumnModel().getColumn(1).setPreferredWidth(220);
        table.getColumnModel().getColumn(2).setPreferredWidth(320);

        JTextArea out = Fields.output(8, 60);
        JButton copyBtn = Buttons.snug(I18n.get("network.kit.subnet.copyAll"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyBtn, out::getText, statusStrip);

        Card result = Card.flush(I18n.get("devtools.output"));
        result.addHeaderAction(copyBtn);
        result.setContent(Layouts.splitVertical(
                Fields.scroll(table), CodeEditor.wrap(out, false), 0.58, 0.58));

        root.add(config, BorderLayout.NORTH);
        root.add(result, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        Runnable compute = () -> {
            Calculation calc = calculate(input.getText());
            model.setRowCount(0);
            if (!calc.valid()) {
                out.setText(calc.summary());
                statusStrip.error(calc.summary());
                return;
            }
            for (String[] row : calc.rows()) {
                model.addRow(row);
            }
            out.setText(calc.summary());
            out.setCaretPosition(0);
            statusStrip.success("CIDR " + calc.cidr());
        };

        debouncer = new Timers.Debouncer(180, compute);
        calcBtn.addActionListener(e -> {
            debouncer.cancel();
            compute.run();
        });
        input.addActionListener(e -> {
            debouncer.cancel();
            compute.run();
        });
        input.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { debouncer.trigger(); }
            @Override public void removeUpdate(DocumentEvent e) { debouncer.trigger(); }
            @Override public void changedUpdate(DocumentEvent e) { debouncer.trigger(); }
        });

        compute.run();
        return root;
    }

    private record Calculation(boolean valid, String cidr, List<String[]> rows, String summary) {
    }

    private Calculation calculate(String raw) {
        if (raw == null || raw.isBlank()) {
            return new Calculation(false, "", List.of(), "IP/CIDR required (e.g. 192.168.1.1/24)");
        }
        try {
            String trimmed = raw.trim();
            String[] parts;
            if (trimmed.contains("/")) {
                parts = trimmed.split("/");
            } else {
                parts = trimmed.split("\\s+");
            }
            if (parts.length != 2) {
                return new Calculation(false, "", List.of(), "Invalid format: use IP/CIDR or IP/Mask (e.g. 192.168.1.1/24)");
            }
            String ipStr = parts[0].trim();
            String maskPart = parts[1].trim();

            long ip = parseIpv4(ipStr);
            int prefix;
            long mask;
            if (maskPart.contains(".")) {
                mask = parseIpv4(maskPart);
                prefix = prefixFromMask(mask);
            } else {
                prefix = Integer.parseInt(maskPart);
                if (prefix < 0 || prefix > 32) {
                    return new Calculation(false, "", List.of(), "Invalid CIDR prefix: must be 0..32");
                }
                mask = prefix == 0 ? 0L : ((0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL);
            }

            long wildcard = (~mask) & 0xFFFFFFFFL;
            long network = ip & mask;
            long broadcast = network | wildcard;

            long firstIp = network + 1;
            long lastIp = broadcast - 1;
            long totalHosts = broadcast - network - 1;
            if (prefix == 31) {
                firstIp = network;
                lastIp = broadcast;
                totalHosts = 2;
            } else if (prefix == 32) {
                firstIp = ip;
                lastIp = ip;
                totalHosts = 1;
            }

            String cidr = toIpStr(network) + "/" + prefix;
            String hostRange = prefix == 32 ? toIpStr(firstIp) : (toIpStr(firstIp) + " - " + toIpStr(lastIp));

            List<String[]> rows = new ArrayList<>();
            rows.add(new String[]{"IP / CIDR", ipStr + "/" + prefix, toBinaryStr(ip)});
            rows.add(new String[]{"Network ID", toIpStr(network), toBinaryStr(network)});
            rows.add(new String[]{"Subnet Mask", toIpStr(mask), toBinaryStr(mask)});
            rows.add(new String[]{"Wildcard Mask", toIpStr(wildcard), toBinaryStr(wildcard)});
            rows.add(new String[]{"Broadcast ID", toIpStr(broadcast), toBinaryStr(broadcast)});
            rows.add(new String[]{"Host Range", hostRange, ""});
            rows.add(new String[]{"Usable Hosts", String.valueOf(totalHosts), ""});

            StringBuilder sb = new StringBuilder();
            for (String[] row : rows) {
                sb.append(String.format("%-16s %-32s %s%n", row[0] + ":", row[1], row[2]));
            }
            return new Calculation(true, cidr, rows, sb.toString().trim());
        } catch (NumberFormatException e) {
            return new Calculation(false, "", List.of(), "Invalid numeric field in IP or mask");
        } catch (IllegalArgumentException e) {
            return new Calculation(false, "", List.of(), e.getMessage());
        }
    }

    private static long parseIpv4(String ipStr) {
        String[] octets = ipStr.split("\\.", -1);
        if (octets.length != 4) {
            throw new IllegalArgumentException("Invalid IPv4 address: " + ipStr);
        }
        long ip = 0;
        for (int i = 0; i < 4; i++) {
            int b = Integer.parseInt(octets[i].trim());
            if (b < 0 || b > 255) {
                throw new IllegalArgumentException("IPv4 octet out of range 0..255: " + b);
            }
            ip |= ((long) b) << (24 - i * 8);
        }
        return ip;
    }

    private static int prefixFromMask(long mask) {
        long seenZero = 0;
        int ones = 0;
        for (int bit = 31; bit >= 0; bit--) {
            boolean isOne = ((mask >> bit) & 1L) == 1L;
            if (isOne) {
                if (seenZero == 1) {
                    throw new IllegalArgumentException("Non-contiguous subnet mask: " + toIpStr(mask));
                }
                ones++;
            } else {
                seenZero = 1;
            }
        }
        return ones;
    }

    private static String toIpStr(long ip) {
        return ((ip >> 24) & 0xFF) + "." +
                ((ip >> 16) & 0xFF) + "." +
                ((ip >> 8) & 0xFF) + "." +
                (ip & 0xFF);
    }

    private static String toBinaryStr(long val) {
        StringBuilder sb = new StringBuilder();
        for (int i = 24; i >= 0; i -= 8) {
            String b = Long.toBinaryString((val >> i) & 0xFF);
            while (b.length() < 8) b = "0" + b;
            sb.append(b);
            if (i > 0) sb.append(".");
        }
        return sb.toString();
    }

    @Override
    public void closeResources() {
        if (debouncer != null) {
            debouncer.cancel();
        }
    }
}
