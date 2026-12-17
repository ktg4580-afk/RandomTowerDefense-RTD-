package client;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public abstract class Dice {
    private static final Map<String, ImageIcon> ICONS = new ConcurrentHashMap<>();
    protected ImageIcon diceIcon;
    protected Timer attackTimer;
    protected BulletLayerPanel bulletLayer;
    protected Board.BoardTile hostTile;
    protected int level = 1;

    // 범위 공격 설정 (기본값: 단일 공격)
    protected boolean areaAttack = false;
    protected double areaRadius = 0.0;

    public Dice(BulletLayerPanel bulletLayer, Board.BoardTile tile, int intervalMs, int level) {
        this(bulletLayer, null, tile, intervalMs, level);
    }

    public Dice(
            BulletLayerPanel bulletLayer,
            MainBackgroundPanel backgroundPanel,
            Board.BoardTile tile,
            int intervalMs,
            int level
    ) {
        this.bulletLayer = bulletLayer;
        this.hostTile = tile;
        this.level = Math.max(1, Math.min(5, level));
        updateDiceImage();

        if (backgroundPanel != null) return;

        attackTimer = new Timer(intervalMs, new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                shootBullet();
            }
        });
        attackTimer.start();
    }

    public boolean upgradeLevel() {
        if (level < 5) {
            this.level++;
            updateDiceImage();
            return true;
        }
        return false;
    }

    protected abstract void updateDiceImage();

    protected Point2D.Double getLaunchPoint() {
        if (hostTile == null || bulletLayer == null) return null;
        Point tileLoc = SwingUtilities.convertPoint(
                hostTile,
                hostTile.getWidth() / 2,
                hostTile.getHeight() / 2,
                bulletLayer
        );
        return new Point2D.Double(tileLoc.x, tileLoc.y);
    }

    /**
     * 원형 범위 공격의 기본 목표 지점.
     * 몬스터 위치 연동 전까지는 전방(위쪽) 일정 거리 지점을 타겟으로 잡으며,
     * 추후 몬스터 좌표를 넘겨주도록 오버라이드하거나 교체할 수 있습니다.
     */
    protected Point2D.Double resolveAreaTargetPoint(Point2D.Double start) {
        double rangeY = 180.0;
        return new Point2D.Double(start.x, Math.max(20.0, start.y - rangeY));
    }

    protected void shootBullet() {
        Point2D.Double start = getLaunchPoint();
        if (start == null) return;

        if (areaAttack && areaRadius > 0) {
            Point2D.Double target = resolveAreaTargetPoint(start);
            bulletLayer.addAreaBullet(start.x, start.y, target.x, target.y, areaRadius, this.level);
        } else {
            bulletLayer.addBullet(start.x, start.y, start.x, 0);
        }
    }

    public void stopAttack() {
        if (attackTimer != null) {
            attackTimer.stop();
        }
    }

    public void setHostTile(Board.BoardTile newTile) {
        this.hostTile = newTile;
    }

    protected ImageIcon createHalfDiceIcon(String imagePath) {
        return ICONS.computeIfAbsent(imagePath, Dice::loadHalfDiceIcon);
    }

    private static ImageIcon loadHalfDiceIcon(String imagePath) {
        try {
            ImageIcon originalIcon = new ImageIcon(imagePath);
            Image img = originalIcon.getImage();
            int imgWidth = img.getWidth(null);
            int imgHeight = img.getHeight(null);

            if (imgWidth <= 0 || imgHeight <= 0) return null;

            BufferedImage bufferedImage = new BufferedImage(imgWidth, imgHeight, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2d = bufferedImage.createGraphics();
            g2d.drawImage(img, 0, 0, null);
            g2d.dispose();

            BufferedImage halfImage = bufferedImage.getSubimage(0, 0, imgWidth, imgHeight / 2);
            Image scaledImg = halfImage.getScaledInstance(55, 55, Image.SCALE_SMOOTH);
            return new ImageIcon(scaledImg);
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

    public ImageIcon getDiceIcon() {
        return diceIcon;
    }

    public int getLevel() {
        return level;
    }
}