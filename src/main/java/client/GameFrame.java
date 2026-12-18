package client;

import common.Protocol;
import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.util.List;
import javax.imageio.ImageIO;

public class GameFrame extends JFrame {
    private static final int MAX_HEARTS = 3;
    private static final int HEART_SIZE = 44;
    private static final int STAGE_COUNT = 9;
    private static final int STAGE_ICON_SIZE = 32;
    private static final int STAGE_ICON_GAP = 4;
    private static final String ELITE_SUMMON_LABEL = "엘리트 소환 (40 SP)";

    // 레벨 변경 배너 연출 설정
    private static final int BANNER_WIDTH = 300;
    private static final int BANNER_HEIGHT = 86;
    private static final int BANNER_HOLD_MS = 1200;
    private static final int BANNER_FADE_MS = 650;
    private static final int BANNER_TICK_MS = 25;

    private DragLayerPanel dragLayer;
    private MainBackgroundPanel mainBgPanel;
    private Board topBoard;
    private Board bottomBoard;
    private BulletLayerPanel bulletLayer;

    private boolean hasBasicDice;
    private boolean hasSlowDice;
    private boolean hasRapidDice;
    private boolean hasNonSlowDice;
    /** 내 레인의 직전 MONSTER_STATE tick (tick이 바뀌었는지로 피해 원인을 구분) */
    private int lastOwnMonsterTick = -1;

    private final JLabel[] enemyHeartLabels = new JLabel[MAX_HEARTS];
    private final JLabel[] myHeartLabels = new JLabel[MAX_HEARTS];
    private ImageIcon heartFullIcon;
    private ImageIcon heartEmptyIcon;

    private JPanel stageBarPanel;
    private final JLabel waveProgressLabel = new JLabel(" ", SwingConstants.CENTER);
    private final JLabel[] stageLabels = new JLabel[STAGE_COUNT];
    private final ImageIcon[] stageIcons = new ImageIcon[STAGE_COUNT];
    private int currentStageLevel = 1;
    private boolean stageInitialized = false;

    private JLayeredPane layeredPane;
    private BufferedImage bannerImage;
    private LevelBannerPanel levelBannerPanel;
    private Timer bannerAnimTimer;
    private long bannerShownAtMs = 0L;
    private String bannerText = "";

    private int myHearts = MAX_HEARTS;
    private int enemyHearts = MAX_HEARTS;

    // 타이머 및 SP 관련 변수
    private JLabel timerLabel;
    private JLabel spLabel;
    private Timer gameTimer;

    private int elapsedSeconds = 0;
    private int mySp = 0;
    private int mySummonCost = 0;
    private boolean spShortShown = false;

    private final JPanel resultOverlay;
    private final JLabel matchResult = new JLabel();
    private final JButton summonBtn = new JButton("소환");
    private final JButton eliteSummonBtn = new JButton(ELITE_SUMMON_LABEL);
    private final JButton returnButton = new JButton("대기실로 돌아가기");
    private final PixelNoticeOverlay noticeOverlay = new PixelNoticeOverlay();
    private boolean matchEnded;
    private boolean returningToRoom;
    private String waitingRoomState;

