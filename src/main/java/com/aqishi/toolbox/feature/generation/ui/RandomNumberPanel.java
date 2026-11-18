package com.aqishi.toolbox.feature.generation.ui;

import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tables;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.Json;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.*;
import java.util.List;

/**
 * 模拟测试数据集生成器：异步生成结构化中文测试记录，支持表格预览与 JSON / CSV / SQL / TSV 导出。
 */
public class RandomNumberPanel implements ManagedResourceOwner {

    private JSpinner countSpinner;
    private JCheckBox nameCb, phoneCb, emailCb, addrCb, idCardCb, bankCb;
    private JComboBox<String> exportFormatCombo;
    private JTable previewTable;
    private DefaultTableModel tableModel;
    private JTextArea exportOut;
    private StatusStrip statusStrip;
    private JButton genBtn;
    private volatile SwingWorker<?, ?> worker;
    private long generationTicket;

    private List<String> lastColumns = List.of();
    private List<List<String>> lastRows = List.of();

    private static final SecureRandom RANDOM = new SecureRandom();

    // ==================== 百家姓 TOP 120 ====================
    private static final String[] SURNAMES = {
        "赵","钱","孙","李","周","吴","郑","王","冯","陈","褚","卫","蒋","沈","韩","杨",
        "朱","秦","尤","许","何","吕","施","张","孔","曹","严","华","金","魏","陶","姜",
        "戚","谢","邹","喻","柏","水","窦","章","云","苏","潘","葛","奚","范","彭","郎",
        "鲁","韦","昌","马","苗","凤","花","方","俞","任","袁","柳","酆","鲍","史","唐",
        "费","廉","岑","薛","雷","贺","倪","汤","滕","殷","罗","毕","郝","邬","安","常",
        "乐","于","时","傅","皮","卞","齐","康","伍","余","元","卜","顾","孟","平","黄",
        "和","穆","萧","尹","姚","邵","湛","汪","祁","毛","禹","狄","米","贝","明","臧",
        "计","伏","成","戴","谈","宋","茅","庞"
    };

    private static final String[] GIVEN_NAMES_2 = {
        "伟","芳","娜","敏","静","丽","强","磊","军","洋","勇","艳","杰","倩","鹏",
        "宇","鑫","志","飞","斌","浩","凯","超","明","建","国","文","华","德","海",
        "峰","林","平","刚","东","辉","松","胜","婷","凡","涛","亮","波","晨","霖",
        "浩","龙","威","成","康","欢","玲","颖","丹","霞","娟","秀兰","秀英","桂英"
    };

    private static final String[] GIVEN_NAMES_1 = {
        "雪","云","梅","莲","杰","涛","峰","林","鹏","浩","龙","威","娟","玲","军"
    };

    private static final String[] PHONE_PREFIXES = {
        "130","131","132","133","134","135","136","137","138","139",
        "145","147","149",
        "150","151","152","153","155","156","157","158","159",
        "166","167",
        "170","171","172","173","175","176","177","178",
        "180","181","182","183","184","185","186","187","188","189",
        "190","191","193","195","196","197","198","199"
    };

    private static final String[] EMAIL_DOMAINS = {
        "qq.com","163.com","gmail.com","outlook.com","sina.com",
        "foxmail.com","126.com","yeah.net","hotmail.com","aliyun.com",
        "sina.cn","sohu.com","21cn.com","139.com"
    };

