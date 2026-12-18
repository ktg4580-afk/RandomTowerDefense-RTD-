package client;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.Supplier;

public class BulletLayerPanel extends JPanel {
	@FunctionalInterface
	public interface AreaDamageListener {
		void onAreaDamage(double centerX, double centerY, double radius, int diceLevel);
	}

	@FunctionalInterface
	public interface AuraDamageListener {
		void onAuraDamage(int diceId, double centerX, double centerY, double radius, int diceLevel);
	}

	public static final class AuraZone {
		public final int id;
		public Point2D.Double center;
		public double radius;
		public int diceLevel;
		public long lastTickNanos;

		public AuraZone(int id, Point2D.Double center, double radius, int diceLevel) {
			this.id = id;
			this.center = center;
			this.radius = radius;
			this.diceLevel = diceLevel;
			this.lastTickNanos = System.nanoTime();
		}
	}

	private record Flight(Bullet bullet, int playerId, int launchTick) {
	}

	private record Impact(Point2D.Double point, double radius, long expiresAt) {
	}

	private final List<Impact> impacts = new ArrayList<>();
	private final List<Flight> bullets = new ArrayList<>();
	private final List<AuraZone> auraZones = new ArrayList<>();
	private final Timer gameTimer;
	private AreaDamageListener areaDamageListener;
	private AuraDamageListener auraDamageListener;

	public BulletLayerPanel() {
		setOpaque(false);
		setLayout(null);

		gameTimer = new Timer(16, new ActionListener() {
			@Override
			public void actionPerformed(ActionEvent e) {
				Iterator<Flight> iterator = bullets.iterator();
				while (iterator.hasNext()) {
					Bullet bullet = iterator.next().bullet();
					bullet.update();
					if (!bullet.isActive()) {
						iterator.remove();
					}
				}
				impacts.removeIf(impact -> System.nanoTime() >= impact.expiresAt());
				repaint();
			}
		});
		gameTimer.start();
	}

	public void setAreaDamageListener(AreaDamageListener listener) {
		this.areaDamageListener = listener;
	}

	public void setAuraDamageListener(AuraDamageListener listener) {
		this.auraDamageListener = listener;
	}

	
	public void upsertAuraZone(int id, Point2D.Double center, double radius, int diceLevel) {
		synchronized (auraZones) {
			if (center == null || radius <= 0) {
				removeAuraZone(id);
				return;
			}
			for (AuraZone zone : auraZones) {
				if (zone.id == id) {
					zone.center = new Point2D.Double(center.x, center.y);
					zone.radius = radius;
					zone.diceLevel = diceLevel;
					repaint();
					return;
				}
			}
			auraZones.add(new AuraZone(id, new Point2D.Double(center.x, center.y), radius, diceLevel));
			repaint();
		}
	}

	public void removeAuraZone(int id) {
		synchronized (auraZones) {
			auraZones.removeIf(zone -> zone.id == id);
			repaint();
		}
	}

	public void triggerAuraDamage(int id, long tickIntervalNanos) {
		AuraDamageListener listener = this.auraDamageListener;
		if (listener == null) return;
		long now = System.nanoTime();
		synchronized (auraZones) {
			for (AuraZone zone : auraZones) {
				if (zone.id == id && zone.center != null && now - zone.lastTickNanos >= tickIntervalNanos) {
					zone.lastTickNanos = now;
					listener.onAuraDamage(zone.id, zone.center.x, zone.center.y, zone.radius, zone.diceLevel);
				}
			}
		}
	}

	public void clearAuraZones() {
        synchronized (auraZones) {
            auraZones.clear();
            repaint();
        }
    }

    public boolean isPointInAura(int id, Point2D.Double point) {
        if (point == null)
            return false;
        synchronized (auraZones) {
            for (AuraZone zone : auraZones) {
                if (zone.id == id && zone.center != null) {
                    return Math.hypot(point.x - zone.center.x, point.y - zone.center.y) <= zone.radius;
                }
            }
            return false;
        }
    }
    
    

	public void addBullet(double startX, double startY, double targetX, double targetY) {
		bullets.add(new Flight(new Bullet(startX, startY, targetX, targetY), -1, -1));
		repaint();
	}

	public void addAreaBullet(double startX, double startY, double targetX, double targetY, double radius,
			int diceLevel) {
		Bullet areaBullet = new Bullet(startX, startY, targetX, targetY, radius, hitPoint -> {
			impacts.add(new Impact(hitPoint, radius, System.nanoTime() + 450_000_000L));
			if (areaDamageListener != null) {
				areaDamageListener.onAreaDamage(hitPoint.x, hitPoint.y, radius, diceLevel);
			}
			repaint();
		});
		bullets.add(new Flight(areaBullet, -1, -1));
		repaint();
	}

