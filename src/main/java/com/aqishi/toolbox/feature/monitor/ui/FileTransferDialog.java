package com.aqishi.toolbox.feature.monitor.ui;

import com.aqishi.toolbox.feature.monitor.domain.ReceivedFileNames;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.DropZones;
import com.aqishi.toolbox.ui.kit.KitBorders;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.Json;

import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.FormatUtils;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import com.aqishi.toolbox.feature.monitor.domain.DesktopChannel;
import com.aqishi.toolbox.feature.monitor.domain.DesktopMessage;

/**
 * 文件传输管理及进度显示窗口。
 */
public class FileTransferDialog extends JDialog {

    /** Chunk size used by the sender; receivers only accept chunks inside the declared file. */
    static final int CHUNK_SIZE = 64 * 1024;
    /** Upper bound on simultaneously open incoming files per session. */
    static final int MAX_CONCURRENT_RECEIVES = 16;
    /** Maximum allowed file size per transfer (2 GiB). */
    static final long MAX_FILE_SIZE = 2L * 1024 * 1024 * 1024;

    private final DesktopChannel channel;
    private final ObjectMapper mapper = Json.mapper();
    private final Map<String, TransferTask> activeTasks = new ConcurrentHashMap<>();

    private JPanel tasksPanel;
    private JButton sendFileBtn;

    public FileTransferDialog(Window parent, DesktopChannel channel) {
        super(parent, I18n.get("remote_desktop.ft_title"), ModalityType.MODELESS);
        this.channel = channel;

        initComponents();
        setSize(550, 350);
        setLocationRelativeTo(parent);
    }

