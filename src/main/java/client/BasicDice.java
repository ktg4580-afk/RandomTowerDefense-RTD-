package client;

import java.awt.geom.Point2D;

public class BasicDice extends Dice {
    private static final double SPREAD_STEP_X = 12.0;

    public BasicDice(BulletLayerPanel bulletLayer, Board.BoardTile tile, int level) {
        this(bulletLayer, null, tile, level);
    }

    public BasicDice(
            BulletLayerPanel bulletLayer,
            MainBackgroundPanel backgroundPanel,
            Board.BoardTile tile,
            int level
    ) {
        super(bulletLayer, backgroundPanel, tile, 1500, level);
    }

    public int getBulletCount() {
        return Math.max(1, Math.min(5, this.level));
    }

    public static double getSpreadOffsetX(int index, int totalCount) {
        if (totalCount <= 1) return 0.0;
        double centeredIndex = index - (totalCount - 1) / 2.0;
        return centeredIndex * SPREAD_STEP_X;
    }

    @Override
    protected void shootBullet() {
        Point2D.Double start = getLaunchPoint();
        if (start == null || bulletLayer == null) return;

        int count = getBulletCount();
        for (int i = 0; i < count; i++) {
            double offsetX = getSpreadOffsetX(i, count);
            double bx = start.x + offsetX;
            bulletLayer.addBullet(bx, start.y, bx, 0);
        }
    }

    @Override
    protected void updateDiceImage() {
        String imagePath = "images/Bblack_" + level + ".png";
        this.diceIcon = createHalfDiceIcon(imagePath);
    }
}