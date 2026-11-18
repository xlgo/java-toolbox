package com.aqishi.toolbox.feature.compute.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Badges;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Timers;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.ConfigManager;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;

/**
 * 见缝插针（AA Pin Game）游戏面板：懒加载持久化成绩、可见性自动暂停、结束后停表待命并清理全局键盘钩子。
 */
public class PinGamePanel extends ToolPanel implements ManagedResourceOwner {

    public enum Difficulty {
        EASY("轻松模式", 0.75, 0.80),
        NORMAL("普通模式", 1.00, 0.86),
        HARD("挑战模式", 1.25, 0.93);

        private final String label;
        private final double speedScale;
        private final double hitTolerance;

        Difficulty(String label, double speedScale, double hitTolerance) {
            this.label = label;
            this.speedScale = speedScale;
            this.hitTolerance = hitTolerance;
        }

        public String getLabel() {
            return label;
        }
    }

    public static class Pin {
        double angle;
        int number;
        boolean isInitial;

        public Pin(double angle, int number, boolean isInitial) {
            this.angle = angle;
            this.number = number;
            this.isInitial = isInitial;
        }
    }

    private enum GameState {
        READY, PLAYING, PAUSED, GAME_OVER, VICTORY
    }

    private GameState state = GameState.READY;
    private Difficulty currentDifficulty = Difficulty.NORMAL;
    private int currentLevel = 1;
    private boolean refreshingLevels;
    private int maxUnlockedLevel = 1;
    private int score = 0;
    private int highScore = 0;

    private int totalNeedShootCount;
    private int remainingShootCount;
    private int nextPinNumber;
    private final List<Pin> attachedPins = new ArrayList<>();

    private double currentDiskAngle = 0;
    private double gameTime = 0;
    private double lockTimerRemaining = 0.0;
    private long lastNanoTime = 0;
    private Timer gameLoopTimer;
    private KeyEventDispatcher keyDispatcher;

    private boolean isFlying = false;
    private double flyingPinY = 0;
    private int flyingPinNumber = 0;
    private static final double FLY_SPEED_PER_SEC = 1500.0;

    private Pin collidedPin1 = null;
    private Pin collidedPin2 = null;
    private int animEffectTimer = 0;
    private String statusMessage = "";

    private PinCanvas canvas;
    private JComboBox<String> difficultyBox;
    private JComboBox<Integer> levelBox;
    private JButton mainActionBtn;
    private JButton shootBtn;
    private JButton restartBtn;
    private JButton startLatestBtn;
    private Badges.BadgeLabel levelBadge;
    private Badges.BadgeLabel pinsBadge;
    private Badges.BadgeLabel scoreBadge;
    private Badges.BadgeLabel highScoreBadge;
    private StatusStrip statusStrip;

    private static final BasicStroke STROKE_PIN = new BasicStroke(2.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    private static final BasicStroke STROKE_PIN_THIN = new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    private static final BasicStroke STROKE_DISK_BORDER = new BasicStroke(3.0f);
    private static final BasicStroke STROKE_AIM_LINE = new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 0, new float[]{6, 6}, 0);

    private static final Color COLOR_BG = new Color(24, 26, 32);
    private static final Color COLOR_PIN_LINE = new Color(210, 215, 225);
    private static final Color COLOR_PIN_INITIAL = new Color(140, 140, 140);
    private static final Color COLOR_PIN_WHITE = new Color(255, 255, 255);
    private static final Color COLOR_PIN_COLLISION = new Color(245, 34, 45);

    private static final Font FONT_LEVEL_BIG = new Font(Font.DIALOG, Font.BOLD, 36);
    private static final Font FONT_LEVEL_SUB = new Font(Font.DIALOG, Font.PLAIN, 11);
    private static final Font FONT_PIN_NUM = new Font(Font.DIALOG, Font.BOLD, 12);
    private static final Font FONT_BANNER = new Font(Font.DIALOG, Font.PLAIN, 13);

    public PinGamePanel() {
        super(ToolCatalog.PINGAME);
    }

    private void loadSavedStats() {
        maxUnlockedLevel = Math.max(1, ConfigManager.getInt("pingame.maxlevel", 1));
        highScore = ConfigManager.getInt("pingame.highscore", 0);
        currentLevel = Math.min(maxUnlockedLevel, ConfigManager.getInt("pingame.lastlevel", 1));
    }