	public void addHomingAreaBullet(double startX, double startY, Point2D.Double initialTarget,
			Supplier<Point2D.Double> targetSupplier, double radius, int diceLevel, int playerId, int tick) {
		Bullet homingAreaBullet = new Bullet(startX, startY, initialTarget.x, initialTarget.y, targetSupplier,
				hitPoint -> {
					// RapidDice(범위 탄)는 finishAttacks()에서 처리되지 않으므로 명중 시점에 hit.wav 재생
					if (playerId == NetworkClient.getInstance().getMyPlayerId()) {
						SoundManager.playHitSfx();
					}
					impacts.add(new Impact(hitPoint, radius, System.nanoTime() + 450_000_000L));
					if (areaDamageListener != null) {
						areaDamageListener.onAreaDamage(hitPoint.x, hitPoint.y, radius, diceLevel);
					}
					repaint();
				}, radius);
		bullets.add(new Flight(homingAreaBullet, playerId, tick));
		repaint();
	}

	void addHomingBullet(double startX, double startY, Point2D.Double target, Supplier<Point2D.Double> targetSupplier,
			int playerId, int tick) {
		bullets.add(new Flight(new Bullet(startX, startY, target.x, target.y, targetSupplier), playerId, tick));
		repaint();
	}

	/** @return 이번 호출로 탄이 하나라도 명중 처리(제거)되었으면 true */
	boolean finishAttacks(int playerId, int tick) {
		Point2D.Double impactPoint = null;
		boolean finished = false;
		Iterator<Flight> iterator = bullets.iterator();
		while (iterator.hasNext()) {
			Flight flight = iterator.next();
			if (flight.playerId() != playerId || flight.launchTick() >= tick)
				continue;
			if (flight.bullet().isAreaBullet())
				continue;
			if (impactPoint == null)
				impactPoint = flight.bullet().impactPoint();
			iterator.remove();
			finished = true;
		}
		if (impactPoint != null) {
			impacts.add(new Impact(impactPoint, 12.0, System.nanoTime() + 140_000_000L));
		}
		repaint();
		return finished;
	}

	void finishMatch() {
		gameTimer.stop();
		auraZones.clear();
		clearAttacks();
	}

	private void clearAttacks() {
		bullets.clear();
		impacts.clear();
		repaint();
	}
	
	

	@Override
	public boolean contains(int x, int y) {
		return false;
	}

	@Override
	protected void paintComponent(Graphics g) {
		super.paintComponent(g);
		Graphics2D g2d = (Graphics2D) g;
		g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

		// 1. SlowDice 고정 원형 범위 (계속 깜빡임)
		// 1. SlowDice 고정 원형 범위 (계속 깜빡임)
        double blinkWave = 0.5 + 0.5 * Math.sin(System.nanoTime() / 160_000_000.0);
        synchronized (auraZones) {
            for (AuraZone zone : auraZones) {
                if (zone.center == null)
                    continue;
                int r = (int) Math.round(zone.radius);
                int cx = (int) Math.round(zone.center.x);
                int cy = (int) Math.round(zone.center.y);

                int fillAlpha = (int) Math.round(25 + 65 * blinkWave);
                int borderAlpha = (int) Math.round(90 + 150 * blinkWave);

                g2d.setColor(new Color(220, 65, 110, fillAlpha));
                g2d.fillOval(cx - r, cy - r, r * 2, r * 2);

                g2d.setColor(new Color(220, 65, 110, borderAlpha));
                g2d.setStroke(new BasicStroke(2.5f));
                g2d.drawOval(cx - r, cy - r, r * 2, r * 2);
            }
        }

		// 2. 날아가는 총알
		for (Flight flight : bullets) {
			flight.bullet().draw(g2d);
		}

		// 3. 폭발 이펙트
		for (Impact impact : impacts) {
			int r = (int) Math.round(impact.radius());
			int cx = (int) Math.round(impact.point().x);
			int cy = (int) Math.round(impact.point().y);
			g2d.setColor(new Color(237, 102, 22, 75));
			g2d.fillOval(cx - r, cy - r, r * 2, r * 2);
			g2d.setColor(new Color(237, 102, 22, 230));
			g2d.setStroke(new BasicStroke(2.5f));
			g2d.drawOval(cx - r, cy - r, r * 2, r * 2);
		}
	}
}