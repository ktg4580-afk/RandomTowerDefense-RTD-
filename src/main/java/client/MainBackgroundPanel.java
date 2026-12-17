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
    private static final int PATH_WIDTH = 55;
    private static final long MOVEMENT_NANOS = Protocol.GAME_TICK_MS * 1_000_000L;

    /** 몬스터 이미지 높이(px). 길 폭(PATH_WIDTH)보다 작게 둔다. */
    private static final int MONSTER_SIZE = 36;
    private static final double ELITE_SIZE_SCALE = 1.5;
    /** 맞았을 때 피격 그림(frog_rest.png / character_yellow_hit.png)으로 보이는 시간(ms). 0이면 피격 연출을 쓰지 않는다. */
    private static final long HIT_POSE_NANOS = 250 * 1_000_000L;

    // ===== 배경 / 깃발 설정 (원하는 대로 바꿔도 되는 값) =====
    /** 이미지 폴더. MonsterSprites와 같은 폴더를 쓴다 (클래스패스 /images/ 우선, 없으면 실행 폴더 images/). */
    private static final String IMAGE_DIR = "images/";
    /** 풍경 테마: "hills", "trees", "mushrooms", "desert" 중 하나. */
    private static final String THEME = "hills";
    /** 풍경 그림 종류: "color"(선명한 그림 + 땅) 또는 "fade"(하늘색으로 흐린 그림, 땅 없음). */
    private static final String STYLE = "color";
    /** 구름 띠와 풍경 띠 각각의 높이 = 화면 높이 x 이 비율. */
    private static final double BAND_RATIO = 0.40;
    /** 구름이 옆으로 흐르는 속도(px/초). 0이면 멈춘다. */
    private static final double CLOUD_SPEED = 12.0;
    /** 깃발 크기(px)와 프레임(a/b) 한 장이 보이는 시간(ms). */
    private static final int FLAG_SIZE = 44;
    private static final int FLAG_FRAME_MS = 250;
    /** 길 끝 깃발 색: "green" 또는 "red". 내 길 / 상대 길. */
    private static final String OWN_FLAG_COLOR = "green";
    private static final String OPPONENT_FLAG_COLOR = "red";
    /** true면 깃발을 좌우 반전(천이 왼쪽으로 펄럭임). 길 끝이 화면 오른쪽 가장자리라 반전해야 잘리지 않는다. */
    private static final boolean FLAG_FLIP = true;
    /** 깃발 그림에서 깃대 중심의 가로 위치(그림 폭 대비 비율). */
    private static final double FLAG_POLE_RATIO = 0.156;

    // solid_* 이미지는 단색이라 파일을 읽지 않고 같은 색 값을 쓴다.
    private static final Color SKY_COLOR = new Color(195, 227, 255);   // background_solid_sky
    private static final Color GRASS_COLOR = new Color(46, 204, 113);  // background_solid_grass
    private static final Color SAND_COLOR = new Color(243, 199, 165);  // background_solid_sand
    private static final Color DIRT_COLOR = new Color(222, 126, 79);   // background_solid_dirt
    // =========================================================

    private BufferedImage backdrop;      // 하늘 + 풍경 + 땅 (크기가 바뀔 때만 다시 그림)
    private BufferedImage cloudTile;     // 화면 크기에 맞춰 줄인 구름 한 장
    private BufferedImage[] ownFlag;
    private BufferedImage[] opponentFlag;
    private boolean imagesLoaded;
    private BufferedImage sceneryImage;
    private BufferedImage cloudsImage;

    private record Monster(int id, String type, int hp, int maxHp, double position,
                           double previousPosition, double targetPosition, long movementStarted, long hitAt, int tick) {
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

        /** 지금 보여줄 그림 상태: 맞은 직후엔 HIT, 경로 끝 도달 전이면 MOVE. */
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
    }

    @Override
    public void removeNotify() {
        movementTimer.stop();
        super.removeNotify();
    }

    void finishMatch() {
        movementTimer.stop();
    }

    void applyMonsterState(String line, int myPlayerId) {
        String[] fields = line.split("\\s+");
        if (fields.length < 7) return;
        try {
            int playerId = Integer.parseInt(fields[1]);
            int tick = Integer.parseInt(fields[4]);
            int count = Integer.parseInt(fields[6]);
            if (count != fields.length - 7) return;

            boolean ownLane = playerId == myPlayerId;
            long now = System.nanoTime();
            List<Monster> monsters = new ArrayList<>(count);
            Set<Integer> aliveIds = new HashSet<>(count);
            for (int i = 7; i < fields.length; i++) {
                String[] monster = fields[i].split(":");
                if (monster.length != 5) return;
                int id = Integer.parseInt(monster[0]);
                String type = monster[1];
                int hp = Integer.parseInt(monster[2]);
                int maxHp = Integer.parseInt(monster[3]);
                double position = Double.parseDouble(monster[4]);
                if (hp <= 0 || hp > maxHp || position < 0 || position > Protocol.MONSTER_PATH_LENGTH) return;

                Monster previous = findMonster(ownLane, id);
                long hitAt = previous == null ? now - 2 * HIT_POSE_NANOS - 1
                        : hp < previous.hp() ? now : previous.hitAt();
                aliveIds.add(id);

                if (previous != null && previous.tick() == tick) {
                    monsters.add(new Monster(id, type, hp, maxHp, previous.position(),
                            previous.previousPosition(), previous.targetPosition(),
                            previous.movementStarted(), hitAt, tick));
                    continue;
                }

                double currentDisplayed = previous == null ? position : previous.displayedPosition(now);
                double stepPerTick = "ELITE".equals(type) ? 0.45 : 1.0;
                double nextTarget = Math.min(Protocol.MONSTER_PATH_LENGTH, position + stepPerTick);
                monsters.add(new Monster(id, type, hp, maxHp, position, currentDisplayed, nextTarget, now, hitAt, tick));
            }
            if (ownLane) ownMonsters = monsters;
            else opponentMonsters = monsters;
            pruneTriggeredHits(ownLane, aliveIds);
            checkFlagCollisions(now);
            repaint();
        } catch (NumberFormatException ignored) {
            // Keep the last valid snapshot.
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

    private Rectangle flagBounds(boolean ownLane) {
        int half = PATH_WIDTH / 2;
        int endX = Math.max(half, getWidth() - half);
        int endY = ownLane ? getHeight() - 65 : 65;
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

    /** 화면에 보이는 위치 기준으로, 원(중심 cx,cy / 반지름 radius) 안에 있는 몬스터 id 목록. */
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
        int startY = ownLane ? getHeight() - 65 : 65;
        int centerY = getHeight() / 2 + (ownLane ? 14 : -14);
        int verticalLength = Math.abs(centerY - startY);
        double routeLength = 2 * verticalLength + right - left;

        double distance = routeLength * monster.displayedPosition(now) / Protocol.MONSTER_PATH_LENGTH;
        double x = left + Math.max(0, Math.min(right - left, distance - verticalLength));
        double vertical = Math.min(distance, routeLength - distance);
        double y = startY + (ownLane ? -1 : 1) * Math.min(verticalLength, vertical);
        return new Point2D.Double(x, y);
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2d = (Graphics2D) g;

        g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        int width = getWidth();
        int height = getHeight();

        long now = System.nanoTime();

        // 1. 바탕: 하늘 + 풍경 + 땅, 그 위에 흐르는 구름
        drawBackdrop(g2d, width, height);

        // 2. H모양 길 (모래/흙 색)
        Color pathFill = pathFillColor();
        Color pathEdge = pathFill.darker();
        int pathWidth = PATH_WIDTH;
        int leftX = 0;
        int rightX = width - pathWidth;
        int centerY = height / 2 - pathWidth / 2;

        g2d.setColor(pathFill);
        g2d.fillRect(leftX, 0, pathWidth, height);
        g2d.fillRect(rightX, 0, pathWidth, height);
        g2d.fillRect(leftX, centerY, rightX - leftX + pathWidth, pathWidth);

        g2d.setColor(pathEdge);
        g2d.setStroke(new BasicStroke(2));
        // 바깥쪽 세로 테두리
        g2d.drawLine(leftX + 1, 0, leftX + 1, height);
        g2d.drawLine(rightX + pathWidth - 1, 0, rightX + pathWidth - 1, height);
        // 안쪽 세로 테두리 (가운데 가로 길과 만나는 구간은 비운다)
        g2d.drawLine(leftX + pathWidth, 0, leftX + pathWidth, centerY);
        g2d.drawLine(leftX + pathWidth, centerY + pathWidth, leftX + pathWidth, height);
        g2d.drawLine(rightX, 0, rightX, centerY);
        g2d.drawLine(rightX, centerY + pathWidth, rightX, height);
        // 가운데 가로 길 테두리
        g2d.drawLine(leftX + pathWidth, centerY, rightX, centerY);
        g2d.drawLine(leftX + pathWidth, centerY + pathWidth, rightX, centerY + pathWidth);

        // 3. 길 끝 깃발 (a/b 두 장을 번갈아 그려 펄럭이게 한다)
        drawFlag(g2d, false);
        drawFlag(g2d, true);

        // 4. 몬스터
        drawMonsters(g2d, opponentMonsters, false, now);
        drawMonsters(g2d, ownMonsters, true, now);
    }

    /** 길 색: 땅이 모래색인 사막 테마에서는 흙색, 나머지는 모래색. */
    private static Color pathFillColor() {
        return "desert".equals(THEME) && "color".equals(STYLE) ? DIRT_COLOR : SAND_COLOR;
    }

    /** 풍경 그림 아래를 채우는 땅 색. fade 그림은 아래가 하늘색으로 끝난다. */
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
        sceneryImage = loadImage("background_" + STYLE + "_" + THEME + ".png");
        ownFlag = loadFlag(OWN_FLAG_COLOR);
        opponentFlag = loadFlag(OPPONENT_FLAG_COLOR);
    }

    private static BufferedImage scaled(BufferedImage source, int size) {
        BufferedImage result = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = result.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(source, 0, 0, size, size, null);
        g.dispose();
        return result;
    }

    /**
     * 위에서부터 하늘 -> 구름 띠 -> 풍경 띠 -> 땅 순서로 쌓는다.
     * 움직이지 않는 부분은 한 번만 그려 두고, 구름만 매 프레임 옆으로 밀어 그린다.
     * 이미지가 없으면 하늘색/땅색 단색으로 대신 그린다.
     */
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

    /** 몬스터 경로가 끝나는 지점(오른쪽 세로 길의 끝)에 깃발을 세운다. 깃대 밑동이 그 지점에 온다. */
    private void drawFlag(Graphics2D g, boolean ownLane) {
        BufferedImage[] frames = ownLane ? ownFlag : opponentFlag;
        int half = PATH_WIDTH / 2;
        int endX = Math.max(half, getWidth() - half);
        int endY = ownLane ? getHeight() - 65 : 65;
        int size = FLAG_SIZE;

        if (frames == null || frames.length == 0) {
            // 이미지가 없을 때: 깃대와 삼각 깃발을 직접 그린다.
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

            // 이미지(이동 2장 번갈아 / 멈춤 / 피격)로 그린다. 이미지가 없으면 색 원으로 대체된다.
            MonsterSprites.draw(graphics, monster.spriteState(now), monster.type(), monster.id(),
                    x, y, MONSTER_SIZE);

            // 체력 바: 이미지 바로 위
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