    private void saveStats() {
        ConfigManager.setInt("pingame.maxlevel", maxUnlockedLevel);
        ConfigManager.setInt("pingame.highscore", highScore);
        ConfigManager.setInt("pingame.lastlevel", currentLevel);
        ConfigManager.save();
    }

    @Override
    protected JComponent build() {
        loadSavedStats();
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        String[] diffNames = new String[]{Difficulty.EASY.getLabel(), Difficulty.NORMAL.getLabel(), Difficulty.HARD.getLabel()};
        difficultyBox = Fields.combo(diffNames, 110);
        difficultyBox.setSelectedIndex(currentDifficulty.ordinal());
        difficultyBox.setFocusable(false);
        difficultyBox.addActionListener(e -> {
            int idx = difficultyBox.getSelectedIndex();
            if (idx >= 0 && idx < Difficulty.values().length) {
                currentDifficulty = Difficulty.values()[idx];
                initLevel(currentLevel);
            }
        });

        levelBox = Fields.combo(generateLevelOptions(), 84);
        levelBox.setSelectedItem(currentLevel);
        levelBox.setFocusable(false);
        levelBox.addActionListener(e -> {
            Integer sel = (Integer) levelBox.getSelectedItem();
            if (refreshingLevels) return;
            if (sel != null && sel != currentLevel) {
                currentLevel = sel;
                initLevel(currentLevel);
            }
        });

        mainActionBtn = Buttons.primary("开始游戏", WorkbenchIcons.play());
        mainActionBtn.setFocusable(false);
        mainActionBtn.addActionListener(e -> handleCanvasOrSpaceAction());

        shootBtn = Buttons.secondary("发射 (Space)");
        shootBtn.setFocusable(false);
        shootBtn.setEnabled(false);
        shootBtn.addActionListener(e -> triggerShoot());

        restartBtn = Buttons.secondary("重置本关", WorkbenchIcons.refresh());
        restartBtn.setFocusable(false);
        restartBtn.addActionListener(e -> initLevel(currentLevel));

        startLatestBtn = Buttons.ghost("最新关卡 (" + maxUnlockedLevel + ")");
        startLatestBtn.setFocusable(false);
        startLatestBtn.addActionListener(e -> {
            currentLevel = maxUnlockedLevel;
            levelBox.setSelectedItem(currentLevel);
            initLevel(currentLevel);
            startLoop();
        });

        levelBadge = Badges.accent("L" + currentLevel);
        pinsBadge = Badges.neutral("--");
        scoreBadge = Badges.neutral("0");
        highScoreBadge = Badges.warning("HI " + highScore);

        JPanel controlsRow = Layouts.wrapRow(
                Fields.label("难度:"), difficultyBox,
                Fields.label("关卡:"), levelBox,
                startLatestBtn, mainActionBtn, shootBtn, restartBtn);

        Card toolCard = Card.titled(I18n.get(ToolCatalog.PINGAME.getLabelKey()));
        toolCard.addHeaderStatus(levelBadge);
        toolCard.addHeaderStatus(pinsBadge);
        toolCard.addHeaderStatus(scoreBadge);
        toolCard.addHeaderStatus(highScoreBadge);
        toolCard.setContent(controlsRow);

        canvas = new PinCanvas();
        Card canvasCard = Card.plain().setFlush(true);
        canvasCard.setContent(canvas);

        root.add(toolCard, BorderLayout.NORTH);
        root.add(canvasCard, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        gameLoopTimer = new Timer(16, e -> updatePhysicsAndAnimation());
        Timers.bindToShowing(root, gameLoopTimer, () -> {
            boolean shouldRun = state == GameState.PLAYING;
            if (!shouldRun && statusMessage != null && !root.isShowing() && state == GameState.PLAYING) {
                state = GameState.PAUSED;
                statusStrip.info(I18n.get("compute.kit.pin.pausedHint"));
            }
            return shouldRun;
        }, null);

        initLevel(currentLevel);
        bindKeyBindings(root);
        return root;
    }

    private void startLoop() {
        state = GameState.PLAYING;
        lastNanoTime = System.nanoTime();
        gameLoopTimer.start();
        updateUIStatus();
        canvas.repaint();
    }

    private Integer[] generateLevelOptions() {
        Integer[] opts = new Integer[maxUnlockedLevel];
        for (int i = 0; i < maxUnlockedLevel; i++) opts[i] = i + 1;
        return opts;
    }

    private void refreshLevelBoxOptions() {
        refreshingLevels = true;
        try {
            levelBox.removeAllItems();
            for (int i = 1; i <= maxUnlockedLevel; i++) levelBox.addItem(i);
            levelBox.setSelectedItem(currentLevel);
        } finally {
            refreshingLevels = false;
        }
        if (startLatestBtn != null) startLatestBtn.setText("最新关卡 (" + maxUnlockedLevel + ")");
    }

    private void handleCanvasOrSpaceAction() {
        if (lockTimerRemaining > 0) return;
        if (state == GameState.PLAYING) {
            triggerShoot();
        } else if (state == GameState.GAME_OVER || state == GameState.VICTORY) {
            initLevel(currentLevel);
            startLoop();
        } else {
            togglePlayPause();
        }
    }

    private void initLevel(int level) {
        if (gameLoopTimer != null) gameLoopTimer.stop();
        if (state == GameState.PLAYING || state == GameState.GAME_OVER || state == GameState.VICTORY) {
            state = GameState.READY;
        }
        this.currentLevel = level;
        this.gameTime = 0;
        this.currentDiskAngle = 0;
        this.lockTimerRemaining = 0.0;
        this.isFlying = false;
        this.collidedPin1 = null;
        this.collidedPin2 = null;
        this.animEffectTimer = 0;
        this.lastNanoTime = System.nanoTime();

        this.totalNeedShootCount = Math.min(18, 6 + (level - 1) / 2);
        this.remainingShootCount = totalNeedShootCount;
        this.nextPinNumber = totalNeedShootCount;

        int initialPinCount = Math.min(6, 2 + (level - 1) / 3);
        attachedPins.clear();
        double angleStep = 2.0 * Math.PI / initialPinCount;
        for (int i = 0; i < initialPinCount; i++) {
            attachedPins.add(new Pin(i * angleStep, 0, true));
        }

        statusMessage = "准备就绪 - 关卡 " + currentLevel + " (共 " + totalNeedShootCount + " 针)";
        statusStrip.info("点击【开始游戏】或按下 [空格键] 发射针！");
        updateUIStatus();
        if (canvas != null) canvas.repaint();
    }

    private void updateUIStatus() {
        levelBadge.setBadge("关卡 " + currentLevel, Badges.Tone.ACCENT);
        pinsBadge.setBadge("剩余: " + remainingShootCount, Badges.Tone.NEUTRAL);
        scoreBadge.setBadge("得分: " + score, Badges.Tone.NEUTRAL);
        highScoreBadge.setBadge("最高: " + highScore, Badges.Tone.WARNING);

        if (state == GameState.PLAYING) {
            mainActionBtn.setText("暂停");
            shootBtn.setEnabled(true);
        } else if (state == GameState.PAUSED) {
            mainActionBtn.setText("继续游戏");
            shootBtn.setEnabled(false);
        } else if (state == GameState.VICTORY || state == GameState.GAME_OVER) {
            mainActionBtn.setText(I18n.get("compute.kit.pin.restart"));
            shootBtn.setEnabled(false);
        } else {
            mainActionBtn.setText("开始游戏");
            shootBtn.setEnabled(false);
        }
    }

    private void togglePlayPause() {
        if (state == GameState.PLAYING) {
            state = GameState.PAUSED;
            gameLoopTimer.stop();
            statusMessage = "游戏已暂停";
            statusStrip.warn(I18n.get("compute.kit.pin.pausedHint"));
        } else {
            state = GameState.PLAYING;
            lastNanoTime = System.nanoTime();
            gameLoopTimer.start();
            statusMessage = "游戏进行中... 按 [空格键] 射针！";
            statusStrip.info(statusMessage);
        }
        updateUIStatus();
        canvas.repaint();
    }

    private void triggerShoot() {
        if (state != GameState.PLAYING || isFlying || remainingShootCount <= 0) return;
        isFlying = true;
        flyingPinY = canvas.getHeight() - 70;
        flyingPinNumber = nextPinNumber;
        canvas.repaint();
    }

    private void updatePhysicsAndAnimation() {
        long now = System.nanoTime();
        double dt = (now - lastNanoTime) / 1_000_000_000.0;
        lastNanoTime = now;
        if (dt > 0.05) dt = 0.016;

        if (state == GameState.VICTORY || state == GameState.GAME_OVER) {
            if (lockTimerRemaining > 0) {
                lockTimerRemaining = Math.max(0.0, lockTimerRemaining - dt);
                int secs = (int) Math.ceil(lockTimerRemaining);
                statusMessage = state == GameState.VICTORY
                        ? "恭喜通关第 " + (currentLevel - 1) + " 关！(" + secs + "s)"
                        : "碰撞失败！(" + secs + "s)";
            }
            if (animEffectTimer > 0) animEffectTimer--;
            canvas.repaint();
            // 过渡动画结束后立即停表待命，禁止后台空转消耗 CPU
            if (lockTimerRemaining <= 0 && animEffectTimer <= 0) {
                gameLoopTimer.stop();
                statusMessage = I18n.get("compute.kit.pin.restart");
                updateUIStatus();
                canvas.repaint();
            }
            return;
        }

        if (state != GameState.PLAYING && animEffectTimer <= 0) {
            gameLoopTimer.stop();
            return;
        }

        gameTime += dt;
        double currentAngularVelocity = calculateAngularVelocity(currentLevel, gameTime);
        currentDiskAngle = (currentDiskAngle + currentAngularVelocity * dt * currentDifficulty.speedScale) % (2 * Math.PI);

        if (isFlying) {
            flyingPinY -= FLY_SPEED_PER_SEC * dt;
            int centerY = canvas.getHeight() / 2 - 40;
            int centerRadius = 65;
            int pinLineLength = 110;
            int pinBallRadius = 13;
            double targetY = centerY + centerRadius + pinLineLength;

            if (flyingPinY <= targetY) {
                isFlying = false;
                double relativeAngle = (Math.PI / 2 - currentDiskAngle) % (2 * Math.PI);
                if (relativeAngle < 0) relativeAngle += 2 * Math.PI;
                Pin newPin = new Pin(relativeAngle, flyingPinNumber, false);
                Pin conflict = checkCollision(newPin, centerRadius, pinLineLength, pinBallRadius);

                if (conflict != null) {
                    state = GameState.GAME_OVER;
                    lockTimerRemaining = 1.2;
                    collidedPin1 = newPin;
                    collidedPin2 = conflict;
                    animEffectTimer = 30;
                    shootBtn.setEnabled(false);
                    saveStats();
                    statusStrip.error("碰撞失败！");
                } else {
                    attachedPins.add(newPin);
                    remainingShootCount--;
                    nextPinNumber--;
                    score += 10 * currentLevel;
                    if (score > highScore) highScore = score;
                    if (remainingShootCount <= 0) {
                        state = GameState.VICTORY;
                        lockTimerRemaining = 1.2;
                        animEffectTimer = 36;
                        boolean unlocksNewLevel = currentLevel >= maxUnlockedLevel;
                        currentLevel++;
                        if (unlocksNewLevel) {
                            maxUnlockedLevel = currentLevel;
                            refreshLevelBoxOptions();
                        } else {
                            levelBox.setSelectedItem(currentLevel);
                        }
                        saveStats();
                        shootBtn.setEnabled(false);
                        statusStrip.success("恭喜通关第 " + (currentLevel - 1) + " 关！");
                    }
                }
                updateUIStatus();
            }
        }
        if (animEffectTimer > 0) animEffectTimer--;
        canvas.repaint();
    }

    private double calculateAngularVelocity(int level, double t) {
        double baseSpeed = 1.6 + Math.min(2.0, (level - 1) * 0.15);
        if (level <= 3) return baseSpeed;
        if (level <= 7) return baseSpeed * (1.0 + 0.45 * Math.sin(t * 1.8));
        if (level <= 12) return baseSpeed * 1.2 * Math.cos(t * 1.2);
        return baseSpeed * (0.8 + 0.5 * (Math.sin(t * 1.5) + 0.5 * Math.cos(t * 2.5)));
    }

    private Pin checkCollision(Pin newPin, int centerR, int lineLen, int ballR) {
        double centerDistance = centerR + lineLen;
        double newAbs = currentDiskAngle + newPin.angle;
        double newX = centerDistance * Math.cos(newAbs), newY = centerDistance * Math.sin(newAbs);
        double minSafe = 2.0 * ballR * currentDifficulty.hitTolerance;
        for (Pin existing : attachedPins) {
            double exAbs = currentDiskAngle + existing.angle;
            double exX = centerDistance * Math.cos(exAbs), exY = centerDistance * Math.sin(exAbs);
            if (Math.hypot(newX - exX, newY - exY) < minSafe) return existing;
        }
        return null;
    }

    private void bindKeyBindings(JComponent comp) {
        keyDispatcher = e -> {
            if (!comp.isShowing()) return false;
            if (e.getComponent() instanceof javax.swing.text.JTextComponent) return false;
            if (e.getID() == KeyEvent.KEY_PRESSED && e.getKeyCode() == KeyEvent.VK_SPACE) {
                handleCanvasOrSpaceAction();
                return true;
            }
            return false;
        };
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(keyDispatcher);
    }

    private class PinCanvas extends JPanel {
        PinCanvas() {
            setBackground(COLOR_BG);
            setDoubleBuffered(true);
            setFocusable(true);
            addMouseListener(new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) { handleCanvasOrSpaceAction(); }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2d = (Graphics2D) g.create();
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            int width = getWidth(), height = getHeight();
            int centerX = width / 2, centerY = height / 2 - 40;
            int diskRadius = 65, pinLength = 110, ballRadius = 13;

            if (currentDifficulty == Difficulty.EASY && state == GameState.PLAYING) {
                g2d.setColor(new Color(64, 158, 255, 70));
                g2d.setStroke(STROKE_AIM_LINE);
                g2d.draw(new Line2D.Double(centerX, centerY + diskRadius, centerX, height - 70));
            }
            for (Pin pin : attachedPins) {
                drawPinOnDisk(g2d, centerX, centerY, diskRadius, pinLength, ballRadius, currentDiskAngle + pin.angle, pin, false);
            }
            if (state == GameState.GAME_OVER && collidedPin1 != null && collidedPin2 != null && (animEffectTimer / 5) % 2 == 0) {
                drawPinOnDisk(g2d, centerX, centerY, diskRadius, pinLength, ballRadius, currentDiskAngle + collidedPin1.angle, collidedPin1, true);
                drawPinOnDisk(g2d, centerX, centerY, diskRadius, pinLength, ballRadius, currentDiskAngle + collidedPin2.angle, collidedPin2, true);
            }

            Color diskColor = state == GameState.VICTORY ? new Color(103, 194, 58)
                    : (state == GameState.GAME_OVER ? new Color(245, 108, 108) : new Color(33, 150, 243));
            g2d.setColor(new Color(diskColor.getRed(), diskColor.getGreen(), diskColor.getBlue(), 45));
            g2d.fill(new Ellipse2D.Double(centerX - diskRadius - 8, centerY - diskRadius - 8, (diskRadius + 8) * 2, (diskRadius + 8) * 2));
            g2d.setPaint(new GradientPaint(centerX - diskRadius, centerY - diskRadius, diskColor.brighter(),
                    centerX + diskRadius, centerY + diskRadius, diskColor.darker()));
            g2d.fill(new Ellipse2D.Double(centerX - diskRadius, centerY - diskRadius, diskRadius * 2, diskRadius * 2));
            g2d.setColor(new Color(255, 255, 255, 190));
            g2d.setStroke(STROKE_DISK_BORDER);
            g2d.draw(new Ellipse2D.Double(centerX - diskRadius, centerY - diskRadius, diskRadius * 2, diskRadius * 2));

            g2d.setColor(Color.WHITE);
            g2d.setFont(FONT_LEVEL_BIG);
            String lvlStr = String.valueOf(currentLevel);
            FontMetrics fm = g2d.getFontMetrics();
            g2d.drawString(lvlStr, centerX - fm.stringWidth(lvlStr) / 2, centerY + fm.getAscent() / 2 - 4);
            g2d.setFont(FONT_LEVEL_SUB);
            g2d.setColor(new Color(220, 220, 220));
            g2d.drawString("LEVEL", centerX - g2d.getFontMetrics().stringWidth("LEVEL") / 2, centerY - 20);

            if (isFlying) drawFlyingPin(g2d, centerX, flyingPinY, pinLength, ballRadius, flyingPinNumber);
            if (state == GameState.PLAYING || state == GameState.READY || state == GameState.PAUSED) {
                drawPendingPinsQueue(g2d, centerX, height - 70, pinLength, ballRadius);
            }
            drawOverlayStatusBanner(g2d, width);
            g2d.dispose();
        }

        private void drawPinOnDisk(Graphics2D g2d, int cx, int cy, int diskR, int pinLen, int ballR,
                                   double angleRad, Pin pin, boolean conflict) {
            double sx = cx + diskR * Math.cos(angleRad), sy = cy + diskR * Math.sin(angleRad);
            double ex = cx + (diskR + pinLen) * Math.cos(angleRad), ey = cy + (diskR + pinLen) * Math.sin(angleRad);
            g2d.setColor(conflict ? COLOR_PIN_COLLISION : COLOR_PIN_LINE);
            g2d.setStroke(STROKE_PIN);
            g2d.draw(new Line2D.Double(sx, sy, ex, ey));
            g2d.setColor(conflict ? COLOR_PIN_COLLISION : (pin.isInitial ? COLOR_PIN_INITIAL : COLOR_PIN_WHITE));
            g2d.fill(new Ellipse2D.Double(ex - ballR, ey - ballR, ballR * 2, ballR * 2));
            g2d.setColor(conflict ? Color.YELLOW : new Color(40, 40, 40));
            g2d.setStroke(STROKE_PIN_THIN);
            g2d.draw(new Ellipse2D.Double(ex - ballR, ey - ballR, ballR * 2, ballR * 2));
            if (pin.number > 0) {
                g2d.setFont(FONT_PIN_NUM);
                g2d.setColor(conflict ? Color.WHITE : new Color(20, 20, 20));
                String s = String.valueOf(pin.number);
                FontMetrics fm = g2d.getFontMetrics();
                g2d.drawString(s, (float) (ex - fm.stringWidth(s) / 2.0), (float) (ey + fm.getAscent() / 2.0 - 2));
            }
        }

        private void drawFlyingPin(Graphics2D g2d, int centerX, double pinY, int pinLen, int ballR, int num) {
            g2d.setColor(COLOR_PIN_WHITE);
            g2d.setStroke(STROKE_PIN);
            g2d.draw(new Line2D.Double(centerX, pinY, centerX, pinY + pinLen));
            g2d.setColor(new Color(64, 158, 255));
            g2d.fill(new Ellipse2D.Double(centerX - ballR, pinY - ballR, ballR * 2, ballR * 2));
            g2d.setFont(FONT_PIN_NUM);
            g2d.setColor(Color.WHITE);
            String s = String.valueOf(num);
            FontMetrics fm = g2d.getFontMetrics();
            g2d.drawString(s, (float) (centerX - fm.stringWidth(s) / 2.0), (float) (pinY + fm.getAscent() / 2.0 - 2));
        }

        private void drawPendingPinsQueue(Graphics2D g2d, int centerX, int firstPinY, int pinLen, int ballR) {
            int displayCount = Math.min(remainingShootCount, 6);
            for (int i = 0; i < displayCount; i++) {
                if (isFlying && i == 0) continue;
                int pinNum = remainingShootCount - i;
                int y = firstPinY + i * 38;
                Color c = (i == 0) ? COLOR_PIN_WHITE : new Color(160, 170, 185);
                g2d.setColor(c);
                g2d.setStroke(i == 0 ? STROKE_PIN : STROKE_PIN_THIN);
                g2d.draw(new Line2D.Double(centerX, y, centerX, y + pinLen));
                g2d.fill(new Ellipse2D.Double(centerX - ballR, y - ballR, ballR * 2, ballR * 2));
                g2d.setFont(FONT_PIN_NUM);
                g2d.setColor(new Color(30, 30, 30));
                String s = String.valueOf(pinNum);
                FontMetrics fm = g2d.getFontMetrics();
                g2d.drawString(s, (float) (centerX - fm.stringWidth(s) / 2.0), (float) (y + fm.getAscent() / 2.0 - 2));
            }
        }

        private void drawOverlayStatusBanner(Graphics2D g2d, int width) {
            int bannerW = Math.min(520, width - 40), bannerH = 34;
            int bx = (width - bannerW) / 2, by = 14;
            g2d.setColor(new Color(0, 0, 0, 160));
            g2d.fill(new RoundRectangle2D.Double(bx, by, bannerW, bannerH, 12, 12));
            g2d.setColor(new Color(255, 255, 255, 225));
            g2d.setFont(FONT_BANNER);
            FontMetrics fm = g2d.getFontMetrics();
            g2d.drawString(statusMessage, (width - fm.stringWidth(statusMessage)) / 2,
                    by + bannerH / 2 + fm.getAscent() / 2 - 2);
        }
    }

    @Override
    public void closeResources() {
        Timer running = gameLoopTimer;
        gameLoopTimer = null;
        if (running != null && running.isRunning()) {
            running.stop();
        }
        KeyEventDispatcher disp = keyDispatcher;
        keyDispatcher = null;
        if (disp != null) {
            KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(disp);
        }
    }
}
