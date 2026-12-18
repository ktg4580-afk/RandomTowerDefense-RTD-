package client;

import common.Protocol;
import javax.swing.*;
import java.awt.*;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import javax.imageio.ImageIO;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class MainBackgroundPanel extends JPanel {
    private static final int PATH_WIDTH = 72;
    /** 아래 레인 스폰/깃발이 화면 하단 끝에서 떨어지는 거리(px). */
    private static final int LANE_END_MARGIN_Y = 12;
    /** 위쪽 깃발이 상단 밖으로 잘리지 않도록 확보하는 Y 기준값(px). */
    private static final int OPP_LANE_END_MARGIN_Y = 48;
    /** 몬스터 생성 지점 타일 이미지 크기(px). */
    private static final int SPAWN_GATE_SIZE = 44;
    private static final String SPAWN_GATE_TILE_FILE = "tile_0094.png";
    /** 가운데 가로 길의 Y 오프셋(px). 타일 길 위치는 이 값으로 유지한다. */
    private static final int BRIDGE_OFFSET_Y = 14;
    /** 가로 길 중심선 기준 아래 레인 꺾임 간격(px). */
    private static final int BRIDGE_SPLIT_GAP_Y = 14;
    /** 아래 레인이 오른쪽으로 꺾이는 추가 높이 보정(px). 음수면 더 위로 올라간 뒤 꺾인다. */
    private static final int OWN_TURN_OFFSET_Y = -28;
    /** 위쪽 레인이 오른쪽으로 꺾이는 추가 높이 보정(px). 더 작은 음수일수록 덜 내려가고 위에서 꺾인다. */
    private static final int OPP_TURN_OFFSET_Y = -44;
    private static final long MOVEMENT_NANOS = Protocol.GAME_TICK_MS * 1_000_000L;
    /** 스폰 게이트(tile_0094.png) 위치는 유지하고, 몬스터 출발 위치만 끝쪽으로 당긴다. */
    private static final int OWN_SPAWN_GATE_OFFSET_Y = -28;
    private static final int OWN_MONSTER_START_OFFSET_Y = 24;
    private static final int OPP_MONSTER_START_OFFSET_Y = -36;
    /** 몬스터 이미지 높이(px). 길 폭(PATH_WIDTH)보다 작게 둔다. */
    private static final int MONSTER_SIZE = 36;
    private static final double ELITE_SIZE_SCALE = 1.5;
    /** 맞았을 때 피격 그림으로 보이는 시간(ms). 0이면 피격 연출을 쓰지 않는다. */
    private static final long HIT_POSE_NANOS = 250 * 1_000_000L;

    // ===== 배경 / 깃발 설정 =====
    private static final String IMAGE_DIR = "images/";
    private static final String THEME = "hills";
    private static final String STYLE = "color";
    private static final double BAND_RATIO = 0.40;
    private static final double CLOUD_SPEED = 12.0;
    private static final int FLAG_SIZE = 44;
    private static final int FLAG_FRAME_MS = 250;
    private static final String OWN_FLAG_COLOR = "green";
    private static final String OPPONENT_FLAG_COLOR = "red";
    private static final boolean FLAG_FLIP = true;
    private static final double FLAG_POLE_RATIO = 0.156;

    private static final Color SKY_COLOR = new Color(195, 227, 255);
    private static final Color GRASS_COLOR = new Color(46, 204, 113);
    private static final Color SAND_COLOR = new Color(243, 199, 165);
    private static final Color DIRT_COLOR = new Color(222, 126, 79);
    // =========================================================

    private BufferedImage backdrop;
    private BufferedImage cloudTile;
    private BufferedImage spawnGateTile;
    private BufferedImage[] ownFlag;
    private BufferedImage[] opponentFlag;
    private boolean imagesLoaded;
    private BufferedImage sceneryImage;
    private BufferedImage cloudsImage;

    // 타일 기반 H길 세트
    private BufferedImage grassDirtTL, grassDirtT, grassDirtTR;
    private BufferedImage grassDirtL, dirtCenter, grassDirtR;
    private BufferedImage grassDirtBL, grassDirtB, grassDirtBR;

    private static final String BGM_FILE = "bgm.wav";
    private static final float BGM_GAIN_DB = -25.0f;

    private record Monster(
            int id,
            String type,
            int spawnWave,
            int hp,
            int maxHp,
            double position,
            double previousPosition,
            double targetPosition,
            long movementStarted,
            long hitAt,
            int tick
    ) {
        boolean isElite() {
            return "ELITE".equals(type);
        }

        int drawSize() {
            return isElite() ? (int) Math.round(MONSTER_SIZE * ELITE_SIZE_SCALE) : MONSTER_SIZE;
        }

        double displayedPosition(long now) {
            double progress = Math.min(1.0, Math.max(0.0, (now - movementStarted) / (double) MOVEMENT_NANOS));
            double start = previousPosition;
            double end = targetPosition;
            return start + (end - start) * progress;
        }

        MonsterSprites.State spriteState(long now) {
            if (now - hitAt < HIT_POSE_NANOS) return MonsterSprites.State.HIT;
            return displayedPosition(now) < Protocol.MONSTER_PATH_LENGTH ? MonsterSprites.State.MOVE : MonsterSprites.State.IDLE;
        }
    }

    private final Timer movementTimer = new Timer(16, event -> {
        checkFlagCollisions(System.nanoTime());
        repaint();
    });
    private List<Monster> ownMonsters = List.of();
    private List<Monster> opponentMonsters = List.of();
    private final Set<String> triggeredFlagHits = new HashSet<>();

    @FunctionalInterface
    public interface LaneEndListener {
        void onLaneEndReached(boolean ownLane, int monsterId);
    }

    private LaneEndListener laneEndListener;

    public void setLaneEndListener(LaneEndListener listener) {
        this.laneEndListener = listener;
    }

    public MainBackgroundPanel() {
        setLayout(new GridBagLayout());
        setBackground(SKY_COLOR);
    }

    @Override
    public void addNotify() {
        super.addNotify();
        movementTimer.start();
        SoundManager.playBgmLoop(BGM_FILE, BGM_GAIN_DB);
    }

    @Override
    public void removeNotify() {
        movementTimer.stop();
        SoundManager.stopBgm();
        super.removeNotify();
    }

    void finishMatch() {
        movementTimer.stop();
        SoundManager.stopBgm();
    }

    boolean applyMonsterState(String line, int myPlayerId) {
        String[] fields = line.split("\\s+");
        if (fields.length < 7) return false;
        try {
            int playerId = Integer.parseInt(fields[1]);
            int wave = Math.max(1, Integer.parseInt(fields[3]));
            int tick = Integer.parseInt(fields[4]);
            int count = Integer.parseInt(fields[6]);
            if (count != fields.length - 7) return false;

            boolean ownLane = playerId == myPlayerId;
            boolean anyOwnDamaged = false;
            long now = System.nanoTime();
            List<Monster> monsters = new ArrayList<>(count);
            Set<Integer> aliveIds = new HashSet<>(count);
            for (int i = 7; i < fields.length; i++) {
                String[] monster = fields[i].split(":");
                if (monster.length != 5) return false;
                int id = Integer.parseInt(monster[0]);
                String type = monster[1];
                int hp = Integer.parseInt(monster[2]);
                int maxHp = Integer.parseInt(monster[3]);
                double position = Double.parseDouble(monster[4]);
                if (hp <= 0 || hp > maxHp || position < 0 || position > Protocol.MONSTER_PATH_LENGTH) return false;

                Monster previous = findMonster(ownLane, id);
                int spawnWave = previous != null ? previous.spawnWave() : wave;
                boolean damaged = previous != null && hp < previous.hp();
                if (damaged && ownLane) {
                    anyOwnDamaged = true;
                }
                long hitAt = previous == null ? now - 2 * HIT_POSE_NANOS - 1
                        : damaged ? now : previous.hitAt();
                aliveIds.add(id);

                if (previous != null && previous.tick() == tick) {
                    monsters.add(new Monster(id, type, spawnWave, hp, maxHp, previous.position(),
                            previous.previousPosition(), previous.targetPosition(),
                            previous.movementStarted(), hitAt, tick));
                    continue;
                }

                double currentDisplayed = previous == null ? position : previous.displayedPosition(now);
                double stepPerTick = "ELITE".equals(type) ? 0.45 : 1.0;
                double nextTarget = Math.min(Protocol.MONSTER_PATH_LENGTH, position + stepPerTick);
                monsters.add(new Monster(id, type, spawnWave, hp, maxHp, position, currentDisplayed, nextTarget, now, hitAt, tick));
            }
            if (ownLane) ownMonsters = monsters;
            else opponentMonsters = monsters;
            pruneTriggeredHits(ownLane, aliveIds);
            checkFlagCollisions(now);
            repaint();
            return anyOwnDamaged;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private void pruneTriggeredHits(boolean ownLane, Set<Integer> aliveIds) {
        String prefix = (ownLane ? "OWN:" : "OPP:");
        triggeredFlagHits.removeIf(key -> {
            if (!key.startsWith(prefix)) return false;
            try {
                int id = Integer.parseInt(key.substring(prefix.length()));
                return !aliveIds.contains(id);
            } catch (NumberFormatException e) {
                return true;
            }
        });
    }

    private int laneEndY(boolean ownLane) {
        int half = PATH_WIDTH / 2;
        int maxY = Math.max(half, getHeight() - half);
        if (ownLane) {
            return Math.max(half, Math.min(maxY, getHeight() - LANE_END_MARGIN_Y));
        }
        int minFlagY = FLAG_SIZE;
        return Math.max(minFlagY, Math.min(maxY, Math.max(OPP_LANE_END_MARGIN_Y, FLAG_SIZE + 4)));
    }

    private Rectangle flagBounds(boolean ownLane) {
        int half = PATH_WIDTH / 2;
        int endX = Math.max(half, getWidth() - half);
        int endY = laneEndY(ownLane);
        int size = FLAG_SIZE;
        int poleOffset = (int) Math.round(size * FLAG_POLE_RATIO);
        int left = FLAG_FLIP ? (endX + poleOffset - size) : (endX - poleOffset);
        int top = endY - size;
        return new Rectangle(left, top, size, size);
    }

    private Rectangle monsterBounds(Monster monster, boolean ownLane, long now) {
        Point2D.Double point = monsterPoint(monster, ownLane, now);
        int size = monster.drawSize();
        int half = size / 2;
        return new Rectangle(
                (int) Math.round(point.x) - half,
                (int) Math.round(point.y) - half,
                size,
                size
        );
    }

    private void checkFlagCollisions(long now) {
        if (laneEndListener == null || getWidth() <= 0 || getHeight() <= 0) return;
        checkLaneFlagCollision(true, ownMonsters, now);
        checkLaneFlagCollision(false, opponentMonsters, now);
    }

    private void checkLaneFlagCollision(boolean ownLane, List<Monster> monsters, long now) {
        Rectangle flagRect = flagBounds(ownLane);
        String prefix = ownLane ? "OWN:" : "OPP:";
        for (Monster monster : monsters) {
            String key = prefix + monster.id();
            if (triggeredFlagHits.contains(key)) continue;
            Rectangle mRect = monsterBounds(monster, ownLane, now);
            if (flagRect.intersects(mRect)) {
                triggeredFlagHits.add(key);
                laneEndListener.onLaneEndReached(ownLane, monster.id());
            }
        }
    }

    Point2D.Double getMonsterPoint(boolean ownLane, int monsterId) {
        Monster monster = findMonster(ownLane, monsterId);
        return monster == null ? null : monsterPoint(monster, ownLane, System.nanoTime());
    }

    List<Integer> monstersInCircle(boolean ownLane, double cx, double cy, double radius) {
        List<Monster> monsters = ownLane ? ownMonsters : opponentMonsters;
        List<Integer> ids = new ArrayList<>();
        long now = System.nanoTime();
        for (Monster monster : monsters) {
            Point2D.Double point = monsterPoint(monster, ownLane, now);
            if (Math.hypot(point.x - cx, point.y - cy) <= radius) ids.add(monster.id());
        }
        return ids;
    }

    private Monster findMonster(boolean ownLane, int monsterId) {
        List<Monster> monsters = ownLane ? ownMonsters : opponentMonsters;
        for (Monster monster : monsters) {
            if (monster.id() == monsterId) return monster;
        }
        return null;
    }

    private Point2D.Double monsterPoint(Monster monster, boolean ownLane, long now) {
        int left = PATH_WIDTH / 2;
        int right = Math.max(left, getWidth() - left);
        int ownStartY = laneEndY(true) + OWN_MONSTER_START_OFFSET_Y;
        int oppStartY = laneEndY(false) + OPP_MONSTER_START_OFFSET_Y;
        int startY = ownLane ? ownStartY : oppStartY;

        double roadCenterY = getHeight() / 2.0 + BRIDGE_OFFSET_Y;
        double ownTurnY = roadCenterY + BRIDGE_SPLIT_GAP_Y + OWN_TURN_OFFSET_Y;
        double oppTurnY = roadCenterY - BRIDGE_SPLIT_GAP_Y + OPP_TURN_OFFSET_Y;
        double turnY = ownLane ? ownTurnY : oppTurnY;

        double verticalLength = Math.max(1.0, Math.max(
                Math.abs(ownTurnY - ownStartY),
                Math.abs(oppTurnY - oppStartY)
        ));
        double horizontalLength = Math.max(0.0, right - left);
        double routeLength = 2.0 * verticalLength + horizontalLength;

        double progress = Math.max(0.0, Math.min(1.0,
                monster.displayedPosition(now) / Protocol.MONSTER_PATH_LENGTH));
        double distance = routeLength * progress;

        double x;
        double y;
        if (distance <= verticalLength) {
            x = left;
            double t = distance / verticalLength;
            y = startY + (turnY - startY) * t;
        } else if (distance <= verticalLength + horizontalLength) {
            x = left + (distance - verticalLength);
            y = turnY;
        } else {
            x = right;
            double tail = Math.min(verticalLength, distance - verticalLength - horizontalLength);
            double t = tail / verticalLength;
            y = turnY + (startY - turnY) * t;
        }
        return new Point2D.Double(x, y);
    }

    private void drawSpawnGates(Graphics2D g) {
        if (spawnGateTile == null || getWidth() <= 0 || getHeight() <= 0) return;
        int left = PATH_WIDTH / 2;
        int oppGateY = laneEndY(false) + OPP_MONSTER_START_OFFSET_Y;
        int ownGateY = laneEndY(true) + OWN_SPAWN_GATE_OFFSET_Y;
        int size = SPAWN_GATE_SIZE;
        int half = size / 2;

        Object oldInterp = g.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.drawImage(spawnGateTile, left - half, oppGateY - half, size, size, null);
        g.drawImage(spawnGateTile, left - half, ownGateY - half, size, size, null);
        if (oldInterp != null) {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, oldInterp);
        }
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2d = (Graphics2D) g;

        g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        int width = getWidth();
        int height = getHeight();
        long now = System.nanoTime();

        drawBackdrop(g2d, width, height);
        drawTiledHPath(g2d, width, height);
        drawSpawnGates(g2d);
        drawFlag(g2d, false);
        drawFlag(g2d, true);
        drawMonsters(g2d, opponentMonsters, false, now);
        drawMonsters(g2d, ownMonsters, true, now);
    }

    private static Color groundColor() {
        if (!"color".equals(STYLE)) return SKY_COLOR;
        if ("desert".equals(THEME)) return SAND_COLOR;
        if ("mushrooms".equals(THEME)) return DIRT_COLOR;
        return GRASS_COLOR;
    }

    private static BufferedImage loadImage(String file) {
        String path = IMAGE_DIR + file;
        try {
            URL url = MainBackgroundPanel.class.getResource("/" + path);
            if (url != null) return ImageIO.read(url);
            File f = new File(path);
            if (f.isFile()) return ImageIO.read(f);
        } catch (IOException e) {
            System.out.println("[MainBackgroundPanel] 이미지 로딩 오류: " + path + " - " + e.getMessage());
            return null;
        }
        System.out.println("[MainBackgroundPanel] 이미지를 찾지 못함: " + path
                + " (실행 폴더: " + new File("").getAbsolutePath() + ")");
        return null;
    }

    private static BufferedImage loadFirstExisting(String... candidates) {
        for (String name : candidates) {
            BufferedImage img = loadImage(name);
            if (img != null) return img;
        }
        return null;
    }

    private static BufferedImage[] loadFlag(String color) {
        List<BufferedImage> frames = new ArrayList<>();
        for (String suffix : new String[] { "a", "b" }) {
            BufferedImage image = loadImage("flag_" + color + "_" + suffix + ".png");
            if (image != null) frames.add(image);
        }
        return frames.toArray(new BufferedImage[0]);
    }

    private void loadImagesOnce() {
        if (imagesLoaded) return;
        imagesLoaded = true;
        cloudsImage = loadImage("background_clouds.png");
        spawnGateTile = loadImage(SPAWN_GATE_TILE_FILE);
        sceneryImage = loadImage("background_" + STYLE + "_" + THEME + ".png");
        ownFlag = loadFlag(OWN_FLAG_COLOR);
        opponentFlag = loadFlag(OPPONENT_FLAG_COLOR);

        grassDirtTL = loadImage("tile_0012.png");
        grassDirtT  = loadImage("tile_0013.png");
        grassDirtTR = loadImage("tile_0014.png");
        grassDirtL  = loadFirstExisting("tile_0024_2.png", "tile_0024.png");
        dirtCenter  = loadFirstExisting("tile_0025_2.png", "tile_0025.png");
        grassDirtR  = loadFirstExisting("tile_0026_2.png", "tile_0026.png");
        grassDirtBL = loadImage("tile_0036.png");
        grassDirtB  = loadImage("tile_0037.png");
        grassDirtBR = loadImage("tile_0038.png");
    }

    private static BufferedImage scaled(BufferedImage source, int size) {
        BufferedImage result = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = result.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(source, 0, 0, size, size, null);
        g.dispose();
        return result;
    }

    private BufferedImage pickDirtTile(boolean[][] road, int r, int c) {
        int rows = road.length;
        int cols = road[0].length;
        boolean up    = r > 0 && road[r - 1][c];
        boolean down  = r < rows - 1 && road[r + 1][c];
        boolean left  = c > 0 && road[r][c - 1];
        boolean right = c < cols - 1 && road[r][c + 1];

        if (!up && !left && down && right) return grassDirtTL != null ? grassDirtTL : dirtCenter;
        if (!up && right && down && !left) return grassDirtTR != null ? grassDirtTR : dirtCenter;
        if (up && !left && !down && right) return grassDirtBL != null ? grassDirtBL : dirtCenter;
        if (up && left && !down && !right) return grassDirtBR != null ? grassDirtBR : dirtCenter;
        if (!up && left && right) return grassDirtT != null ? grassDirtT : dirtCenter;
        if (!down && left && right) return grassDirtB != null ? grassDirtB : dirtCenter;
        if (!left && up && down) return grassDirtL != null ? grassDirtL : dirtCenter;
        if (!right && up && down) return grassDirtR != null ? grassDirtR : dirtCenter;
        return dirtCenter;
    }

    private void drawTiledHPath(Graphics2D g2d, int width, int height) {
        if (width <= 0 || height <= 0) return;
        loadImagesOnce();

        int tileSize = Math.max(16, PATH_WIDTH / 2);
        int cols = Math.max(3, (int) Math.ceil(width / (double) tileSize));
        int rows = Math.max(3, (int) Math.ceil(height / (double) tileSize));
        int roadCols = Math.max(1, (int) Math.round(PATH_WIDTH / (double) tileSize));

        int offsetRows = (int) Math.round(BRIDGE_OFFSET_Y / (double) tileSize);
        int midStart = Math.max(0, Math.min(rows - roadCols, rows / 2 - roadCols / 2 + offsetRows));
        int midEnd = Math.min(rows, midStart + roadCols);

        boolean[][] road = new boolean[rows][cols];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                boolean leftLeg = c < roadCols;
                boolean rightLeg = c >= cols - roadCols;
                boolean centerBridge = r >= midStart && r < midEnd;
                road[r][c] = leftLeg || rightLeg || centerBridge;
            }
        }

        Object oldInterp = g2d.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);

        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (!road[r][c]) continue;
                BufferedImage tile = pickDirtTile(road, r, c);
                if (tile == null) continue;
                int x = c * tileSize;
                int y = r * tileSize;
                int drawW = Math.min(tileSize, width - x);
                int drawH = Math.min(tileSize, height - y);
                g2d.drawImage(tile, x, y, drawW, drawH, null);
            }
        }

        if (oldInterp != null) {
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, oldInterp);
        }
    }

    private void drawBackdrop(Graphics2D g, int width, int height) {
        if (width <= 0 || height <= 0) return;
        loadImagesOnce();
        int band = Math.max(1, (int) Math.round(height * BAND_RATIO));

        if (backdrop == null || backdrop.getWidth() != width || backdrop.getHeight() != height) {
            backdrop = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            Graphics2D b = backdrop.createGraphics();
            b.setColor(SKY_COLOR);
            b.fillRect(0, 0, width, height);
            b.setColor(groundColor());
            b.fillRect(0, 2 * band, width, height - 2 * band);
            if (sceneryImage != null) {
                BufferedImage tile = scaled(sceneryImage, band);
                for (int x = 0; x < width; x += band) b.drawImage(tile, x, band, null);
            } else {
                b.fillRect(0, band + band / 2, width, band);
            }
            b.dispose();
            cloudTile = cloudsImage == null ? null : scaled(cloudsImage, band);
        }

        g.drawImage(backdrop, 0, 0, null);
        if (cloudTile != null) {
            int offset = (int) ((System.currentTimeMillis() * CLOUD_SPEED / 1000.0) % band);
            for (int x = -offset; x < width; x += band) g.drawImage(cloudTile, x, 0, null);
        }
    }

    private void drawFlag(Graphics2D g, boolean ownLane) {
        BufferedImage[] frames = ownLane ? ownFlag : opponentFlag;
        int half = PATH_WIDTH / 2;
        int endX = Math.max(half, getWidth() - half);
        int endY = laneEndY(ownLane);
        int size = FLAG_SIZE;

        if (frames == null || frames.length == 0) {
            boolean wave = (System.currentTimeMillis() / FLAG_FRAME_MS) % 2 == 0;
            Color cloth = "green".equals(ownLane ? OWN_FLAG_COLOR : OPPONENT_FLAG_COLOR)
                    ? new Color(44, 201, 135) : new Color(229, 67, 65);
            int dir = FLAG_FLIP ? -1 : 1;
            g.setColor(new Color(120, 80, 40));
            g.fillRect(endX - 1, endY - size, 3, size);
            g.setColor(cloth);
            g.fillPolygon(new int[] { endX, endX + dir * (size / 2 + (wave ? 4 : 0)), endX },
                    new int[] { endY - size, endY - size * 3 / 4 + (wave ? 2 : -2), endY - size / 2 }, 3);
            return;
        }

        BufferedImage frame = frames[(int) ((System.currentTimeMillis() / FLAG_FRAME_MS) % frames.length)];
        int poleOffset = (int) Math.round(size * FLAG_POLE_RATIO);
        int top = endY - size;
        Object old = g.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        if (FLAG_FLIP) g.drawImage(frame, endX + poleOffset, top, -size, size, null);
        else g.drawImage(frame, endX - poleOffset, top, size, size, null);
        if (old != null) g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, old);
    }

    private void drawMonsters(Graphics2D graphics, List<Monster> monsters, boolean ownLane, long now) {
        for (Monster monster : monsters) {
            Point2D.Double point = monsterPoint(monster, ownLane, now);
            int x = (int) point.x;
            int y = (int) point.y;
            int size = monster.drawSize();

            MonsterSprites.draw(graphics, monster.spriteState(now), monster.type(), monster.spawnWave(), monster.id(),
                    x, y, MONSTER_SIZE);

            int barWidth = Math.max(24, size - 6);
            int barX = x - barWidth / 2;
            int barY = y - size / 2 - 6;
            graphics.setColor(Color.DARK_GRAY);
            graphics.fillRect(barX, barY, barWidth, 3);
            graphics.setColor(monster.isElite() ? new Color(235, 165, 20) : new Color(47, 164, 95));
            graphics.fillRect(barX, barY, (int) ((long) barWidth * monster.hp() / monster.maxHp()), 3);
        }
    }
}