    public GameFrame() {
        // 효과음 Clip을 미리 열어 둔다 (첫 피격 때 로딩 지연/무음 방지)
        Thread sfxPreload = new Thread(SoundManager::preloadSfx, "sfx-preload");
        sfxPreload.setDaemon(true);
        sfxPreload.start();

        setTitle("RandomTowerDefense");
        setSize(500, 880);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLocationRelativeTo(null);

        loadHeartIcons();
        loadStageIcons();
        loadBannerImage();

        // 서버 메시지 수신 리스너 등록
        NetworkClient.getInstance()
                .setMessageListener(this::handleServerMessage);

        // 레이어드 패널 생성
        layeredPane = new JLayeredPane();
        layeredPane.setLayout(null);

        mainBgPanel = new MainBackgroundPanel();
        mainBgPanel.setBounds(0, 0, 500, 880);

        bulletLayer = new BulletLayerPanel();
        bulletLayer.setBounds(0, 0, 500, 880);
        // 범위 주사위(SlowDice)의 원 안에 들어온 몬스터를 서버에 알린다.
        bulletLayer.setAuraDamageListener(this::reportAuraHit);

        dragLayer = new DragLayerPanel();
        dragLayer.setBounds(0, 0, 500, 880);

        // 위쪽 보드: 상대방 + 위쪽 가운데 하트 3개
        topBoard = new Board(false);
        topBoard.setBulletLayer(bulletLayer);
        topBoard.setBackgroundPanel(mainBgPanel, false);

        JPanel topAreaPanel = new JPanel(new BorderLayout(0, 6));
        topAreaPanel.setOpaque(false);
        topAreaPanel.add(createHeartRowPanel(enemyHeartLabels), BorderLayout.NORTH);
        topAreaPanel.add(topBoard, BorderLayout.CENTER);

        // 아래쪽 보드: 나 + 아래쪽 가운데 하트 3개 + 소환/엘리트 소환 버튼
        bottomBoard = new Board(true);
        bottomBoard.setBulletLayer(bulletLayer);
        bottomBoard.setDragLayer(dragLayer);
        bottomBoard.setBackgroundPanel(mainBgPanel, true);

        summonBtn.setFont(new Font("SansSerif", Font.BOLD, 15));
        summonBtn.setPreferredSize(new Dimension(138, 40));
        summonBtn.setEnabled(false);

        eliteSummonBtn.setFont(new Font("SansSerif", Font.BOLD, 14));
        eliteSummonBtn.setPreferredSize(new Dimension(176, 40));

        JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 0));
        btnPanel.setOpaque(false);
        btnPanel.add(summonBtn);
        btnPanel.add(eliteSummonBtn);

        summonBtn.addActionListener(e -> {
            if (!matchEnded && summonBtn.isEnabled()) NetworkClient.getInstance().send(Protocol.SUMMON);
        });
        eliteSummonBtn.addActionListener(e -> {
            if (!matchEnded && eliteSummonBtn.isEnabled()) NetworkClient.getInstance().send(Protocol.ELITE_SUMMON);
        });

        resultOverlay = createResultOverlay();
        setGlassPane(resultOverlay);

        JPanel myHeartsPanel = createHeartRowPanel(myHeartLabels);

        JPanel bottomFooterPanel = new JPanel();
        bottomFooterPanel.setLayout(new BoxLayout(bottomFooterPanel, BoxLayout.Y_AXIS));
        bottomFooterPanel.setOpaque(false);
        myHeartsPanel.setAlignmentX(Component.CENTER_ALIGNMENT);
        btnPanel.setAlignmentX(Component.CENTER_ALIGNMENT);
        bottomFooterPanel.add(myHeartsPanel);
        bottomFooterPanel.add(Box.createVerticalStrut(4));
        bottomFooterPanel.add(btnPanel);

        JPanel bottomAreaPanel = new JPanel(new BorderLayout(0, 6));
        bottomAreaPanel.setOpaque(false);
        bottomAreaPanel.add(bottomBoard, BorderLayout.CENTER);
        bottomAreaPanel.add(bottomFooterPanel, BorderLayout.SOUTH);

        // 배경 패널에 보드 배치
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.insets = new Insets(65, 0, 65, 0);

        gbc.gridy = 0;
        mainBgPanel.add(topAreaPanel, gbc);

        gbc.gridy = 1;
        mainBgPanel.add(bottomAreaPanel, gbc);

        layeredPane.add(mainBgPanel, JLayeredPane.DEFAULT_LAYER);
        layeredPane.add(bulletLayer, JLayeredPane.PALETTE_LAYER);
        layeredPane.add(dragLayer, JLayeredPane.DRAG_LAYER);

        // 화면 최상단 가운데 1~9 스테이지 캐릭터 표시 바
        stageBarPanel = createStageBarPanel();
        layeredPane.add(stageBarPanel, JLayeredPane.MODAL_LAYER);
        waveProgressLabel.setFont(new Font("SansSerif", Font.BOLD, 13));
        waveProgressLabel.setForeground(new Color(22, 39, 55));
        waveProgressLabel.setOpaque(true);
        waveProgressLabel.setBackground(new Color(245, 250, 255));
        waveProgressLabel.setVisible(false);
        layeredPane.add(waveProgressLabel, JLayeredPane.MODAL_LAYER);

        // 레벨 변경 시 화면 가운데 살짝 위에 잠깐 뜨는 배너
        levelBannerPanel = new LevelBannerPanel();
        levelBannerPanel.setVisible(false);
        layeredPane.add(levelBannerPanel, JLayeredPane.POPUP_LAYER);

        // 게임 스타일 토스트/경고 팝업 오버레이
        noticeOverlay.setBounds(0, 0, 500, 880);
        layeredPane.add(noticeOverlay, Integer.valueOf(JLayeredPane.POPUP_LAYER + 1));

        setStageLevel(1);
        layoutStageBar(layeredPane);
        layoutBannerOverlay(layeredPane, 0);

        layeredPane.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                int w = layeredPane.getWidth();
                int h = layeredPane.getHeight();
                noticeOverlay.setBounds(0, 0, w, h);
                layoutStageBar(layeredPane);
                layoutBannerOverlay(layeredPane, 0);
            }
        });

        // 우측 상단 시간 표시
        timerLabel = new JLabel("00:00", JLabel.RIGHT);
        timerLabel.setFont(new Font("SansSerif", Font.BOLD, 18));
        timerLabel.setForeground(new Color(50, 50, 50));
        timerLabel.setBounds(350, 15, 120, 30);
        layeredPane.add(timerLabel, JLayeredPane.MODAL_LAYER);

        // 우측 상단 현재 SP 표시
        spLabel = new JLabel("SP: -", JLabel.RIGHT);
        spLabel.setFont(new Font("SansSerif", Font.BOLD, 18));
        spLabel.setForeground(new Color(30, 110, 200));
        spLabel.setBounds(320, 45, 150, 30);
        layeredPane.add(spLabel, JLayeredPane.MODAL_LAYER);

        // 클라이언트에서는 시간만 갱신
        // SP는 서버에서 3초마다 50씩 지급
        gameTimer = new Timer(1000, new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                elapsedSeconds++;

                int minutes = elapsedSeconds / 60;
                int seconds = elapsedSeconds % 60;

                timerLabel.setText(
                        String.format("%02d:%02d", minutes, seconds)
                );
            }
        });
        gameTimer.start();

        add(layeredPane);
        setVisible(true);
    }

    private void loadBannerImage() {
        String path = "images/banner_hanging.png";
        try {
            URL resourceUrl = GameFrame.class.getResource("/" + path);
            if (resourceUrl != null) {
                bannerImage = ImageIO.read(resourceUrl);
                return;
            }
            File file = new File(path);
            if (file.isFile()) {
                bannerImage = ImageIO.read(file);
                return;
            }
        } catch (IOException e) {
            System.out.println("[GameFrame] 배너 이미지 로딩 오류: " + e.getMessage());
        }
        bannerImage = null;
    }

    private void layoutBannerOverlay(JLayeredPane pane, int yOffset) {
        if (pane == null || levelBannerPanel == null) return;
        int w = pane.getWidth() > 0 ? pane.getWidth() : getWidth();
        int h = pane.getHeight() > 0 ? pane.getHeight() : getHeight();
        int x = Math.max(0, (w - BANNER_WIDTH) / 2);
        int y = Math.max(56, (int) Math.round(h * 0.36) - BANNER_HEIGHT / 2 + yOffset);
        levelBannerPanel.setBounds(x, y, BANNER_WIDTH, BANNER_HEIGHT);
    }

    private void triggerLevelBanner(int stageLevel) {
        bannerText = "Level " + stageLevel;
        bannerShownAtMs = System.currentTimeMillis();
        levelBannerPanel.setAlpha(1.0f);
        layoutBannerOverlay(layeredPane, 0);
        levelBannerPanel.setVisible(true);
        levelBannerPanel.repaint();

        if (bannerAnimTimer == null) {
            bannerAnimTimer = new Timer(BANNER_TICK_MS, e -> {
                if (matchEnded) {
                    bannerAnimTimer.stop();
                    levelBannerPanel.setVisible(false);
                    return;
                }
                long elapsed = System.currentTimeMillis() - bannerShownAtMs;
                if (elapsed < BANNER_HOLD_MS) {
                    levelBannerPanel.setAlpha(1.0f);
                    layoutBannerOverlay(layeredPane, 0);
                } else {
                    long fadeElapsed = elapsed - BANNER_HOLD_MS;
                    if (fadeElapsed >= BANNER_FADE_MS) {
                        bannerAnimTimer.stop();
                        levelBannerPanel.setVisible(false);
                        return;
                    }
                    float progress = fadeElapsed / (float) BANNER_FADE_MS;
                    levelBannerPanel.setAlpha(Math.max(0f, 1.0f - progress));
                    layoutBannerOverlay(layeredPane, -Math.round(progress * 14f));
                }
                levelBannerPanel.repaint();
            });
        }
        bannerAnimTimer.restart();
    }

    private final class LevelBannerPanel extends JPanel {
        private float alpha = 1.0f;

        LevelBannerPanel() {
            setOpaque(false);
        }

        void setAlpha(float alpha) {
            this.alpha = Math.max(0f, Math.min(1f, alpha));
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (alpha <= 0.01f) return;

            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));

            int w = getWidth();
            int h = getHeight();

            if (bannerImage != null) {
                g2.drawImage(bannerImage, 0, 0, w, h, null);
            } else {
                g2.setColor(new Color(214, 96, 82));
                g2.fillRoundRect(6, 6, w - 12, h - 12, 18, 18);
                g2.setColor(new Color(252, 238, 206));
                g2.setStroke(new BasicStroke(3f));
                g2.drawRoundRect(12, 12, w - 24, h - 24, 14, 14);
            }

            Font font = new Font("SansSerif", Font.BOLD, 28);
            g2.setFont(font);
            FontMetrics fm = g2.getFontMetrics();
            int textX = (w - fm.stringWidth(bannerText)) / 2;
            int textY = (h - fm.getHeight()) / 2 + fm.getAscent() + 2;

            g2.setColor(new Color(65, 18, 14, 210));
            g2.drawString(bannerText, textX + 2, textY + 3);

            g2.setColor(new Color(255, 249, 232));
            g2.drawString(bannerText, textX, textY);

            g2.dispose();
        }
    }

    private JPanel createResultOverlay() {
        JPanel overlay = new JPanel(new GridBagLayout()) {
            @Override
            protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                graphics.setColor(new Color(10, 22, 38, 165));
                graphics.fillRect(0, 0, getWidth(), getHeight());
            }
        };
        overlay.setOpaque(false);
        overlay.addMouseListener(new MouseAdapter() {});

        JPanel popup = new JPanel(new BorderLayout(0, 20));
        popup.setBackground(new Color(252, 253, 255));
        popup.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(166, 187, 211)),
                BorderFactory.createEmptyBorder(24, 30, 28, 30)
        ));

        JLabel heading = new JLabel("경기 종료", SwingConstants.CENTER);
        heading.setFont(new Font("SansSerif", Font.BOLD, 15));
        heading.setForeground(new Color(74, 91, 111));
        popup.add(heading, BorderLayout.NORTH);

        matchResult.setHorizontalAlignment(SwingConstants.CENTER);
        matchResult.setFont(new Font("SansSerif", Font.BOLD, 44));
        matchResult.setForeground(new Color(22, 39, 55));
        popup.add(matchResult, BorderLayout.CENTER);

        returnButton.setFont(new Font("SansSerif", Font.BOLD, 15));
        returnButton.setPreferredSize(new Dimension(210, 42));
        returnButton.setEnabled(false);
        returnButton.addActionListener(e -> returnToWaitingRoom());
        JPanel buttonRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        buttonRow.setOpaque(false);
        buttonRow.add(returnButton);
        popup.add(buttonRow, BorderLayout.SOUTH);

        overlay.add(popup);
        return overlay;
    }

    private void returnToWaitingRoom() {
        if (returningToRoom) return;
        returningToRoom = true;
        SoundManager.stopBgm();
        new RoomScreen(waitingRoomState);
        dispose();
    }

    private void loadStageIcons() {
        for (int i = 0; i < STAGE_COUNT; i++) {
            String path = "images/hud_character_" + (i + 1) + ".png";
            stageIcons[i] = loadScaledIcon(path, STAGE_ICON_SIZE);
        }
    }

    private JPanel createStageBarPanel() {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.CENTER, STAGE_ICON_GAP, 2));
        panel.setOpaque(false);
        for (int i = 0; i < STAGE_COUNT; i++) {
            JLabel label = new JLabel(stageIcons[i]);
            label.setHorizontalAlignment(JLabel.CENTER);
            label.setVerticalAlignment(JLabel.CENTER);
            label.setPreferredSize(new Dimension(STAGE_ICON_SIZE, STAGE_ICON_SIZE + 6));
            stageLabels[i] = label;
            panel.add(label);
        }
        return panel;
    }

    private void layoutStageBar(JLayeredPane layeredPane) {
        if (stageBarPanel == null) return;
        int totalWidth = STAGE_COUNT * STAGE_ICON_SIZE + (STAGE_COUNT - 1) * STAGE_ICON_GAP + 16;
        int totalHeight = STAGE_ICON_SIZE + 10;
        int containerWidth = layeredPane.getWidth() > 0 ? layeredPane.getWidth() : getWidth();
        int x = Math.max(0, (containerWidth - totalWidth) / 2);
        int y = 6;
        stageBarPanel.setBounds(x, y, totalWidth, totalHeight);
        int progressWidth = 264;
        waveProgressLabel.setBounds((containerWidth - progressWidth) / 2,
                y + totalHeight + 2, progressWidth, 24);
        stageBarPanel.revalidate();
        stageBarPanel.repaint();
    }

    public void setStageLevel(int stageLevel) {
        int clamped = Math.max(1, Math.min(STAGE_COUNT, stageLevel));
        boolean changed = !stageInitialized || clamped != currentStageLevel;
        currentStageLevel = clamped;
        stageInitialized = true;
        SwingUtilities.invokeLater(() -> {
            for (int i = 0; i < STAGE_COUNT; i++) {
                boolean active = (i + 1) == clamped;
                stageLabels[i].setBorder(null);
                stageLabels[i].setVerticalAlignment(active ? JLabel.TOP : JLabel.BOTTOM);
            }
            if (stageBarPanel != null) {
                stageBarPanel.revalidate();
                stageBarPanel.repaint();
            }
            if (changed && !matchEnded) {
                triggerLevelBanner(clamped);
            }
        });
    }

    private void loadHeartIcons() {
        heartFullIcon = loadScaledIcon("images/hud_heart.png", HEART_SIZE);
        heartEmptyIcon = loadScaledIcon("images/hud_heart_empty.png", HEART_SIZE);
    }

    private ImageIcon loadScaledIcon(String path, int size) {
        ImageIcon raw = null;
        URL resourceUrl = GameFrame.class.getResource("/" + path);
        if (resourceUrl != null) {
            raw = new ImageIcon(resourceUrl);
        } else {
            File file = new File(path);
            if (file.isFile()) {
                raw = new ImageIcon(file.getAbsolutePath());
            }
        }
        if (raw == null || raw.getIconWidth() <= 0 || raw.getIconHeight() <= 0) {
            System.out.println("[GameFrame] 이미지 로딩 실패: " + path);
            return new ImageIcon();
        }
        Image scaled = raw.getImage().getScaledInstance(size, size, Image.SCALE_SMOOTH);
        return new ImageIcon(scaled);
    }

    private JPanel createHeartRowPanel(JLabel[] targetLabels) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 0));
        row.setOpaque(false);
        for (int i = 0; i < MAX_HEARTS; i++) {
            JLabel label = new JLabel(heartFullIcon);
            targetLabels[i] = label;
            row.add(label);
        }
        return row;
    }

    public void setHearts(boolean isMine, int remainingHearts) {
        int clamped = Math.max(0, Math.min(MAX_HEARTS, remainingHearts));
        if (isMine) {
            myHearts = clamped;
        } else {
            enemyHearts = clamped;
        }
        JLabel[] labels = isMine ? myHeartLabels : enemyHeartLabels;
        SwingUtilities.invokeLater(() -> {
            for (int i = 0; i < MAX_HEARTS; i++) {
                labels[i].setIcon(i < clamped ? heartFullIcon : heartEmptyIcon);
            }
            if (labels[0].getParent() != null) {
                labels[0].getParent().revalidate();
                labels[0].getParent().repaint();
            }
        });
    }

    private void reportAuraHit(int diceId, double cx, double cy, double radius, int diceLevel) {
        if (matchEnded) return;
        if (cy < bulletLayer.getHeight() / 2.0) return;
        List<Integer> ids = mainBgPanel.monstersInCircle(true, cx, cy, radius);
        if (ids.isEmpty()) return;
        StringBuilder message = new StringBuilder(Protocol.AURA_HIT).append(' ').append(diceLevel);
        for (int id : ids) message.append(' ').append(id);
        NetworkClient.getInstance().send(message.toString());
    }

    private void updateEliteCooldown(int remainingTicks) {
        int remainingSeconds = (int) Math.ceil(remainingTicks * Protocol.GAME_TICK_MS / 1000.0);
        eliteSummonBtn.setText(remainingSeconds > 0 ? "엘리트 대기 " + remainingSeconds + "초" : ELITE_SUMMON_LABEL);
        eliteSummonBtn.setEnabled(remainingSeconds <= 0);
    }

    private void updateSpLabel() {
        spLabel.setText("SP: " + mySp);
        summonBtn.setText("소환 (" + mySummonCost + " SP)");
        summonBtn.setEnabled(true);
    }

    private void updateMyDiceFlags(String[] cellData) {
        boolean basic = false;
        boolean slow = false;
        boolean rapid = false;
        boolean nonSlow = false;
        for (String cell : cellData) {
            if (cell == null || "-".equals(cell)) continue;
            String type = cell.split(":")[0].trim().toUpperCase();
            if (!"SLOW".equals(type)) nonSlow = true;
            if ("BASIC".equals(type)) basic = true;
            else if ("SLOW".equals(type)) slow = true;
            else if ("RAPID".equals(type)) rapid = true;
        }
        hasBasicDice = basic;
        hasSlowDice = slow;
        hasRapidDice = rapid;
        hasNonSlowDice = nonSlow;
    }

    // 서버 메시지 수신 및 보드 동기화
    private void handleServerMessage(String line) {
        System.out.println("[GameFrame 수신] " + line);

        if (matchEnded) {
            if (line.startsWith(Protocol.ROOM_STATE + " ")) {
                String state = line.substring(Protocol.ROOM_STATE.length() + 1).strip();
                String[] fields = state.split("\\s+", 4);
                if (fields.length == 4 && "WAITING".equals(fields[2])) {
                    waitingRoomState = state;
                    if (!returnButton.isEnabled()) {
                        returnButton.setEnabled(true);
                        returnButton.requestFocusInWindow();
                    }
                }
            }
            return;
        }

        if (line.startsWith(Protocol.GAME_OVER + " ")) {
            try {
                int winnerId = Integer.parseInt(line.substring(Protocol.GAME_OVER.length()).strip());
                int myId = NetworkClient.getInstance().getMyPlayerId();
                finishMatch(winnerId == 0 ? "무승부" : winnerId == myId ? "승리" : "패배");
            } catch (NumberFormatException ignored) {
                // 잘못된 경기 결과는 표시하지 않는다.
            }
        } else if (line.startsWith(Protocol.DICE_STATE + " ")) {
            String payload = line.substring(
                    Protocol.DICE_STATE.length() + 1
            ).strip();

            parseAndApplyDiceState(payload);

        } else if (line.startsWith(Protocol.MONSTER_STATE + " ")) {
            String[] fields = line.split("\\s+", 7);
            if (fields.length < 7) return;
            try {
                int lanePlayerId = Integer.parseInt(fields[1]);
                int laneHp = Integer.parseInt(fields[2]);
                int wave = Integer.parseInt(fields[3]);
                int tick = Integer.parseInt(fields[4]);
                int eliteCooldown = Integer.parseInt(fields[5]);
                int myId = NetworkClient.getInstance().getMyPlayerId();

                boolean bulletsLanded = bulletLayer.finishAttacks(lanePlayerId, tick);
                boolean damaged = mainBgPanel.applyMonsterState(line, myId);
                boolean isMine = lanePlayerId == myId;
                // BASIC/RAPID: 탄이 명중 처리되는 순간 hit.wav
                // SLOW: 오라 피해는 tick 사이(tick 값 불변)에 들어오므로 그때 slowdice_hit.wav
                boolean tickAdvanced = isMine && tick != lastOwnMonsterTick;
                if (isMine) lastOwnMonsterTick = tick;
                final boolean playHit = isMine && bulletsLanded;
                final boolean playSlow = isMine && damaged && !tickAdvanced;
                if (playHit || playSlow) {
                    SwingUtilities.invokeLater(() -> {
                        System.out.println("[SOUND] hit=" + playHit + " slow=" + playSlow);
                        if (playHit) SoundManager.playHitSfx();
                        if (playSlow) SoundManager.playSlowHitSfx();
                    });
                }
                setHearts(isMine, laneHp);
                if (isMine) updateEliteCooldown(eliteCooldown);
                setStageLevel(wave);
            } catch (NumberFormatException ignored) {
                // 잘못된 몬스터 상태는 무시한다.
            }
        } else if (line.startsWith(Protocol.WAVE_PROGRESS + " ")) {
            String[] fields = line.split("\\s+");
            if (fields.length != 3) return;
            try {
                int kills = Integer.parseInt(fields[1]);
                int goal = Integer.parseInt(fields[2]);
                if (kills < 0 || goal < 0 || kills > goal) return;
                waveProgressLabel.setText(goal == 0 ? "최종 라운드"
                        : "다음 라운드까지 · 일반 몬스터 " + kills + " / " + goal);
                waveProgressLabel.setVisible(true);
            } catch (NumberFormatException ignored) {
                // 잘못된 진행도는 표시하지 않는다.
            }
        } else if (line.startsWith(Protocol.ATTACK + " ")) {
            String[] fields = line.split("\\s+");
            if (fields.length != 5) return;
            try {
                int playerId = Integer.parseInt(fields[1]);
                Board board = playerId == NetworkClient.getInstance().getMyPlayerId() ? bottomBoard : topBoard;
                board.animateAttack(playerId, Integer.parseInt(fields[2]),
                        Integer.parseInt(fields[3]), Integer.parseInt(fields[4]));
            } catch (NumberFormatException ignored) {
                // 잘못된 공격 알림은 표시하지 않는다.
            }
        } else if (line.startsWith(Protocol.ERROR + " ")) {
            String errMsg = line.substring(
                    Protocol.ERROR.length() + 1
            ).strip();

            if ("GAME_INTERRUPTED".equals(errMsg)) {
                finishMatch("상대방 퇴장", false);
                SwingUtilities.invokeLater(() -> noticeOverlay.showModal(
                        PixelNoticeOverlay.Tone.DANGER,
                        "연결 종료",
                        "상대방이 게임을 떠났습니다.",
                        "대기실로",
                        this::returnToWaitingRoom
                ));
                return;
            }

            if ("EMPTY_CELL".equals(errMsg)) {
                System.out.println("[무시됨] 빈 칸 이동 불가");
                return;
            }

            if ("ELITE_COOLDOWN".equals(errMsg)) {
                SwingUtilities.invokeLater(() -> noticeOverlay.showToast(
                        PixelNoticeOverlay.Tone.WARNING,
                        "쿨타임",
                        "엘리트 소환 대기 중입니다."
                ));
                return;
            }

            if ("NOT_ENOUGH_SP".equals(errMsg)) {
                if (!spShortShown) {
                    spShortShown = true;
                    SwingUtilities.invokeLater(() -> noticeOverlay.showToast(
                            PixelNoticeOverlay.Tone.WARNING,
                            "SP 부족",
                            "SP가 충전되면 다시 소환하세요."
                    ));
                }
                return;
            }

            if ("FIELD_FULL".equals(errMsg)) {
                SwingUtilities.invokeLater(() -> noticeOverlay.showToast(
                        PixelNoticeOverlay.Tone.WARNING,
                        "보드 가득 참",
                        "합성으로 칸을 비워주세요."
                ));
                return;
            }

            SwingUtilities.invokeLater(() -> noticeOverlay.showModal(
                    PixelNoticeOverlay.Tone.WARNING,
                    "알림",
                    "게임 에러: " + errMsg,
                    "확인",
                    null
            ));
        }
    }

    private void finishMatch(String result) {
        finishMatch(result, true);
    }

    private void finishMatch(String result, boolean showResultOverlay) {
        matchEnded = true;
        gameTimer.stop();
        if (bannerAnimTimer != null) bannerAnimTimer.stop();
        if (levelBannerPanel != null) levelBannerPanel.setVisible(false);
        summonBtn.setEnabled(false);
        eliteSummonBtn.setEnabled(false);
        topBoard.finishMatch();
        bottomBoard.finishMatch();
        bulletLayer.finishMatch();
        mainBgPanel.finishMatch();
        matchResult.setText(result);
        resultOverlay.setVisible(showResultOverlay);
        if (showResultOverlay) {
            getRootPane().setDefaultButton(returnButton);
        }
    }

    private void parseAndApplyDiceState(String data) {
        String[] tokens = data.split("\\s+");

        if (tokens.length < 21) {
            System.out.println(
                    "DICE_STATE 토큰 개수 부족: " + tokens.length
            );
            return;
        }

        try {
            int playerId = Integer.parseInt(tokens[0]);
            int sp = Integer.parseInt(tokens[1]);
            int summonCost = Integer.parseInt(tokens[2]);

            String[] cellData = new String[15];

            for (int i = 0; i < 15; i++) {
                cellData[i] = tokens[6 + i];
            }

            int myId = NetworkClient.getInstance().getMyPlayerId();

            if (playerId == myId) {
                mySp = sp;
                mySummonCost = summonCost;
                updateMyDiceFlags(cellData);

                if (mySp >= mySummonCost) {
                    spShortShown = false;
                }

                updateSpLabel();

                bottomBoard.updateBoardState(
                        sp, summonCost, cellData
                );
            } else {
                topBoard.updateBoardState(
                        sp, summonCost, cellData
                );
            }

        } catch (Exception e) {
            System.out.println(
                    "DICE_STATE 파싱 오류: " + e.getMessage()
            );
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(GameFrame::new);
    }
}