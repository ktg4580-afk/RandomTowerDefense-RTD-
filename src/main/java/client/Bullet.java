package client;

import common.Protocol;
import java.awt.*;
import java.awt.geom.Point2D;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class Bullet {
    private double x, y;
    private final double startX, startY;
    private final long launchedAt = System.nanoTime();
    private double targetX, targetY;
    private final Supplier<Point2D.Double> targetSupplier;
    private final Consumer<Point2D.Double> onReachTarget;
    private final double areaRadius;
    private boolean exploded = false;
    private static final double SPEED = 4.0;
    private int lifeTime = 300;
    private boolean active = true;

    public Bullet(double startX, double startY, double targetX, double targetY) {
        this(startX, startY, targetX, targetY, null, null, 0.0);
    }

    public Bullet(double startX, double startY, double targetX, double targetY,
                  double areaRadius, Consumer<Point2D.Double> onReachTarget) {
        this(startX, startY, targetX, targetY, null, onReachTarget, areaRadius);
    }

    Bullet(double startX, double startY, double targetX, double targetY,
           Supplier<Point2D.Double> targetSupplier) {
        this(startX, startY, targetX, targetY, targetSupplier, null, 0.0);
    }

    public boolean isAreaBullet() {
        return areaRadius > 0;
    }
    
    Bullet(double startX, double startY, double targetX, double targetY,
           Supplier<Point2D.Double> targetSupplier,
           Consumer<Point2D.Double> onReachTarget,
           double areaRadius) {
        this.startX = this.x = startX;
        this.startY = this.y = startY;
        this.targetX = targetX;
        this.targetY = targetY;
        this.targetSupplier = targetSupplier;
        this.onReachTarget = onReachTarget;
        this.areaRadius = areaRadius;
    }

    private void triggerReachTarget() {
        if (exploded) return;
        exploded = true;
        if (onReachTarget != null) {
            onReachTarget.accept(new Point2D.Double(x, y));
        }
    }

    public void update() {
        if (!active) return;
        if (--lifeTime <= 0) {
            active = false;
            if (areaRadius > 0) {
                triggerReachTarget();
            }
            return;
        }

        if (targetSupplier != null) {
            Point2D.Double liveTarget = targetSupplier.get();
            if (liveTarget != null) {
                targetX = liveTarget.x;
                targetY = liveTarget.y;
            }
            double fraction = Math.min(1.0, (System.nanoTime() - launchedAt)
                    / (Protocol.GAME_TICK_MS * 1_000_000.0));
            x = startX + (targetX - startX) * fraction;
            y = startY + (targetY - startY) * fraction;

            if (fraction >= 1.0 && areaRadius > 0) {
                active = false;
                triggerReachTarget();
            }
            return;
        }

        double dx = targetX - x;
        double dy = targetY - y;
        double distance = Math.hypot(dx, dy);
        if (distance <= SPEED) {
            x = targetX;
            y = targetY;
            active = false;
            triggerReachTarget();
            return;
        }
        x += dx / distance * SPEED;
        y += dy / distance * SPEED;
    }

    Point2D.Double impactPoint() {
        if (targetSupplier == null) {
            return new Point2D.Double(targetX, targetY);
        }
        Point2D.Double point = targetSupplier.get();
        return point == null ? new Point2D.Double(targetX, targetY) : point;
    }

    public void draw(Graphics2D g2d) {
        if (!active) return;

        if (areaRadius > 0) {
            g2d.setColor(new Color(237, 102, 22));
            g2d.fillOval((int) x - 7, (int) y - 7, 14, 14);
            g2d.setColor(new Color(140, 45, 10));
            g2d.drawOval((int) x - 7, (int) y - 7, 14, 14);
        } else {
            g2d.setColor(Color.BLACK);
            g2d.fillOval((int) x - 6, (int) y - 6, 12, 12);

            g2d.setColor(Color.DARK_GRAY);
            g2d.drawOval((int) x - 6, (int) y - 6, 12, 12);
        }
    }

    public boolean isActive() {
        return active;
    }
}