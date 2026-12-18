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
import java.util.List;
import java.util.Map;

/**
 * 몬스터 이미지 로딩 + 애니메이션 담당.
 * - 일반 몬스터: 레벨(웨이브) 1~8에 따라 8종이 변경된다. (Lv.5 = mouse)
 * - 엘리트(ELITE): 노란 캐릭터 유지.
 */
public final class MonsterSprites {
    private MonsterSprites() { }

    public enum State { MOVE, IDLE, HIT }

    private static final String IMAGE_DIR = "images/";
    private static final int FRAME_MS = 180;
    private static final boolean FLIP_HORIZONTAL = true;
    private static final double ELITE_SCALE = 1.5;

    private record SpriteSet(String[] move, String[] idle, String[] hit) {}

    private static final List<SpriteSet> LEVEL_SETS = List.of(
            // Lv.1
            new SpriteSet(
                    new String[] { "worm_ring_move_a.png", "worm_ring_move_b.png" },
                    new String[] { "worm_ring_rest.png" },
                    new String[] { "worm_ring_rest.png" }
            ),
            // Lv.2 (달팽이: 위/아래 레인 동일 프레임으로 재생)
            new SpriteSet(
                    new String[] { "snail_walk_a.png", "snail_walk_b.png" },
                    new String[] { "snail_rest.png" },
                    new String[] { "snail_shell.png", "snail_rest.png" }
            ),
            // Lv.3
            new SpriteSet(
                    new String[] { "slime_spike_walk_a.png", "slime_spike_walk_b.png" },
                    new String[] { "slime_spike_rest.png" },
                    new String[] { "slime_spike_flat.png", "slime_spike_rest.png" }
            ),
            // Lv.4
            new SpriteSet(
                    new String[] { "bee_a.png", "bee_b.png" },
                    new String[] { "bee_rest.png" },
                    new String[] { "bee_rest.png" }
            ),
            // Lv.5 (기존 개구리 자리 -> mouse)
            new SpriteSet(
                    new String[] { "mouse_walk_a.png", "mouse_walk_b.png" },
                    new String[] { "mouse_rest.png" },
                    new String[] { "mouse_rest.png" }
            ),
            // Lv.6
            new SpriteSet(
                    new String[] { "fly_a.png", "fly_b.png" },
                    new String[] { "fly_rest.png" },
                    new String[] { "fly_rest.png" }
            ),
            // Lv.7
            new SpriteSet(
                    new String[] { "ladybug_walk_a.png", "ladybug_walk_b.png" },
                    new String[] { "ladybug_rest.png" },
                    new String[] { "ladybug_fly.png", "ladybug_rest.png" }
            ),
            // Lv.8+
            new SpriteSet(
                    new String[] { "barnacle_attack_a.png", "barnacle_attack_b.png" },
                    new String[] { "barnacle_attack_rest.png" },
                    new String[] { "barnacle_attack_rest.png" }
            )
    );

    private static final SpriteSet ELITE_SET = new SpriteSet(
            new String[] { "character_yellow_walk_a.png", "character_yellow_walk_b.png" },
            new String[] { "character_yellow_idle.png" },
            new String[] { "character_yellow_hit.png" }
    );

    private static final Map<String, EnumMap<State, BufferedImage[]>> CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static String cacheKey(String type, int level) {
        if ("ELITE".equals(type)) return "ELITE";
        int clamped = Math.max(1, Math.min(LEVEL_SETS.size(), level));
        return "LV_" + clamped;
    }

    private static SpriteSet spriteSetFor(String type, int level) {
        if ("ELITE".equals(type)) return ELITE_SET;
        int idx = Math.max(0, Math.min(LEVEL_SETS.size() - 1, level - 1));
        return LEVEL_SETS.get(idx);
    }

    private static synchronized BufferedImage[] frames(String type, int level, State state) {
        String key = cacheKey(type, level);
        EnumMap<State, BufferedImage[]> set = CACHE.computeIfAbsent(key, k -> new EnumMap<>(State.class));
        BufferedImage[] cached = set.get(state);
        if (cached != null) return cached;

        SpriteSet spriteSet = spriteSetFor(type, level);
        String[] files = switch (state) {
            case MOVE -> spriteSet.move();
            case IDLE -> spriteSet.idle();
            case HIT -> spriteSet.hit();
        };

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

    public static void draw(Graphics2D g, State state, String type, int monsterId,
                            int centerX, int centerY, int size) {
        draw(g, state, type, 1, monsterId, centerX, centerY, size);
    }

    public static void draw(Graphics2D g, State state, String type, int level, int monsterId,
                            int centerX, int centerY, int size) {
        boolean isElite = "ELITE".equals(type);
        int drawSize = isElite ? (int) Math.round(size * ELITE_SCALE) : size;
        BufferedImage[] f = frames(type, level, state);
        if (f.length == 0 && state != State.MOVE) f = frames(type, level, State.MOVE);
        if (f.length == 0) {
            g.setColor(fallbackColor(type, level));
            g.fillOval(centerX - drawSize / 2, centerY - drawSize / 2, drawSize, drawSize);
            return;
        }
        // 위/아래 레인에서 같은 웨이브·같은 상태일 때 프레임 위상이 어긋나지 않도록 동기화
        long baseStep = System.currentTimeMillis() / FRAME_MS;
        long step = (state == State.MOVE && level == 2 && !isElite) ? baseStep : baseStep + monsterId;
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

    private static Color fallbackColor(String type, int level) {
        if ("ELITE".equals(type)) return new Color(255, 195, 30);
        return switch (Math.max(1, Math.min(8, level))) {
            case 1 -> new Color(160, 110, 85);
            case 2 -> new Color(130, 165, 110);
            case 3 -> new Color(90, 190, 120);
            case 4 -> new Color(240, 195, 45);
            case 5 -> new Color(150, 150, 165);
            case 6 -> new Color(90, 120, 145);
            case 7 -> new Color(215, 65, 65);
            default -> new Color(110, 115, 130);
        };
    }
}