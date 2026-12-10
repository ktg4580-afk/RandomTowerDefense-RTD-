package client;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.util.EnumMap;
import java.util.Map;

/**
 * 몬스터 이미지 로딩 + 애니메이션 담당.
 * - 기본(개구리):
 *     MOVE : frog_jump.png <-> frog_idle.png
 *     IDLE : frog_idle.png
 *     HIT  : frog_rest.png
 * - 엘리트(ELITE, 노란 캐릭터):
 *     MOVE : character_yellow_walk_a.png <-> character_yellow_walk_b.png
 *     IDLE : character_yellow_idle.png
 *     HIT  : character_yellow_hit.png
 */
public final class MonsterSprites {
    private MonsterSprites() { }

    public enum State { MOVE, IDLE, HIT }

    // ===== 사용자가 맞춰야 하는 값 =====
    /** 이미지 폴더. 클래스패스(/images/...)에서 먼저 찾고, 없으면 실행 폴더의 images/ 에서 찾는다. */
    private static final String IMAGE_DIR = "images/";
    /** 이동 프레임 한 장이 화면에 머무는 시간(ms). 작을수록 빠르게 움직인다. */
    private static final int FRAME_MS = 180;
    /** true면 그림을 좌우 반전해서 그린다. 원본 방향 그대로 쓰려면 false. */
    private static final boolean FLIP_HORIZONTAL = true;
    /** 엘리트 몬스터 크기 배율 (기존 대비 1.5배). */
    private static final double ELITE_SCALE = 1.5;

    private static final String[] FROG_MOVE_FILES = { "frog_jump.png", "frog_idle.png" };
    private static final String[] FROG_IDLE_FILES = { "frog_idle.png" };
    private static final String[] FROG_HIT_FILES = { "frog_rest.png" };

    private static final String[] ELITE_MOVE_FILES = { "character_yellow_walk_a.png", "character_yellow_walk_b.png" };
    private static final String[] ELITE_IDLE_FILES = { "character_yellow_idle.png" };
    private static final String[] ELITE_HIT_FILES = { "character_yellow_hit.png" };
    // ==================================

    private static final Map<String, EnumMap<State, BufferedImage[]>> CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    private static synchronized BufferedImage[] frames(String type, State state) {
        String key = "ELITE".equals(type) ? "ELITE" : "DEFAULT";
        EnumMap<State, BufferedImage[]> set = CACHE.computeIfAbsent(key, k -> new EnumMap<>(State.class));
        BufferedImage[] cached = set.get(state);
        if (cached != null) return cached;

        boolean isElite = "ELITE".equals(type);
        String[] files;
        if (isElite) {
            files = state == State.MOVE ? ELITE_MOVE_FILES : state == State.IDLE ? ELITE_IDLE_FILES : ELITE_HIT_FILES;
        } else {
            files = state == State.MOVE ? FROG_MOVE_FILES : state == State.IDLE ? FROG_IDLE_FILES : FROG_HIT_FILES;
        }

        java.util.List<BufferedImage> loaded = new java.util.ArrayList<>();
        for (String file : files) {
            BufferedImage image = load(IMAGE_DIR + file);
            if (image != null) loaded.add(image);
            else System.out.println("[MonsterSprites] 이미지를 찾지 못함: " + IMAGE_DIR + file
                    + " (실행 폴더: " + new File("").getAbsolutePath() + ")");
        }
        BufferedImage[] result = loaded.toArray(new BufferedImage[0]);
        set.put(state, result);
        return result;
    }

    private static BufferedImage load(String path) {
        try {
            URL url = MonsterSprites.class.getResource("/" + path);
            if (url != null) return ImageIO.read(url);
            File f = new File(path);
            if (f.isFile()) return ImageIO.read(f);
        } catch (IOException e) {
            System.out.println("[MonsterSprites] 이미지 로딩 오류: " + path + " - " + e.getMessage());
        }
        return null;
    }

    /**
     * 몬스터 한 마리를 (centerX, centerY)를 중심으로 그린다. 높이가 size가 되고 가로는 원본 비율을 따른다.
     * monsterId를 넘기면 몬스터마다 이동 프레임이 어긋나 모두 같은 박자로 움직이지 않는다.
     * 해당 상태의 이미지가 없으면 이동 이미지, 그것도 없으면 색 원으로 대신 그린다.
     */
    public static void draw(Graphics2D g, State state, String type, int monsterId,
                            int centerX, int centerY, int size) {
        boolean isElite = "ELITE".equals(type);
        int drawSize = isElite ? (int) Math.round(size * ELITE_SCALE) : size;
        BufferedImage[] f = frames(type, state);
        if (f.length == 0 && state != State.MOVE) f = frames(type, State.MOVE);
        if (f.length == 0) {
            g.setColor(fallbackColor(type));
            g.fillOval(centerX - drawSize / 2, centerY - drawSize / 2, drawSize, drawSize);
            return;
        }
        long step = System.currentTimeMillis() / FRAME_MS + monsterId;
        BufferedImage frame = f[(int) Math.floorMod(step, (long) f.length)];

        int h = drawSize;
        int w = Math.max(1, (int) Math.round(drawSize * (double) frame.getWidth() / frame.getHeight()));
        int x = centerX - w / 2;
        int y = centerY - h / 2;

        boolean flip = isElite ? !FLIP_HORIZONTAL : FLIP_HORIZONTAL;
        Object old = g.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        if (flip) g.drawImage(frame, x + w, y, -w, h, null);
        else g.drawImage(frame, x, y, w, h, null);
        if (old != null) g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, old);
    }

    private static Color fallbackColor(String type) {
        if ("ELITE".equals(type)) return new Color(255, 195, 30);
        if ("TANK".equals(type)) return new Color(120, 70, 40);
        if ("SPRINTER".equals(type)) return new Color(230, 180, 30);
        if ("SHIELDED".equals(type)) return new Color(70, 110, 200);
        return new Color(50, 96, 160);
    }
}