package client;

public class RapidDice extends Dice {
    private static final double BASE_RADIUS = 48.0;
    private static final double RADIUS_PER_LEVEL = 20.0;

    public RapidDice(BulletLayerPanel bulletLayer, Board.BoardTile tile, int level) {
        this(bulletLayer, null, tile, level);
    }

    public RapidDice(
            BulletLayerPanel bulletLayer,
            MainBackgroundPanel backgroundPanel,
            Board.BoardTile tile,
            int level
    ) {
        super(bulletLayer, backgroundPanel, tile, 500, level);
    }

    public double getAreaRadius() {
        int clampedLevel = Math.max(1, this.level);
        return BASE_RADIUS + (clampedLevel - 1) * RADIUS_PER_LEVEL;
    }

    @Override
    protected void updateDiceImage() {
        String imagePath = (level == 1) ? "images/ginger.png" : "images/ginger" + level + ".png";
        this.diceIcon = createHalfDiceIcon(imagePath);
    }
}