    private void initComponents() {
        setLayout(new BorderLayout(5, 5));

        // 顶部操作栏
        JPanel topBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 8));
        sendFileBtn = Buttons.primary(I18n.get("remote_desktop.ft_btn_send"));
        topBar.add(sendFileBtn);
        add(topBar, BorderLayout.NORTH);

        // 中部任务列表
        tasksPanel = new JPanel();
        tasksPanel.setLayout(new BoxLayout(tasksPanel, BoxLayout.Y_AXIS));
        JScrollPane scroll = new JScrollPane(tasksPanel);
        scroll.setBorder(KitBorders.lineSubtle(1, 0, 0, 0));
        add(scroll, BorderLayout.CENTER);

        DropZones.installFileDrop(scroll, paths -> {
            for (java.nio.file.Path path : paths) {
                File f = path.toFile();
                if (f.isFile()) startSendFile(f);
            }
        });
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                for (TransferTask t : activeTasks.values()) t.running = false;
            }
        });

        // 选择文件发送监听器
        sendFileBtn.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle(I18n.get("remote_desktop.ft_choose_title"));
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                File file = chooser.getSelectedFile();
                startSendFile(file);
            }
        });
    }

    /**
     * 发送端：初始化发送任务并通知接收端。
     */
    private void startSendFile(File file) {
        String fileId = UUID.randomUUID().toString();
        TransferTask task = new TransferTask(fileId, file.getName(), file.length(), true);
        task.localFile = file;
        activeTasks.put(fileId, task);

        // 添加任务UI项
        addTaskUI(task);

        // 发送 start_send 信令
        try {
            Map<String, Object> msg = new ConcurrentHashMap<>();
            msg.put("action", "start_send");
            msg.put("fileId", fileId);
            msg.put("fileName", file.getName());
            msg.put("fileSize", file.length());

            byte[] jsonBytes = mapper.writeValueAsString(msg).getBytes(StandardCharsets.UTF_8);
            byte[] payload = new byte[1 + jsonBytes.length];
            payload[0] = 0x00; // 0x00 表示 JSON 控制指令
            System.arraycopy(jsonBytes, 0, payload, 1, jsonBytes.length);

            channel.send(new DesktopMessage(DesktopMessage.TYPE_FILE_TRANSFER, payload));
            task.statusLabel.setText(I18n.get("remote_desktop.ft_waiting"));
        } catch (Exception e) {
            task.statusLabel.setText(I18n.get("remote_desktop.ft_failed", e.getMessage()));
        }
    }

    /**
     * 接收端：被控端收到 "start_send" 的静态处理辅助方法。
     */
    public static void handleFileTransferMessage(DesktopChannel channel, byte[] data, Map<String, FileReceiver> receivers, Consumer<String> log) {
        if (data == null || data.length < 1) return;
        byte subType = data[0];

        ObjectMapper mapper = Json.mapper();

        if (subType == 0x00) {
            // JSON 控制指令
            try {
                String jsonStr = new String(data, 1, data.length - 1, StandardCharsets.UTF_8);
                Map<String, Object> msg = mapper.readValue(jsonStr, Map.class);
                String action = (String) msg.get("action");
                String fileId = (String) msg.get("fileId");

                if ("start_send".equals(action)) {
                    // 对端给的名字不可信：只保留最后一段并替换非法字符，防止 ../ 写出下载目录。
                    String fileName = ReceivedFileNames.sanitize((String) msg.get("fileName"));
                    Number fileSizeNum = (Number) msg.get("fileSize");
                    long fileSize = fileSizeNum == null ? -1L : fileSizeNum.longValue();
                    if (fileSize < 0 || fileSize > MAX_FILE_SIZE || fileId == null || fileId.length() != 36
                            || receivers.size() >= MAX_CONCURRENT_RECEIVES || receivers.containsKey(fileId)) {
                        log.accept("Rejected incoming file request (invalid id/size or too many transfers)");
                        return;
                    }

                    log.accept(I18n.get("remote_desktop.ft_peer_req", fileName, FormatUtils.bytes(fileSize)));

                    // 默认静默保存在被控端下载目录
                    String userHome = System.getProperty("user.home");
                    File downloadDir = new File(userHome, "Downloads");
                    if (!downloadDir.exists()) {
                        downloadDir.mkdirs();
                    }
                    File localFile = new File(downloadDir,
                            fileName + "." + ReceivedFileNames.sanitize(fileId) + ".tmp");

                    FileReceiver receiver = new FileReceiver(fileId, fileName, fileSize, localFile);
                    receivers.put(fileId, receiver);

                    // 被控端自动同意接收
                    Map<String, Object> resp = new ConcurrentHashMap<>();
                    resp.put("action", "accept");
                    resp.put("fileId", fileId);

                    byte[] jsonBytes = mapper.writeValueAsString(resp).getBytes(StandardCharsets.UTF_8);
                    byte[] payload = new byte[1 + jsonBytes.length];
                    payload[0] = 0x00;
                    System.arraycopy(jsonBytes, 0, payload, 1, jsonBytes.length);

                    channel.send(new DesktopMessage(DesktopMessage.TYPE_FILE_TRANSFER, payload));
                    log.accept(I18n.get("remote_desktop.ft_peer_accept"));

                } else if ("complete".equals(action)) {
                    FileReceiver receiver = receivers.remove(fileId);
                    if (receiver != null) {
                        receiver.close();
                        // 重名时追加编号，不覆盖用户已有的文件。
                        File finalFile = ReceivedFileNames.uniqueTarget(
                                receiver.targetFile.getParentFile(), receiver.fileName);
                        if (receiver.targetFile.renameTo(finalFile)) {
                            log.accept(I18n.get("remote_desktop.ft_peer_success", finalFile.getAbsolutePath()));
                        } else {
                            log.accept(I18n.get("remote_desktop.ft_peer_rename_fail", receiver.targetFile.getAbsolutePath()));
                        }
                    }
                }
            } catch (Exception e) {
                log.accept("Exception in control signal: " + e.getMessage());
            }
        } else if (subType == 0x01) {
            // 二进制数据块
            try {
                if (data.length < 1 + 36 + 8 + 4) return;

                String fileId = new String(data, 1, 36, StandardCharsets.UTF_8);

                ByteBuffer buf = ByteBuffer.wrap(data, 37, 12);
                long chunkIndex = buf.getLong();
                int chunkSize = buf.getInt();

                FileReceiver receiver = receivers.get(fileId);
                if (receiver != null) {
                    if (chunkSize < 0 || chunkSize > data.length - 49) {
                        throw new IOException("chunk length exceeds message");
                    }
                    receiver.writeChunk(chunkIndex, data, 49, chunkSize);
                }
            } catch (Exception e) {
                log.accept("Exception in writing block: " + e.getMessage());
            }
        }
    }

    /**
     * 控制端：处理从被控端收到的文件指令。
     */
    public void handleControlResponse(byte[] data) {
        if (data == null || data.length < 1) return;
        byte subType = data[0];
        if (subType != 0x00) return;

        try {
            String jsonStr = new String(data, 1, data.length - 1, StandardCharsets.UTF_8);
            Map<String, Object> msg = mapper.readValue(jsonStr, Map.class);
            String action = (String) msg.get("action");
            String fileId = (String) msg.get("fileId");

            TransferTask task = activeTasks.get(fileId);
            if (task == null) return;

            if ("accept".equals(action)) {
                task.statusLabel.setText(I18n.get("remote_desktop.ft_sending"));
                new Thread(() -> sendChunksLoop(task)).start();
            }
        } catch (Exception e) {
            Errors.log("处理文件传输控制消息失败", e);
        }
    }

    private void sendChunksLoop(TransferTask task) {
        int chunkSize = 64 * 1024;
        byte[] buffer = new byte[chunkSize];
        long totalSent = 0;
        long lastTime = System.currentTimeMillis();
        long lastSent = 0;

        try (FileInputStream fis = new FileInputStream(task.localFile)) {
            int readBytes;
            long chunkIndex = 0;

            while ((readBytes = fis.read(buffer)) != -1 && task.running) {
                byte[] fileIdBytes = task.fileId.getBytes(StandardCharsets.UTF_8);
                byte[] payload = new byte[1 + 36 + 8 + 4 + readBytes];

                payload[0] = 0x01;
                System.arraycopy(fileIdBytes, 0, payload, 1, 36);

                ByteBuffer buf = ByteBuffer.allocate(12);
                buf.putLong(chunkIndex);
                buf.putInt(readBytes);
                System.arraycopy(buf.array(), 0, payload, 37, 12);

                System.arraycopy(buffer, 0, payload, 49, readBytes);

                channel.send(new DesktopMessage(DesktopMessage.TYPE_FILE_TRANSFER, payload));

                totalSent += readBytes;
                chunkIndex++;

                final long currentSent = totalSent;
                long now = System.currentTimeMillis();
                if (now - lastTime >= 500) {
                    double speed = (currentSent - lastSent) / 1024.0 / 1024.0 / ((now - lastTime) / 1000.0);
                    lastTime = now;
                    lastSent = currentSent;

                    SwingUtilities.invokeLater(() -> {
                        int pct = (int) (currentSent * 100 / task.fileSize);
                        task.progressBar.setValue(pct);
                        task.speedLabel.setText(String.format("%.2f MB/s", speed));
                    });
                }
                Thread.sleep(1);
            }

            if (task.running) {
                Map<String, Object> msg = new ConcurrentHashMap<>();
                msg.put("action", "complete");
                msg.put("fileId", task.fileId);

                byte[] jsonBytes = mapper.writeValueAsString(msg).getBytes(StandardCharsets.UTF_8);
                byte[] payload = new byte[1 + jsonBytes.length];
                payload[0] = 0x00;
                System.arraycopy(jsonBytes, 0, payload, 1, jsonBytes.length);

                channel.send(new DesktopMessage(DesktopMessage.TYPE_FILE_TRANSFER, payload));

                SwingUtilities.invokeLater(() -> {
                    task.progressBar.setValue(100);
                    task.statusLabel.setText(I18n.get("remote_desktop.ft_completed"));
                    task.speedLabel.setText("0.00 KB/s");
                });
            }

        } catch (Exception e) {
            SwingUtilities.invokeLater(() -> task.statusLabel.setText(I18n.get("remote_desktop.ft_failed", e.getMessage())));
        } finally {
            activeTasks.remove(task.fileId);
        }
    }

    private void addTaskUI(TransferTask task) {
        JPanel container = new JPanel(new BorderLayout(5, 5));
        container.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, UIManager.getColor("Component.borderColor")),
                BorderFactory.createEmptyBorder(8, 10, 8, 10)));

        JPanel infoPanel = new JPanel(new GridLayout(2, 1, 2, 2));
        JLabel nameLbl = new JLabel(task.fileName);
        nameLbl.setFont(new Font(Font.DIALOG, Font.BOLD, 13));
        JLabel sizeLbl = new JLabel(FormatUtils.bytes(task.fileSize));
        sizeLbl.setFont(new Font(Font.DIALOG, Font.PLAIN, 11));
        sizeLbl.setForeground(Tokens.mutedForeground());
        infoPanel.add(nameLbl);
        infoPanel.add(sizeLbl);
        container.add(infoPanel, BorderLayout.WEST);

        JPanel progressPanel = new JPanel(new BorderLayout(5, 2));
        task.progressBar = new JProgressBar(0, 100);
        task.progressBar.setStringPainted(true);
        progressPanel.add(task.progressBar, BorderLayout.CENTER);

        JPanel statusPanel = new JPanel(new BorderLayout());
        task.statusLabel = new JLabel(I18n.get("remote_desktop.ft_waiting"));
        task.statusLabel.setFont(new Font(Font.DIALOG, Font.PLAIN, 11));
        task.speedLabel = new JLabel("0.00 KB/s");
        task.speedLabel.setFont(new Font(Font.DIALOG, Font.PLAIN, 11));
        statusPanel.add(task.statusLabel, BorderLayout.WEST);
        statusPanel.add(task.speedLabel, BorderLayout.EAST);
        progressPanel.add(statusPanel, BorderLayout.SOUTH);

        container.add(progressPanel, BorderLayout.CENTER);

        JButton cancelBtn = new JButton(I18n.get("remote_desktop.ft_cancel_btn"));
        cancelBtn.addActionListener(e -> {
            task.running = false;
            task.statusLabel.setText(I18n.get("remote_desktop.ft_canceled"));
            cancelBtn.setEnabled(false);
        });
        container.add(cancelBtn, BorderLayout.EAST);

        tasksPanel.add(container);
        tasksPanel.revalidate();
        tasksPanel.repaint();
    }


    private static class TransferTask {
        String fileId;
        String fileName;
        long fileSize;
        boolean isSender;
        boolean running = true;
        File localFile;

        JProgressBar progressBar;
        JLabel statusLabel;
        JLabel speedLabel;

        TransferTask(String fileId, String fileName, long fileSize, boolean isSender) {
            this.fileId = fileId;
            this.fileName = fileName;
            this.fileSize = fileSize;
            this.isSender = isSender;
        }
    }

    public static class FileReceiver {
        String fileId;
        String fileName;
        long fileSize;
        File targetFile;
        java.io.RandomAccessFile raf;
        private long nextExpectedChunk = 0;

        FileReceiver(String fileId, String fileName, long fileSize, File targetFile) throws IOException {
            this.fileId = fileId;
            this.fileName = fileName;
            this.fileSize = fileSize;
            this.targetFile = targetFile;
            this.raf = new java.io.RandomAccessFile(targetFile, "rw");
        }

        synchronized void writeChunk(long index, byte[] data, int offset, int length) throws IOException {
            if (raf == null) throw new IOException("receiver closed");
            if (index != nextExpectedChunk) {
                throw new IOException("Out of order chunk");
            }
            if (index < 0 || length < 0 || length > CHUNK_SIZE || length > fileSize || index > (fileSize - length) / CHUNK_SIZE) {
                throw new IOException("Chunk exceeds declared file size");
            }
            long pos = index * CHUNK_SIZE;
            if (pos + length > fileSize) throw new IOException("Chunk exceeds declared file size");
            raf.seek(pos);
            raf.write(data, offset, length);
            nextExpectedChunk++;
        }

        synchronized void writeChunk(int index, byte[] data) throws IOException {
            if (data == null) throw new IOException("null chunk data");
            writeChunk((long) index, data, 0, data.length);
        }

        synchronized void close() {
            if (raf != null) {
                try {
                    raf.close();
                } catch (IOException ignored) {
                    Errors.ignored("关闭传输文件句柄失败", ignored);
                }
                raf = null;
            }
        }
    }
}
