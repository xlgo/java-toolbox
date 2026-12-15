package com.aqishi.toolbox.ui.kit;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.border.Border;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDragEvent;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.dnd.DropTargetEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * 通用文件拖放与剪贴板图片粘贴安装工具。
 *
 * <p>拖入悬停时在目标组件边缘呈现高亮提示框，不篡改既有 {@link javax.swing.TransferHandler} 的文本粘贴逻辑，
 * 或在纯展示区上透明附加文件/图像拖放能力。</p>
 */
public final class DropZones {

    private static final String PROP_ORIGINAL_BORDER = "toolbox.drop.originalBorder";
    private static final String PROP_ACTIVE = "toolbox.drop.active";

    private DropZones() {
    }

    /** 为任意组件挂载文件/目录拖放处理 */
    public static void installFileDrop(JComponent target, Consumer<List<Path>> handler) {
        if (java.awt.GraphicsEnvironment.isHeadless()) return;
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(handler, "handler");
        new DropTarget(target, DnDConstants.ACTION_COPY, new DropTargetAdapter() {
            @Override
            public void dragEnter(DropTargetDragEvent dtde) {
                if (canAcceptFiles(dtde)) {
                    dtde.acceptDrag(DnDConstants.ACTION_COPY);
                    setHighlight(target, true);
                } else {
                    dtde.rejectDrag();
                }
            }

            @Override
            public void dragOver(DropTargetDragEvent dtde) {
                if (canAcceptFiles(dtde)) {
                    dtde.acceptDrag(DnDConstants.ACTION_COPY);
                } else {
                    dtde.rejectDrag();
                }
            }

            @Override
            public void dragExit(DropTargetEvent dte) {
                setHighlight(target, false);
            }

            @Override
            public void drop(DropTargetDropEvent dtde) {
                setHighlight(target, false);
                if (!dtde.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                    dtde.rejectDrop();
                    return;
                }
                dtde.acceptDrop(DnDConstants.ACTION_COPY);
                try {
                    @SuppressWarnings("unchecked")
                    List<File> files = (List<File>) dtde.getTransferable()
                            .getTransferData(DataFlavor.javaFileListFlavor);
                    List<Path> paths = new ArrayList<>(files.size());
                    for (File file : files) {
                        paths.add(file.toPath());
                    }
                    dtde.dropComplete(true);
                    if (!paths.isEmpty()) {
                        SwingUtilities.invokeLater(() -> handler.accept(paths));
                    }
                } catch (Exception ex) {
                    dtde.dropComplete(false);
                }
            }
        }, true);
    }

    /** 为组件挂载单文件拖放 */
    public static void installSingleFileDrop(JComponent target, Consumer<Path> handler) {
        installFileDrop(target, paths -> {
            if (!paths.isEmpty()) {
                handler.accept(paths.get(0));
            }
        });
    }

    /**
     * 同时安装文件拖放与 {@code Ctrl+V} 系统剪贴板图片粘贴（若剪贴板为图片则直接回调；若为文件列表则取首个文件）。
     */
    public static void installImageDropAndPaste(
            JComponent scopeComponent,
            JComponent dropTarget,
            Consumer<Path> fileHandler,
            Consumer<BufferedImage> imageHandler) {
        if (dropTarget != null && fileHandler != null) {
            installSingleFileDrop(dropTarget, fileHandler);
        }
        if (scopeComponent == null) {
            return;
        }
        KeyStroke pasteKey = KeyStroke.getKeyStroke(KeyEvent.VK_V,
                Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
        scopeComponent.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(pasteKey, "toolbox.pasteImageOrFile");
        scopeComponent.getActionMap().put("toolbox.pasteImageOrFile", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                // 若焦点在文本输入控件中且剪贴板是文本，放行默认粘贴；若是图片则消费
                Component focusOwner = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
                try {
                    Transferable transferable = Toolkit.getDefaultToolkit().getSystemClipboard().getContents(null);
                    if (transferable == null) {
                        return;
                    }
                    if (imageHandler != null && transferable.isDataFlavorSupported(DataFlavor.imageFlavor)) {
                        Image img = (Image) transferable.getTransferData(DataFlavor.imageFlavor);
                        if (img != null) {
                            imageHandler.accept(toBufferedImage(img));
                            return;
                        }
                    }
                    if (fileHandler != null && transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                        @SuppressWarnings("unchecked")
                        List<File> files = (List<File>) transferable.getTransferData(DataFlavor.javaFileListFlavor);
                        if (files != null && !files.isEmpty()) {
                            fileHandler.accept(files.get(0).toPath());
                            return;
                        }
                    }
                } catch (Exception ignored) {
                }
                if (focusOwner instanceof javax.swing.text.JTextComponent textComponent) {
                    textComponent.paste();
                }
            }
        });
    }

    private static BufferedImage toBufferedImage(Image image) {
        if (image instanceof BufferedImage buffered) {
            return buffered;
        }
        int w = Math.max(1, image.getWidth(null));
        int h = Math.max(1, image.getHeight(null));
        BufferedImage copy = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = copy.createGraphics();
        try {
            g.drawImage(image, 0, 0, null);
        } finally {
            g.dispose();
        }
        return copy;
    }

    private static boolean canAcceptFiles(DropTargetDragEvent dtde) {
        return dtde.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
    }

    private static void setHighlight(JComponent target, boolean active) {
        boolean current = Boolean.TRUE.equals(target.getClientProperty(PROP_ACTIVE));
        if (current == active) {
            return;
        }
        target.putClientProperty(PROP_ACTIVE, active);
        if (active) {
            target.putClientProperty(PROP_ORIGINAL_BORDER, target.getBorder());
            Border inner = target.getBorder();
            Border highlight = new DropHighlightBorder();
            target.setBorder(inner == null ? highlight : BorderFactory.createCompoundBorder(highlight, inner));
        } else {
            Object original = target.getClientProperty(PROP_ORIGINAL_BORDER);
            target.setBorder(original instanceof Border b ? b : null);
            target.putClientProperty(PROP_ORIGINAL_BORDER, null);
        }
        target.repaint();
    }

    private static final class DropHighlightBorder implements Border {
        @Override
        public Insets getBorderInsets(Component c) {
            return new Insets(2, 2, 2, 2);
        }

        @Override
        public boolean isBorderOpaque() {
            return false;
        }

        @Override
        public void paintBorder(Component c, Graphics g, int x, int y, int width, int height) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color accent = Tokens.accent();
                g2.setColor(accent);
                g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
                        0f, new float[]{5f, 4f}, 0f));
                g2.drawRoundRect(x + 1, y + 1, Math.max(1, width - 3), Math.max(1, height - 3),
                        Tokens.RADIUS_CONTROL, Tokens.RADIUS_CONTROL);
            } finally {
                g2.dispose();
            }
        }
    }
}
