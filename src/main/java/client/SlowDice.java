package client;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Point2D;
import java.util.concurrent.atomic.AtomicInteger;

public class SlowDice extends Dice {
    private static final AtomicInteger ID_SEQ = new AtomicInteger(1);
    private static final double BASE_RADIUS = 120.0;
    private static final double RADIUS_PER_LEVEL = 15.0;
    private static final int PULSE_INTERVAL_MS = 400;

    private final int auraId = ID_SEQ.getAndIncrement();
    private final Timer auraTimer;

    public SlowDice(BulletLayerPanel bulletLayer, Board.BoardTile tile, int level) {
        this(bulletLayer, null, tile, level);
    }

    public SlowDice(
            BulletLayerPanel bulletLayer,
            MainBackgroundPanel backgroundPanel,
            Board.BoardTile tile,
            int level
    ) {
        super(bulletLayer, backgroundPanel, tile, 2500, level);
        if (attackTimer != null) {
            attackTimer.stop();
        }

        auraTimer = new Timer(PULSE_INTERVAL_MS, e -> syncAuraAndPulse());
        auraTimer.start();
        SwingUtilities.invokeLater(this::syncAuraAndPulse);
    }

    public double getAuraRadius() {
        int clampedLevel = Math.max(1, this.level);
        return BASE_RADIUS + (clampedLevel - 1) * RADIUS_PER_LEVEL;
    }

    private Point2D.Double getTileCenterInBulletLayer() {
        if (hostTile == null || bulletLayer == null || !hostTile.isShowing() || !bulletLayer.isShowing()) {
            return null;
        }
        Point pt = SwingUtilities.convertPoint(
                hostTile,
                hostTile.getWidth() / 2,
                hostTile.getHeight() / 2,
                bulletLayer
        );
        return new Point2D.Double(pt.x, pt.y);
    }

    private void syncAuraAndPulse() {
        if (bulletLayer == null) return;
        Point2D.Double center = getTileCenterInBulletLayer();
        if (center == null) return;

        bulletLayer.upsertAuraZone(auraId, center, getAuraRadius(), this.level);
        bulletLayer.triggerAuraDamage(auraId, PULSE_INTERVAL_MS * 500_000L);
    }

    public void removeAura() {
        if (bulletLayer != null) {
            bulletLayer.removeAuraZone(auraId);
        }
    }

    @Override
    protected void shootBullet() {
        // SlowDice는 총알을 발사하지 않는다.
    }

    @Override
    public boolean upgradeLevel() {
        boolean upgraded = super.upgradeLevel();
        if (upgraded) {
            syncAuraAndPulse();
        }
        return upgraded;
    }

    @Override
    public void setHostTile(Board.BoardTile newTile) {
        removeAura();
        super.setHostTile(newTile);
        SwingUtilities.invokeLater(this::syncAuraAndPulse);
    }

    @Override
    public void stopAttack() {
        super.stopAttack();
        if (auraTimer != null) {
            auraTimer.stop();
        }
        removeAura();
    }

    @Override
    protected void updateDiceImage() {
        String imagePath = (level == 1) ? "images/heart.png" : "images/heart" + level + ".png";
        this.diceIcon = createHalfDiceIcon(imagePath);
    }
}