    private static final String[][] CITIES = {
        {"北京市","北京市","东城区","西城区","朝阳区","海淀区","丰台区","石景山区","通州区","大兴区"},
        {"上海市","上海市","浦东新区","黄浦区","徐汇区","静安区","长宁区","普陀区","杨浦区","闵行区"},
        {"广州市","广东省","天河区","越秀区","海珠区","白云区","番禺区","荔湾区","黄埔区","花都区"},
        {"深圳市","广东省","南山区","福田区","罗湖区","宝安区","龙岗区","盐田区","龙华区","坪山区"},
        {"杭州市","浙江省","西湖区","上城区","拱墅区","滨江区","萧山区","余杭区","临平区","钱塘区"},
        {"成都市","四川省","武侯区","锦江区","青羊区","金牛区","成华区","高新区","天府新区","双流区"},
        {"武汉市","湖北省","武昌区","江汉区","江岸区","硚口区","洪山区","汉阳区","青山区","东西湖区"},
        {"南京市","江苏省","鼓楼区","玄武区","秦淮区","建邺区","栖霞区","雨花台区","江宁区","浦口区"},
        {"重庆市","重庆市","渝中区","江北区","南岸区","沙坪坝区","九龙坡区","渝北区","巴南区","大渡口区"},
        {"西安市","陕西省","雁塔区","碑林区","莲湖区","新城区","未央区","长安区","灞桥区","临潼区"},
        {"天津市","天津市","和平区","河东区","河西区","南开区","河北区","红桥区","滨海新区","东丽区"},
        {"苏州市","江苏省","姑苏区","虎丘区","吴中区","相城区","吴江区","苏州工业园区","常熟市","张家港市"},
        {"长沙市","湖南省","岳麓区","芙蓉区","天心区","开福区","雨花区","望城区","长沙县","浏阳市"},
        {"郑州市","河南省","金水区","中原区","二七区","管城区","惠济区","郑东新区","高新区","经开区"},
        {"东莞市","广东省","莞城街道","东城街道","南城街道","万江街道","虎门镇","长安镇","厚街镇","塘厦镇"}
    };

    private static final String[] STREET_TYPES = {"路","大道","街","巷","弄"};
    private static final String[] BUILDING_TYPES = {"号","号院","小区","大厦","座"};

    private static final String[] ID_AREA_CODES = {
        "110101","110102","110105","110106","110107","110108","110109","110111",
        "310101","310104","310105","310106","310107","310109","310110","310112",
        "440101","440103","440104","440105","440106","440113","440114","440118",
        "440301","440303","440304","440305","440306","440307","440308","440309",
        "330101","330102","330103","330105","330106","330108","330109","330110",
        "510101","510104","510105","510106","510107","510108","510112","510113",
        "420101","420102","420103","420104","420105","420106","420111","420112",
        "320101","320102","320104","320105","320106","320111","320113","320114",
        "500101","500102","500103","500104","500105","500106","500107","500108",
        "120101","120102","120103","120104","120105","120106","120107","120108"
    };

    private static final String[][] BANK_BINS = {
        {"622202","工商银行"},{"622200","工商银行"},{"955880","工商银行"},
        {"622848","农业银行"},{"95599","农业银行"},{"622820","农业银行"},
        {"621700","建设银行"},{"622700","建设银行"},{"622168","建设银行"},
        {"601382","中国银行"},{"621661","中国银行"},{"621660","中国银行"},
        {"622580","招商银行"},{"622588","招商银行"},{"621485","招商银行"},
        {"622262","交通银行"},{"622260","交通银行"},{"405512","交通银行"},
        {"622658","邮储银行"},{"621098","邮储银行"},{"622150","邮储银行"},
        {"622908","兴业银行"},{"622909","兴业银行"},{"486497","兴业银行"},
        {"622689","中信银行"},{"622698","中信银行"},{"433669","中信银行"},
        {"622155","浦发银行"},{"622156","浦发银行"},{"984301","浦发银行"},
        {"622919","民生银行"},{"622620","民生银行"},{"415599","民生银行"}
    };

    private static final String[] ROAD_NAMES = {
        "中山","人民","解放","建设","和平","长安","朝阳","胜利",
        "新华","南京","北京","上海","广州","深圳","科技","创新",
        "发展","创业","滨江","学府","文化","花园","明珠","东门",
        "西湖","天一","春熙","中关村","陆家嘴","金融"
    };

    public JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        nameCb = Fields.check(I18n.get("gen.kit.mock.colName"), true);
        phoneCb = Fields.check(I18n.get("gen.kit.mock.colPhone"), true);
        emailCb = Fields.check(I18n.get("gen.kit.mock.colEmail"), true);
        addrCb = Fields.check(I18n.get("gen.kit.mock.colAddress"), true);
        idCardCb = Fields.check(I18n.get("gen.kit.mock.colIdCard"), true);
        bankCb = Fields.check("银行卡号", true);

        countSpinner = Fields.spinner(20, 1, 5000, 5);
        countSpinner.setEditor(new JSpinner.NumberEditor(countSpinner, "#"));
        exportFormatCombo = Fields.combo(new String[]{"JSON", "CSV", "SQL INSERT", "TSV"}, 140);

        FormGrid form = new FormGrid();
        form.fullRow(Layouts.wrapRow(nameCb, phoneCb, emailCb, addrCb, idCardCb, bankCb));
        form.row(I18n.get("gen.kit.uuid.count"), Layouts.wrapRow(countSpinner));
        form.row(I18n.get("gen.kit.mock.exportFormat"), Layouts.wrapRow(exportFormatCombo));

        genBtn = Buttons.primary(I18n.get("gen.kit.mock.generate"), WorkbenchIcons.refresh());
        JButton copyBtn = Buttons.secondary(I18n.get("gen.kit.mock.copyExport"), WorkbenchIcons.copy());
        JButton saveBtn = Buttons.secondary(I18n.get("gen.kit.mock.saveExport"), WorkbenchIcons.download());

        Card config = Card.titled(I18n.get("gen.kit.data.tabMock"));
        config.setContent(form);
        config.addHeaderAction(saveBtn);
        config.addHeaderAction(copyBtn);
        config.addHeaderAction(genBtn);

        tableModel = new DefaultTableModel();
        previewTable = new JTable(tableModel);
        Tables.style(previewTable);
        previewTable.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);

        exportOut = Fields.output(10, 48);
        exportOut.setLineWrap(false);
        Buttons.bindCopy(copyBtn, exportOut::getText, statusStrip);

        Card tableCard = Card.flush(I18n.get("gen.kit.data.tabMock"));
        tableCard.setContent(Fields.scroll(previewTable));

        Card exportCard = Card.flush("JSON / CSV / SQL");
        exportCard.setContent(CodeEditor.wrap(exportOut, true));

        JSplitPane split = Layouts.splitVertical(tableCard, exportCard, 0.55, 0.55);

        root.add(config, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        genBtn.addActionListener(e -> generateAsync());
        exportFormatCombo.addActionListener(e -> refreshExportText());
        saveBtn.addActionListener(e -> saveExportToFile(root));

        generateAsync();
        return root;
    }

    private void generateAsync() {
        List<String> fields = new ArrayList<>();
        if (nameCb.isSelected()) fields.add("name");
        if (phoneCb.isSelected()) fields.add("phone");
        if (emailCb.isSelected()) fields.add("email");
        if (addrCb.isSelected()) fields.add("addr");
        if (idCardCb.isSelected()) fields.add("idcard");
        if (bankCb.isSelected()) fields.add("bank");

        if (fields.isEmpty()) {
            statusStrip.warn(I18n.get("wechat.send.invalid"));
            return;
        }

        int count = ((Number) countSpinner.getValue()).intValue();
        long ticket = ++generationTicket;
        if (worker != null && !worker.isDone()) worker.cancel(true);
        genBtn.setEnabled(false);

        SwingWorker<List<List<String>>, Void> task = new SwingWorker<>() {
            @Override
            protected List<List<String>> doInBackground() {
                List<List<String>> rows = new ArrayList<>(count);
                for (int r = 0; r < count && !isCancelled(); r++) {
                    List<String> row = new ArrayList<>(fields.size());
                    for (String f : fields) row.add(generateField(f));
                    rows.add(row);
                }
                return rows;
            }

            @Override
            protected void done() {
                genBtn.setEnabled(true);
                if (isCancelled() || ticket != generationTicket) return;
                try {
                    lastColumns = fields;
                    lastRows = get();
                    updateTableModel();
                    refreshExportText();
                    statusStrip.success(I18n.get("tool.idtoolkit.gen.status.done", String.valueOf(lastRows.size())));
                } catch (Exception ex) {
                    statusStrip.error(Errors.describeRoot(ex));
                }
            }
        };
        worker = task;
        task.execute();
    }

    private void updateTableModel() {
        String[] headers = new String[lastColumns.size()];
        for (int i = 0; i < lastColumns.size(); i++) {
            headers[i] = fieldLabel(lastColumns.get(i));
        }
        Object[][] data = new Object[lastRows.size()][lastColumns.size()];
        for (int r = 0; r < lastRows.size(); r++) {
            List<String> row = lastRows.get(r);
            for (int c = 0; c < lastColumns.size(); c++) {
                data[r][c] = row.get(c);
            }
        }
        tableModel.setDataVector(data, headers);
    }

    private void refreshExportText() {
        if (lastRows.isEmpty() || lastColumns.isEmpty()) {
            exportOut.setText("");
            return;
        }
        String fmt = String.valueOf(exportFormatCombo.getSelectedItem());
        String text = switch (fmt) {
            case "JSON" -> formatAsJson(lastColumns, lastRows);
            case "CSV" -> formatDelimited(lastColumns, lastRows, ',');
            case "SQL INSERT" -> formatAsSql(lastColumns, lastRows);
            default -> formatDelimited(lastColumns, lastRows, '\t');
        };
        exportOut.setText(text);
        exportOut.setCaretPosition(0);
    }

    private static String formatAsJson(List<String> cols, List<List<String>> rows) {
        List<Map<String, String>> list = new ArrayList<>(rows.size());
        for (List<String> row : rows) {
            Map<String, String> item = new LinkedHashMap<>();
            for (int i = 0; i < cols.size(); i++) item.put(cols.get(i), row.get(i));
            list.add(item);
        }
        try {
            return Json.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(list);
        } catch (Exception ex) {
            return Errors.describeRoot(ex);
        }
    }

    private static String formatDelimited(List<String> cols, List<List<String>> rows, char delim) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cols.size(); i++) {
            if (i > 0) sb.append(delim);
            sb.append(escapeCsv(cols.get(i), delim));
        }
        sb.append('\n');
        for (List<String> row : rows) {
            for (int i = 0; i < row.size(); i++) {
                if (i > 0) sb.append(delim);
                sb.append(escapeCsv(row.get(i), delim));
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static String escapeCsv(String v, char delim) {
        if (delim == ',' && (v.contains(",") || v.contains("\"") || v.contains("\n"))) {
            return "\"" + v.replace("\"", "\"\"") + "\"";
        }
        return v;
    }

    private static String formatAsSql(List<String> cols, List<List<String>> rows) {
        StringBuilder sb = new StringBuilder();
        String colList = String.join(", ", cols);
        for (List<String> row : rows) {
            sb.append("INSERT INTO mock_users (").append(colList).append(") VALUES (");
            for (int i = 0; i < row.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append('\'').append(row.get(i).replace("'", "''")).append('\'');
            }
            sb.append(");\n");
        }
        return sb.toString();
    }

    private void saveExportToFile(Component parent) {
        String text = exportOut.getText();
        if (text.isEmpty()) return;
        String fmt = String.valueOf(exportFormatCombo.getSelectedItem());
        String ext = "JSON".equals(fmt) ? "json" : ("CSV".equals(fmt) ? "csv" : ("SQL INSERT".equals(fmt) ? "sql" : "tsv"));
        JFileChooser fc = new JFileChooser();
        fc.setSelectedFile(new File("mock_data." + ext));
        if (fc.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION && fc.getSelectedFile() != null) {
            try {
                Files.writeString(fc.getSelectedFile().toPath(), text, StandardCharsets.UTF_8);
                statusStrip.success(fc.getSelectedFile().getName());
            } catch (Exception ex) {
                statusStrip.error(Errors.describeRoot(ex));
            }
        }
    }

    private String fieldLabel(String field) {
        return switch (field) {
            case "name" -> I18n.get("gen.kit.mock.colName");
            case "phone" -> I18n.get("gen.kit.mock.colPhone");
            case "email" -> I18n.get("gen.kit.mock.colEmail");
            case "addr" -> I18n.get("gen.kit.mock.colAddress");
            case "idcard" -> I18n.get("gen.kit.mock.colIdCard");
            case "bank" -> "银行卡号";
            default -> field;
        };
    }

    private String generateField(String field) {
        return switch (field) {
            case "name" -> genName();
            case "phone" -> genPhone();
            case "email" -> genEmail();
            case "addr" -> genAddress();
            case "idcard" -> genIdCard();
            case "bank" -> genBankCard();
            default -> "";
        };
    }

    private String genName() {
        String sur = SURNAMES[RANDOM.nextInt(SURNAMES.length)];
        return RANDOM.nextInt(4) < 3
                ? sur + GIVEN_NAMES_2[RANDOM.nextInt(GIVEN_NAMES_2.length)]
                : sur + GIVEN_NAMES_1[RANDOM.nextInt(GIVEN_NAMES_1.length)];
    }

    private String genPhone() {
        String prefix = PHONE_PREFIXES[RANDOM.nextInt(PHONE_PREFIXES.length)];
        StringBuilder sb = new StringBuilder(prefix);
        for (int i = 0; i < 8; i++) sb.append(RANDOM.nextInt(10));
        return sb.toString();
    }

    private String genEmail() {
        String domain = EMAIL_DOMAINS[RANDOM.nextInt(EMAIL_DOMAINS.length)];
        StringBuilder local = new StringBuilder();
        int len = 5 + RANDOM.nextInt(10);
        for (int i = 0; i < len; i++) {
            local.append(RANDOM.nextBoolean() ? (char) ('a' + RANDOM.nextInt(26)) : RANDOM.nextInt(10));
        }
        if (RANDOM.nextInt(10) < 3) {
            int pos = 2 + RANDOM.nextInt(local.length() - 2);
            local.insert(pos, '.');
        }
        return local + "@" + domain;
    }

    private String genAddress() {
        int ci = RANDOM.nextInt(CITIES.length);
        String city = CITIES[ci][0];
        String province = CITIES[ci][1];
        String district = CITIES[ci][2 + RANDOM.nextInt(CITIES[ci].length - 2)];
        if (RANDOM.nextInt(10) < 3) return province + city + district;
        String street = ROAD_NAMES[RANDOM.nextInt(ROAD_NAMES.length)];
        String detail = RANDOM.nextInt(5000) + STREET_TYPES[RANDOM.nextInt(STREET_TYPES.length)];
        if (RANDOM.nextBoolean()) {
            detail += BUILDING_TYPES[RANDOM.nextInt(BUILDING_TYPES.length)];
            if (RANDOM.nextBoolean()) {
                detail += RANDOM.nextInt(30) + "单元" + (RANDOM.nextInt(30) + 1) + "室";
            }
        }
        return province + city + district + street + detail;
    }

    private String genIdCard() {
        String area = ID_AREA_CODES[RANDOM.nextInt(ID_AREA_CODES.length)];
        int year = 1970 + RANDOM.nextInt(34);
        int month = 1 + RANDOM.nextInt(12);
        int maxDay = switch (month) {
            case 2 -> (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) ? 29 : 28;
            case 4, 6, 9, 11 -> 30;
            default -> 31;
        };
        String body = area + String.format("%04d%02d%02d", year, month, 1 + RANDOM.nextInt(maxDay))
                + String.format("%03d", RANDOM.nextInt(1000));
        return body + calcIdCardCheck(body);
    }

    /** ISO 7064:1983, MOD 11-2 身份证校验码 */
    private char calcIdCardCheck(String body17) {
        int[] w = {7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2};
        char[] checkCode = {'1', '0', 'X', '9', '8', '7', '6', '5', '4', '3', '2'};
        int sum = 0;
        for (int i = 0; i < 17; i++) sum += (body17.charAt(i) - '0') * w[i];
        return checkCode[sum % 11];
    }

    private String genBankCard() {
        String[] binInfo = BANK_BINS[RANDOM.nextInt(BANK_BINS.length)];
        String bin = binInfo[0];
        int remainLen = (16 + RANDOM.nextInt(4)) - bin.length() - 1;
        StringBuilder sb = new StringBuilder(bin);
        for (int i = 0; i < remainLen; i++) sb.append(RANDOM.nextInt(10));
        sb.append(calcLuhn(sb.toString()));
        return sb.toString();
    }

    private char calcLuhn(String withoutCheck) {
        int sum = 0;
        boolean alternate = true;
        for (int i = withoutCheck.length() - 1; i >= 0; i--) {
            int n = withoutCheck.charAt(i) - '0';
            if (alternate) {
                n *= 2;
                if (n > 9) n -= 9;
            }
            sum += n;
            alternate = !alternate;
        }
        return (char) ('0' + (10 - (sum % 10)) % 10);
    }

    @Override
    public void closeResources() {
        generationTicket++;
        SwingWorker<?, ?> running = worker;
        if (running != null && !running.isDone()) {
            running.cancel(true);
        }
    }
}
